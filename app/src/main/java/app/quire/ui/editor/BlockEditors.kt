package app.quire.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.quire.core.model.ChecklistBlock
import app.quire.core.model.ImageBlock
import app.quire.core.model.TableBlock
import app.quire.core.model.TextBlock
import coil3.compose.AsyncImage
import java.io.File

/** Borderless multi-line field with a placeholder, the building block of every editor. */
@Composable
fun PlainField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    enabled: Boolean = true,
    singleLine: Boolean = false,
    imeAction: ImeAction = ImeAction.Default,
    onImeAction: () -> Unit = {},
    focusId: String? = null,
    focusRequest: String? = null,
    onFocusConsumed: () -> Unit = {},
    onFocused: () -> Unit = {},
) {
    val requester = remember { FocusRequester() }
    if (focusId != null && focusId == focusRequest) {
        LaunchedEffect(focusRequest) {
            runCatching { requester.requestFocus() }
            onFocusConsumed()
        }
    }
    val color = LocalContentColor.current
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = singleLine,
        textStyle = style.copy(color = color),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = imeAction),
        keyboardActions = KeyboardActions(onAny = { onImeAction() }),
        modifier = modifier
            .focusRequester(requester)
            .onFocusChanged { if (it.isFocused) onFocused() },
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) Text(placeholder, style = style, color = color.copy(alpha = 0.45f))
                inner()
            }
        },
    )
}

@Composable
fun TextBlockEditor(
    block: TextBlock,
    vm: EditorViewModel,
    enabled: Boolean,
    placeholder: String,
    onFocused: () -> Unit,
) {
    PlainField(
        value = block.text,
        onValueChange = { vm.setText(block.id, it) },
        placeholder = placeholder,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        focusId = block.id,
        focusRequest = vm.focusRequest,
        onFocusConsumed = vm::consumeFocus,
        onFocused = onFocused,
    )
}

@Composable
fun ChecklistEditor(
    block: ChecklistBlock,
    vm: EditorViewModel,
    enabled: Boolean,
    onFocused: () -> Unit,
) {
    val open = block.items.filterNot { it.checked }
    val done = block.items.filter { it.checked }
    var focusedItem by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        (open + done).forEachIndexed { index, item ->
            if (index == open.size && done.isNotEmpty()) {
                if (enabled) AddItemRow { vm.addItem(block.id, open.lastOrNull()?.id) }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Text(
                    "${done.size} checked",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(start = 12.dp, bottom = 2.dp),
                    color = LocalContentColor.current.copy(alpha = 0.6f),
                )
            }
            key(item.id) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = item.checked,
                        onCheckedChange = { vm.toggleItem(block.id, item.id) },
                        enabled = enabled,
                    )
                    PlainField(
                        value = item.text,
                        onValueChange = { vm.setItemText(block.id, item.id, it.replace("\n", "")) },
                        placeholder = "List item",
                        enabled = enabled,
                        singleLine = true,
                        imeAction = ImeAction.Next,
                        onImeAction = { vm.addItem(block.id, item.id) },
                        style = MaterialTheme.typography.bodyLarge.copy(
                            textDecoration = if (item.checked) TextDecoration.LineThrough else null,
                        ),
                        modifier = Modifier.weight(1f),
                        focusId = item.id,
                        focusRequest = vm.focusRequest,
                        onFocusConsumed = vm::consumeFocus,
                        onFocused = {
                            focusedItem = item.id
                            onFocused()
                        },
                    )
                    if (enabled && focusedItem == item.id) {
                        IconButton(onClick = { vm.removeItem(block.id, item.id) }) {
                            Icon(Icons.Outlined.Close, "Remove item", Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
        if (enabled && done.isEmpty()) AddItemRow { vm.addItem(block.id, open.lastOrNull()?.id) }
    }
}

@Composable
private fun AddItemRow(onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Add, null, Modifier.size(20.dp))
        Text("List item", Modifier.padding(start = 14.dp), color = LocalContentColor.current.copy(alpha = 0.6f))
    }
}

