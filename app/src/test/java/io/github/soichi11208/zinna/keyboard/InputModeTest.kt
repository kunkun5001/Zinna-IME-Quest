package io.github.soichi11208.zinna.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputModeTest {

    @Test
    fun `stored mode wins over the legacy boolean`() {
        assertEquals(InputMode.TOGGLE, InputMode.of("TOGGLE", legacyToggleInput = false))
        assertEquals(InputMode.FLICK, InputMode.of("FLICK", legacyToggleInput = true))
        assertEquals(InputMode.BOTH, InputMode.of("BOTH", legacyToggleInput = false))
    }

    @Test
    fun `legacy toggle on migrates to both, preserving cycle plus flick`() {
        assertEquals(InputMode.BOTH, InputMode.of(null, legacyToggleInput = true))
    }

    @Test
    fun `legacy toggle off migrates to flick only`() {
        assertEquals(InputMode.FLICK, InputMode.of(null, legacyToggleInput = false))
    }

    @Test
    fun `unreadable stored mode falls back to the legacy migration`() {
        assertEquals(InputMode.BOTH, InputMode.of("nonsense", legacyToggleInput = true))
        assertEquals(InputMode.FLICK, InputMode.of("nonsense", legacyToggleInput = false))
    }

    @Test
    fun `toggle and flick usage per mode`() {
        assertTrue(InputMode.TOGGLE.usesToggle)
        assertFalse(InputMode.TOGGLE.usesFlick)
        assertFalse(InputMode.FLICK.usesToggle)
        assertTrue(InputMode.FLICK.usesFlick)
        assertTrue(InputMode.BOTH.usesToggle)
        assertTrue(InputMode.BOTH.usesFlick)
    }
}
