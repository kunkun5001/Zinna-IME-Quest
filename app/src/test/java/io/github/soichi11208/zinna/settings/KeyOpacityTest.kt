package io.github.soichi11208.zinna.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyOpacityTest {

    @Test
    fun `default key opacity is slightly translucent`() {
        assertEquals(0.85f, ImeSettings.DEFAULT_KEY_OPACITY, 0f)
    }

    @Test
    fun `values inside the range pass through`() {
        assertEquals(0.3f, ImeSettings.coerceKeyOpacity(0.3f), 0f)
        assertEquals(0.85f, ImeSettings.coerceKeyOpacity(0.85f), 0f)
        assertEquals(1.0f, ImeSettings.coerceKeyOpacity(1.0f), 0f)
    }

    @Test
    fun `values outside the range are clamped`() {
        assertEquals(ImeSettings.MIN_KEY_OPACITY, ImeSettings.coerceKeyOpacity(0.1f), 0f)
        assertEquals(ImeSettings.MAX_KEY_OPACITY, ImeSettings.coerceKeyOpacity(2.0f), 0f)
    }
}
