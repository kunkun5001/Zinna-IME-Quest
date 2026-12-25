package io.github.soichi11208.zinna.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class ToggleInputStyleTest {

    @Test
    fun `toggle input promotes the kana plane to the toggle table`() {
        assertEquals(
            InputStyle.TOGGLE_FLICK_HIRAGANA,
            InputStyle.FLICK_HIRAGANA.withToggleInput(enabled = true),
        )
    }

    @Test
    fun `toggle input promotes flick ascii and number planes`() {
        assertEquals(
            InputStyle.TOGGLE_FLICK_HALFWIDTH_ASCII,
            InputStyle.FLICK_HALFWIDTH_ASCII.withToggleInput(enabled = true),
        )
        assertEquals(
            InputStyle.TOGGLE_FLICK_NUMBER,
            InputStyle.FLICK_NUMBER.withToggleInput(enabled = true),
        )
    }

    @Test
    fun `planes already on a toggle table stay put`() {
        assertEquals(
            InputStyle.TOGGLE_FLICK_HIRAGANA,
            InputStyle.TOGGLE_FLICK_HIRAGANA.withToggleInput(enabled = true),
        )
        assertEquals(
            InputStyle.TOGGLE_FLICK_HALFWIDTH_ASCII,
            InputStyle.TOGGLE_FLICK_HALFWIDTH_ASCII.withToggleInput(enabled = true),
        )
        assertEquals(
            InputStyle.TOGGLE_FLICK_NUMBER,
            InputStyle.TOGGLE_FLICK_NUMBER.withToggleInput(enabled = true),
        )
    }

    @Test
    fun `qwerty planes have no toggle counterpart`() {
        assertEquals(
            InputStyle.QWERTY_HIRAGANA,
            InputStyle.QWERTY_HIRAGANA.withToggleInput(enabled = true),
        )
        assertEquals(
            InputStyle.QWERTY_HALFWIDTH_ASCII,
            InputStyle.QWERTY_HALFWIDTH_ASCII.withToggleInput(enabled = true),
        )
    }

    @Test
    fun `disabled toggle input returns every style unchanged`() {
        for (style in InputStyle.entries) {
            assertEquals(style, style.withToggleInput(enabled = false))
        }
    }
}
