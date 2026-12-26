package io.github.soichi11208.zinna.settings

import android.content.Context
import android.content.SharedPreferences
import io.github.soichi11208.zinna.keyboard.FlickGuideStyle
import io.github.soichi11208.zinna.keyboard.InputMode
import io.github.soichi11208.zinna.keyboard.KeyboardAlignment
import io.github.soichi11208.zinna.keyboard.KeyboardStyle
import io.github.soichi11208.zinna.keyboard.PlaneLayout
import io.github.soichi11208.zinna.keyboard.RowAlignment
import io.github.soichi11208.zinna.keyboard.SpareSpaceMode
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
     * Fraction of the IME window's width the keyboard panel occupies, placed
     * according to [keyboardAlignment] (centred by default).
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
     * Which side of the IME window the [keyboardWidthScale] panel hugs.
     *
     * Centre is the long-standing behaviour and the default. Left/right exist for
     * one-handed reach on a wide Quest panel: at 75% width the spare quarter all
     * lands on the opposite side instead of splitting into two unusable margins.
     * Stored by name like the other enums, unreadable values fall back to centre.
     */
    var keyboardAlignment: KeyboardAlignment
        get() = KeyboardAlignment.of(prefs.getString(KEY_KEYBOARD_ALIGNMENT, null))
        set(value) {
            prefs.edit().putString(KEY_KEYBOARD_ALIGNMENT, value.name).apply()
            bumpRevision()
        }

    /**
     * Per-row placement inside the window, by row index from the top.
     *
     * Separate from [keyboardAlignment], which places the panel (candidate
     * strip and background): a row set to LEFT/CENTER/RIGHT moves on its own
     * while the strip stays put, and FOLLOW keeps the row under the panel.
     * Rows are counted as displayed, so the qwerty number row, when on, is
     * row 1 and shifts the rest down one. Stored as comma-joined names,
     * always [MAX_ROW_ALIGNMENTS] long; unreadable entries follow.
     */
    var rowAlignments: List<RowAlignment>
        get() = decodeRowAlignments(prefs.getString(KEY_ROW_ALIGNMENTS, null))
        set(value) {
            prefs.edit().putString(KEY_ROW_ALIGNMENTS, encodeRowAlignments(value)).apply()
            bumpRevision()
        }

    /**
     * What fills the spare column beside the width-scaled panel.
     *
     * Only shown when the larger margin is wide enough to hold it (see
     * sparePlacement in the keyboard package): at 100% width, or centred
     * with slivers either side, the choice simply does not appear rather
     * than squeezing the keys.
     */
    var spareSpaceMode: SpareSpaceMode
        get() = SpareSpaceMode.of(prefs.getString(KEY_SPARE_SPACE_MODE, null))
        set(value) {
            prefs.edit().putString(KEY_SPARE_SPACE_MODE, value.name).apply()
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
     * Layout family for the かな plane and the 英数 plane, chosen independently.
     *
     * Migrates from the old single [keyboardStyle] when the per-plane keys are absent:
     * FLICK meant twelve-key everywhere, QWERTY qwerty everywhere, MIXED kana twelve-key
     * with ascii qwerty. Writing also updates the legacy key when the combination has an
     * equivalent, so downgrading keeps the closest behaviour.
     */
    var kanaPlaneLayout: PlaneLayout
        get() = PlaneLayout.of(prefs.getString(KEY_KANA_PLANE, null), keyboardStyle.kanaPlane)
        set(value) = setPlaneLayouts(value, asciiPlaneLayout)

    var asciiPlaneLayout: PlaneLayout
        get() = PlaneLayout.of(prefs.getString(KEY_ASCII_PLANE, null), keyboardStyle.asciiPlane)
        set(value) = setPlaneLayouts(kanaPlaneLayout, value)

    private fun setPlaneLayouts(kana: PlaneLayout, ascii: PlaneLayout) {
        val legacy = KeyboardStyle.entries.firstOrNull {
            it.kanaPlane == kana && it.asciiPlane == ascii
        }
        prefs.edit().apply {
            putString(KEY_KANA_PLANE, kana.name)
            putString(KEY_ASCII_PLANE, ascii.name)
            if (legacy != null) putString(KEY_KEYBOARD_STYLE, legacy.name)
        }.apply()
        bumpRevision()
    }

    /** Flick direction threshold in dp; lower is more sensitive. */
    var flickThresholdDp: Float
        get() = coerceFlickThresholdDp(
            prefs.getFloat(KEY_FLICK_THRESHOLD, DEFAULT_FLICK_THRESHOLD_DP)
        )
        set(value) {
            prefs.edit().putFloat(KEY_FLICK_THRESHOLD, coerceFlickThresholdDp(value)).apply()
            bumpRevision()
        }

    /** Hold time before a long-press fires (settings key, repeat start). */
    var longPressMs: Int
        get() = coerceLongPressMs(prefs.getInt(KEY_LONG_PRESS_MS, DEFAULT_LONG_PRESS_MS))
        set(value) {
            prefs.edit().putInt(KEY_LONG_PRESS_MS, coerceLongPressMs(value)).apply()
            bumpRevision()
        }

    /** What the space / 空白 key does while composing. See [SpaceKeyBehavior]. */
    var spaceKeyBehavior: SpaceKeyBehavior
        get() = SpaceKeyBehavior.of(prefs.getString(KEY_SPACE_BEHAVIOR, null))
        set(value) {
            prefs.edit().putString(KEY_SPACE_BEHAVIOR, value.name).apply()
            bumpRevision()
        }

    /** Candidate strip height as a multiple of the key height. */
    var candidateStripHeightScale: Float
        get() = coerceCandidateStripHeightScale(
            prefs.getFloat(KEY_CANDIDATE_HEIGHT, DEFAULT_CANDIDATE_STRIP_HEIGHT_SCALE)
        )
        set(value) {
            prefs.edit()
                .putFloat(KEY_CANDIDATE_HEIGHT, coerceCandidateStripHeightScale(value))
                .apply()
            bumpRevision()
        }

    /** Whether mozc learns from conversions (history learning + history suggest). */
    var learningEnabled: Boolean
        get() = prefs.getBoolean(KEY_LEARNING, true)
        set(value) {
            prefs.edit().putBoolean(KEY_LEARNING, value).apply()
            bumpRevision()
        }

    /** Gap between held-key repeats (backspace, cursor), in ms; lower is faster. */
    var repeatIntervalMs: Int
        get() = coerceRepeatIntervalMs(
            prefs.getInt(KEY_REPEAT_INTERVAL_MS, DEFAULT_REPEAT_INTERVAL_MS)
        )
        set(value) {
            prefs.edit().putInt(KEY_REPEAT_INTERVAL_MS, coerceRepeatIntervalMs(value)).apply()
            bumpRevision()
        }

    /** Capitalise the first letter of a sentence on the ascii qwerty plane. */
    var autoCapitalize: Boolean
        get() = prefs.getBoolean(KEY_AUTO_CAPITALIZE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_CAPITALIZE, value).apply()
            bumpRevision()
        }

    /** Keypress click sound, played through the system sound effects. */
    var keySoundEnabled: Boolean
        get() = prefs.getBoolean(KEY_KEY_SOUND, false)
        set(value) {
            prefs.edit().putBoolean(KEY_KEY_SOUND, value).apply()
            bumpRevision()
        }

    var keySoundVolume: Float
        get() = prefs.getFloat(KEY_KEY_SOUND_VOLUME, DEFAULT_KEY_SOUND_VOLUME).coerceIn(0f, 1f)
        set(value) {
            prefs.edit().putFloat(KEY_KEY_SOUND_VOLUME, value.coerceIn(0f, 1f)).apply()
            bumpRevision()
        }

    /** Drop a trailing ？/? from voice results (Quest's recognizer adds it spuriously). */
    var stripVoiceQuestionMark: Boolean
        get() = prefs.getBoolean(KEY_STRIP_VOICE_QUESTION, true)
        set(value) {
            prefs.edit().putBoolean(KEY_STRIP_VOICE_QUESTION, value).apply()
            bumpRevision()
        }

    /** Show a 1-0 number row above the qwerty planes. */
    var qwertyNumberRow: Boolean
        get() = prefs.getBoolean(KEY_QWERTY_NUMBER_ROW, false)
        set(value) {
            prefs.edit().putBoolean(KEY_QWERTY_NUMBER_ROW, value).apply()
            bumpRevision()
        }

    /**
     * Gboard-style sentence spacing on the ascii planes (qwerty and 12-key).
     *
     * Two behaviours share the one switch, as they do in Gboard: pressing space
     * twice right after a word replaces the pair with ". ", and typing sentence
     * punctuation (. , ! ? : ;) appends a space after it. Off by default — both
     * rewrite what was typed, which is only welcome when asked for. The kana
     * planes never see it; Japanese punctuation takes no following space.
     */
    var doubleSpacePeriod: Boolean
        get() = prefs.getBoolean(KEY_DOUBLE_SPACE_PERIOD, false)
        set(value) {
            prefs.edit().putBoolean(KEY_DOUBLE_SPACE_PERIOD, value).apply()
            bumpRevision()
        }

    /**
     * Show the long-press symbol as a small sub-label on qwerty letter keys.
     *
     * Display only: turning it off hides the hint, the long-press itself keeps
     * typing the symbol. On by default because an invisible long-press is one
     * nobody finds.
     */
    var showQwertyLongPressHints: Boolean
        get() = prefs.getBoolean(KEY_QWERTY_LONG_PRESS_HINTS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_QWERTY_LONG_PRESS_HINTS, value).apply()
            bumpRevision()
        }

    /**
     * Text shortcuts: a short reading that offers a canned phrase as a candidate.
     *
     * Kept here rather than in the mozc user dictionary on purpose. The
     * dictionary feeds conversion (reading → word, with part of speech and
     * learning); a shortcut is a plain expansion the service injects into the
     * candidate strip itself, so it can hold newlines and punctuation the
     * dictionary would mangle, and it never teaches mozc anything. Stored in
     * this preferences file, so profile backup carries it along for free.
     * See [encodeTextShortcuts] for the on-disk form.
     */
    var textShortcuts: List<TextShortcut>
        get() = decodeTextShortcuts(prefs.getString(KEY_TEXT_SHORTCUTS, null))
        set(value) {
            prefs.edit().putString(KEY_TEXT_SHORTCUTS, encodeTextShortcuts(value)).apply()
            bumpRevision()
        }

    /** Toolbar item ids shown on the idle strip, in order. See ToolbarItems in the service. */
    var toolbarItems: List<String>
        get() = prefs.getString(KEY_TOOLBAR_ITEMS, null)
            ?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?: DEFAULT_TOOLBAR_ITEMS
        set(value) {
            prefs.edit().putString(KEY_TOOLBAR_ITEMS, value.joinToString(",")).apply()
            bumpRevision()
        }

    /** Which speech recognition service voice input binds. See [VoiceProvider]. */
    var voiceProvider: VoiceProvider
        get() = VoiceProvider.of(prefs.getString(KEY_VOICE_PROVIDER, null))
        set(value) {
            prefs.edit().putString(KEY_VOICE_PROVIDER, value.name).apply()
            bumpRevision()
        }

    /**
     * Whether the keyboard is folded away to just the strip.
     *
     * Gboard's logic, extended: dictation starts with the keyboard up unless
     * the user folded it away last time, and once folded it stays folded —
     * after voice input ends and across keyboard close/reopen — until the
     * expand button is tapped. So this is the remembered state, not a fixed
     * preference; the voice bar's expand/collapse button writes it.
     */
    var voiceMinimized: Boolean
        get() = prefs.getBoolean(KEY_VOICE_MINIMIZED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_VOICE_MINIMIZED, value).apply()
            bumpRevision()
        }

    /** Pop the newest clipping up on the strip for a one-tap paste. */
    var clipboardPopup: Boolean
        get() = prefs.getBoolean(KEY_CLIPBOARD_POPUP, true)
        set(value) {
            prefs.edit().putBoolean(KEY_CLIPBOARD_POPUP, value).apply()
            bumpRevision()
        }

    /**
     * Emoji picked from the emoji panel, most recent first.
     *
     * Stored newline-joined: an emoji can contain ZWJ sequences and variation selectors,
     * but never a newline, so no escaping is needed. This is panel data rather than a
     * view setting, yet recording still bumps the revision like every other write here;
     * the service notes the new revision so picking an emoji does not rebuild the view.
     */
    val recentEmojis: List<String>
        get() = prefs.getString(KEY_RECENT_EMOJIS, null)
            ?.split("\n")?.filter { it.isNotEmpty() }?.distinct()
            ?.take(MAX_RECENT_EMOJIS)
            ?: emptyList()

    /** Moves [emoji] to the front of [recentEmojis], dropping the oldest past the cap. */
    fun recordRecentEmoji(emoji: String) {
        if (emoji.isBlank()) return
        prefs.edit()
            .putString(KEY_RECENT_EMOJIS, updatedRecentEmojis(recentEmojis, emoji).joinToString("\n"))
            .apply()
        bumpRevision()
    }

    /** Vibration strength 0-100; 0 turns key vibration off. */
    var hapticStrength: Int
        get() = prefs.getInt(KEY_HAPTIC_STRENGTH, DEFAULT_HAPTIC_STRENGTH).coerceIn(0, 100)
        set(value) {
            prefs.edit().putInt(KEY_HAPTIC_STRENGTH, value.coerceIn(0, 100)).apply()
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

    /**
     * Registers [listener] for any change to these settings.
     *
     * The IME service uses this to rebuild its view the moment a setting moves
     * (the settings screen's live preview), instead of waiting for the next
     * input session. SharedPreferences keeps only a weak reference to the
     * listener, so the caller must hold it for as long as it wants callbacks.
     */
    fun addChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun removeChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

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
        private const val KEY_KANA_PLANE = "kana_plane_layout"
        private const val KEY_ASCII_PLANE = "ascii_plane_layout"
        private const val KEY_FLICK_THRESHOLD = "flick_threshold_dp"
        private const val KEY_LONG_PRESS_MS = "long_press_ms"
        private const val KEY_SPACE_BEHAVIOR = "space_key_behavior"
        private const val KEY_CANDIDATE_HEIGHT = "candidate_strip_height_scale"
        private const val KEY_LEARNING = "learning_enabled"
        private const val KEY_REPEAT_INTERVAL_MS = "repeat_interval_ms"
        private const val KEY_AUTO_CAPITALIZE = "auto_capitalize"
        private const val KEY_KEY_SOUND = "key_sound_enabled"
        private const val KEY_KEY_SOUND_VOLUME = "key_sound_volume"
        private const val KEY_HAPTIC_STRENGTH = "haptic_strength"
        private const val KEY_STRIP_VOICE_QUESTION = "strip_voice_question"
        private const val KEY_QWERTY_NUMBER_ROW = "qwerty_number_row"
        private const val KEY_DOUBLE_SPACE_PERIOD = "double_space_period"
        private const val KEY_QWERTY_LONG_PRESS_HINTS = "qwerty_long_press_hints"
        private const val KEY_TEXT_SHORTCUTS = "text_shortcuts"
        private const val KEY_KEYBOARD_ALIGNMENT = "keyboard_alignment"
        private const val KEY_ROW_ALIGNMENTS = "row_alignments"
        private const val KEY_SPARE_SPACE_MODE = "spare_space_mode"

        /** Rows the settings screen offers placement for (number row + 4). */
        const val MAX_ROW_ALIGNMENTS = 5

        /** [value] normalised to [MAX_ROW_ALIGNMENTS] comma-joined names. */
        fun encodeRowAlignments(value: List<RowAlignment>): String =
            (value + List(MAX_ROW_ALIGNMENTS) { RowAlignment.FOLLOW })
                .take(MAX_ROW_ALIGNMENTS).joinToString(",") { it.name }

        /** Stored row placements; anything unreadable or missing follows. */
        fun decodeRowAlignments(stored: String?): List<RowAlignment> {
            val names = stored?.split(",") ?: emptyList()
            return List(MAX_ROW_ALIGNMENTS) { RowAlignment.of(names.getOrNull(it)?.trim()) }
        }
        private const val KEY_TOOLBAR_ITEMS = "toolbar_items"
        private const val KEY_CLIPBOARD_POPUP = "clipboard_popup"
        private const val KEY_VOICE_PROVIDER = "voice_provider"
        private const val KEY_VOICE_MINIMIZED = "voice_minimized"
        private const val KEY_RECENT_EMOJIS = "recent_emojis"
        val DEFAULT_TOOLBAR_ITEMS = listOf("clipboard", "undo", "settings", "symbols")

        /** How many picked emoji the panel's 最近 tab remembers. */
        const val MAX_RECENT_EMOJIS = 32

        /**
         * [current] with [emoji] moved to the front, capped at [limit].
         *
         * Pure so the ordering rules can be tested without SharedPreferences.
         */
        fun updatedRecentEmojis(
            current: List<String>,
            emoji: String,
            limit: Int = MAX_RECENT_EMOJIS,
        ): List<String> {
            val kept = current.filter { it.isNotBlank() && it != emoji }
            val updated = if (emoji.isBlank()) kept else listOf(emoji) + kept
            return updated.distinct().take(limit.coerceAtLeast(0))
        }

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

        const val DEFAULT_FLICK_THRESHOLD_DP = 24f
        const val MIN_FLICK_THRESHOLD_DP = 10f
        const val MAX_FLICK_THRESHOLD_DP = 48f
        fun coerceFlickThresholdDp(value: Float): Float =
            value.coerceIn(MIN_FLICK_THRESHOLD_DP, MAX_FLICK_THRESHOLD_DP)

        const val DEFAULT_LONG_PRESS_MS = 500
        const val MIN_LONG_PRESS_MS = 200
        const val MAX_LONG_PRESS_MS = 1000
        fun coerceLongPressMs(value: Int): Int =
            value.coerceIn(MIN_LONG_PRESS_MS, MAX_LONG_PRESS_MS)

        const val DEFAULT_CANDIDATE_STRIP_HEIGHT_SCALE = 1.0f
        const val MIN_CANDIDATE_STRIP_HEIGHT_SCALE = 0.6f
        const val MAX_CANDIDATE_STRIP_HEIGHT_SCALE = 1.6f
        fun coerceCandidateStripHeightScale(value: Float): Float =
            value.coerceIn(MIN_CANDIDATE_STRIP_HEIGHT_SCALE, MAX_CANDIDATE_STRIP_HEIGHT_SCALE)

        const val DEFAULT_REPEAT_INTERVAL_MS = 70
        const val MIN_REPEAT_INTERVAL_MS = 30
        const val MAX_REPEAT_INTERVAL_MS = 200
        fun coerceRepeatIntervalMs(value: Int): Int =
            value.coerceIn(MIN_REPEAT_INTERVAL_MS, MAX_REPEAT_INTERVAL_MS)

        const val DEFAULT_KEY_SOUND_VOLUME = 0.5f
        const val DEFAULT_HAPTIC_STRENGTH = 50
    }
}

/** What the space key does while a composition is in progress. */
enum class SpaceKeyBehavior {
    /** Convert the composition (the long-standing behaviour). */
    CONVERT,

    /** Always insert a space, committing any composition first. */
    SPACE;

    companion object {
        fun of(name: String?): SpaceKeyBehavior =
            entries.firstOrNull { it.name == name } ?: CONVERT
    }
}

/** Speech recognition service voice input binds. */
enum class VoiceProvider {
    /** The platform default — on Quest, Meta's system ASR. */
    DEFAULT,

    /** Hatch's recognition service, explicitly bound by component. */
    HATCH;

    companion object {
        fun of(name: String?): VoiceProvider =
            entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}
