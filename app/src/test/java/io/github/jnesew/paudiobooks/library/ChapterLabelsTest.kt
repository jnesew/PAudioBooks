package io.github.jnesew.paudiobooks.library

import org.junit.Assert.*
import org.junit.Test

class ChapterLabelsTest {
    @Test fun onlyUniqueTrackNamesLabelUntitledFileRows() {
        val tracks = listOf("Book", "Repeated", "repeated", " Opening ", " ").mapIndexed { i, title ->
            BookTrack("t$i", "b", "a$i", i, title)
        }
        assertEquals(mapOf("t3" to "Opening"), chapterLabels(Book("b", "Book"), tracks))
        val row = Chapter("c", "t3", 0, 0, 900, null, "file")
        assertEquals(row.copy(title = "Opening"), fileBoundaryFallback("t3", 900, listOf(row), "Opening").single())
        for (original in listOf(row.copy(origin = "embedded"), row.copy(title = "Saved"))) {
            assertEquals(original, fileBoundaryFallback("t3", 900, listOf(original), "Opening").single())
        }
        assertEquals("Opening", fileBoundaryFallback("t3", 900, emptyList(), "Opening").single().title)
    }
}
