package io.github.soichi11208.zinna.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardHistoryTest {

    @Test
    fun repeatedPollingDoesNotRequestAnotherDisplayUpdate() {
        val history = ClipboardHistory()
        assertTrue(history.add("copied"))
        repeat(20) { assertFalse(history.add("copied")) }
        assertEquals(texts("copied"), history.items())
    }

    @Test
    fun changedOrRecopiedTextRequestsADisplayUpdate() {
        val history = ClipboardHistory()
        assertFalse(history.add(""))
        assertTrue(history.add("first"))
        assertTrue(history.add("second"))
        assertTrue(history.add("first"))
        assertEquals(texts("first", "second"), history.items())
    }

    @Test
    fun mostRecentComesFirst() {
        val history = ClipboardHistory()
        history.add("one")
        history.add("two")
        assertEquals(texts("two", "one"), history.items())
    }

    /** Copying the same thing twice should move it up, not fill the strip with duplicates. */
    @Test
    fun recopyingMovesToFrontWithoutDuplicating() {
        val history = ClipboardHistory()
        history.add("a")
        history.add("b")
        history.add("a")
        assertEquals(texts("a", "b"), history.items())
    }

    @Test
    fun oldestIsDroppedAtTheLimit() {
        val history = ClipboardHistory(limit = 3)
        for (t in listOf("1", "2", "3", "4")) history.add(t)
        assertEquals(texts("4", "3", "2"), history.items())
    }

    @Test
    fun emptyTextIsIgnored() {
        val history = ClipboardHistory()
        history.add("")
        assertEquals(emptyList<ClipboardHistory.Entry>(), history.items())
    }

    @Test
    fun clearEmptiesIt() {
        val history = ClipboardHistory()
        history.add("x")
        history.clear()
        assertEquals(emptyList<ClipboardHistory.Entry>(), history.items())
    }

    @Test
    fun pinnedEntryStaysOnTopAndSurvivesTheLimit() {
        val history = ClipboardHistory(limit = 3)
        history.add("keep")
        assertTrue(history.togglePin(ClipboardHistory.Entry.Text("keep")))
        for (t in listOf("1", "2", "3", "4")) history.add(t)
        // The pin is exempt from the limit; the history behind it is still capped.
        assertEquals(texts("keep", "4", "3", "2"), history.items())
        assertTrue(history.isPinned(ClipboardHistory.Entry.Text("keep")))
    }

    @Test
    fun unpinningReturnsToTheFrontOfTheHistory() {
        val history = ClipboardHistory(limit = 2)
        history.add("a")
        history.togglePin(ClipboardHistory.Entry.Text("a"))
        history.add("b")
        history.add("c")
        assertEquals(texts("a", "c", "b"), history.items())
        assertFalse(history.togglePin(ClipboardHistory.Entry.Text("a")))
        // Back in the history it counts against the limit again, dropping the oldest.
        assertEquals(texts("a", "c"), history.items())
        assertFalse(history.isPinned(ClipboardHistory.Entry.Text("a")))
    }

    @Test
    fun recopyingAPinnedEntryMovesItWithinThePinnedGroup() {
        val history = ClipboardHistory()
        history.add("a")
        history.add("b")
        history.togglePin(ClipboardHistory.Entry.Text("a"))
        history.togglePin(ClipboardHistory.Entry.Text("b"))
        assertEquals(texts("b", "a"), history.items())
        // The poller re-seeing the top pin is not a change...
        assertFalse(history.add("b"))
        // ...but re-copying the other pin brings it to the top without duplicating it
        // into the history.
        assertTrue(history.add("a"))
        assertEquals(texts("a", "b"), history.items())
        assertFalse(history.add("a"))
    }

    @Test
    fun clearEmptiesPinnedEntriesToo() {
        val history = ClipboardHistory()
        history.add("x")
        history.togglePin(ClipboardHistory.Entry.Text("x"))
        history.clear()
        assertEquals(emptyList<ClipboardHistory.Entry>(), history.items())
        assertFalse(history.isPinned(ClipboardHistory.Entry.Text("x")))
    }

    private fun texts(vararg values: String): List<ClipboardHistory.Entry> =
        values.map { ClipboardHistory.Entry.Text(it) }
}
