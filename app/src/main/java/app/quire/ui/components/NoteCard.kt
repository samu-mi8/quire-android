package app.quire.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.quire.core.model.ChecklistBlock
import app.quire.core.model.ImageBlock
import app.quire.core.model.Note
import app.quire.core.model.TableBlock
import app.quire.core.model.TextBlock
import app.quire.ui.theme.background
import coil3.compose.AsyncImage
import java.io.File

/** Compact preview of a note for the home grid. */
@Composable
fun NoteCard(
    note: Note,
    imageFile: (String) -> File,
    imageRevision: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = note.color.background(isSystemInDarkTheme())
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = bg ?: MaterialTheme.colorScheme.surface),
        border = if (bg == null) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
    ) {
        note.blocks.filterIsInstance<ImageBlock>().firstOrNull()?.let { img ->
            // Re-request when a synced image file arrives (failed loads are not cached by Coil).
            key(imageRevision) {
                AsyncImage(
                    model = imageFile(img.imageId),
                    contentDescription = img.caption.ifBlank { null },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp),
                )
            }
        }
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (note.title.isNotBlank()) {
                Text(note.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            var budget = 3
            for (block in note.blocks) {
                if (budget == 0) break
                when (block) {
                    is TextBlock -> if (block.text.isNotBlank()) {
                        Text(block.text, style = MaterialTheme.typography.bodyMedium, maxLines = 8, overflow = TextOverflow.Ellipsis)
                        budget--
                    }
                    is ChecklistBlock -> {
                        ChecklistPreview(block)
                        budget--
                    }
                    is TableBlock -> {
                        TablePreview(block)
                        budget--
                    }
                    is ImageBlock -> Unit
                }
            }
            if (note.labels.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    note.labels.forEach { LabelChip(it) }
                }
            }
        }
    }
}

@Composable
private fun ChecklistPreview(block: ChecklistBlock) {
    val items = block.items.filter { it.text.isNotBlank() }
    val open = items.filterNot { it.checked }
    val done = items.size - open.size
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        (open + items.filter { it.checked }).take(6).forEach { item ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (item.checked) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    item.text,
                    modifier = Modifier.padding(start = 6.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textDecoration = if (item.checked) TextDecoration.LineThrough else null,
                )
            }
        }
        if (items.size > 6) {
            Text("+ ${items.size - 6} more · $done done", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun TablePreview(block: TableBlock) {
    val line = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
    val cols = block.columnCount.coerceAtMost(3)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .border(1.dp, line, RoundedCornerShape(6.dp)),
    ) {
        block.rows.take(5).forEachIndexed { r, row ->
            val isHeader = block.header && r == 0
            Row(
                Modifier
                    .fillMaxWidth()
                    .then(if (isHeader) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)) else Modifier),
            ) {
                for (c in 0 until cols) {
                    Text(
                        row.getOrElse(c) { "" },
                        modifier = Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isHeader) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (block.rows.size > 5 || block.columnCount > 3) {
            Text(
                "${block.rows.size} × ${block.columnCount}",
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun LabelChip(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelSmall,
    )
}
