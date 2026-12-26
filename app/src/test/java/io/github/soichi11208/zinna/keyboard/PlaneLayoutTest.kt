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
    fun threeStateOpensNumberPlanes() {
        assertEquals("flick_number", resolveThreeStateLayout("flick_symbol", true))
        assertEquals("qwerty_number", resolveThreeStateLayout("qwerty_symbol", true))
        assertEquals("flick_symbol2", resolveThreeStateLayout("flick_symbol2", true))
        assertEquals("flick_symbol", resolveThreeStateLayout("flick_symbol", false))
        assertEquals("qwerty_symbol", resolveThreeStateLayout("qwerty_symbol", false))
    }

    @Test
    fun commaPeriodKeysHideOnQwertyOnly() {
        fun layout(id: String, labels: List<String>) = KeyboardLayout(
            id = id,
            label = id,
            rows = listOf(
                KeyRow(
                    labels.map {
                        KeySpec(
                            center = KeyOutput(
                                it,
                                if (it == "␣") KeyAction.Space
                                else KeyAction.InsertSymbol(it),
                            ),
                        )
                    },
                ),
            ),
        )
        val qwerty = layout("qwerty_ascii", listOf(",", "␣", "."))
        assertEquals(
            listOf("␣"),
            withoutCommaPeriodKeys(qwerty, show = false)
                .rows[0].keys.map { it.center.label },
        )
        assertEquals(qwerty, withoutCommaPeriodKeys(qwerty, show = true))
        val flick = layout("flick_ascii", listOf(".", "␣"))
        assertEquals(flick, withoutCommaPeriodKeys(flick, show = false))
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
