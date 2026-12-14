package app.quire.ui.editor

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.quire.core.data.NoteRepository
import app.quire.core.model.Block
import app.quire.core.model.CheckItem
import app.quire.core.model.ChecklistBlock
import app.quire.core.model.ImageBlock
import app.quire.core.model.Note
import app.quire.core.model.NoteColor
import app.quire.core.model.TableBlock
import app.quire.core.model.TextBlock
import app.quire.ui.home.NewKind
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Holds the note being edited as Compose state (synchronous, so text fields never lose the cursor)
 * and saves it to the repository a moment after the user stops typing.
 */
class EditorViewModel(
    private val repo: NoteRepository,
    private val noteId: String,
    kind: NewKind?,
    label: String?,
) : ViewModel() {

    var note by mutableStateOf<Note?>(null)
        private set

    /** Id of a block or checklist item that should grab the keyboard focus once composed. */
    var focusRequest by mutableStateOf<String?>(null)
        private set

    var importingImage by mutableStateOf(false)
        private set

    val imageRevision: StateFlow<Int> = repo.imageRevision

    val allLabels: StateFlow<List<String>> = repo.notes
        .map { notes -> notes.filterNot { it.trashed }.flatMap { it.labels }.distinct().sortedBy { it.lowercase() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var lastSaved: Note? = null
    private var dirty = false
    private var saveJob: Job? = null

    init {
        viewModelScope.launch {
            val existing = repo.get(noteId)
            if (existing != null) {
                note = existing
                lastSaved = existing
            } else {
                val first = initialBlock(kind ?: NewKind.TEXT)
                note = Note(id = noteId, labels = listOfNotNull(label), blocks = listOf(first))
                focusRequest = when (first) {
                    is ChecklistBlock -> first.items.first().id
                    // Tables and text start from the title, like a fresh sheet.
                    else -> TITLE_FOCUS
                }
            }
            // Changes coming from the watch show up live, unless the user is typing right now.
            repo.note(noteId).collect { incoming ->
                if (incoming != null && !dirty && incoming.updatedAt > (lastSaved?.updatedAt ?: Long.MAX_VALUE)) {
                    note = incoming
                    lastSaved = incoming
                }
            }
        }
    }

    val imageFile = repo.images::file

    fun consumeFocus() {
        focusRequest = null
    }

    fun requestFocus(id: String) {
        focusRequest = id
    }

    // ---- note-level edits ----

    fun setTitle(value: String) = edit { it.copy(title = value) }
    fun setColor(value: NoteColor) = edit { it.copy(color = value) }
    fun togglePin() = edit { it.copy(pinned = !it.pinned, archived = if (!it.pinned) false else it.archived) }
    fun setLabels(labels: List<String>) = edit { it.copy(labels = labels.distinct()) }

    fun toggleArchive(done: () -> Unit) {
        edit { it.copy(archived = !it.archived, pinned = false) }
        flushAndThen(done)
    }

    fun moveToTrash(done: () -> Unit) {
        edit { it.copy(trashed = true, pinned = false) }
        flushAndThen(done)
    }

    fun restore() = edit { it.copy(trashed = false) }

    fun deleteForever(done: () -> Unit) {
        saveJob?.cancel()
        dirty = false
        viewModelScope.launch {
            if (lastSaved != null) repo.deleteForever(noteId)
            note = null
            done()
        }
    }

    // ---- blocks ----

    fun addBlock(kind: NewKind) {
        val block = initialBlock(kind)
        edit { it.copy(blocks = it.blocks + block) }
        focusRequest = when (block) {
            is ChecklistBlock -> block.items.first().id
            else -> block.id
        }
    }

    fun addImage(uri: Uri) {
        importingImage = true
        viewModelScope.launch {
            runCatching { repo.importImage(uri) }.onSuccess { image -> edit { it.copy(blocks = it.blocks + image) } }
            importingImage = false
        }
    }

    fun updateBlock(id: String, change: (Block) -> Block) = edit { n ->
        n.copy(blocks = n.blocks.map { if (it.id == id) change(it) else it })
    }

    fun removeBlock(id: String) = edit { n -> n.copy(blocks = n.blocks.filterNot { it.id == id }) }

    fun moveBlock(id: String, delta: Int) = edit { n ->
        val from = n.blocks.indexOfFirst { it.id == id }
        val to = from + delta
        if (from < 0 || to !in n.blocks.indices) return@edit n
        n.copy(blocks = n.blocks.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun setText(id: String, text: String) = updateBlock(id) { (it as? TextBlock)?.copy(text = text) ?: it }
    fun setCaption(id: String, text: String) = updateBlock(id) { (it as? ImageBlock)?.copy(caption = text) ?: it }
    fun updateTable(id: String, change: (TableBlock) -> TableBlock) = updateBlock(id) { (it as? TableBlock)?.let(change) ?: it }

    // ---- checklist items ----

    private fun updateItems(blockId: String, change: (List<CheckItem>) -> List<CheckItem>) =
        updateBlock(blockId) { (it as? ChecklistBlock)?.let { c -> c.copy(items = change(c.items)) } ?: it }

    fun setItemText(blockId: String, itemId: String, text: String) =
        updateItems(blockId) { items -> items.map { if (it.id == itemId) it.copy(text = text) else it } }

    fun toggleItem(blockId: String, itemId: String) =
        updateItems(blockId) { items -> items.map { if (it.id == itemId) it.copy(checked = !it.checked) else it } }

    fun addItem(blockId: String, afterId: String?) {
        val item = CheckItem()
        updateItems(blockId) { items ->
            val at = items.indexOfFirst { it.id == afterId }
            items.toMutableList().apply { add(if (at < 0) size else at + 1, item) }
        }
        focusRequest = item.id
    }

    fun removeItem(blockId: String, itemId: String) {
        val block = note?.blocks?.firstOrNull { it.id == blockId } as? ChecklistBlock ?: return
        val index = block.items.indexOfFirst { it.id == itemId }
        updateItems(blockId) { items -> items.filterNot { it.id == itemId } }
        focusRequest = block.items.getOrNull(index - 1)?.id
    }

    // ---- saving ----

    private fun edit(change: (Note) -> Note) {
        val current = note ?: return
        val changed = change(current)
        if (changed == current) return
        note = changed
        dirty = true
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(SAVE_DELAY_MS)
            flush()
        }
    }

    private suspend fun flush() {
        val current = note ?: return
        if (!dirty) return
        // A brand-new note is only stored once it has some content.
        if (lastSaved == null && current.isEmpty) return
        dirty = false
        val saved = repo.save(current)
        lastSaved = saved
    }

    private fun flushAndThen(done: () -> Unit) {
        saveJob?.cancel()
        viewModelScope.launch {
            flush()
            done()
        }
    }

    override fun onCleared() {
        // The view model scope is already cancelled here: hand the last edit to the repository.
        val current = note
        if (current != null && dirty && !(lastSaved == null && current.isEmpty)) {
            repo.saveInBackground(current)
        }
    }

    companion object {
        const val TITLE_FOCUS = "title"
        private const val SAVE_DELAY_MS = 600L

        fun initialBlock(kind: NewKind): Block = when (kind) {
            NewKind.TEXT -> TextBlock()
            NewKind.CHECKLIST -> ChecklistBlock()
            NewKind.TABLE -> TableBlock()
        }
    }
}
