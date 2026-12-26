package io.github.soichi11208.zinna.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QwertyLongPressTest {

    private fun letterKey(letter: String, flick: Boolean = false) = KeySpec(
        center = KeyOutput(letter, KeyAction.Input(letter)),
        left = if (flick) KeyOutput("x", KeyAction.Input("x")) else null,
    )

    @Test
    fun digitsOverTopRowSymbolsBelow() {
        assertEquals("1", qwertyLongPressSymbol("qwerty_ascii", letterKey("q")))
        assertEquals("0", qwertyLongPressSymbol("qwerty_ascii", letterKey("p")))
        assertEquals("@", qwertyLongPressSymbol("qwerty_ascii", letterKey("a")))
        assertEquals("(", qwertyLongPressSymbol("qwerty_kana", letterKey("k")))
        assertEquals("?", qwertyLongPressSymbol("qwerty_kana", letterKey("m")))
        assertEquals(":", qwertyLongPressSymbol("qwerty_kana", letterKey("v")))
    }

    @Test
    fun everyLetterHasASymbolOnBothQwertyPlanes() {
        for (layoutId in listOf("qwerty_ascii", "qwerty_kana")) {
            for (letter in 'a'..'z') {
                val symbol = qwertyLongPressSymbol(layoutId, letterKey(letter.toString()))
                assertEquals(1, symbol?.length)
            }
        }
    }

    @Test
    fun flickAndSymbolPlanesHaveNone() {
        assertNull(qwertyLongPressSymbol("flick_kana", letterKey("q")))
        assertNull(qwertyLongPressSymbol("flick_ascii", letterKey("q")))
        assertNull(qwertyLongPressSymbol("qwerty_symbol", letterKey("q")))
        assertNull(qwertyLongPressSymbol(null, letterKey("q")))
    }

    @Test
    fun nonLetterAndFlickKeysHaveNone() {
        // Number-row digits, layout-switch keys (their long-press opens
        // settings), and a hand-written letter key that carries flicks.
        assertNull(qwertyLongPressSymbol("qwerty_ascii", letterKey("1")))
        val switchKey = KeySpec(
            center = KeyOutput("英数", KeyAction.SwitchLayout("qwerty_ascii")),
        )
        assertNull(qwertyLongPressSymbol("qwerty_kana", switchKey))
        assertNull(qwertyLongPressSymbol("qwerty_ascii", letterKey("q", flick = true)))
    }
}
