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
    fun threeStateOffRelabelsNumberEntrance() {
        fun layout(label: String, target: String) = KeyboardLayout(
            id = "flick_kana",
            label = "flick_kana",
            rows = listOf(
                KeyRow(
                    listOf(
                        KeySpec(
                            center = KeyOutput(label, KeyAction.SwitchLayout(target)),
                            style = KeyStyle.MODIFIER,
                        ),
                    ),
                ),
            ),
        )
        // Off: the entrance goes to the symbol plane, so it says 記号.
        val off = withThreeStateSymbolLabel(layout("数字", "flick_symbol"), false)
        assertEquals("記号", off.rows[0].keys[0].center.label)
        // On: unchanged, it really opens the number plane.
        val on = withThreeStateSymbolLabel(layout("数字", "flick_symbol"), true)
        assertEquals("数字", on.rows[0].keys[0].center.label)
        // ?123 reads as either and is left alone.
        val qwerty = withThreeStateSymbolLabel(layout("?123", "qwerty_symbol"), false)
        assertEquals("?123", qwerty.rows[0].keys[0].center.label)
    }

    @Test
    fun symbolPlaneLayoutPinsFamily() {
        fun resolve(
            requested: String,
            symbol: SymbolPlaneLayout,
            threeState: Boolean = false,
            current: String? = "flick_kana",
        ) = resolveLayoutRequest(
            requested,
            PlaneLayout.TWELVE_KEY,
            PlaneLayout.QWERTY,
            symbol,
            threeState,
            current,
        )

        // FOLLOW keeps the requested family (historical behaviour).
        assertEquals("flick_symbol", resolve("flick_symbol", SymbolPlaneLayout.FOLLOW))
        assertEquals("qwerty_symbol", resolve("qwerty_symbol", SymbolPlaneLayout.FOLLOW))
        // Always QWERTY: same page, qwerty family.
        assertEquals("qwerty_symbol", resolve("flick_symbol", SymbolPlaneLayout.QWERTY))
        assertEquals("qwerty_symbol2", resolve("flick_symbol2", SymbolPlaneLayout.QWERTY))
        assertEquals("qwerty_number", resolve("flick_number", SymbolPlaneLayout.QWERTY))
        // Always 12-key: the mirror image.
        assertEquals("flick_symbol", resolve("qwerty_symbol", SymbolPlaneLayout.TWELVE_KEY))
        assertEquals("flick_symbol2", resolve("qwerty_symbol2", SymbolPlaneLayout.TWELVE_KEY))
        // Kana/alphabet requests still follow the per-plane choices.
        assertEquals("flick_kana", resolve("qwerty_kana", SymbolPlaneLayout.QWERTY))
        assertEquals("qwerty_ascii", resolve("flick_ascii", SymbolPlaneLayout.TWELVE_KEY))
        assertEquals("my_layout", resolve("my_layout", SymbolPlaneLayout.QWERTY))
    }

    @Test
    fun symbolReturnGoesBackToOriginPlane() {
        // 12-key kana -> pinned qwerty symbol page -> return key
        // (qwerty ascii in its own family) lands back on 12-key kana.
        assertEquals(
            "flick_kana",
            resolveSymbolReturn("qwerty_ascii", "qwerty_symbol", "flick_kana"),
        )
        // Through the number plane and symbol page 2, same origin.
        assertEquals(
            "flick_kana",
            resolveSymbolReturn("qwerty_kana", "qwerty_number", "flick_kana"),
        )
        assertEquals(
            "qwerty_ascii",
            resolveSymbolReturn("flick_kana", "flick_symbol2", "qwerty_ascii"),
        )
        // No remembered origin: the request passes through.
        assertEquals(
            "qwerty_ascii",
            resolveSymbolReturn("qwerty_ascii", "qwerty_symbol", null),
        )
        // Outside the symbol area, and page moves inside it, pass through.
        assertEquals(
            "qwerty_ascii",
            resolveSymbolReturn("qwerty_ascii", "flick_kana", "flick_kana"),
        )
        assertEquals(
            "qwerty_symbol2",
            resolveSymbolReturn("qwerty_symbol2", "qwerty_symbol", "flick_kana"),
        )
    }

    @Test
    fun threeStateWithSymbolPlaneChoice() {
        fun resolve(
            requested: String,
            symbol: SymbolPlaneLayout,
            current: String?,
        ) = resolveLayoutRequest(
            requested,
            PlaneLayout.TWELVE_KEY,
            PlaneLayout.TWELVE_KEY,
            symbol,
            threeState = true,
            currentLayoutId = current,
        )

        // From kana, 数字 opens the number plane of the pinned family.
        assertEquals(
            "qwerty_number",
            resolve("flick_symbol", SymbolPlaneLayout.QWERTY, "flick_kana"),
        )
        assertEquals(
            "flick_number",
            resolve("flick_symbol", SymbolPlaneLayout.FOLLOW, "flick_kana"),
        )
        // From the number plane, ?123 reaches symbols instead of
        // looping back onto the number plane.
        assertEquals(
            "qwerty_symbol",
            resolve("qwerty_symbol", SymbolPlaneLayout.QWERTY, "qwerty_number"),
        )
        assertEquals(
            "qwerty_symbol",
            resolve("qwerty_symbol", SymbolPlaneLayout.FOLLOW, "qwerty_number"),
        )
        // From a symbol page, the page-1 request is navigation.
        assertEquals(
            "flick_symbol",
            resolve("flick_symbol", SymbolPlaneLayout.FOLLOW, "flick_symbol2"),
        )
        // Symbol2 is never intercepted by three-state.
        assertEquals(
            "qwerty_symbol2",
            resolve("flick_symbol2", SymbolPlaneLayout.QWERTY, "qwerty_number"),
        )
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
