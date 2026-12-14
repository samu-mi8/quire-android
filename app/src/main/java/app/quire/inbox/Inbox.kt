package app.quire.inbox

import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.quire.core.Quire
import app.quire.core.model.CheckItem
import app.quire.core.model.ChecklistBlock
import app.quire.core.model.Note
import app.quire.core.model.NoteColor
import app.quire.core.model.TableBlock
import app.quire.core.model.TextBlock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.util.concurrent.TimeUnit

/** What the settings screen shows. */
data class InboxStatus(
    val url: String? = null,
    val paired: Boolean = false,
    val checking: Boolean = false,
    val lastCheck: Long = 0,
    val lastError: String? = null,
    val imported: Int = 0,
)

/**
 * The "AI inbox": notes that AI agents leave on the inbox server are pulled here, turned into
 * regular notes (which then reach the watch through the normal sync) and acknowledged.
 */
object Inbox {
    private const val TAG = "QuireInbox"
    private const val PREFS = "inbox"
    private const val WORK = "quire-inbox"

    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow(InboxStatus())
    val status: StateFlow<InboxStatus> = _status.asStateFlow()
    @Volatile private var loaded = false

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context) {
        if (loaded) return
        val p = prefs(context)
        _status.value = InboxStatus(
            url = p.getString("url", null),
            paired = p.getString("token", null) != null,
            lastCheck = p.getLong("lastCheck", 0),
            lastError = p.getString("lastError", null),
            imported = p.getInt("imported", 0),
        )
        loaded = true
    }

    /** Pairs this phone with the server using a one-time code, then starts pulling. */
    suspend fun pair(context: Context, url: String, code: String) = withContext(Dispatchers.IO) {
        val clean = url.trim().trimEnd('/').let { if ("://" in it) it else "http://$it" }
        val token = InboxClient(clean, null).pair(code.trim(), "${Build.MANUFACTURER} ${Build.MODEL}")
        prefs(context).edit().putString("url", clean).putString("token", token).remove("lastError").apply()
        _status.value = _status.value.copy(url = clean, paired = true, lastError = null)
        schedule(context)
        // Not awaited: the pairing screen goes away on success and would cancel an awaited pull.
        pullInBackground(context)
    }

    fun disconnect(context: Context) {
        prefs(context).edit().remove("token").remove("lastError").apply()
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
        _status.value = _status.value.copy(paired = false, lastError = null)
    }

    /** Periodic background check (every 15 minutes, the Android minimum) while paired. */
    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<InboxWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Fire-and-forget pull, used when the app comes to the foreground or on "sync". */
    fun pullInBackground(context: Context) {
        load(context)
        if (!_status.value.paired) return
        val app = context.applicationContext
        scope.launch { pull(app) }
    }

    /** Imports every pending note. Returns how many were imported; errors are kept in [status]. */
    suspend fun pull(context: Context): Int = mutex.withLock {
        withContext(Dispatchers.IO) {
            load(context)
            val p = prefs(context)
            val url = p.getString("url", null)
            val token = p.getString("token", null)
            if (url == null || token == null) return@withContext 0
            _status.value = _status.value.copy(checking = true)
            var imported = 0
            var error: String? = null
            try {
                val client = InboxClient(url, token)
                val delivered = mutableListOf<String>()
                for (item in client.pending()) {
                    val id = item["id"]!!.jsonPrimitive.content
                    try {
                        if (import(context, client, id, item)) imported++
                        delivered += id
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        // Left on the server: it is retried at the next pull.
                        Log.w(TAG, "Note $id not imported", t)
                        error = "A note could not be imported: ${t.message}"
                    }
                }
                if (delivered.isNotEmpty()) client.ack(delivered)
            } catch (c: CancellationException) {
                throw c
            } catch (e: InboxException) {
                error = if (e.status == 401) "This phone is no longer paired with the server" else e.message
            } catch (t: Throwable) {
                error = "Server not reachable (${t.javaClass.simpleName})"
            }
            val now = System.currentTimeMillis()
            val total = p.getInt("imported", 0) + imported
            p.edit().putLong("lastCheck", now).putInt("imported", total).putString("lastError", error).apply()
            _status.value = _status.value.copy(checking = false, lastCheck = now, lastError = error, imported = total)
            imported
        }
    }

    /** Turns one inbox item into a note. Returns false when it was already imported. */
    private suspend fun import(context: Context, client: InboxClient, id: String, item: JsonObject): Boolean {
        val repo = Quire.repository(context)
        // Stable id: if the phone dies between import and ack, the next pull does not duplicate it.
        val noteId = "inbox-$id"
        if (repo.get(noteId) != null) return false

        val body = item["note"]!!.jsonObject
        val blocks = body["blocks"]?.jsonArray.orEmpty().mapNotNull { element ->
            val b = element.jsonObject
            when (b.str("type")) {
                "text" -> TextBlock(text = b.str("text"))
                "checklist" -> ChecklistBlock(
                    items = b["items"]?.jsonArray.orEmpty().map {
                        val o = it.jsonObject
                        CheckItem(text = o.str("text"), checked = o["checked"]?.jsonPrimitive?.booleanOrNull ?: false)
                    },
                )
                "table" -> TableBlock(
                    rows = b["rows"]?.jsonArray.orEmpty().map { row -> row.jsonArray.map { it.jsonPrimitive.content } },
                    header = b["header"]?.jsonPrimitive?.boolean ?: true,
                )
                "image" -> importImage(context, client, b.str("image_id"))?.copy(caption = b.str("caption"))
                else -> null
            }
        }
        val agent = item.str("agent").trim()
        val labels = (body["labels"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content } + agent)
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
        val color = body.str("color").uppercase().let { c -> NoteColor.entries.firstOrNull { it.name == c } } ?: NoteColor.DEFAULT
        val created = item["created_at"]?.jsonPrimitive?.longOrNull ?: System.currentTimeMillis()

        repo.save(
            Note(
                id = noteId,
                title = body.str("title"),
                blocks = blocks,
                labels = labels,
                color = color,
                pinned = body["pinned"]?.jsonPrimitive?.booleanOrNull ?: false,
                createdAt = created,
            ),
        )
        return true
    }

    /** Downloads a picture and runs it through the normal import (rotation, downscale, no EXIF). */
    private suspend fun importImage(context: Context, client: InboxClient, imageId: String) =
        if (imageId.isBlank()) {
            null
        } else {
            val dir = File(context.cacheDir, "inbox").apply { mkdirs() }
            val tmp = File(dir, imageId)
            try {
                tmp.writeBytes(client.image(imageId))
                Quire.repository(context).importImage(Uri.fromFile(tmp))
            } finally {
                tmp.delete()
            }
        }

    private fun JsonObject.str(key: String) = this[key]?.jsonPrimitive?.content.orEmpty()
}

class InboxWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // Failures (e.g. away from home) are recorded and simply retried at the next period.
        Inbox.pull(applicationContext)
        return Result.success()
    }
}
