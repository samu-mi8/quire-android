package app.quire.wear

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.quire.core.data.NoteRepository
import app.quire.core.model.CheckItem
import app.quire.core.model.ChecklistBlock
import app.quire.core.model.Note
import app.quire.core.model.TextBlock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Watch-side actions: read notes, tick checklist items, dictate new notes and items. */
class WearViewModel(private val repo: NoteRepository) : ViewModel() {

    /** Notes shown on the watch: not archived, not in the trash; pinned first. */
    val notes: StateFlow<List<Note>?> = repo.notes
        .map { all -> all.filter { !it.trashed && !it.archived } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val syncing: StateFlow<Boolean> = repo.syncing
    val imageRevision: StateFlow<Int> = repo.imageRevision

    fun note(id: String): Flow<Note?> = repo.note(id)

    fun imageFile(id: String) = repo.images.file(id)

    fun sync() = repo.syncAll()

    /** Dictated or typed text becomes a new note: first line as title when it is short. */
    fun createNote(text: String, asChecklist: Boolean) = viewModelScope.launch {
        val clean = text.trim()
        if (clean.isEmpty()) return@launch
        val note = if (asChecklist) {
            val items = clean.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }.map { CheckItem(text = it) }
            Note(blocks = listOf(ChecklistBlock(items = items)))
        } else {
            Note(blocks = listOf(TextBlock(text = clean)))
        }
        repo.save(note)
    }

    fun toggleItem(noteId: String, blockId: String, itemId: String) = viewModelScope.launch {
        repo.update(noteId) { n ->
            n.copy(
                blocks = n.blocks.map { b ->
                    if (b is ChecklistBlock && b.id == blockId) {
                        b.copy(items = b.items.map { if (it.id == itemId) it.copy(checked = !it.checked) else it })
                    } else {
                        b
                    }
                },
            )
        }
    }

    fun addItem(noteId: String, blockId: String, text: String) = viewModelScope.launch {
        if (text.isBlank()) return@launch
        repo.update(noteId) { n ->
            n.copy(
                blocks = n.blocks.map { b ->
                    if (b is ChecklistBlock && b.id == blockId) {
                        // Replace the empty placeholder item, if that's all the list has.
                        val kept = b.items.filter { it.text.isNotBlank() }
                        b.copy(items = kept + CheckItem(text = text.trim()))
                    } else {
                        b
                    }
                },
            )
        }
    }

    fun appendText(noteId: String, text: String) = viewModelScope.launch {
        if (text.isBlank()) return@launch
        repo.update(noteId) { n -> n.copy(blocks = n.blocks + TextBlock(text = text.trim())) }
    }

    fun togglePin(noteId: String) = viewModelScope.launch {
        repo.update(noteId) { it.copy(pinned = !it.pinned) }
    }

    fun trash(noteId: String) = viewModelScope.launch {
        repo.update(noteId) { it.copy(trashed = true, pinned = false) }
    }
}
