package io.github.soichi11208.zinna.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaceSlideTest {

    @Test
    fun defaultsAndFallbacks() {
        assertEquals(SpaceSlideMode.CURSOR, SpaceSlideMode.of(null))
        assertEquals(SpaceSlideMode.CURSOR, SpaceSlideMode.of("NONSENSE"))
        assertEquals(SpaceSlideMode.LANGUAGE, SpaceSlideMode.of("LANGUAGE"))
        assertEquals(SymbolPlaneLayout.FOLLOW, SymbolPlaneLayout.of(null))
        assertEquals(SymbolPlaneLayout.QWERTY, SymbolPlaneLayout.of("QWERTY"))
    }

    @Test
    fun cursorStepsFollowDistance() {
        assertEquals(0, spaceSlideCursorSteps(0f))
        assertEquals(0, spaceSlideCursorSteps(29f))
        assertEquals(1, spaceSlideCursorSteps(30f))
        assertEquals(1, spaceSlideCursorSteps(55f))
        assertEquals(2, spaceSlideCursorSteps(56f))
        assertEquals(-1, spaceSlideCursorSteps(-30f))
        assertEquals(-3, spaceSlideCursorSteps(-90f))
    }

    @Test
    fun languagePlanesExcludeSymbolArea() {
        assertTrue(isLanguagePlane("flick_kana"))
        assertTrue(isLanguagePlane("qwerty_ascii"))
        assertFalse(isLanguagePlane("flick_symbol"))
        assertFalse(isLanguagePlane("qwerty_number"))
        assertFalse(isLanguagePlane(null))
        assertTrue(isKanaPlane("qwerty_kana"))
        assertFalse(isKanaPlane("flick_ascii"))
    }

    private fun switchKey(label: String, target: String) = KeySpec(
        center = KeyOutput(label, KeyAction.SwitchLayout(target)),
        style = KeyStyle.MODIFIER,
    )

    private fun layout(id: String, keys: List<KeySpec>) = KeyboardLayout(
        id = id,
        label = id,
        rows = listOf(KeyRow(keys)),
    )

    private fun labels(layout: KeyboardLayout) =
        layout.rows.flatMap { it.keys }.map { it.center.label }

    @Test
    fun languageModeRemovesSwitchKeyWhenSymbolKeyExists() {
        // 12-key kana: 数字 stays, 英数 goes.
        val kana = layout(
            "flick_kana",
            listOf(switchKey("数字", "flick_symbol"), switchKey("英数", "flick_ascii")),
        )
        assertEquals(
            listOf("数字"),
            labels(withoutLanguageSwitchKeys(kana, languageMode = true)),
        )
        // QWERTY ascii: かな (bottom-left) goes, ?123 stays and
        // becomes the leftmost key.
        val ascii = layout(
            "qwerty_ascii",
            listOf(switchKey("かな", "qwerty_kana"), switchKey("?123", "qwerty_symbol")),
        )
        assertEquals(
            listOf("?123"),
            labels(withoutLanguageSwitchKeys(ascii, languageMode = true)),
        )
    }

    @Test
    fun languageModeConvertsSwitchKeyWhenNoSymbolKey() {
        // QWERTY kana has no symbol key: 英数 becomes ?123 in place.
        val kana = layout("qwerty_kana", listOf(switchKey("英数", "qwerty_ascii")))
        val converted = withoutLanguageSwitchKeys(kana, languageMode = true)
        assertEquals(listOf("?123"), labels(converted))
        assertEquals(
            KeyAction.SwitchLayout("qwerty_symbol"),
            converted.rows[0].keys[0].center.action,
        )
    }

    @Test
    fun cursorModeAndSymbolPlanesUnchanged() {
        val kana = layout(
            "flick_kana",
            listOf(switchKey("数字", "flick_symbol"), switchKey("英数", "flick_ascii")),
        )
        assertEquals(kana, withoutLanguageSwitchKeys(kana, languageMode = false))
        // Symbol planes keep their return keys even in language mode:
        // the slide does not switch from there.
        val symbol = layout(
            "qwerty_symbol",
            listOf(switchKey("ABC", "qwerty_ascii")),
        )
        assertEquals(symbol, withoutLanguageSwitchKeys(symbol, languageMode = true))
        val number = layout(
            "flick_number",
            listOf(
                switchKey("かな", "flick_kana"),
                switchKey("英数", "flick_ascii"),
            ),
        )
        assertEquals(number, withoutLanguageSwitchKeys(number, languageMode = true))
    }
}
