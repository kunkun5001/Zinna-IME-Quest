package io.github.soichi11208.zinna.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class ToggleConfirmDelayTest {

    @Test
    fun `default delay settles after one second`() {
        assertEquals(1000, ImeSettings.DEFAULT_TOGGLE_CONFIRM_DELAY_MS)
    }

    @Test
    fun `zero stays zero so the timer can be disabled`() {
        assertEquals(0, ImeSettings.coerceToggleConfirmDelayMs(0))
    }

    @Test
    fun `values inside the range pass through`() {
        assertEquals(500, ImeSettings.coerceToggleConfirmDelayMs(500))
        assertEquals(2000, ImeSettings.coerceToggleConfirmDelayMs(2000))
    }

    @Test
    fun `values outside the range are clamped`() {
        assertEquals(
            ImeSettings.MIN_TOGGLE_CONFIRM_DELAY_MS,
            ImeSettings.coerceToggleConfirmDelayMs(-100),
        )
        assertEquals(
            ImeSettings.MAX_TOGGLE_CONFIRM_DELAY_MS,
            ImeSettings.coerceToggleConfirmDelayMs(60_000),
        )
    }
}
