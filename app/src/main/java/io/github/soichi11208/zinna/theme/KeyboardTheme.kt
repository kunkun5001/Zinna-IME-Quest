package io.github.soichi11208.zinna.theme

import android.graphics.Color
import kotlinx.serialization.Serializable

/**
 * Everything a user can restyle about the keyboard surface.
 *
 * Themes are serialized to JSON and stored alongside layouts, so a theme is shareable as a single
 * file. Colors are held as ARGB ints and parsed from `#RRGGBB` / `#AARRGGBB` strings on the way in,
 * which keeps hand-written theme files readable.
 */
@Serializable
data class KeyboardTheme(
    val id: String,
    val label: String,
    @Serializable(with = ColorAsStringSerializer::class) val backgroundColor: Int,
    @Serializable(with = ColorAsStringSerializer::class) val keyColor: Int,
    @Serializable(with = ColorAsStringSerializer::class) val keyPressedColor: Int,
    @Serializable(with = ColorAsStringSerializer::class) val modifierKeyColor: Int,
    @Serializable(with = ColorAsStringSerializer::class) val labelColor: Int,
    @Serializable(with = ColorAsStringSerializer::class) val flickGuideColor: Int,
    @Serializable(with = ColorAsStringSerializer::class) val flickGuideLabelColor: Int,
    @Serializable(with = ColorAsStringSerializer::class) val flickGuideSelectedLabelColor: Int,
    @Serializable(with = ColorAsStringSerializer::class) val candidateBackgroundColor: Int,
    @Serializable(with = ColorAsStringSerializer::class) val candidateTextColor: Int,
    val keyHeightDp: Float = 56f,
    val keyGapDp: Float = 2f,
    val keyCornerRadiusDp: Float = 8f,
    val labelSizeSp: Float = 17f,
    val hapticFeedback: Boolean = true,
    /**
     * Draw keys as bare labels with no filled shape behind them.
     *
     * The label already says where the key is; an outline around each one is decoration that costs
     * contrast and gets in the way of a background image. Set false for the older filled look,
     * which then uses [keyColor] and [modifierKeyColor].
     */
    val flatKeys: Boolean = true,
) {
    /**
     * Key faces at [opacity], multiplied into whatever alpha the theme colours already carry.
     *
     * Only the faces go translucent — labels, guide text and candidate text keep their alpha,
     * so a background image shows through the keys without washing out what is written on them.
     * The candidate strip's mic button and highlight draw with the key colours, so they follow.
     */
    fun withKeyOpacity(opacity: Float): KeyboardTheme = copy(
        keyColor = keyColor.withAlphaScaledBy(opacity),
        keyPressedColor = keyPressedColor.withAlphaScaledBy(opacity),
        modifierKeyColor = modifierKeyColor.withAlphaScaledBy(opacity),
    )

    /**
     * True-black variant for OLED panels, where a black pixel is an unlit pixel.
     *
     * Only the large flat areas go to black — key press feedback and labels keep the source
     * theme's colours, since blacking those out would just make the keyboard unreadable.
     */
    fun asPureBlack(): KeyboardTheme = copy(
        backgroundColor = Color.BLACK,
        candidateBackgroundColor = Color.BLACK,
        keyColor = Color.BLACK,
        modifierKeyColor = Color.BLACK,
    )

    companion object {
        /**
         * The plain dark preset: neutral black/grey with a blue
         * accent, sized for a Quest panel. It used to carry this
         * fork's black-and-purple Nebia palette; that look now
         * lives only in custom themes saved from it. Pure black
         * is always on for this preset (see applyPresetTheme and
         * the IME's theme resolution), so the flat areas render
         * true black over these greys.
         *
         * Keys are taller, further apart and more rounded than the phone defaults upstream
         * shipped, and they are filled rather than flat — with a controller ray the key face
         * is the target, and a bare label gives the eye nothing to aim at. The gap between
         * faces is what keeps a near-miss from reading as a hit on the neighbour.
         */
        val Dark = KeyboardTheme(
            id = "dark",
            label = "ダーク",
            backgroundColor = Color.parseColor("#121212"),
            keyColor = Color.parseColor("#2C2C2E"),
            keyPressedColor = Color.parseColor("#0A84FF"),
            modifierKeyColor = Color.parseColor("#1C1C1E"),
            labelColor = Color.parseColor("#FFFFFF"),
            flickGuideColor = Color.parseColor("#0A84FF"),
            flickGuideLabelColor = Color.parseColor("#D6E4FF"),
            flickGuideSelectedLabelColor = Color.parseColor("#FFFFFF"),
            candidateBackgroundColor = Color.parseColor("#1C1C1E"),
            candidateTextColor = Color.parseColor("#FFFFFF"),
            keyHeightDp = 60f,
            keyGapDp = 5f,
            keyCornerRadiusDp = 18f,
            labelSizeSp = 21f,
            flatKeys = false,
        )

        val Default = Dark

        val Light = Default.copy(
            id = "light",
            label = "ライト",
            backgroundColor = Color.parseColor("#E7E9EC"),
            keyColor = Color.parseColor("#FDFDFD"),
            keyPressedColor = Color.parseColor("#C9CDD3"),
            modifierKeyColor = Color.parseColor("#D3D7DD"),
            labelColor = Color.parseColor("#1B1C1E"),
            flickGuideColor = Color.parseColor("#4C7DF0"),
            flickGuideLabelColor = Color.parseColor("#EDF1FB"),
            flickGuideSelectedLabelColor = Color.parseColor("#FFFFFF"),
            candidateBackgroundColor = Color.parseColor("#E7E9EC"),
            candidateTextColor = Color.parseColor("#1B1C1E"),
        )
    }
}

/**
 * This colour at full alpha, whatever opacity scaling it went through.
 *
 * For the marks that must never fade with the key faces: the input
 * field's caret, the composing text, the selection, the voice
 * waveform and listening mic. Those are readouts, not key faces —
 * at key opacity 0 they were vanishing along with the keys, which
 * left nothing on screen saying where the cursor was or whether
 * dictation was running.
 */
fun Int.withFullAlpha(): Int = this or 0xFF000000.toInt()

/** This colour with its alpha multiplied by [factor], clamped to the byte range. */
private fun Int.withAlphaScaledBy(factor: Float): Int {
    val alpha = (Color.alpha(this) * factor).toInt().coerceIn(0, 255)
    return Color.argb(alpha, Color.red(this), Color.green(this), Color.blue(this))
}
