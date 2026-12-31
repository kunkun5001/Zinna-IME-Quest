package io.github.soichi11208.zinna.keyboard

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Declarative keyboard description.
 *
 * Layouts are data, not code: they ship as JSON in assets/layouts/ and users can drop replacements
 * into the app's layouts directory. That is the hinge the whole customization story hangs on — key
 * arrangement, flick assignments and per-key actions are all editable without touching the app.
 */
@Serializable
data class KeyboardLayout(
    val id: String,
    val label: String,
    /** Which mozc romanji table this layout feeds. See [InputStyle]. */
    val inputStyle: InputStyle = InputStyle.FLICK_HIRAGANA,
    val rows: List<KeyRow>,
) {
    /** Largest column count across rows; used to normalise key widths. */
    val columnWeight: Float = rows.maxOfOrNull { it.totalWeight } ?: 1f
}

@Serializable
data class KeyRow(
    val keys: List<KeySpec>,
    /** Row height relative to the other rows. */
    val weight: Float = 1f,
    /**
     * Empty space at the ends, in the same units as [KeySpec.weight].
     *
     * A row is stretched to the full width on its own, so a nine-key home row would otherwise come
     * out wider than the ten-key row above it and the columns would not line up. On a qwerty
     * surface that misalignment is not just untidy — the keys stop being where the thumb has
     * learned they are.
     */
    val padStart: Float = 0f,
    val padEnd: Float = 0f,
) {
    /** Total horizontal weight including the padding, which is what the row is divided into. */
    val totalWeight: Float
        get() = padStart + padEnd + keys.sumOf { it.weight.toDouble() }.toFloat()
}

@Serializable
data class KeySpec(
    /** Horizontal share of the row. */
    val weight: Float = 1f,
    /** What the key does when tapped without flicking. */
    val center: KeyOutput,
    val left: KeyOutput? = null,
    val up: KeyOutput? = null,
    val right: KeyOutput? = null,
    val down: KeyOutput? = null,
    /** Overrides the label drawn on the key face; defaults to [center]'s label. */
    val label: String? = null,
    /** Holding the key repeats it (backspace, cursor movement). */
    val repeatable: Boolean = false,
    /** Visual role, so themes can style modifiers differently from character keys. */
    val style: KeyStyle = KeyStyle.CHARACTER,
    /**
     * Touch-target adjustment, independent of the drawn key face. Null (every bundled layout)
     * means the hit area is exactly the drawn rectangle. See [HitInsets].
     */
    val hitInset: HitInsets? = null,
) {
    fun output(direction: FlickDirection): KeyOutput? = when (direction) {
        FlickDirection.CENTER -> center
        FlickDirection.LEFT -> left
        FlickDirection.UP -> up
        FlickDirection.RIGHT -> right
        FlickDirection.DOWN -> down
    }

    /** True when this key has anything to show in a flick guide. */
    val hasFlicks: Boolean get() = left != null || up != null || right != null || down != null

    val faceLabel: String get() = label ?: center.label
}

/**
 * Per-edge adjustment of a key's touch target, in dp, relative to its drawn rectangle.
 *
 * Positive values shrink the target from that edge; negative values grow it past the drawn
 * face — into the gap, or over a neighbour. This is the data foundation for a Keys Cafe-style
 * layout editor: what a key looks like and what it catches are separate facts, each editable
 * in the layout JSON without touching the other. When grown targets overlap, the key whose
 * centre is nearest the touch wins, so an expanded key steals only the area it is closest to.
 *
 * Example, a backspace that catches 6dp more on its left and 4dp less on top:
 * `"hitInset": { "leftDp": -6.0, "topDp": 4.0 }`
 */
@Serializable
data class HitInsets(
    val leftDp: Float = 0f,
    val topDp: Float = 0f,
    val rightDp: Float = 0f,
    val bottomDp: Float = 0f,
) {
    /**
     * Applies the insets to a rectangle given as edges, returning `[left, top, right, bottom]`.
     *
     * Pure arithmetic on floats rather than RectF so it can be unit-tested off-device. Insets
     * that would invert the rectangle (left past right, top past bottom) are clamped to the
     * centre line instead: a key edited into nothing should still catch its own centre rather
     * than become untouchable.
     */
    fun applyTo(left: Float, top: Float, right: Float, bottom: Float, density: Float): FloatArray {
        var l = left + leftDp * density
        var t = top + topDp * density
        var r = right - rightDp * density
        var b = bottom - bottomDp * density
        if (l > r) {
            val centre = (left + right) / 2f
            l = centre
            r = centre
        }
        if (t > b) {
            val centre = (top + bottom) / 2f
            t = centre
            b = centre
        }
        return floatArrayOf(l, t, r, b)
    }
}

