package io.github.soichi11208.zinna.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyboardStyleTest {

    @Test
    fun flickKeepsEverythingOnTheFlickPad() {
        with(KeyboardStyle.FLICK) {
            assertEquals("flick_kana", defaultLayoutId)
            assertEquals("flick_kana", resolve("qwerty_kana"))
            assertEquals("flick_ascii", resolve("qwerty_ascii"))
        }
    }

    @Test
    fun qwertyKeepsEverythingOnQwerty() {
        with(KeyboardStyle.QWERTY) {
            assertEquals("qwerty_kana", defaultLayoutId)
            assertEquals("qwerty_kana", resolve("flick_kana"))
            assertEquals("qwerty_ascii", resolve("flick_ascii"))
        }
    }

    /** The point of the mode: kana on the flick pad, latin on qwerty, both directions. */
    @Test
    fun mixedSplitsKanaFromLatin() {
        with(KeyboardStyle.MIXED) {
            assertEquals("flick_kana", defaultLayoutId)
            // 英数 on the flick pad must land on the qwerty alphabet…
            assertEquals("qwerty_ascii", resolve("flick_ascii"))
            // …and かな on that qwerty plane must come back to the flick pad.
            assertEquals("flick_kana", resolve("qwerty_kana"))
        }
    }

    /**
     * Symbol pages are reached from inside a family and must not be redirected: ?123 on the qwerty
     * alphabet has to open the qwerty symbol page, not the flick number pad.
     */
    @Test
    fun symbolPagesAreNeverRedirected() {
        for (style in KeyboardStyle.entries) {
            for (id in listOf("flick_symbol", "qwerty_symbol", "qwerty_symbol2")) {
                assertEquals("$style redirected $id", id, style.resolve(id))
            }
        }
    }

    /** A layout the user dropped in themselves is none of our business. */
    @Test
    fun unknownLayoutsPassThrough() {
        for (style in KeyboardStyle.entries) {
            assertEquals("my_layout", style.resolve("my_layout"))
        }
    }

    @Test
    fun unreadableSettingFallsBackToFlick() {
        assertEquals(KeyboardStyle.FLICK, KeyboardStyle.of(null))
        assertEquals(KeyboardStyle.FLICK, KeyboardStyle.of("NONSENSE"))
        assertEquals(KeyboardStyle.MIXED, KeyboardStyle.of("MIXED"))
    }
}

class PreviewLayoutForSettingsTest {

    private fun layout(id: String, vararg rows: List<KeySpec>) = KeyboardLayout(
        id = id,
        label = id,
        inputStyle = InputStyle.TOGGLE_FLICK_HIRAGANA,
        rows = rows.map { KeyRow(keys = it) },
    )

    private fun key(label: String, action: KeyAction = KeyAction.Input(label)) =
        KeySpec(center = KeyOutput(label = label, action = action))

    @Test
    fun numberRowAppearsOnQwertyPreviewsOnlyWhenOn() {
        val ascii = layout("qwerty_ascii", listOf(key("q"), key("w")))
        val on = previewLayoutForSettings(ascii, true, true, SpaceSlideMode.CURSOR, true)
        assertEquals("1", on.rows.first().keys.first().center.label)
        assertEquals(2, on.rows.size)
        val off = previewLayoutForSettings(ascii, false, true, SpaceSlideMode.CURSOR, true)
        assertEquals(1, off.rows.size)
        val twelve = layout("flick_ascii", listOf(key("a")))
        val twelveOn = previewLayoutForSettings(twelve, true, true, SpaceSlideMode.CURSOR, true)
        assertEquals(1, twelveOn.rows.size)
    }

    @Test
    fun commaPeriodAndThreeStateLabelFollowSettings() {
        val kana = layout(
            "qwerty_kana",
            listOf(key("、", KeyAction.InsertSymbol("、")), key("a")),
        )
        val hidden = previewLayoutForSettings(kana, false, false, SpaceSlideMode.CURSOR, true)
        assertEquals(listOf("a"), hidden.rows.first().keys.map { it.center.label })

        val twelve = layout(
            "flick_kana",
            listOf(key("数字", KeyAction.SwitchLayout("flick_symbol"))),
        )
        val off = previewLayoutForSettings(twelve, false, true, SpaceSlideMode.CURSOR, false)
        assertEquals("記号", off.rows.first().keys.first().center.label)
        val on = previewLayoutForSettings(twelve, false, true, SpaceSlideMode.CURSOR, true)
        assertEquals("数字", on.rows.first().keys.first().center.label)
    }
}