@Composable
fun TableEditor(
    block: TableBlock,
    vm: EditorViewModel,
    enabled: Boolean,
    selected: Boolean,
    onFocused: () -> Unit,
) {
    var focused by remember { mutableStateOf(0 to 0) }
    val line = LocalContentColor.current.copy(alpha = 0.25f)
    val headerBg = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)

    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            Column(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, line, RoundedCornerShape(8.dp)),
            ) {
                block.rows.forEachIndexed { r, row ->
                    val isHeader = block.header && r == 0
                    Row(Modifier.then(if (isHeader) Modifier.background(headerBg) else Modifier)) {
                        for (c in 0 until block.columnCount) {
                            val cellId = "${block.id}:$r:$c"
                            PlainField(
                                value = row.getOrElse(c) { "" },
                                onValueChange = { v -> vm.updateTable(block.id) { it.setCell(r, c, v) } },
                                placeholder = if (isHeader) "Header" else "",
                                enabled = enabled,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = if (isHeader) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                modifier = Modifier
                                    .widthIn(min = 112.dp, max = 220.dp)
                                    .border(0.5.dp, line)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                focusId = cellId,
                                focusRequest = vm.focusRequest,
                                onFocusConsumed = vm::consumeFocus,
                                onFocused = {
                                    focused = r to c
                                    onFocused()
                                },
                            )
                        }
                    }
                }
            }
        }
        if (enabled && selected) {
            val (r, c) = focused
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AssistChip(onClick = { vm.updateTable(block.id) { it.addRow(r + 1) } }, label = { Text("+ Row below") })
                AssistChip(onClick = { vm.updateTable(block.id) { it.addRow(r) } }, label = { Text("+ Row above") })
                AssistChip(onClick = { vm.updateTable(block.id) { it.addColumn(c + 1) } }, label = { Text("+ Column right") })
                AssistChip(onClick = { vm.updateTable(block.id) { it.addColumn(c) } }, label = { Text("+ Column left") })
                AssistChip(
                    onClick = {
                        vm.updateTable(block.id) { it.removeRow(r) }
                        focused = (r - 1).coerceAtLeast(0) to c
                    },
                    label = { Text("Delete row") },
                    enabled = block.rows.size > 1,
                )
                AssistChip(
                    onClick = {
                        vm.updateTable(block.id) { it.removeColumn(c) }
                        focused = r to (c - 1).coerceAtLeast(0)
                    },
                    label = { Text("Delete column") },
                    enabled = block.columnCount > 1,
                )
                AssistChip(
                    onClick = { vm.updateTable(block.id) { it.copy(header = !it.header) } },
                    label = { Text(if (block.header) "Header off" else "Header on") },
                )
            }
        }
    }
}

@Composable
fun ImageBlockEditor(
    block: ImageBlock,
    vm: EditorViewModel,
    file: File,
    imageRevision: Int,
    enabled: Boolean,
    onOpen: () -> Unit,
    onFocused: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        val ratio = if (block.width > 0 && block.height > 0) block.width.toFloat() / block.height else 4f / 3f
        key(imageRevision) {
            AsyncImage(
                model = file,
                contentDescription = block.caption.ifBlank { "Image" },
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(ratio.coerceIn(0.5f, 3f))
                    .heightIn(max = 520.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(onClick = onOpen),
            )
        }
        PlainField(
            value = block.caption,
            onValueChange = { vm.setCaption(block.id, it) },
            placeholder = "Add a caption",
            enabled = enabled,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
            focusId = block.id,
            focusRequest = vm.focusRequest,
            onFocusConsumed = vm::consumeFocus,
            onFocused = onFocused,
        )
    }
}

/** Shown under the selected block: reorder or delete it. */
@Composable
fun BlockToolbar(canMoveUp: Boolean, canMoveDown: Boolean, onUp: () -> Unit, onDown: () -> Unit, onDelete: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(40.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onUp, enabled = canMoveUp) { Icon(Icons.Outlined.ArrowUpward, "Move block up", Modifier.size(20.dp)) }
        IconButton(onClick = onDown, enabled = canMoveDown) { Icon(Icons.Outlined.ArrowDownward, "Move block down", Modifier.size(20.dp)) }
        IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, "Delete block", Modifier.size(20.dp)) }
        Box(Modifier.width(4.dp))
    }
}
