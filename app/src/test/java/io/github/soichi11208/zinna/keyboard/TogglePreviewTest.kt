package io.github.soichi11208.zinna.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class TogglePreviewTest {

    private fun key(
        center: String,
        left: String? = null,
        up: String? = null,
        right: String? = null,
        down: String? = null,
    ): KeySpec {
        fun out(label: String?) = label?.let {
            KeyOutput(label = it, action = KeyAction.Input(it))
        }
        return KeySpec(
            center = KeyOutput(label = center, action = KeyAction.Input(center)),
            left = out(left), up = out(up), right = out(right), down = out(down),
        )
    }

    @Test
    fun cycleLabelsFollowFlickOrder() {
        assertEquals(
            listOf("あ", "い", "う", "え", "お"),
            toggleCycleLabels(key("あ", "い", "う", "え", "お")),
        )
        assertEquals(
            listOf("a", "b", "c", "2"),
            toggleCycleLabels(key("a", "b", "c", null, "2")),
        )
    }

    @Test
    fun yaKeyBracketsAreNotPartOfTheCycle() {
        // Flick left/right on や are （ ）, but toggle walks
        // や→ゆ→よ only.
        assertEquals(
            listOf("や", "ゆ", "よ"),
            toggleCycleLabels(key("や", "（", "ゆ", "）", "よ")),
        )
    }

    @Test
    fun previewLabelIsTheOneCharacterThisPressLandsOn() {
        val a = key("あ", "い", "う", "え", "お")
        // Repeated presses walk the preview one character at a time.
        assertEquals(
            listOf("あ", "い", "う", "え", "お"),
            (0..4).map { togglePreviewLabel(a, it) },
        )
        // Out-of-range indexes clamp instead of crashing.
        assertEquals("あ", togglePreviewLabel(a, -1))
        assertEquals("お", togglePreviewLabel(a, 99))
        // The や cycle skips the brackets here too.
        val ya = key("や", "（", "ゆ", "）", "よ")
        assertEquals(
            listOf("や", "ゆ", "よ"),
            (0..2).map { togglePreviewLabel(ya, it) },
        )
    }

    @Test
    fun indexAdvancesWithinWindowAndWraps() {
        assertEquals(0, nextToggleIndex(false, 0, 1000, -1, 5))
        assertEquals(1, nextToggleIndex(true, 300, 1000, 0, 5))
        assertEquals(0, nextToggleIndex(true, 300, 1000, 4, 5))
        // Past the settle window the cycle has ended.
        assertEquals(0, nextToggleIndex(true, 1500, 1000, 2, 5))
        // Zero delay: never settles by time.
        assertEquals(3, nextToggleIndex(true, 60000, 0, 2, 5))
        // A different key restarts.
        assertEquals(0, nextToggleIndex(false, 100, 1000, 2, 5))
    }
}
