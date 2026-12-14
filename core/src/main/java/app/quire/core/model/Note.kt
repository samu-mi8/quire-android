package app.quire.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

fun newId(): String = UUID.randomUUID().toString()

/** Note background colors. Stored by name so the palette can change without migrations. */
@Serializable
enum class NoteColor { DEFAULT, RED, ORANGE, YELLOW, GREEN, TEAL, BLUE, PURPLE, PINK, BROWN, GRAY }

/**
 * A note is a title plus an ordered list of blocks. The whole note is the unit of sync:
 * the newest [updatedAt] wins on every device (last-writer-wins).
 */
@Serializable
data class Note(
    val id: String = newId(),
    val title: String = "",
    val blocks: List<Block> = emptyList(),
    val color: NoteColor = NoteColor.DEFAULT,
    val labels: List<String> = emptyList(),
    val pinned: Boolean = false,
    val archived: Boolean = false,
    /** In the trash: still restorable. */
    val trashed: Boolean = false,
    /** Deleted forever: kept as an empty tombstone so the deletion reaches other devices. */
    val deleted: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val imageIds: List<String> get() = blocks.filterIsInstance<ImageBlock>().map { it.imageId }

    val isEmpty: Boolean
        get() = title.isBlank() && blocks.all { it.isEmpty }
}

@Serializable
sealed interface Block {
    val id: String
    val isEmpty: Boolean
}

@Serializable
@SerialName("text")
data class TextBlock(
    override val id: String = newId(),
    val text: String = "",
) : Block {
    override val isEmpty get() = text.isBlank()
}

@Serializable
data class CheckItem(
    val id: String = newId(),
    val text: String = "",
    val checked: Boolean = false,
)

@Serializable
@SerialName("checklist")
data class ChecklistBlock(
    override val id: String = newId(),
    val items: List<CheckItem> = listOf(CheckItem()),
) : Block {
    override val isEmpty get() = items.all { it.text.isBlank() }
}

/** A table of plain-text cells; all rows have the same number of columns. */
@Serializable
@SerialName("table")
data class TableBlock(
    override val id: String = newId(),
    val rows: List<List<String>> = List(3) { List(3) { "" } },
    /** When true the first row is rendered as a header. */
    val header: Boolean = true,
) : Block {
    override val isEmpty get() = rows.all { row -> row.all { it.isBlank() } }
    val columnCount: Int get() = rows.maxOfOrNull { it.size } ?: 0

    fun setCell(row: Int, col: Int, value: String) = copy(
        rows = rows.mapIndexed { r, cells ->
            if (r != row) cells else cells.mapIndexed { c, old -> if (c == col) value else old }
        },
    )

    fun addRow(at: Int = rows.size) = copy(
        rows = rows.toMutableList().apply { add(at.coerceIn(0, rows.size), List(columnCount.coerceAtLeast(1)) { "" }) },
    )

    fun removeRow(at: Int) = if (rows.size <= 1) this else copy(rows = rows.filterIndexed { i, _ -> i != at })

    fun addColumn(at: Int = columnCount) = copy(
        rows = rows.map { it.toMutableList().apply { add(at.coerceIn(0, it.size), "") } },
    )

    fun removeColumn(at: Int) =
        if (columnCount <= 1) this else copy(rows = rows.map { r -> r.filterIndexed { i, _ -> i != at } })
}

@Serializable
@SerialName("image")
data class ImageBlock(
    override val id: String = newId(),
    /** File name (without folder) inside the app's image store. Relative, never absolute. */
    val imageId: String,
    val caption: String = "",
    val width: Int = 0,
    val height: Int = 0,
) : Block {
    override val isEmpty get() = false
}
