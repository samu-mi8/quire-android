package app.quire.ui.editor

import android.content.Intent
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.automirrored.outlined.ShortText
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.quire.core.model.ChecklistBlock
import app.quire.core.model.ImageBlock
import app.quire.core.model.Note
import app.quire.core.model.NoteColor
import app.quire.core.model.NoteText
import app.quire.core.model.TableBlock
import app.quire.core.model.TextBlock
import app.quire.ui.components.LabelChip
import app.quire.ui.components.rememberImagePickers
import app.quire.ui.home.NewKind
import app.quire.ui.theme.background
import app.quire.ui.theme.swatch
import coil3.compose.AsyncImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(vm: EditorViewModel, onBack: () -> Unit) {
    val note = vm.note
    val imageRevision by vm.imageRevision.collectAsStateWithLifecycle()
    val allLabels by vm.allLabels.collectAsStateWithLifecycle()
    var selectedBlock by remember { mutableStateOf<String?>(null) }
    var showColors by remember { mutableStateOf(false) }
    var showLabels by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<ImageBlock?>(null) }
    val context = LocalContext.current
    val pickers = rememberImagePickers { vm.addImage(it) }

    BackHandler(onBack = onBack)

    if (note == null) {
        Box(Modifier.fillMaxSize())
        return
    }
    val editable = !note.trashed
    val bg = note.color.background(isSystemInDarkTheme()) ?: MaterialTheme.colorScheme.surface

    Scaffold(
        containerColor = bg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = bg),
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                },
                title = {},
                actions = {
                    if (note.trashed) {
                        IconButton(onClick = vm::restore) { Icon(Icons.Outlined.RestoreFromTrash, "Restore") }
                        IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.DeleteForever, "Delete forever") }
                    } else {
                        IconButton(onClick = vm::togglePin) {
                            Icon(
                                if (note.pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                                if (note.pinned) "Unpin" else "Pin",
                            )
                        }
                        IconButton(onClick = { vm.toggleArchive(onBack) }) {
                            Icon(
                                if (note.archived) Icons.Outlined.Unarchive else Icons.Outlined.Archive,
                                if (note.archived) "Unarchive" else "Archive",
                            )
                        }
                        Box {
                            IconButton(onClick = { showMenu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Labels") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Label, null) },
                                    onClick = { showMenu = false; showLabels = true },
                                )
                                DropdownMenuItem(
                                    text = { Text("Share as text") },
                                    leadingIcon = { Icon(Icons.Outlined.Share, null) },
                                    onClick = {
                                        showMenu = false
                                        val send = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_SUBJECT, note.title)
                                            putExtra(Intent.EXTRA_TEXT, NoteText.plain(note))
                                        }
                                        context.startActivity(Intent.createChooser(send, null))
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Move to trash") },
                                    leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                                    onClick = { showMenu = false; vm.moveToTrash(onBack) },
                                )
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            Surface(color = bg, modifier = Modifier.navigationBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (editable) {
                        Box {
                            IconButton(onClick = { showAdd = true }) { Icon(Icons.Outlined.AddBox, "Add block") }
                            DropdownMenu(expanded = showAdd, onDismissRequest = { showAdd = false }) {
                                AddItem("Text", Icons.AutoMirrored.Outlined.ShortText) { showAdd = false; vm.addBlock(NewKind.TEXT) }
                                AddItem("Checklist", Icons.Outlined.CheckBox) { showAdd = false; vm.addBlock(NewKind.CHECKLIST) }
                                AddItem("Table", Icons.Outlined.TableChart) { showAdd = false; vm.addBlock(NewKind.TABLE) }
                                AddItem("Image", Icons.Outlined.Image) { showAdd = false; pickers.pickImage() }
                                AddItem("Take photo", Icons.Outlined.AddAPhoto) { showAdd = false; pickers.takePhoto() }
                            }
                        }
                        IconButton(onClick = { showColors = true }) { Icon(Icons.Outlined.Palette, "Color") }
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        editedLabel(note.updatedAt),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(end = 16.dp),
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (vm.importingImage) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 16.dp),
            ) {
                item(key = "title") {
                    PlainField(
                        value = note.title,
                        onValueChange = vm::setTitle,
                        placeholder = "Title",
                        enabled = editable,
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        focusId = EditorViewModel.TITLE_FOCUS,
                        focusRequest = vm.focusRequest,
                        onFocusConsumed = vm::consumeFocus,
                        onFocused = { selectedBlock = null },
                    )
                }
                itemsIndexed(note.blocks, key = { _, b -> b.id }) { index, block ->
                    val select = { selectedBlock = block.id }
                    Column {
                        when (block) {
                            is TextBlock -> TextBlockEditor(
                                block, vm, editable,
                                placeholder = if (note.blocks.size == 1) "Note" else "Text",
                                onFocused = select,
                            )
                            is ChecklistBlock -> ChecklistEditor(block, vm, editable, onFocused = select)
                            is TableBlock -> TableEditor(block, vm, editable, selectedBlock == block.id, onFocused = select)
                            is ImageBlock -> ImageBlockEditor(
                                block, vm, vm.imageFile(block.imageId), imageRevision, editable,
                                onOpen = { viewing = block },
                                onFocused = select,
                            )
                        }
                        if (editable && selectedBlock == block.id) {
                            BlockToolbar(
                                canMoveUp = index > 0,
                                canMoveDown = index < note.blocks.lastIndex,
                                onUp = { vm.moveBlock(block.id, -1) },
                                onDown = { vm.moveBlock(block.id, +1) },
                                onDelete = {
                                    vm.removeBlock(block.id)
                                    selectedBlock = null
                                },
                            )
                        }
                    }
                }
                if (note.labels.isNotEmpty()) {
                    item(key = "labels") {
                        FlowRow(
                            Modifier.padding(vertical = 12.dp).clickable(enabled = editable) { showLabels = true },
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) { note.labels.forEach { LabelChip(it) } }
                    }
                }
                item(key = "end") {
                    // Tapping the empty area below the content continues writing.
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .size(160.dp)
                            .clickable(enabled = editable) {
                                val last = note.blocks.lastOrNull()
                                if (last is TextBlock) vm.requestFocus(last.id) else vm.addBlock(NewKind.TEXT)
                            },
                    )
                }
            }
        }
    }

    if (showColors) ColorSheet(note.color, onPick = vm::setColor, onDismiss = { showColors = false })
    if (showLabels) LabelsDialog(note, allLabels, onSave = vm::setLabels, onDismiss = { showLabels = false })
    viewing?.let { ImageViewer(it, vm.imageFile(it.imageId), onDismiss = { viewing = null }) }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete forever?") },
            text = { Text("This note will be removed from this phone and from your watch. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; vm.deleteForever(onBack) }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

private fun editedLabel(updatedAt: Long): String {
    val age = System.currentTimeMillis() - updatedAt
    if (age < DateUtils.MINUTE_IN_MILLIS) return "Edited just now"
    return "Edited " + DateUtils.getRelativeTimeSpanString(updatedAt).toString().replaceFirstChar { it.lowercase() }
}

@Composable
private fun AddItem(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(text) }, leadingIcon = { Icon(icon, null) }, onClick = onClick)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ColorSheet(current: NoteColor, onPick: (NoteColor) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text("Color", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleMedium)
        FlowRow(
            Modifier.padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            NoteColor.entries.forEach { color ->
                Box(
                    Modifier
                        .size(44.dp)
                        .background(color.swatch(), CircleShape)
                        .border(
                            width = if (color == current) 2.dp else 1.dp,
                            color = if (color == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            shape = CircleShape,
                        )
                        .clickable { onPick(color) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (color == current) Icon(Icons.Outlined.Check, color.name.lowercase())
                }
            }
        }
        Spacer(Modifier.size(24.dp))
    }
}

@Composable
private fun LabelsDialog(note: Note, allLabels: List<String>, onSave: (List<String>) -> Unit, onDismiss: () -> Unit) {
    val chosen = remember { mutableStateListOf<String>().apply { addAll(note.labels) } }
    val options = remember { mutableStateListOf<String>().apply { addAll((allLabels + note.labels).distinct()) } }
    var newLabel by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Labels") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newLabel,
                        onValueChange = { newLabel = it },
                        placeholder = { Text("New label") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = newLabel.isNotBlank(),
                        onClick = {
                            val l = newLabel.trim()
                            if (l !in options) options.add(0, l)
                            if (l !in chosen) chosen.add(l)
                            newLabel = ""
                        },
                    ) { Text("Add") }
                }
                options.forEach { label ->
                    Row(
                        Modifier.fillMaxWidth().clickable { if (label in chosen) chosen.remove(label) else chosen.add(label) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = label in chosen, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                        Text(label)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(options.filter { it in chosen })
                onDismiss()
            }) { Text("Done") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ImageViewer(block: ImageBlock, file: java.io.File, onDismiss: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { _, zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 6f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = file,
                contentDescription = block.caption.ifBlank { "Image" },
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y)
                    .transformable(transform),
            )
            if (block.caption.isNotBlank()) {
                Text(
                    block.caption,
                    color = Color.White,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp),
                )
            }
        }
    }
}
