package app.quire.core.model

/** Plain-text renderings of a note, used for previews, search and sharing. */
object NoteText {

    fun plain(note: Note): String = buildString {
        if (note.title.isNotBlank()) appendLine(note.title).appendLine()
        note.blocks.forEach { block ->
            when (block) {
                is TextBlock -> appendLine(block.text)
                is ChecklistBlock -> block.items.forEach {
                    appendLine((if (it.checked) "[x] " else "[ ] ") + it.text)
                }
                is TableBlock -> appendLine(table(block))
                is ImageBlock -> appendLine(if (block.caption.isBlank()) "[image]" else "[image: ${block.caption}]")
            }
            appendLine()
        }
    }.trim()

    /** Markdown-style table, readable in any messaging app. */
    fun table(block: TableBlock): String {
        if (block.rows.isEmpty()) return ""
        val cols = block.columnCount
        val lines = block.rows.map { row ->
            "| " + (0 until cols).joinToString(" | ") { row.getOrElse(it) { "" }.replace("|", "/") } + " |"
        }.toMutableList()
        if (block.header) lines.add(1, "|" + List(cols) { " --- " }.joinToString("|") + "|")
        return lines.joinToString("\n")
    }

    /** Text used by the search box: title, text, checklist items, table cells and captions. */
    fun searchable(note: Note): String = buildString {
        append(note.title).append('\n')
        note.labels.forEach { append(it).append('\n') }
        note.blocks.forEach { block ->
            when (block) {
                is TextBlock -> append(block.text)
                is ChecklistBlock -> block.items.forEach { append(it.text).append('\n') }
                is TableBlock -> block.rows.forEach { r -> r.forEach { append(it).append(' ') } }
                is ImageBlock -> append(block.caption)
            }
            append('\n')
        }
    }
}
