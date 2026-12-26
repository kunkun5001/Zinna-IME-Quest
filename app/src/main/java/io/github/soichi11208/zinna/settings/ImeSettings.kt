package io.github.soichi11208.zinna.settings

import android.content.Context
import android.content.SharedPreferences
import io.github.soichi11208.zinna.keyboard.FlickGuideStyle
import io.github.soichi11208.zinna.keyboard.InputMode
import io.github.soichi11208.zinna.keyboard.KeyboardStyle
import java.io.File

/**
 * User-tunable appearance settings.
 *
 * Separate from [io.github.soichi11208.zinna.theme.KeyboardTheme]: a theme is a shareable file describing a look,
 * while these are per-device choices layered on top of whichever theme is active. Pure black is
 * about this screen's panel, and a background photo belongs to this user — neither travels with a
 * theme someone hands you.
 *
 * Backed by SharedPreferences rather than DataStore because the IME reads them synchronously while
 * building its input view, on a path where suspending would mean rendering the keyboard twice.
 */
class ImeSettings(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    private val backgroundDir = File(context.applicationContext.filesDir, BACKGROUND_DIR)

    init {
        // Earlier experimental builds extracted a large model outside the APK. Removing the
        // feature must also reclaim that private cache when an installed copy is upgraded.
        if (!prefs.getBoolean(KEY_LEGACY_MODEL_REMOVED, false)) {
            val modelDir = File(context.applicationContext.noBackupFilesDir, "zenzai")
            val removed = !modelDir.exists() || modelDir.deleteRecursively()
            prefs.edit().apply {
                prefs.all.keys.filter { it.startsWith("zenzai_") }.forEach { remove(it) }
                if (removed) putBoolean(KEY_LEGACY_MODEL_REMOVED, true)
            }.apply()
        }
    }

    /** Forces a true-black panel. On OLED those pixels are switched off entirely. */
    var pureBlack: Boolean
        get() = prefs.getBoolean(KEY_PURE_BLACK, false)
        set(value) = prefs.edit().putBoolean(KEY_PURE_BLACK, value).apply()

    /** How strongly the background image shows through, 0f–1f. */
    var backgroundOpacity: Float
        get() = prefs.getFloat(KEY_BACKGROUND_OPACITY, DEFAULT_BACKGROUND_OPACITY)
        set(value) = prefs.edit().putFloat(KEY_BACKGROUND_OPACITY, value.coerceIn(0f, 1f)).apply()

    /**
     * How opaque the key faces are, multiplied into the theme's key colours.
     *
     * Opaque keys hide a background image completely — it only showed in the gaps. Slightly
     * translucent by default so the image reads through the keys while labels stay fully
     * opaque; the floor keeps the key faces visible enough to aim a ray at.
     */
    var keyOpacity: Float
        get() = coerceKeyOpacity(prefs.getFloat(KEY_KEY_OPACITY, DEFAULT_KEY_OPACITY))
        set(value) {
            prefs.edit().putFloat(KEY_KEY_OPACITY, coerceKeyOpacity(value)).apply()
            bumpRevision()
        }

    /**
     * Multiplier on the theme's key height.
     *
     * A scale rather than an absolute height so it composes with whatever theme is active instead
     * of overriding a value the theme author chose. The range stops well short of filling the
     * screen: past that the candidate strip and the editor stop sharing the display usefully.
     *
     * Defaults slightly above the theme's own height. The theme value read well in the layout
     * editor and short in the hand, and 106% is where it stopped feeling cramped without eating
     * screen. Anyone who has already moved the slider keeps what they chose — this is only the
     * value for a setting nobody has touched.
     */
    var keyHeightScale: Float
        get() = prefs.getFloat(KEY_HEIGHT_SCALE, DEFAULT_KEY_HEIGHT_SCALE)
        set(value) = prefs.edit()
            .putFloat(KEY_HEIGHT_SCALE, value.coerceIn(MIN_KEY_HEIGHT_SCALE, MAX_KEY_HEIGHT_SCALE))
            .apply()

    /**
     * Fraction of the IME window's width the keyboard panel occupies, centred.
     *
     * A phone keyboard wants the full width; a Quest panel does not. The IME window there is
     * far wider than a 12-key layout needs, so at full width the keys stretch into long bars
     * and the ray has to travel across all of it. Three quarters is the default compromise —
     * keys stay large, the panel stops dominating the view — and the margins either side are
     * transparent, so the world shows through where the keyboard is not.
     */
    var keyboardWidthScale: Float
        get() = coerceKeyboardWidthScale(
            prefs.getFloat(KEY_WIDTH_SCALE, DEFAULT_KEYBOARD_WIDTH_SCALE)
        )
        set(value) {
            prefs.edit()
                .putFloat(KEY_WIDTH_SCALE, coerceKeyboardWidthScale(value))
                .apply()
            bumpRevision()
        }

    /**
     * Flick, qwerty, or one of each. See [KeyboardStyle].
     *
     * Stored by name so adding a combination later does not invalidate what is on disk; an
     * unreadable value falls back to flick rather than leaving the user with no keyboard.
     */
    var keyboardStyle: KeyboardStyle
        get() = KeyboardStyle.of(prefs.getString(KEY_KEYBOARD_STYLE, null))
        set(value) {
            prefs.edit().putString(KEY_KEYBOARD_STYLE, value.name).apply()
            bumpRevision()
        }

    /**
     * What a flick key shows while it is held. See [FlickGuideStyle].
     *
     * Defaults to the preview: the cross of four directions covers the neighbouring keys, which is
     * where the eye is looking, and most of the time only one of the four is wanted.
     */
    var flickGuideStyle: FlickGuideStyle
        get() = FlickGuideStyle.of(prefs.getString(KEY_FLICK_GUIDE, null))
        set(value) {
            prefs.edit().putString(KEY_FLICK_GUIDE, value.name).apply()
            bumpRevision()
        }

    /**
     * Overrides [flickGuideStyle] with the full cross on the symbol plane.
     *
     * The preview answers "what will this type", which is enough on the kana plane because the four
     * directions of か are already known. The symbol plane is the opposite case: nobody remembers
     * that ※ hides on 7 or that ≦ is up from ±, and the preview only speaks once the finger is
     * already moving the right way. On by default for that reason — the plane it affects is small,
     * and it is the one place the cross earns the keys it covers.
     */
    var showAllDirectionsOnSymbolPlane: Boolean
        get() = prefs.getBoolean(KEY_SYMBOL_ALL_DIRECTIONS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SYMBOL_ALL_DIRECTIONS, value).apply()
            bumpRevision()
        }

    /**
     * Toggle (携帯/サイクル), flick, or both. See [InputMode].
     *
     * Stored by name under its own key. Installs from before the 3-choice setting only have
     * the old boolean, which [InputMode.of] migrates without changing behaviour: on was
     * cycle-plus-flick ([InputMode.BOTH], also the fresh-install default in this fork), off
     * was flick-only. The boolean is still written alongside, so downgrading to a build that
     * only knows the switch keeps the closest equivalent behaviour.
     */
    var inputMode: InputMode
        get() = InputMode.of(
            prefs.getString(KEY_INPUT_MODE, null),
            prefs.getBoolean(KEY_TOGGLE_INPUT, true),
        )
        set(value) {
            prefs.edit()
                .putString(KEY_INPUT_MODE, value.name)
                .putBoolean(KEY_TOGGLE_INPUT, value.usesToggle)
                .apply()
            bumpRevision()
        }

    /**
     * How long after the last toggle keystroke the pending character settles on its own.
     *
     * A feature phone ends the cycle by timeout: press あ five times for お, wait a beat, and
     * the next あ starts a new character instead of wrapping back to あ. Without this the cycle
     * only ends on another key, so pausing mid-word and resuming on the same key rewrites the
     * character you just chose. Zero disables the timer, leaving the cursor key as the only
     * 区切り. Only read while the input mode uses toggle.
     */
    var toggleConfirmDelayMs: Int
        get() = coerceToggleConfirmDelayMs(
            prefs.getInt(KEY_TOGGLE_CONFIRM_DELAY_MS, DEFAULT_TOGGLE_CONFIRM_DELAY_MS)
        )
        set(value) {
            prefs.edit()
                .putInt(KEY_TOGGLE_CONFIRM_DELAY_MS, coerceToggleConfirmDelayMs(value))
                .apply()
            bumpRevision()
        }

    /**
     * The keyboard background image, or null for a plain colour.
     *
     * A copy under our own files directory, not the content URI the user picked: the IME runs in a
     * process that never held the SAF grant, and the picked document can be deleted or unmounted
     * at any time. Copying makes the setting survive both.
     */
    val backgroundImage: File?
        get() = File(backgroundDir, BACKGROUND_FILE).takeIf { it.isFile }

    /** Replaces the background image with [bytes]. */
    fun setBackgroundImage(bytes: ByteArray) {
        backgroundDir.mkdirs()
        File(backgroundDir, BACKGROUND_FILE).writeBytes(bytes)
        bumpRevision()
    }

    fun clearBackgroundImage() {
        File(backgroundDir, BACKGROUND_FILE).delete()
        bumpRevision()
    }

    /**
     * Changes whenever anything here does.
     *
     * The IME compares this against the value it built its current view from, so it can rebuild
     * exactly when something moved instead of on every input session.
     */
    val revision: Int
        get() = prefs.getInt(KEY_REVISION, 0) +
            (if (pureBlack) 1 shl 16 else 0) +
            (backgroundOpacity * 100).toInt() * (1 shl 8) +
            (keyHeightScale * 100).toInt() * (1 shl 20)

    private fun bumpRevision() {
        prefs.edit().putInt(KEY_REVISION, prefs.getInt(KEY_REVISION, 0) + 1).apply()
    }

    companion object {
        /** Also the name [io.github.soichi11208.zinna.mozc.ProfileBackup] stores these under. */
        const val NAME = "ime_settings"
        private const val KEY_LEGACY_MODEL_REMOVED = "legacy_model_removed"
        private const val KEY_PURE_BLACK = "pure_black"
        private const val KEY_BACKGROUND_OPACITY = "background_opacity"
        private const val KEY_KEY_OPACITY = "key_opacity"
        private const val KEY_REVISION = "revision"
        const val BACKGROUND_DIR = "backgrounds"
        private const val BACKGROUND_FILE = "keyboard_background"
        private const val KEY_HEIGHT_SCALE = "key_height_scale"
        private const val KEY_WIDTH_SCALE = "keyboard_width_scale"
        private const val KEY_KEYBOARD_STYLE = "keyboard_style"
        private const val KEY_FLICK_GUIDE = "flick_guide_style"
        private const val KEY_SYMBOL_ALL_DIRECTIONS = "symbol_all_directions"
        private const val KEY_TOGGLE_INPUT = "toggle_input"
        private const val KEY_INPUT_MODE = "input_mode"
        private const val KEY_TOGGLE_CONFIRM_DELAY_MS = "toggle_confirm_delay_ms"

        /** Zero means the toggle cycle never settles by itself. See [toggleConfirmDelayMs]. */
        const val MIN_TOGGLE_CONFIRM_DELAY_MS = 0
        const val MAX_TOGGLE_CONFIRM_DELAY_MS = 2000
        const val DEFAULT_TOGGLE_CONFIRM_DELAY_MS = 1000

        /** Clamps a stored or slider-supplied delay into the supported range. */
        fun coerceToggleConfirmDelayMs(value: Int): Int =
            value.coerceIn(MIN_TOGGLE_CONFIRM_DELAY_MS, MAX_TOGGLE_CONFIRM_DELAY_MS)

        const val DEFAULT_BACKGROUND_OPACITY = 0.45f
        const val DEFAULT_KEY_OPACITY = 0.85f
        const val MIN_KEY_OPACITY = 0.3f
        const val MAX_KEY_OPACITY = 1.0f

        /** Clamps a stored or slider-supplied key opacity into the supported range. */
        fun coerceKeyOpacity(value: Float): Float =
            value.coerceIn(MIN_KEY_OPACITY, MAX_KEY_OPACITY)
        const val DEFAULT_KEY_HEIGHT_SCALE = 1.06f
        const val MIN_KEY_HEIGHT_SCALE = 0.7f
        const val MAX_KEY_HEIGHT_SCALE = 1.65f

        const val DEFAULT_KEYBOARD_WIDTH_SCALE = 0.75f
        const val MIN_KEYBOARD_WIDTH_SCALE = 0.5f
        const val MAX_KEYBOARD_WIDTH_SCALE = 1.0f

        /** Clamps a stored or slider-supplied width scale into the supported range. */
        fun coerceKeyboardWidthScale(value: Float): Float =
            value.coerceIn(MIN_KEYBOARD_WIDTH_SCALE, MAX_KEYBOARD_WIDTH_SCALE)
    }
}
