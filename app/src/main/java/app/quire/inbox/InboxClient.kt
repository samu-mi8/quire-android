package app.quire.inbox

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import java.net.HttpURLConnection
import java.net.URL

class InboxException(val status: Int, message: String) : Exception(message)

/**
 * Blocking HTTP client for the Quire inbox server (see inbox/server.py). Call off the main thread.
 * Plain HttpURLConnection: four small calls don't justify a network library.
 */
class InboxClient(baseUrl: String, private val token: String?) {
    private val base = baseUrl.trim().trimEnd('/')

    /** Exchanges a one-time pairing code for this device's token. */
    fun pair(code: String, deviceName: String): String {
        val body = buildJsonObject {
            put("code", code)
            put("name", deviceName)
        }
        val res = json(request("POST", "/api/device/pair", body.toString()))
        return res["token"]?.jsonPrimitive?.content ?: throw InboxException(0, "Server sent no token")
    }

    fun pending(): List<JsonObject> =
        json(request("GET", "/api/device/pending"))["notes"]?.jsonArray?.map { it.jsonObject }.orEmpty()

    fun image(id: String): ByteArray = request("GET", "/api/device/images/$id")

    fun ack(ids: List<String>) {
        val body = buildJsonObject { putJsonArray("ids") { ids.forEach { add(it) } } }
        request("POST", "/api/device/ack", body.toString())
    }

    private fun json(bytes: ByteArray): JsonObject = Json.parseToJsonElement(bytes.decodeToString()).jsonObject

    private fun request(method: String, path: String, body: String? = null): ByteArray {
        val conn = URL(base + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 10_000
            conn.readTimeout = 30_000
            token?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = conn.responseCode
            if (status !in 200..299) {
                val msg = conn.errorStream?.use { it.readBytes().decodeToString() }
                    ?.let { runCatching { Json.parseToJsonElement(it).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull() }
                throw InboxException(status, msg ?: "HTTP $status")
            }
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }
}
