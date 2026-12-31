package io.github.soichi11208.zinna.keyboard

/**
 * Which family of layouts each half of the keyboard uses.
 *
 * The bundled layouts come in two families, flick and qwerty, and each one's plane-switch keys
 * point inside its own family. That is fine until someone wants kana on a flick pad and the
 * alphabet on qwerty, which is a common preference: flick is faster for kana, qwerty is what the
 * fingers already know for latin.
 *
 * Rather than shipping a third set of layouts with different switch targets, the service resolves
 * every switch through [resolve]. The layout files stay family-local and the mixing lives in one
 * place.
 */
enum class KeyboardStyle(val kanaPlane: PlaneLayout, val asciiPlane: PlaneLayout) {
    FLICK(PlaneLayout.TWELVE_KEY, PlaneLayout.TWELVE_KEY),
    QWERTY(PlaneLayout.QWERTY, PlaneLayout.QWERTY),
    MIXED(PlaneLayout.TWELVE_KEY, PlaneLayout.QWERTY);

    private val kana: String get() = kanaPlane.kanaLayoutId
    private val ascii: String get() = asciiPlane.asciiLayoutId

    /** The plane the keyboard opens on. */
    val defaultLayoutId: String get() = kana

    /**
     * The layout to actually show when a key asks for [requested].
     *
     * Only the kana and alphabet planes are redirected. Symbol pages are left alone on purpose:
     * they are reached from within a family — ?123 from qwerty, 数字 from the flick pad — and
     * sending the qwerty symbol key to the flick number pad would be a plane switch nobody asked
     * for. An unrecognised id (a user's own layout) also passes straight through.
     */
    fun resolve(requested: String): String = when (requested) {
        FLICK_KANA, QWERTY_KANA -> kana
        FLICK_ASCII, QWERTY_ASCII -> ascii
        else -> requested
    }

    companion object {
        fun of(name: String?): KeyboardStyle =
            entries.firstOrNull { it.name == name } ?: FLICK
    }
}

private const val FLICK_KANA = "flick_kana"
private const val FLICK_ASCII = "flick_ascii"
private const val QWERTY_KANA = "qwerty_kana"
private const val QWERTY_ASCII = "qwerty_ascii"

/**
 * Which layout family one plane （かな or 英数） uses, chosen per plane.
 *
 * The old single [KeyboardStyle] could express flick/flick, qwerty/qwerty and
 * kana-flick/ascii-qwerty, but not kana-qwerty/ascii-flick. Per-plane choice covers
 * all four; the old enum survives only as the migration source for stored settings.
 */
enum class PlaneLayout(val kanaLayoutId: String, val asciiLayoutId: String) {
    TWELVE_KEY(kanaLayoutId = FLICK_KANA, asciiLayoutId = FLICK_ASCII),
    QWERTY(kanaLayoutId = QWERTY_KANA, asciiLayoutId = QWERTY_ASCII);

    companion object {
        fun of(name: String?, fallback: PlaneLayout): PlaneLayout =
            entries.firstOrNull { it.name == name } ?: fallback
    }
}

/**
 * The layout to actually show when a key asks for [requested], under per-plane choices.
 * Symbol pages and unknown (user-supplied) layouts pass through, as before.
 */
fun resolvePlaneLayout(requested: String, kana: PlaneLayout, ascii: PlaneLayout): String =
    when (requested) {
        FLICK_KANA, QWERTY_KANA -> kana.kanaLayoutId
        FLICK_ASCII, QWERTY_ASCII -> ascii.asciiLayoutId
        else -> requested
    }

/**
 * Which layout family the symbol (and number) planes use, chosen
 * independently of the kana/alphabet planes.
 *
 * [FOLLOW] is the historical behaviour: the symbol plane matches the
 * family of the plane it was opened from. [QWERTY] and [TWELVE_KEY]
 * pin it, so e.g. a 12-key kana user can still get the qwerty symbol
 * grid. The default is [FOLLOW] so existing installs look unchanged.
 */
enum class SymbolPlaneLayout {
    FOLLOW,
    QWERTY,
    TWELVE_KEY;

    companion object {
        fun of(name: String?): SymbolPlaneLayout =
            entries.firstOrNull { it.name == name } ?: FOLLOW
    }
}

private val SYMBOL_AREA_IDS = setOf(
    "flick_symbol", "qwerty_symbol",
    "flick_symbol2", "qwerty_symbol2",
    "flick_number", "qwerty_number",
)

private val LANGUAGE_PLANE_IDS = setOf(FLICK_KANA, QWERTY_KANA, FLICK_ASCII, QWERTY_ASCII)

/** True for the symbol pages and the number plane. */
fun isSymbolAreaLayout(layoutId: String?): Boolean = layoutId in SYMBOL_AREA_IDS