@Serializable
data class KeyOutput(
    /** Text drawn in the flick guide. */
    val label: String,
    val action: KeyAction,
)

@Serializable
sealed interface KeyAction {
    /** Feed [text] to mozc as a key event. The usual case for character keys. */
    @Serializable
    @SerialName("input")
    data class Input(val text: String) : KeyAction

    /**
     * Insert [text] verbatim, bypassing the active romanji table.
     *
     * Unused by the bundled layouts — the symbol plane's characters are all keys in mozc's number
     * table, so they go through [Input] like anything else. It exists for hand-written layouts:
     * the tables reuse punctuation as *table keys* (in the latin table `<` selects 7 and `%`
     * selects 5), so anyone adding a symbol to a spare flick direction elsewhere needs a way in
     * that does not get reinterpreted as a digit.
     */
    @Serializable
    @SerialName("symbol")
    data class InsertSymbol(val text: String) : KeyAction

    /** Cycle the preceding character through dakuten / handakuten / small forms. */
    @Serializable
    @SerialName("modify")
    data object ModifyChar : KeyAction

    /** Undoes the last commit, restoring it to a composition that can be re-converted. */
    @Serializable
    @SerialName("undo")
    data object Undo : KeyAction

    @Serializable
    @SerialName("backspace")
    data object Backspace : KeyAction

    @Serializable
    @SerialName("enter")
    data object Enter : KeyAction

    @Serializable
    @SerialName("space")
    data object Space : KeyAction

    /** Convert the current composition, or insert a full-width space when idle. */
    @Serializable
    @SerialName("convert")
    data object Convert : KeyAction

    @Serializable
    @SerialName("cursor")
    data class MoveCursor(val delta: Int) : KeyAction

    /**
     * A sideways slide on the space key, one emission per step.
     *
     * [direction] is -1 (left) or +1 (right). What it means — switch
     * language, or move the caret one step — is the service's call
     * from the space-slide setting; the view only reports the
     * gesture. Not bound in any layout JSON: the view synthesises it
     * when a Space/Convert key is slid past the threshold, and the
     * tap that would have fired on release is suppressed.
     */
    @Serializable
    @SerialName("space_slide")
    data class SpaceSlide(val direction: Int) : KeyAction

    /** Switch to another layout by id, e.g. from kana to the alphabet plane. */
    @Serializable
    @SerialName("layout")
    data class SwitchLayout(val layoutId: String) : KeyAction

    /**
     * Shift, for the qwerty planes. Tap for one capital, tap again to lock, again to release.
     *
     * Handled inside [FlickKeyboardView] rather than by the service, because the state is mostly a
     * drawing concern: every letter key has to re-label itself. The view applies the case to the
     * text on its way out, so nothing downstream needs to know shift exists.
     *
     * Deliberately absent from the kana qwerty layout. mozc's romaji table only composes lowercase
     * — feeding it "KA" yields a literal "KA" rather than か — so a shift key there would look like
     * it broke kana input.
     */
    @Serializable
    @SerialName("shift")
    data object Shift : KeyAction

    /** Hand control back to the system input method picker. */
    @Serializable
    @SerialName("ime_picker")
    data object ShowImePicker : KeyAction

    /**
     * Open this IME's settings screen.
     *
     * Not bound to any key in the bundled layouts: the view emits it when a layout-switch key
     * （英数 and its counterparts) is long-pressed, the way Gboard hides settings behind a
     * long-press rather than spending a key on it. It exists as an action so hand-written
     * layouts can also put it on a key of their own.
     */
    @Serializable
    @SerialName("settings")
    data object OpenSettings : KeyAction

    /**
     * A blank key: drawn, occupying its slot, doing nothing.
     *
     * Synthesised by the language-slide transform on the 12-key
     * planes, where removing the 英数／かな key outright collapsed
     * the bottom row into the centre. The slot stays as an empty
     * face instead (the Samsung arrangement), so every other key
     * keeps its place and size.
     */
    @Serializable
    @SerialName("none")
    data object None : KeyAction
}

enum class KeyStyle { CHARACTER, MODIFIER, ACTION }

enum class FlickDirection { CENTER, LEFT, UP, RIGHT, DOWN }

/**
 * Maps onto mozc's `Request.SpecialRomanjiTable`. The app resolves the flick direction itself and
 * sends the resulting kana, so FLICK_TO_HIRAGANA is the natural pairing — mozc then treats each
 * key event as a finished kana rather than re-running its own toggle state machine.
 */
