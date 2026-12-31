package io.github.soichi11208.zinna.keyboard

import kotlin.math.abs

/**
 * What sliding sideways on the space key does.
 *
 * [LANGUAGE] is the Samsung Keyboard way: the slide switches between the
 * kana and alphabet planes, and the 英数／かな switch keys disappear,
 * leaving only the number/symbol key. [CURSOR] is the Gboard way: the
 * slide walks the caret, and the switch keys stay where they were.
 *
 * The default is [CURSOR] because it changes nothing on screen — the
 * layout a user already knows keeps its switch keys, and the gesture is
 * purely additive. [LANGUAGE] removes keys, so it is opt-in.
 */
enum class SpaceSlideMode {
    LANGUAGE,
    CURSOR;

    companion object {
        fun of(name: String?): SpaceSlideMode =
            entries.firstOrNull { it.name == name } ?: CURSOR
    }
}

/** Planes between which a language slide switches. Symbol/number planes are excluded. */
fun isLanguagePlane(layoutId: String?): Boolean =
    layoutId in LANGUAGE_PLANE_IDS

private val LANGUAGE_PLANE_IDS = setOf(
    "flick_kana", "flick_ascii", "qwerty_kana", "qwerty_ascii",
)

private val KANA_PLANE_IDS = setOf("flick_kana", "qwerty_kana")
private val ASCII_PLANE_IDS = setOf("flick_ascii", "qwerty_ascii")

/** True when [layoutId] is a kana plane (as opposed to alphabet/symbol/number). */
fun isKanaPlane(layoutId: String?): Boolean = layoutId in KANA_PLANE_IDS

/**
 * The language name shown on the space key (and in the slide
 * popup) in language mode, Samsung-style: the kana planes are
 * 日本語， the alphabet planes EN(US).
 */
fun spaceSlideLanguageName(layoutId: String?): String =
    if (isKanaPlane(layoutId)) "日本語" else "EN(US)"

/** The name on the other side of a language slide from [layoutId]. */
fun spaceSlideOtherLanguageName(layoutId: String?): String =
    if (isKanaPlane(layoutId)) "EN(US)" else "日本語"

/**
 * Slide distance (dp) before a language switch fires. Deliberately well
 * past the flick threshold: on a Quest panel the ray drifts while
 * pressing, and a language switch from an intended space tap is a much
 * bigger surprise than a space that needed a firmer slide.
 */
const val SPACE_SLIDE_LANGUAGE_THRESHOLD_DP = 44f

/**
 * Slide distance (dp) back inside which a snapped language slide
 * un-snaps. Hysteresis below [SPACE_SLIDE_LANGUAGE_THRESHOLD_DP]:
 * once the neighbouring language has slid to the centre of the
 * popup, small ray wobble must not flicker it back, but sliding
 * most of the way home cancels the switch before release.
 */
const val SPACE_SLIDE_LANGUAGE_CANCEL_DP = 28f

/**
 * Snapped state of a language slide: -1/+1 once the slide has
 * travelled far enough that the neighbouring language sits at
 * the centre of the carousel popup (releasing then switches),
 * 0 while it is still undecided or has been slid back home.
 * [previous] is the state before this move, for the hysteresis
 * above. Pure so the feel is testable off-device.
 */
fun spaceSlideLanguageSnap(dxDp: Float, previous: Int): Int = when {
    abs(dxDp) >= SPACE_SLIDE_LANGUAGE_THRESHOLD_DP -> if (dxDp < 0) -1 else 1
    abs(dxDp) < SPACE_SLIDE_LANGUAGE_CANCEL_DP -> 0
    else -> previous
}

/** Slide distance (dp) before the caret starts moving in cursor mode. */
const val SPACE_SLIDE_CURSOR_THRESHOLD_DP = 30f

/** Extra slide distance (dp) per additional caret step in cursor mode. */
const val SPACE_SLIDE_CURSOR_STEP_DP = 26f

/**
 * Signed caret steps a slide of [dxDp] has earned in cursor mode: zero
 * inside the threshold, one step at the threshold, then one per
 * [SPACE_SLIDE_CURSOR_STEP_DP] beyond it. Sliding back reduces the
 * count, so the caller emits the difference and the caret tracks the
 * ray both ways. Pure so the feel is testable off-device.
 */
fun spaceSlideCursorSteps(dxDp: Float): Int {
    val distance = abs(dxDp)
    if (distance < SPACE_SLIDE_CURSOR_THRESHOLD_DP) return 0
    val steps = 1 + ((distance - SPACE_SLIDE_CURSOR_THRESHOLD_DP) /
        SPACE_SLIDE_CURSOR_STEP_DP).toInt()
    return if (dxDp < 0) -steps else steps
}

/**
 * [layout] with the kana/alphabet switch keys taken out, for language
 * slide mode: the slide does that job, so only the number/symbol key
 * remains (the Samsung arrangement).
 *
 * Only the kana/alphabet planes change. The symbol and number planes
 * keep their かな／英数 return keys — the slide does not switch from
 * there, so removing them would strand the user. A plane with no
 * number/symbol key of its own (qwerty kana) has its switch key
 * converted into one instead of removed, so symbols stay reachable
 * without the toolbar.
 *
 * On the 12-key planes the switch key is not removed but blanked:
 * taking it out left the bottom row short, and the row re-centred
 * into a crammed layout nothing like the normal one (seen on
 * device). An empty face in the same slot — no label, no dimmed
 * ghost of the old key — keeps every other key where it was, the
 * way Samsung leaves the slot. The qwerty planes have a wide
 * space bar to absorb the room, so there the key simply goes.
 */
fun withoutLanguageSwitchKeys(layout: KeyboardLayout, languageMode: Boolean): KeyboardLayout {
    if (!languageMode || !isLanguagePlane(layout.id)) return layout

    fun switchTarget(key: KeySpec): String? =
        (key.center.action as? KeyAction.SwitchLayout)?.layoutId

    fun isLanguageSwitch(key: KeySpec): Boolean =
        switchTarget(key) in KANA_PLANE_IDS || switchTarget(key) in ASCII_PLANE_IDS

    fun isSymbolSwitch(key: KeySpec): Boolean =
        switchTarget(key)?.let { it.endsWith("_symbol") || it.endsWith("_symbol2") } == true

    val hasSymbolKey = layout.rows.any { row -> row.keys.any(::isSymbolSwitch) }
    var converted = false
    val rows = layout.rows.map { row ->
        row.copy(
            keys = row.keys.mapNotNull { key ->
                when {
                    !isLanguageSwitch(key) -> key
                    hasSymbolKey && layout.id.startsWith("flick") -> key.copy(
                        center = KeyOutput(label = "", action = KeyAction.None),
                        label = null,
                        left = null,
                        up = null,
                        right = null,
                        down = null,
                        repeatable = false,
                    )
                    hasSymbolKey -> null
                    !converted -> {
                        converted = true
                        val qwerty = layout.id.startsWith("qwerty")
                        key.copy(
                            center = KeyOutput(
                                label = if (qwerty) "?123" else "数字",
                                action = KeyAction.SwitchLayout(
                                    if (qwerty) "qwerty_symbol" else "flick_symbol",
                                ),
                            ),
                            label = null,
                            left = null,
                            up = null,
                            right = null,
                            down = null,
                        )
                    }
                    else -> null
                }
            },
        )
    }
    return if (rows == layout.rows) layout else layout.copy(rows = rows)
}