/**
 * Where a kana/alphabet request made from inside the symbol area
 * actually goes: back to [originLayoutId], the plane the symbol
 * area was opened from.
 *
 * The symbol layouts' return keys point inside their own family,
 * which was the plane you came from only while the symbol family
 * followed the current plane. With the symbol plane pinned
 * (always qwerty / always 12-key), returning from a qwerty symbol
 * page opened from 12-key kana landed on qwerty ascii instead of
 * back on 12-key kana (seen on device). The origin is remembered
 * across the number plane and symbol page 2, so the whole detour
 * returns to where it started. Without a remembered origin (the
 * keyboard opened straight onto a symbol page) the request passes
 * through as before.
 */
fun resolveSymbolReturn(
    requested: String,
    currentLayoutId: String?,
    originLayoutId: String?,
): String =
    if (isSymbolAreaLayout(currentLayoutId) &&
        requested in LANGUAGE_PLANE_IDS &&
        originLayoutId in LANGUAGE_PLANE_IDS
    ) {
        originLayoutId!!
    } else {
        requested
    }

/**
 * [layout] with its return keys collapsed to the one key that
 * goes back to [originLayoutId], labelled for that plane.
 *
 * The 12-key symbol/number layouts carry two return keys （かな and
 * 英数）, the qwerty number plane likewise （かな and ABC), and the
 * qwerty symbol pages one (ABC). Once returning means "back to
 * where you opened this from", two keys that both go to the same
 * place — with labels naming somewhere else — are just confusion,
 * so the first return key becomes the origin return (label and
 * target both rewritten) and any others become blank faces in
 * their slots, keeping the row geometry. Applied whenever an
 * origin is known, pinned symbol family or not, so the return
 * key always says where it goes.
 */
fun withSymbolReturnKey(layout: KeyboardLayout, originLayoutId: String?): KeyboardLayout {
    if (!isSymbolAreaLayout(layout.id) || originLayoutId !in LANGUAGE_PLANE_IDS) {
        return layout
    }
    val label = when (originLayoutId) {
        FLICK_KANA, QWERTY_KANA -> "かな"
        QWERTY_ASCII -> "ABC"
        else -> "英数"
    }
    var placed = false
    val rows = layout.rows.map { row ->
        row.copy(
            keys = row.keys.map { key ->
                val target = (key.center.action as? KeyAction.SwitchLayout)?.layoutId
                when {
                    target !in LANGUAGE_PLANE_IDS -> key
                    !placed -> {
                        placed = true
                        key.copy(
                            center = KeyOutput(
                                label = label,
                                action = KeyAction.SwitchLayout(originLayoutId!!),
                            ),
                            label = null,
                            left = null,
                            up = null,
                            right = null,
                            down = null,
                        )
                    }
                    else -> key.copy(
                        center = KeyOutput(label = "", action = KeyAction.None),
                        label = null,
                        left = null,
                        up = null,
                        right = null,
                        down = null,
                        repeatable = false,
                    )
                }
            },
        )
    }
    return if (rows == layout.rows) layout else layout.copy(rows = rows)
}

/**
 * The layout to actually show for a switch request, combining the
 * per-plane choices, the symbol-plane choice and the three-state
 * setting.
 *
 * Kana/alphabet requests resolve through [resolvePlaneLayout]. Symbol
 * area requests (symbol pages and the number plane) are re-familied
 * per [symbolPlane]: FOLLOW keeps the requested family, the pinned
 * choices swap flick/qwerty while keeping the same page (symbol,
 * symbol2, number).
 *
 * Three-state turns a symbol request into the number plane, but only
 * from a kana/alphabet plane. From the number plane itself the same
 * request is how symbols are reached （数字面からもう1タップ), and from
 * a symbol page it is page navigation — intercepting those made the
 * qwerty number plane's ?123 key loop back onto itself and symbols
 * unreachable. [currentLayoutId] is the plane showing when the
 * request was made, or null when unknown (treated as kana/alphabet,
 * the old behaviour).
 */
fun resolveLayoutRequest(
    requested: String,
    kana: PlaneLayout,
    ascii: PlaneLayout,
    symbolPlane: SymbolPlaneLayout,
    threeState: Boolean,
    currentLayoutId: String?,
): String {
    if (requested !in SYMBOL_AREA_IDS) {
        return resolvePlaneLayout(requested, kana, ascii)
    }
    val page = requested.substringAfter('_')
    val family = when (symbolPlane) {
        SymbolPlaneLayout.FOLLOW -> requested.substringBefore('_')
        SymbolPlaneLayout.QWERTY -> "qwerty"
        SymbolPlaneLayout.TWELVE_KEY -> "flick"
    }
    val fromSymbolArea = currentLayoutId in SYMBOL_AREA_IDS
    val targetPage = if (threeState && page == "symbol" && !fromSymbolArea) {
        "number"
    } else {
        page
    }
    return "${family}_$targetPage"
}

