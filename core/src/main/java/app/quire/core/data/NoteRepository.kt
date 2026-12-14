package app.quire.core.data

import android.net.Uri
import android.util.Log
import app.quire.core.model.ImageBlock
import app.quire.core.model.Note
import app.quire.core.sync.WearSync
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * The single entry point for notes and images. Every write goes through here so the database,
 * the image files and the Data Layer never disagree.
 */
class NoteRepository(
    private val dao: NoteDao,
    val images: ImageStore,
    private val sync: WearSync,
    private val scope: CoroutineScope,
) {
    private val mutex = Mutex()

    private val _imageRevision = MutableStateFlow(0)
    /** Bumped whenever an image file arrives from the other device, so the UI can reload it. */
    val imageRevision: StateFlow<Int> = _imageRevision.asStateFlow()

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()

    /** All live notes (trash and archive included), pinned first, newest first. */
    val notes: Flow<List<Note>> = dao.observeAll().map { rows -> rows.mapNotNull { decode(it) } }

    fun note(id: String): Flow<Note?> = dao.observe(id).map { row -> row?.let { decode(it) }?.takeUnless { it.deleted } }

    suspend fun get(id: String): Note? = dao.get(id)?.let { decode(it) }?.takeUnless { it.deleted }

    /** Saves a local edit: stamps it as the newest version and sends it to the other device. */
    suspend fun save(note: Note): Note = mutex.withLock {
        val previous = dao.get(note.id)?.updatedAt ?: 0L
        val stamped = note.copy(updatedAt = maxOf(System.currentTimeMillis(), previous + 1))
        write(stamped)
        stamped
    }.also { publish(it) }

    /** Fire-and-forget save that outlives the caller (e.g. an editor being closed). */
    fun saveInBackground(note: Note) {
        scope.launch { save(note) }
    }

    /** Reads the latest stored version, applies [change] and saves it. No-op if the note is gone. */
    suspend fun update(id: String, change: (Note) -> Note): Note? {
        val current = get(id) ?: return null
        val changed = change(current)
        return if (changed == current) current else save(changed)
    }

    /** Imports a picture into the image store and announces it to the watch. */
    suspend fun importImage(uri: Uri): ImageBlock = withContext(Dispatchers.IO) {
        val imported = images.import(uri)
        scope.launch { sync.publishImage(imported.id, images.file(imported.id)) }
        ImageBlock(imageId = imported.id, width = imported.width, height = imported.height)
    }

    /** Permanently deletes a note: leaves a tombstone so the deletion also reaches the other device. */
    suspend fun deleteForever(id: String) {
        val note = dao.get(id)?.let { decode(it) } ?: return
        val tombstone = Note(id = note.id, createdAt = note.createdAt, trashed = true, deleted = true)
        save(tombstone)
        cleanUpImages(note.imageIds)
    }

    suspend fun emptyTrash() {
        dao.trashed().forEach { deleteForever(it.id) }
    }

    /**
     * Merges a note received from the other device. Last writer wins: the remote copy replaces the
     * local one only if strictly newer. Equal timestamps mean "same version", which stops echo loops.
     */
    suspend fun applyRemote(remote: Note): Boolean {
        var previous: Note? = null
        val accepted = mutex.withLock {
            val local = dao.get(remote.id)
            if (local != null && local.updatedAt >= remote.updatedAt) {
                false
            } else {
                previous = decode(local)
                write(remote)
                true
            }
        }
        if (!accepted) return false

        // Keep our own copy of the data item current too, so a reinstalled peer gets the newest version.
        publish(remote)
        val oldImages = previous?.imageIds.orEmpty()
        if (remote.deleted) {
            cleanUpImages(oldImages)
        } else {
            remote.imageIds.filterNot { images.exists(it) }.forEach { fetchImage(it) }
            cleanUpImages(oldImages - remote.imageIds.toSet())
        }
        return true
    }

    private suspend fun applyRemoteOrSkip(remote: Note?) {
        if (remote != null) applyRemote(remote)
    }

    /** Handles changes pushed by Play services (called from the listener service). */
    suspend fun onDataEvents(events: List<DataEvent>) {
        val local = sync.localNodeId()
        events.forEach { event ->
            val item = event.dataItem
            if (item.uri.host == local) return@forEach
            val path = item.uri.path ?: return@forEach
            if (event.type != DataEvent.TYPE_CHANGED) return@forEach
            when {
                path.startsWith(WearSync.NOTE_PREFIX) -> applyRemoteOrSkip(parse(item))
                path.startsWith(WearSync.IMAGE_PREFIX) -> saveImage(path.removePrefix(WearSync.IMAGE_PREFIX), item)
            }
        }
    }

    /**
     * Full two-way reconciliation, run when an app opens: pulls every item the other device has,
     * then republishes any local note the Data Layer does not have in its newest version.
     */
    fun syncAll() {
        if (_syncing.value) return
        scope.launch {
            _syncing.value = true
            try {
                val local = sync.localNodeId()
                val items = sync.readAll()
                val published = mutableMapOf<String, Long>()
                items.forEach { item ->
                    val path = item.uri.path ?: return@forEach
                    if (!path.startsWith(WearSync.NOTE_PREFIX)) return@forEach
                    val id = path.removePrefix(WearSync.NOTE_PREFIX)
                    if (item.uri.host == local) {
                        published[id] = sync.updatedAt(item)
                    } else {
                        applyRemoteOrSkip(parse(item))
                    }
                }
                dao.all().forEach { row ->
                    if ((published[row.id] ?: -1L) < row.updatedAt) decode(row)?.let { publish(it) }
                }
                // Images referenced by a note but never received (e.g. the watch was offline).
                dao.all().mapNotNull { decode(it) }.flatMap { it.imageIds }.distinct()
                    .filterNot { images.exists(it) }
                    .forEach { fetchImage(it) }
            } catch (t: Throwable) {
                Log.w(TAG, "syncAll failed", t)
            } finally {
                _syncing.value = false
            }
        }
    }

    private fun publish(note: Note) {
        val json = encode(note)
        scope.launch { sync.publishNote(note.id, json, note.updatedAt) }
    }

    private suspend fun fetchImage(id: String) {
        val item = sync.findImage(id) ?: return
        saveImage(id, item)
    }

    private suspend fun saveImage(id: String, item: DataItem) {
        if (images.exists(id)) return
        val asset = sync.imageAsset(item) ?: return
        withContext(Dispatchers.IO) {
            sync.openAsset(asset)?.use { images.saveReceived(id, it) }
        }
        _imageRevision.update { it + 1 }
    }

    /** Deletes image files no live note references any more. */
    private suspend fun cleanUpImages(candidates: Collection<String>) {
        if (candidates.isEmpty()) return
        val stillUsed = dao.all().mapNotNull { decode(it) }.filterNot { it.deleted }.flatMap { it.imageIds }.toSet()
        candidates.filterNot { it in stillUsed }.forEach { id ->
            images.delete(id)
            sync.deleteImage(id)
        }
    }

    private suspend fun parse(item: DataItem): Note? =
        sync.noteJson(item)?.let { runCatching { json.decodeFromString(Note.serializer(), it) }.getOrNull() }

    private suspend fun write(note: Note) = dao.upsert(
        NoteEntity(
            id = note.id,
            json = encode(note),
            pinned = note.pinned,
            archived = note.archived,
            trashed = note.trashed,
            deleted = note.deleted,
            updatedAt = note.updatedAt,
        ),
    )

    private fun encode(note: Note) = json.encodeToString(Note.serializer(), note)

    private fun decode(row: NoteEntity?): Note? = row?.let {
        runCatching { json.decodeFromString(Note.serializer(), it.json) }
            .onFailure { e -> Log.w(TAG, "Unreadable note ${row.id}", e) }
            .getOrNull()
    }

    companion object {
        private const val TAG = "QuireRepo"

        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            classDiscriminator = "type"
        }
    }
}
