package io.github.soichi11208.zinna.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextShortcutsTest {

    @Test
    fun roundTripKeepsNewlinesTabsAndBackslashes() {
        val shortcuts = listOf(
            TextShortcut("あり", "ありがとうございます"),
            TextShortcut("addr", "〒100-0001\n東京都\t千代田区"),
            TextShortcut("path", "C:\\Users\\kunkun"),
        )
        assertEquals(shortcuts, decodeTextShortcuts(encodeTextShortcuts(shortcuts)))
    }

    @Test
    fun emptyAndMalformedDecodeToNothingUsable() {
        assertEquals(emptyList<TextShortcut>(), decodeTextShortcuts(null))
        assertEquals(emptyList<TextShortcut>(), decodeTextShortcuts(""))
        assertEquals(emptyList<TextShortcut>(), decodeTextShortcuts("no-tab-here"))
        assertEquals(
            listOf(TextShortcut("あり", "ありがとうございます")),
            decodeTextShortcuts("broken line\nあり\tありがとうございます"),
        )
    }

    @Test
    fun blankEntriesAreNotStored() {
        assertEquals(
            "",
            encodeTextShortcuts(listOf(TextShortcut(" ", "x"), TextShortcut("y", " "))),
        )
    }

    @Test
    fun upsertAddsReplacesAndFoldsDuplicates() {
        val first = TextShortcut("あり", "ありがとうございます")
        val second = TextShortcut("あり", "ありがとう！")
        assertEquals(listOf(first), upsertTextShortcut(emptyList(), first))
        // Same reading, different expansion: both live.
        assertEquals(listOf(first, second), upsertTextShortcut(listOf(first), second))
        // Exact duplicate folds away.
        assertEquals(listOf(first), upsertTextShortcut(listOf(first), first))
        // Editing replaces the old row.
        val edited = TextShortcut("あり", "ありがとうございました")
        assertEquals(
            listOf(second, edited),
            upsertTextShortcut(listOf(first, second), edited, replacing = first),
        )
    }

    @Test
    fun matchingIsExactAndCaseInsensitiveForAscii() {
        val shortcuts = listOf(
            TextShortcut("あり", "ありがとうございます"),
            TextShortcut("addr", "住所です"),
        )
        assertEquals(
            listOf(shortcuts[0]),
            matchingTextShortcuts(shortcuts, "あり"),
        )
        assertEquals(
            listOf(shortcuts[1]),
            matchingTextShortcuts(shortcuts, "ADDR"),
        )
        assertTrue(matchingTextShortcuts(shortcuts, "ありが").isEmpty())
        assertTrue(matchingTextShortcuts(shortcuts, "").isEmpty())
    }
}
