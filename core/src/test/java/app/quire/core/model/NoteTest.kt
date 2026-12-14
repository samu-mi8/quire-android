package app.quire.core.model

import app.quire.core.data.NoteRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteTest {

    private val sample = Note(
        title = "Trip",
        color = NoteColor.TEAL,
        labels = listOf("travel"),
        blocks = listOf(
            TextBlock(text = "Remember the charger"),
            ChecklistBlock(items = listOf(CheckItem(text = "Passport", checked = true), CheckItem(text = "Tickets"))),
            TableBlock(rows = listOf(listOf("Day", "City"), listOf("Mon", "Rome"), listOf("Tue", "Milan"))),
            ImageBlock(imageId = "abc", caption = "Map", width = 800, height = 600),
        ),
    )

    @Test
    fun jsonRoundTripKeepsEveryBlockType() {
        val json = NoteRepository.json.encodeToString(Note.serializer(), sample)
        val back = NoteRepository.json.decodeFromString(Note.serializer(), json)
        assertEquals(sample, back)
        assertTrue(json.contains("\"type\":\"table\""))
    }

    @Test
    fun unknownFieldsFromNewerVersionsAreIgnored() {
        val json = NoteRepository.json.encodeToString(Note.serializer(), sample)
            .replaceFirst("{", "{\"futureField\":42,")
        assertEquals(sample, NoteRepository.json.decodeFromString(Note.serializer(), json))
    }

    @Test
    fun tableRowAndColumnOperations() {
        var t = TableBlock(rows = listOf(listOf("a", "b"), listOf("c", "d")))
        t = t.addRow(1)
        assertEquals(listOf(listOf("a", "b"), listOf("", ""), listOf("c", "d")), t.rows)
        t = t.addColumn(0)
        assertEquals(listOf("", "a", "b"), t.rows[0])
        t = t.setCell(1, 2, "x")
        assertEquals("x", t.rows[1][2])
        t = t.removeColumn(0).removeRow(1)
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d")), t.rows)
        // The last row/column can never be removed.
        val single = TableBlock(rows = listOf(listOf("only")))
        assertEquals(single, single.removeRow(0).removeColumn(0))
    }

    @Test
    fun emptinessAndSearch() {
        assertTrue(Note(blocks = listOf(TextBlock(), ChecklistBlock(), TableBlock())).isEmpty)
        assertFalse(sample.isEmpty)
        val text = NoteText.searchable(sample)
        listOf("Trip", "charger", "Passport", "Milan", "Map", "travel").forEach { assertTrue(it, text.contains(it)) }
        assertEquals(listOf("abc"), sample.imageIds)
    }

    @Test
    fun plainTextExportRendersTablesAsMarkdown() {
        val plain = NoteText.plain(sample)
        assertTrue(plain.contains("[x] Passport"))
        assertTrue(plain.contains("| Day | City |\n| --- | --- |\n| Mon | Rome |"))
    }
}
