package io.github.soichi11208.zinna.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class RecentEmojisTest {

    @Test
    fun newestComesFirst() {
        assertEquals(
            listOf("😀", "😂"),
            ImeSettings.updatedRecentEmojis(listOf("😂"), "😀"),
        )
    }

    @Test
    fun repickingMovesToFrontWithoutDuplicating() {
        assertEquals(
            listOf("😂", "😀", "😍"),
            ImeSettings.updatedRecentEmojis(listOf("😀", "😂", "😍"), "😂"),
        )
    }

    @Test
    fun oldestIsDroppedAtTheLimit() {
        assertEquals(
            listOf("😀", "😂", "😍"),
            ImeSettings.updatedRecentEmojis(listOf("😂", "😍", "😎"), "😀", limit = 3),
        )
        assertEquals(
            ImeSettings.MAX_RECENT_EMOJIS,
            ImeSettings.updatedRecentEmojis(
                List(ImeSettings.MAX_RECENT_EMOJIS) { "e$it" },
                "😀",
            ).size,
        )
    }

    @Test
    fun blankPickChangesNothing() {
        assertEquals(
            listOf("😀"),
            ImeSettings.updatedRecentEmojis(listOf("😀"), " "),
        )
    }
}
