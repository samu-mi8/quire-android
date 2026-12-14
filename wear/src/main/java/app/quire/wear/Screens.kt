package app.quire.wear

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.CheckboxButton
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TitleCard
import app.quire.core.model.ChecklistBlock
import app.quire.core.model.ImageBlock
import app.quire.core.model.Note
import app.quire.core.model.NoteColor
import app.quire.core.model.TableBlock
import app.quire.core.model.TextBlock
import coil3.compose.AsyncImage

// ------------------------------------------------------------------ list

@Composable
fun NoteListScreen(vm: WearViewModel, openNote: (String) -> Unit) {
    val notes by vm.notes.collectAsStateWithLifecycle()
    val syncing by vm.syncing.collectAsStateWithLifecycle()
    val listState = rememberScalingLazyListState()
    var asChecklist by remember { mutableStateOf(false) }
    val input = rememberTextInput { vm.createNote(it, asChecklist) }

    ScreenScaffold(
        scrollState = listState,
        edgeButton = {
            EdgeButton(onClick = {
                asChecklist = false
                input("New note")
            }) { Icon(Icons.Outlined.Mic, contentDescription = "New note") }
        },
    ) { contentPadding ->
        ScalingLazyColumn(
            state = listState,
            contentPadding = contentPadding,
            modifier = Modifier.fillMaxSize(),
        ) {
            item { ListHeader { Text("Quire") } }
            item {
                FilledTonalButton(
                    onClick = {
                        asChecklist = true
                        input("Items, separated by commas")
                    },
                    icon = { Icon(Icons.Outlined.CheckBox, contentDescription = null) },
                    label = { Text("New list") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            val list = notes
            when {
                list == null -> item { CircularProgressIndicator() }
                list.isEmpty() -> item {
                    Text(
                        "No notes yet. Write one here or on your phone.",
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(8.dp),
                    )
                }
                else -> items(list, key = { it.id }) { note ->
                    NoteCard(note, onClick = { openNote(note.id) })
                }
            }
            item {
                Button(
                    onClick = vm::sync,
                    enabled = !syncing,
                    icon = { Icon(Icons.Outlined.Sync, contentDescription = null) },
                    label = { Text(if (syncing) "Syncing…" else "Sync now") },
                    colors = ButtonDefaults.outlinedButtonColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun NoteCard(note: Note, onClick: () -> Unit) {
    val title = note.title.ifBlank {
        note.blocks.firstNotNullOfOrNull { (it as? TextBlock)?.text?.lineSequence()?.firstOrNull { l -> l.isNotBlank() } }
            ?: note.blocks.firstNotNullOfOrNull { (it as? ChecklistBlock)?.items?.firstOrNull()?.text }
            ?: "Untitled"
    }
    TitleCard(
        onClick = onClick,
        title = {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        colors = note.color.wearTint()?.let { CardDefaults.cardColors(containerColor = it) } ?: CardDefaults.cardColors(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(summary(note), maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    }
}

/** One-glance summary: text preview, checklist progress, tables and pictures. */
private fun summary(note: Note): String {
    val parts = mutableListOf<String>()
    if (note.pinned) parts += "📌"
    note.blocks.forEach { b ->
        when (b) {
            is TextBlock -> if (b.text.isNotBlank() && note.title.isNotBlank()) parts += b.text.replace('\n', ' ')
            is ChecklistBlock -> {
                val items = b.items.filter { it.text.isNotBlank() }
                parts += "☑ ${items.count { it.checked }}/${items.size}"
            }
            is TableBlock -> parts += "▦ ${b.rows.size}×${b.columnCount}"
            is ImageBlock -> parts += "🖼"
        }
    }
    return parts.joinToString("  ").take(160).ifBlank { " " }
}

private fun NoteColor.wearTint(): Color? = when (this) {
    NoteColor.DEFAULT -> null
    NoteColor.RED -> Color(0xFF5C2B29)
    NoteColor.ORANGE -> Color(0xFF614A19)
    NoteColor.YELLOW -> Color(0xFF635D19)
    NoteColor.GREEN -> Color(0xFF345920)
    NoteColor.TEAL -> Color(0xFF16504B)
    NoteColor.BLUE -> Color(0xFF2D555E)
    NoteColor.PURPLE -> Color(0xFF42275E)
    NoteColor.PINK -> Color(0xFF5B2245)
    NoteColor.BROWN -> Color(0xFF442F19)
    NoteColor.GRAY -> Color(0xFF3C3F43)
}

// ------------------------------------------------------------------ note

private sealed interface InputTarget {
    data object Text : InputTarget
    data class Item(val blockId: String) : InputTarget
}

@Composable
fun NoteScreen(vm: WearViewModel, id: String, onGone: () -> Unit) {
    val flow = remember(id) { vm.note(id) }
    val loaded by flow.collectAsStateWithLifecycle(initialValue = LOADING)
    val imageRevision by vm.imageRevision.collectAsStateWithLifecycle()
    val listState = rememberScalingLazyListState()
    var target by remember { mutableStateOf<InputTarget?>(null) }
    val input = rememberTextInput { text ->
        when (val t = target) {
            InputTarget.Text -> vm.appendText(id, text)
            is InputTarget.Item -> vm.addItem(id, t.blockId, text)
            null -> Unit
        }
        target = null
    }

    val note = loaded
    if (note === LOADING) return
    if (note == null || note.trashed) {
        // Deleted or trashed (here or on the phone): leave the screen.
        androidx.compose.runtime.LaunchedEffect(Unit) { onGone() }
        return
    }

    ScreenScaffold(scrollState = listState) { contentPadding ->
        ScalingLazyColumn(
            state = listState,
            contentPadding = contentPadding,
            modifier = Modifier.fillMaxSize(),
        ) {
            item {
                ListHeader {
                    Text(note.title.ifBlank { "Note" }, maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
            note.blocks.forEach { block ->
                when (block) {
                    is TextBlock -> if (block.text.isNotBlank()) item(key = block.id) {
                        Text(
                            block.text,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                    is ChecklistBlock -> checklist(block, vm, id) {
                        target = InputTarget.Item(block.id)
                        input("New item")
                    }
                    is TableBlock -> table(block)
                    is ImageBlock -> item(key = block.id) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            key(imageRevision) {
                                AsyncImage(
                                    model = vm.imageFile(block.imageId),
                                    contentDescription = block.caption.ifBlank { "Image" },
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 160.dp)
                                        .clip(RoundedCornerShape(16.dp)),
                                )
                            }
                            if (block.caption.isNotBlank()) {
                                Text(block.caption, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
            item {
                FilledTonalButton(
                    onClick = {
                        target = InputTarget.Text
                        input("Add text")
                    },
                    icon = { Icon(Icons.AutoMirrored.Outlined.Notes, contentDescription = null) },
                    label = { Text("Add text") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                FilledTonalButton(
                    onClick = { vm.togglePin(id) },
                    icon = { Icon(Icons.Outlined.PushPin, contentDescription = null) },
                    label = { Text(if (note.pinned) "Unpin" else "Pin") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Button(
                    onClick = { vm.trash(id) },
                    icon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                    label = { Text("Move to trash") },
                    colors = ButtonDefaults.outlinedButtonColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private fun ScalingLazyListScope.checklist(block: ChecklistBlock, vm: WearViewModel, noteId: String, onAdd: () -> Unit) {
    val visible = block.items.filter { it.text.isNotBlank() }
    val ordered = visible.filterNot { it.checked } + visible.filter { it.checked }
    items(ordered, key = { it.id }) { item ->
        CheckboxButton(
            checked = item.checked,
            onCheckedChange = { vm.toggleItem(noteId, block.id, item.id) },
            label = {
                Text(
                    item.text,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    textDecoration = if (item.checked) TextDecoration.LineThrough else null,
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    item(key = block.id + ":add") {
        Button(
            onClick = onAdd,
            icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
            label = { Text("Add item") },
            colors = ButtonDefaults.outlinedButtonColors(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * A wide table doesn't fit a round screen, so each row becomes a small card: with a header row
 * every value is shown as "Header: value", otherwise cells are joined on one line.
 */
private fun ScalingLazyListScope.table(block: TableBlock) {
    val headers = if (block.header) block.rows.firstOrNull().orEmpty() else emptyList()
    val body = if (block.header) block.rows.drop(1) else block.rows
    item(key = block.id + ":title") {
        Text(
            "▦ Table",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
    items(body.size, key = { block.id + ":" + it }) { r ->
        val row = body[r]
        Card(onClick = {}, modifier = Modifier.fillMaxWidth()) {
            Column {
                if (headers.isNotEmpty()) {
                    row.forEachIndexed { c, cell ->
                        if (cell.isNotBlank()) {
                            Text(
                                headers.getOrElse(c) { "" }.ifBlank { "#${c + 1}" },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(cell, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                } else {
                    Text(row.filter { it.isNotBlank() }.joinToString("  ·  "), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** Marker for "not loaded yet", distinct from null ("note gone"). */
private val LOADING = Note(id = "__loading__")
