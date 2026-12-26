package io.github.soichi11208.zinna.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyboardWidthScaleTest {

    @Test
    fun `default width is three quarters of the window`() {
        assertEquals(0.75f, ImeSettings.DEFAULT_KEYBOARD_WIDTH_SCALE, 0f)
    }

    @Test
    fun `values inside the range pass through`() {
        assertEquals(0.5f, ImeSettings.coerceKeyboardWidthScale(0.5f), 0f)
        assertEquals(0.75f, ImeSettings.coerceKeyboardWidthScale(0.75f), 0f)
        assertEquals(1.0f, ImeSettings.coerceKeyboardWidthScale(1.0f), 0f)
    }

    @Test
    fun `values outside the range are clamped`() {
        assertEquals(
            ImeSettings.MIN_KEYBOARD_WIDTH_SCALE,
            ImeSettings.coerceKeyboardWidthScale(0.1f),
            0f,
        )
        assertEquals(
            ImeSettings.MAX_KEYBOARD_WIDTH_SCALE,
            ImeSettings.coerceKeyboardWidthScale(2.0f),
            0f,
        )
    }
}