enum class InputStyle(
    val mozcTableNumber: Int,
    val mozcCompositionMode: Int,
    /**
     * Which space to type, both in Mozc and in the client's unconsumed-key fallback.
     *
     * Japanese layouts use 全角 and other layouts use 半角. Configuring Mozc as well ensures
     * the same width when the engine inserts the space itself.
     *
     * Stated per plane rather than derived from [mozcCompositionMode], because the number plane
     * borrows HIRAGANA mode for its conversions while still wanting an ASCII space.
     */
    val fullWidthSpace: Boolean,
) {
    FLICK_HIRAGANA(13, HIRAGANA, fullWidthSpace = true),
    TOGGLE_FLICK_HIRAGANA(16, HIRAGANA, fullWidthSpace = true),
    FLICK_HALFWIDTH_ASCII(14, HALF_ASCII, fullWidthSpace = false),

    /**
     * The Gboard-equivalent latin plane: one key per letter group, tapping repeatedly walks
     * a→b→c and the '*' key walks case. Digits live on the down flick.
     */
    TOGGLE_FLICK_HALFWIDTH_ASCII(17, HALF_ASCII, fullWidthSpace = false),

    /**
     * The 記号・数字 plane behind Gboard's ☺記 key: digits with the symbol sets flicked off them
     * (1 → ☆♪→, 5 → +×÷, 7 → 「」:). Stays in HIRAGANA so number input still offers the useful
     * conversions — "51" → 5月1日, 5時1分.
     */
    TOGGLE_FLICK_NUMBER(42, HIRAGANA, fullWidthSpace = false),

    /** Plain numeric pad with no symbols. Available to custom layouts. */
    FLICK_NUMBER(43, HALF_ASCII, fullWidthSpace = false),

    QWERTY_HIRAGANA(20, HIRAGANA, fullWidthSpace = true),
    QWERTY_HALFWIDTH_ASCII(22, HALF_ASCII, fullWidthSpace = false),
    GODAN_HIRAGANA(30, HIRAGANA, fullWidthSpace = true),
}

/**
 * The style to actually feed mozc when toggle (携帯/サイクル) input is on or off.
 *
 * Resolved in the service rather than rewritten into the layout JSON, so turning the setting
 * off returns every plane to exactly the table its layout declares. The shipped ascii and
 * symbol planes already declare their toggle tables; the kana plane declares the flick table,
 * so it is the one that visibly changes. QWERTY styles have no toggle counterpart and pass
 * through untouched either way.
 */
/**
 * How the 12-key planes turn presses into characters.
 *
 * [TOGGLE] is the feature-phone way: the same key cycles あ→い→う→え→お, and flick directions
 * are ignored — on a Quest panel, aiming a controller ray and dragging it is the hard way to
 * reach い. [FLICK] is the upstream way: directions select, and a repeated key repeats its
 * character. [BOTH] runs the cycle and the directions side by side, which is what this fork
 * did before the choice existed.
 */
enum class InputMode {
    TOGGLE,
    FLICK,
    BOTH;

    /** Same-key presses cycle, the settle timer runs, and ▶ acts as the 区切り key. */
    val usesToggle: Boolean get() = this != FLICK

    /** Flick directions select their assigned output instead of falling back to the centre. */
    val usesFlick: Boolean get() = this != TOGGLE

    companion object {
        /**
         * Reads the stored mode, migrating the pre-3-choice boolean when there is no mode yet:
         * toggle on meant cycle-plus-flick ([BOTH]), toggle off meant flick-only ([FLICK]).
         * An unreadable stored value falls back to that same migration rather than guessing.
         */
        fun of(stored: String?, legacyToggleInput: Boolean): InputMode =
            entries.firstOrNull { it.name == stored }
                ?: if (legacyToggleInput) BOTH else FLICK
    }
}

fun InputStyle.withToggleInput(enabled: Boolean): InputStyle {
    if (!enabled) return this
    return when (this) {
        InputStyle.FLICK_HIRAGANA -> InputStyle.TOGGLE_FLICK_HIRAGANA
        InputStyle.FLICK_HALFWIDTH_ASCII -> InputStyle.TOGGLE_FLICK_HALFWIDTH_ASCII
        InputStyle.FLICK_NUMBER -> InputStyle.TOGGLE_FLICK_NUMBER
        else -> this
    }
}

// mozc.commands.CompositionMode. The romanji table decides what a keystroke transliterates to, but
// the composition mode decides whether mozc then tries to convert it — leaving a latin plane in
// HIRAGANA mode gets you kanji candidates for "abc".
private const val HIRAGANA = 1
private const val HALF_ASCII = 3
