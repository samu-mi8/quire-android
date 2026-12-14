package app.quire.core.sync

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.tasks.await
import java.io.File
import java.io.InputStream

/**
 * Thin wrapper over the Wearable Data Layer.
 *
 * Every device publishes its own copy of each note at /quire/note/<id> and each image it created at
 * /quire/image/<id>. Google Play services replicates these data items to the paired phone/watch,
 * which merges them into its own database (see NoteRepository.applyRemote).
 *
 * Every call swallows errors: a phone with no watch, or without Play services, must keep working.
 */
class WearSync(context: Context) {
    private val dataClient = Wearable.getDataClient(context)
    private val nodeClient = Wearable.getNodeClient(context)

    @Volatile private var localNodeId: String? = null

    suspend fun localNodeId(): String? = localNodeId ?: runCatching {
        nodeClient.localNode.await().id
    }.onFailure { log("localNode", it) }.getOrNull()?.also { localNodeId = it }

    suspend fun publishNote(id: String, json: String, updatedAt: Long) {
        runCatching {
            val req = PutDataMapRequest.create(NOTE_PREFIX + id)
            val bytes = json.toByteArray()
            // A data item holds at most 100 KB: big notes travel as an asset instead.
            if (bytes.size < INLINE_LIMIT) {
                req.dataMap.putString(KEY_JSON, json)
            } else {
                req.dataMap.putAsset(KEY_JSON_ASSET, Asset.createFromBytes(bytes))
            }
            req.dataMap.putLong(KEY_UPDATED, updatedAt)
            dataClient.putDataItem(req.asPutDataRequest().setUrgent()).await()
        }.onFailure { log("publishNote", it) }
    }

    suspend fun publishImage(id: String, file: File) {
        runCatching {
            val req = PutDataMapRequest.create(IMAGE_PREFIX + id)
            req.dataMap.putAsset(KEY_IMAGE, Asset.createFromBytes(file.readBytes()))
            dataClient.putDataItem(req.asPutDataRequest().setUrgent()).await()
        }.onFailure { log("publishImage", it) }
    }

    /** Removes this device's copy of an image item. */
    suspend fun deleteImage(id: String) {
        runCatching {
            val uri = Uri.Builder().scheme(PutDataRequest.WEAR_URI_SCHEME).path(IMAGE_PREFIX + id).build()
            dataClient.deleteDataItems(uri).await()
        }.onFailure { log("deleteImage", it) }
    }

    /** All Quire data items, from every node (this one included). */
    suspend fun readAll(): List<DataItem> = runCatching {
        val buffer = dataClient.dataItems.await()
        try {
            buffer.map { it.freeze() }.filter { it.uri.path?.startsWith(ROOT) == true }
        } finally {
            buffer.release()
        }
    }.onFailure { log("readAll", it) }.getOrDefault(emptyList())

    /** Image items with this id published by any node. */
    suspend fun findImage(id: String): DataItem? = runCatching {
        val uri = Uri.Builder().scheme(PutDataRequest.WEAR_URI_SCHEME).path(IMAGE_PREFIX + id).build()
        val buffer = dataClient.getDataItems(uri).await()
        try {
            buffer.firstOrNull()?.freeze()
        } finally {
            buffer.release()
        }
    }.onFailure { log("findImage", it) }.getOrNull()

    /** Note JSON stored in a note data item, inline or as an asset. */
    suspend fun noteJson(item: DataItem): String? = runCatching {
        val map = DataMapItem.fromDataItem(item).dataMap
        map.getString(KEY_JSON) ?: map.getAsset(KEY_JSON_ASSET)?.let { asset ->
            openAsset(asset)?.use { it.readBytes().decodeToString() }
        }
    }.onFailure { log("noteJson", it) }.getOrNull()

    fun imageAsset(item: DataItem): Asset? =
        runCatching { DataMapItem.fromDataItem(item).dataMap.getAsset(KEY_IMAGE) }.getOrNull()

    fun updatedAt(item: DataItem): Long =
        runCatching { DataMapItem.fromDataItem(item).dataMap.getLong(KEY_UPDATED) }.getOrDefault(0L)

    suspend fun openAsset(asset: Asset): InputStream? = runCatching {
        dataClient.getFdForAsset(asset).await().inputStream
    }.onFailure { log("openAsset", it) }.getOrNull()

    private fun log(what: String, t: Throwable) = Log.w(TAG, "$what failed: ${t.message}")

    companion object {
        const val ROOT = "/quire/"
        const val NOTE_PREFIX = "/quire/note/"
        const val IMAGE_PREFIX = "/quire/image/"
        private const val KEY_JSON = "json"
        private const val KEY_JSON_ASSET = "jsonAsset"
        private const val KEY_UPDATED = "updatedAt"
        private const val KEY_IMAGE = "image"
        private const val INLINE_LIMIT = 60_000
        private const val TAG = "QuireSync"
    }
}
