package io.github.soichi11208.zinna.settings

import io.github.soichi11208.zinna.keyboard.KeyboardPlacement
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The width/height sliders are gone; these pin the fixed values that
 * replaced them so a stray edit cannot silently shrink the keyboard.
 */
class KeyboardWidthScaleTest {

    @Test
    fun `aligned placement width is three quarters of the window`() {
        assertEquals(0.75f, KeyboardPlacement.ALIGNED_WIDTH_FRACTION, 0f)
        assertEquals(0.75f, KeyboardPlacement.LEFT.widthFraction, 0f)
        assertEquals(0.75f, KeyboardPlacement.RIGHT.widthFraction, 0f)
        assertEquals(1f, KeyboardPlacement.FULL.widthFraction, 0f)
    }

    @Test
    fun `key height is fixed at the old slider maximum`() {
        assertEquals(1.65f, ImeSettings.FIXED_KEY_HEIGHT_SCALE, 0f)
    }
}
