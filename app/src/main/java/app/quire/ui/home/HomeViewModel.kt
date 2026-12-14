package app.quire.ui.home

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.quire.core.data.NoteRepository
import app.quire.core.model.Note
import app.quire.core.model.NoteText
import app.quire.core.model.TextBlock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class Section { NOTES, ARCHIVE, TRASH }

enum class NewKind { TEXT, CHECKLIST, TABLE }

data class HomeState(
    val section: Section = Section.NOTES,
    val label: String? = null,
    val query: String = "",
    val pinned: List<Note> = emptyList(),
    val others: List<Note> = emptyList(),
    val labels: List<String> = emptyList(),
    val loading: Boolean = true,
)

class HomeViewModel(
    private val repo: NoteRepository,
    /** Extra work for the sync button (the AI inbox pull). */
    private val extraSync: () -> Unit = {},
) : ViewModel() {
    private val section = MutableStateFlow(Section.NOTES)
    private val label = MutableStateFlow<String?>(null)
    private val query = MutableStateFlow("")

    val syncing: StateFlow<Boolean> = repo.syncing
    val imageRevision: StateFlow<Int> = repo.imageRevision

    val state: StateFlow<HomeState> = combine(repo.notes, section, label, query) { all, sec, lab, q ->
        val inSection = all.filter {
            when (sec) {
                Section.NOTES -> !it.trashed && !it.archived
                Section.ARCHIVE -> !it.trashed && it.archived
                Section.TRASH -> it.trashed
            }
        }
        val filtered = inSection
            .filter { lab == null || lab in it.labels }
            .filter { q.isBlank() || NoteText.searchable(it).contains(q.trim(), ignoreCase = true) }
        val showPinned = sec == Section.NOTES
        HomeState(
            section = sec,
            label = lab,
            query = q,
            pinned = if (showPinned) filtered.filter { it.pinned } else emptyList(),
            others = if (showPinned) filtered.filterNot { it.pinned } else filtered,
            labels = all.filterNot { it.trashed }.flatMap { it.labels }.distinct().sortedBy { it.lowercase() },
            loading = false,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeState())

    fun showSection(value: Section) {
        section.value = value
        label.value = null
    }

    fun showLabel(value: String) {
        section.value = Section.NOTES
        label.value = value
    }

    fun search(value: String) {
        query.value = value
    }

    fun sync() {
        repo.syncAll()
        extraSync()
    }

    fun emptyTrash() = viewModelScope.launch { repo.emptyTrash() }

    /** Label new notes inherit when created while a label filter is active. */
    val currentLabel: String? get() = label.value

    /** Creates and saves a note holding a picture, then hands its id to [open]. */
    fun newImageNote(uri: Uri, text: String? = null, open: (String) -> Unit) = viewModelScope.launch {
        val image = runCatching { repo.importImage(uri) }.getOrNull() ?: return@launch
        val blocks = listOfNotNull(image, text?.let { TextBlock(text = it) })
        val saved = repo.save(Note(blocks = blocks, labels = listOfNotNull(label.value)))
        open(saved.id)
    }

    /** Creates and saves a text note (used by "share to Quire"). */
    fun newTextNote(text: String, subject: String?, open: (String) -> Unit) = viewModelScope.launch {
        val saved = repo.save(Note(title = subject.orEmpty(), blocks = listOf(TextBlock(text = text))))
        open(saved.id)
    }
}