/**
 * The layout a symbol-plane request lands on under the three-state setting.
 *
 * With three states （かな／英数／数字） on, 数字 / ?123 opens the dedicated
 * number plane of the same family; the symbol pages remain reachable from
 * there. Off, every request passes through as before.
 */
fun resolveThreeStateLayout(requested: String, threeState: Boolean): String =
    if (!threeState) {
        requested
    } else {
        when (requested) {
            "flick_symbol" -> "flick_number"
            "qwerty_symbol" -> "qwerty_number"
            else -> requested
        }
    }

/**
 * [layout] with the symbol-plane entrance labelled for the
 * three-state setting.
 *
 * The 12-key layouts hard-code the entrance as 「数字」, which is
 * what it opens with three states on. With the setting off the
 * same key goes straight to the symbol plane, but the face still
 * said 数字 — so the toggle looked broken: the number plane's
 * entrance was still sitting there. Relabel it 「記号」 when off
 * so the face says where the key actually goes. The qwerty
 * 「?123」 already reads as either, so it is left alone.
 */
fun withThreeStateSymbolLabel(layout: KeyboardLayout, threeState: Boolean): KeyboardLayout {
    if (threeState) return layout
    val rows = layout.rows.map { row ->
        row.copy(
            keys = row.keys.map { key ->
                val target = (key.center.action as? KeyAction.SwitchLayout)?.layoutId
                if (key.center.label == "数字" &&
                    (target == "flick_symbol" || target == "qwerty_symbol")
                ) {
                    key.copy(
                        center = key.center.copy(label = "記号"),
                        label = if (key.label == "数字") "記号" else key.label,
                    )
                } else {
                    key
                }
            },
        )
    }
    return if (rows == layout.rows) layout else layout.copy(rows = rows)
}

/**
 * [layout] with the qwerty comma / period keys removed, when hidden.
 *
 * Only the qwerty planes carry , . as keys of their own (、 。 on kana
 * qwerty); the rows keep their other keys and the space key stretches
 * into the room because row weights renormalise. A layout without such
 * keys — every 12-key plane — comes back unchanged.
 */
fun withoutCommaPeriodKeys(layout: KeyboardLayout, show: Boolean): KeyboardLayout {
    if (show || !layout.id.startsWith("qwerty")) return layout
    val rows = layout.rows.map { row ->
        row.copy(
            keys = row.keys.filterNot { key ->
                key.center.label in COMMA_PERIOD_LABELS &&
                    (key.center.action is KeyAction.InsertSymbol ||
                        key.center.action is KeyAction.Input)
            },
        )
    }
    return if (rows == layout.rows) layout else layout.copy(rows = rows)
}

private val COMMA_PERIOD_LABELS = setOf(",", ".", "、", "。")

/**
 * [layout] with a 1-0 row prepended to the qwerty planes, when [show].
 *
 * Done as a transform rather than in the layout JSON so the toggle needs
 * no second pair of layout files, and a user-supplied qwerty layout gets
 * the row too. Digits go through Input so mozc can still offer
 * conversions for them on the kana plane. Shared by the service (the
 * real keyboard) and the settings previews, so a preview can never
 * promise a different keyboard from the one that opens.
 */
fun withQwertyNumberRow(layout: KeyboardLayout, show: Boolean): KeyboardLayout {
    if (!show) return layout
    if (layout.id != QWERTY_KANA && layout.id != QWERTY_ASCII) return layout
    if (layout.rows.firstOrNull()?.keys?.firstOrNull()?.center?.label == "1") return layout
    val digits = KeyRow(
        keys = "1234567890".map { digit ->
            KeySpec(
                center = KeyOutput(
                    label = digit.toString(),
                    action = KeyAction.Input(digit.toString()),
                ),
            )
        },
    )
    return layout.copy(rows = listOf(digits) + layout.rows)
}

/**
 * [layout] as it will actually appear under the current settings: the
 * same transform chain the service applies on every plane load, minus
 * the symbol-area return key (previews are kana/alphabet planes, which
 * have no origin to return to). Used by the settings layout previews
 * for both planes, so number row, comma/period keys, language-slide
 * switch-key removal and the three-state entrance label all show as
 * they will on the real keyboard.
 */
fun previewLayoutForSettings(
    layout: KeyboardLayout,
    qwertyNumberRow: Boolean,
    showCommaPeriodKeys: Boolean,
    spaceSlideMode: SpaceSlideMode,
    threeStateKeyboard: Boolean,
): KeyboardLayout =
    withThreeStateSymbolLabel(
        withoutLanguageSwitchKeys(
            withoutCommaPeriodKeys(
                withQwertyNumberRow(layout, qwertyNumberRow),
                showCommaPeriodKeys,
            ),
            spaceSlideMode == SpaceSlideMode.LANGUAGE,
        ),
        threeStateKeyboard,
    )
