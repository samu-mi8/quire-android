package app.quire.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.quire.core.model.Note
import app.quire.ui.components.NoteCard
import app.quire.ui.components.rememberImagePickers
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: HomeViewModel,
    imageFile: (String) -> File,
    openNote: (String) -> Unit,
    newNote: (NewKind, String?) -> Unit,
    openInbox: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val syncing by vm.syncing.collectAsStateWithLifecycle()
    val imageRevision by vm.imageRevision.collectAsStateWithLifecycle()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var confirmEmptyTrash by remember { mutableStateOf(false) }
    val pickers = rememberImagePickers { uri -> vm.newImageNote(uri, open = openNote) }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet {
                Text(
                    "Quire",
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 20.dp),
                    style = MaterialTheme.typography.titleLarge,
                )
                fun go(action: () -> Unit) {
                    action()
                    scope.launch { drawer.close() }
                }
                DrawerItem("Notes", Icons.AutoMirrored.Outlined.StickyNote2, state.section == Section.NOTES && state.label == null) {
                    go { vm.showSection(Section.NOTES) }
                }
                if (state.labels.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text("Labels", Modifier.padding(horizontal = 28.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge)
                    state.labels.forEach { label ->
                        DrawerItem(label, Icons.AutoMirrored.Outlined.Label, state.label == label) { go { vm.showLabel(label) } }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                }
                DrawerItem("Archive", Icons.Outlined.Archive, state.section == Section.ARCHIVE) {
                    go { vm.showSection(Section.ARCHIVE) }
                }
                DrawerItem("Trash", Icons.Outlined.Delete, state.section == Section.TRASH) {
                    go { vm.showSection(Section.TRASH) }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                DrawerItem("AI inbox", Icons.Outlined.SmartToy, false) { go(openInbox) }
            }
        },
    ) {
        Scaffold(
            topBar = {
                SearchBar(
                    query = state.query,
                    placeholder = when {
                        state.label != null -> "Search in ${state.label}"
                        state.section == Section.ARCHIVE -> "Search archive"
                        state.section == Section.TRASH -> "Search trash"
                        else -> "Search your notes"
                    },
                    onQuery = vm::search,
                    onMenu = { scope.launch { drawer.open() } },
                    syncing = syncing,
                    onSync = vm::sync,
                )
            },
            bottomBar = {
                if (state.section == Section.NOTES) {
                    BottomAppBar(
                        actions = {
                            IconButton(onClick = { newNote(NewKind.CHECKLIST, vm.currentLabel) }) {
                                Icon(Icons.Outlined.CheckBox, "New checklist")
                            }
                            IconButton(onClick = { newNote(NewKind.TABLE, vm.currentLabel) }) {
                                Icon(Icons.Outlined.TableChart, "New table")
                            }
                            IconButton(onClick = pickers.pickImage) {
                                Icon(Icons.Outlined.Image, "New note with image")
                            }
                            IconButton(onClick = pickers.takePhoto) {
                                Icon(Icons.Outlined.AddAPhoto, "New note with photo")
                            }
                        },
                        floatingActionButton = {
                            FloatingActionButton(onClick = { newNote(NewKind.TEXT, vm.currentLabel) }) {
                                Icon(Icons.Outlined.Edit, "New note")
                            }
                        },
                    )
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                val empty = state.pinned.isEmpty() && state.others.isEmpty()
                if (empty && !state.loading) {
                    EmptyState(state)
                } else {
                    NoteGrid(state, imageFile, imageRevision, openNote, onEmptyTrash = { confirmEmptyTrash = true })
                }
            }
        }
    }

    if (confirmEmptyTrash) {
        AlertDialog(
            onDismissRequest = { confirmEmptyTrash = false },
            title = { Text("Empty trash?") },
            text = { Text("All notes in the trash will be deleted forever, on this phone and on your watch.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.emptyTrash()
                    confirmEmptyTrash = false
                }) { Text("Empty trash") }
            },
            dismissButton = { TextButton(onClick = { confirmEmptyTrash = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun DrawerItem(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    NavigationDrawerItem(
        label = { Text(label) },
        icon = { Icon(icon, null) },
        selected = selected,
        onClick = onClick,
        modifier = Modifier.padding(horizontal = 12.dp),
    )
}

@Composable
private fun SearchBar(
    query: String,
    placeholder: String,
    onQuery: (String) -> Unit,
    onMenu: () -> Unit,
    syncing: Boolean,
    onSync: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onMenu) { Icon(Icons.Outlined.Menu, "Menu") }
            TextField(
                value = query,
                onValueChange = onQuery,
                placeholder = { Text(placeholder) },
                singleLine = true,
                modifier = Modifier.weight(1f),
                leadingIcon = if (query.isEmpty()) ({ Icon(Icons.Outlined.Search, null) }) else null,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
            )
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQuery("") }) { Icon(Icons.Outlined.Close, "Clear search") }
            }
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                if (syncing) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = onSync) { Icon(Icons.Outlined.Sync, "Sync with watch") }
                }
            }
        }
    }
}

@Composable
private fun NoteGrid(
    state: HomeState,
    imageFile: (String) -> File,
    imageRevision: Int,
    openNote: (String) -> Unit,
    onEmptyTrash: () -> Unit,
) {
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Adaptive(160.dp),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalItemSpacing = 10.dp,
        modifier = Modifier.fillMaxSize(),
    ) {
        if (state.section == Section.TRASH) {
            item(span = StaggeredGridItemSpan.FullLine) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Notes in the trash stay here until you delete them.",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = onEmptyTrash) {
                        Icon(Icons.Outlined.DeleteSweep, null)
                        Spacer(Modifier.size(6.dp))
                        Text("Empty trash")
                    }
                }
            }
        }
        if (state.pinned.isNotEmpty()) {
            header("Pinned")
            cards(state.pinned, imageFile, imageRevision, openNote)
            if (state.others.isNotEmpty()) header("Others")
        }
        cards(state.others, imageFile, imageRevision, openNote)
        item(span = StaggeredGridItemSpan.FullLine) { Spacer(Modifier.height(24.dp)) }
    }
}

private fun androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope.header(text: String) {
    item(span = StaggeredGridItemSpan.FullLine, contentType = "header") {
        Text(
            text.uppercase(),
            modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope.cards(
    notes: List<Note>,
    imageFile: (String) -> File,
    imageRevision: Int,
    openNote: (String) -> Unit,
) {
    items(notes, key = { it.id }, contentType = { "note" }) { note ->
        NoteCard(note, imageFile, imageRevision, onClick = { openNote(note.id) })
    }
}

@Composable
private fun EmptyState(state: HomeState) {
    val (icon, text) = when {
        state.query.isNotBlank() -> Icons.Outlined.Search to "No matching notes"
        state.section == Section.ARCHIVE -> Icons.Outlined.Archive to "Archived notes appear here"
        state.section == Section.TRASH -> Icons.Outlined.Delete to "The trash is empty"
        state.label != null -> Icons.AutoMirrored.Outlined.Label to "No notes with this label yet"
        else -> Icons.AutoMirrored.Outlined.StickyNote2 to "Notes you write appear here.\nThey sync with your watch."
    }
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
        Spacer(Modifier.height(16.dp))
        Text(text, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
    }
}
