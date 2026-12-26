package io.github.soichi11208.zinna.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaneLayoutTest {

    @Test
    fun kanaQwertyAsciiTwelveKey() {
        val kana = PlaneLayout.QWERTY
        val ascii = PlaneLayout.TWELVE_KEY
        assertEquals("qwerty_kana", resolvePlaneLayout("flick_kana", kana, ascii))
        assertEquals("flick_ascii", resolvePlaneLayout("qwerty_ascii", kana, ascii))
    }

    @Test
    fun symbolAndUnknownPassThrough() {
        for (kana in PlaneLayout.entries) for (ascii in PlaneLayout.entries) {
            assertEquals("flick_symbol", resolvePlaneLayout("flick_symbol", kana, ascii))
            assertEquals("qwerty_symbol", resolvePlaneLayout("qwerty_symbol", kana, ascii))
            assertEquals("my_layout", resolvePlaneLayout("my_layout", kana, ascii))
        }
    }

    @Test
    fun legacyStylesMapToPlanes() {
        assertEquals(PlaneLayout.TWELVE_KEY, KeyboardStyle.FLICK.kanaPlane)
        assertEquals(PlaneLayout.TWELVE_KEY, KeyboardStyle.FLICK.asciiPlane)
        assertEquals(PlaneLayout.QWERTY, KeyboardStyle.QWERTY.kanaPlane)
        assertEquals(PlaneLayout.QWERTY, KeyboardStyle.QWERTY.asciiPlane)
        assertEquals(PlaneLayout.TWELVE_KEY, KeyboardStyle.MIXED.kanaPlane)
        assertEquals(PlaneLayout.QWERTY, KeyboardStyle.MIXED.asciiPlane)
    }

    @Test
    fun unreadablePlaneFallsBack() {
        assertEquals(PlaneLayout.QWERTY, PlaneLayout.of(null, PlaneLayout.QWERTY))
        assertEquals(PlaneLayout.QWERTY, PlaneLayout.of("NONSENSE", PlaneLayout.QWERTY))
        assertEquals(
            PlaneLayout.TWELVE_KEY,
            PlaneLayout.of("TWELVE_KEY", PlaneLayout.QWERTY),
        )
    }
}
