package io.github.soichi11208.zinna.ime

import org.junit.Assert.assertEquals
import org.junit.Test

class CursorPadTest {

    private val text = "abc\nde\nfghi"

    @Test
    fun downKeepsColumnClampedToShorterLine() {
        // Caret after "ab" (column 2) -> end of "de" (column 2).
        assertEquals(6, verticalCursorTarget(text, 2, up = false))
        // Caret after "abc" (column 3) -> clamped to end of "de".
        assertEquals(6, verticalCursorTarget(text, 3, up = false))
    }

    @Test
    fun upKeepsColumn() {
        // Caret in "fghi" at column 3 -> column 3 of "de" is past its end.
        assertEquals(6, verticalCursorTarget(text, 10, up = true))
        // Caret at column 1 of "de" -> column 1 of "abc".
        assertEquals(1, verticalCursorTarget(text, 5, up = true))
    }

    @Test
    fun edgesStayPut() {
        assertEquals(1, verticalCursorTarget(text, 1, up = true))
        assertEquals(11, verticalCursorTarget(text, 11, up = false))
        assertEquals(0, verticalCursorTarget("", 0, up = true))
        assertEquals(0, verticalCursorTarget("", 0, up = false))
    }

    @Test
    fun downFromLastLineStart() {
        // Start of "de" -> start of "fghi".
        assertEquals(7, verticalCursorTarget(text, 4, up = false))
    }
}
