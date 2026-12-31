package io.github.soichi11208.zinna.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImeWindowWidthTest {

    @Test
    fun explicitWidthIsDisplayWidth() {
        assertEquals(1280, explicitImeWindowWidthPx(1280))
        assertEquals(1000, explicitImeWindowWidthPx(1000))
        // The fixed oversized width for a shrunken display was
        // reverted: the panel stayed 850px and content clipped.
        assertEquals(850, explicitImeWindowWidthPx(850))
    }

    @Test
    fun unknownDisplayWidthFallsBackToMatchParent() {
        assertEquals(-1, explicitImeWindowWidthPx(0))
        assertEquals(-1, explicitImeWindowWidthPx(-5))
    }

    @Test
    fun shrunkenDisplayDetection() {
        assertTrue(isShrunkenDisplay(850))
        assertTrue(isShrunkenDisplay(999))
        assertFalse(isShrunkenDisplay(1000))
        assertFalse(isShrunkenDisplay(1280))
        assertFalse(isShrunkenDisplay(0))
    }

    @Test
    fun panelReshowOnlyForShrunkenIdleKeyboard() {
        val now = 100_000L
        assertTrue(
            shouldAttemptPanelReshow(850, now, 0L, false, false, false),
        )
        // Normal display: never.
        assertFalse(
            shouldAttemptPanelReshow(1280, now, 0L, false, false, false),
        )
        // Active composition / voice / overlay: never.
        assertFalse(
            shouldAttemptPanelReshow(850, now, 0L, true, false, false),
        )
        assertFalse(
            shouldAttemptPanelReshow(850, now, 0L, false, true, false),
        )
        assertFalse(
            shouldAttemptPanelReshow(850, now, 0L, false, false, true),
        )
    }

    @Test
    fun panelReshowCooldownPreventsLoop() {
        val last = 100_000L
        assertFalse(
            shouldAttemptPanelReshow(
                850, last + PANEL_RESHOW_COOLDOWN_MS - 1, last,
                false, false, false,
            ),
        )
        assertTrue(
            shouldAttemptPanelReshow(
                850, last + PANEL_RESHOW_COOLDOWN_MS, last,
                false, false, false,
            ),
        )
    }
}
