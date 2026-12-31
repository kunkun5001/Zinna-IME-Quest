package io.github.soichi11208.zinna.settings

import android.content.Context
import android.content.SharedPreferences
import io.github.soichi11208.zinna.keyboard.FlickGuideStyle
import io.github.soichi11208.zinna.keyboard.InputMode
import io.github.soichi11208.zinna.keyboard.KeyboardAlignment
import io.github.soichi11208.zinna.keyboard.KeyboardPlacement
import io.github.soichi11208.zinna.keyboard.KeyboardStyle
import io.github.soichi11208.zinna.keyboard.PlaneLayout
import io.github.soichi11208.zinna.keyboard.SpaceSlideMode
import io.github.soichi11208.zinna.keyboard.SpareSpaceMode
import io.github.soichi11208.zinna.keyboard.SymbolPlaneLayout
import io.github.soichi11208.zinna.theme.CustomTheme
import io.github.soichi11208.zinna.theme.CustomThemeStore
import io.github.soichi11208.zinna.theme.KeyboardTheme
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

    private val customThemeStore = CustomThemeStore(
        File(context.applicationContext.filesDir, CUSTOM_THEMES_DIR)
    )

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
        set(value) {
            prefs.edit().putBoolean(KEY_PURE_BLACK, value).apply()
            syncActiveCustomTheme { it.copy(pureBlack = value) }
        }

    /** How strongly the background image shows through, 0f–1f. */
    var backgroundOpacity: Float
        get() = prefs.getFloat(KEY_BACKGROUND_OPACITY, DEFAULT_BACKGROUND_OPACITY)
        set(value) {
            val coerced = value.coerceIn(0f, 1f)
            prefs.edit().putFloat(KEY_BACKGROUND_OPACITY, coerced).apply()
            syncActiveCustomTheme { it.copy(backgroundOpacity = coerced) }
        }

    /**
     * How opaque the key faces are, multiplied into the theme's key colours.
     *
     * Opaque keys hide a background image completely — it only showed in the gaps. Slightly
     * translucent by default so the image reads through the keys while labels stay fully
     * opaque. The range runs to fully transparent (0): labels alone mark the keys, for a
     * background image that should show through untouched.
     */
    var keyOpacity: Float
        get() = coerceKeyOpacity(prefs.getFloat(KEY_KEY_OPACITY, DEFAULT_KEY_OPACITY))
        set(value) {
            val coerced = coerceKeyOpacity(value)
            prefs.edit().putFloat(KEY_KEY_OPACITY, coerced).apply()
            syncActiveCustomTheme { it.copy(keyOpacity = coerced) }
            bumpRevision()
        }

    /**
     * How opaque the candidate / voice strip's background band is.
     *
     * Independent of [keyOpacity] on purpose: keys can go fully
     * transparent over a background image while the strip keeps a
     * surface of its own for candidates and the voice bar, or the
     * other way round. Only the band follows this — toolbar chips
     * keep wearing key faces, so they still fade with the keys.
     */
    var candidateStripOpacity: Float
        get() = coerceCandidateStripOpacity(
            prefs.getFloat(KEY_CANDIDATE_STRIP_OPACITY, DEFAULT_CANDIDATE_STRIP_OPACITY)
        )
        set(value) {
            val coerced = coerceCandidateStripOpacity(value)
            prefs.edit()
                .putFloat(KEY_CANDIDATE_STRIP_OPACITY, coerced)
                .apply()
            syncActiveCustomTheme { it.copy(candidateStripOpacity = coerced) }
            bumpRevision()
        }

    /**
     * Hover / tap animation on the keys (ray highlight, press
     * shrink, tap pulse). On by default: at ray distance, with key
     * faces possibly transparent, it is the only sign a press
     * landed. Off restores the plain pressed-colour change.
     */
    var keyAnimationEnabled: Boolean
        get() = prefs.getBoolean(KEY_KEY_ANIMATION, true)
        set(value) {
            prefs.edit().putBoolean(KEY_KEY_ANIMATION, value).apply()
            bumpRevision()
        }

    /**
     * Where the keyboard panel sits: parked left/right at a fixed width, or
     * full width. Replaces the old width-scale slider + alignment pair;
     * installs that only have those migrate via [KeyboardPlacement.migrate],
     * and writing also updates the legacy keys so downgrading keeps the
     * closest equivalent. Key height is likewise fixed
     * ([FIXED_KEY_HEIGHT_SCALE]) rather than a slider — on Quest the tall
     * end is what stays readable through the ray, and the slider only
     * traded that away.
     */
    var keyboardPlacement: KeyboardPlacement
        get() = KeyboardPlacement.of(prefs.getString(KEY_KEYBOARD_PLACEMENT, null))
            ?: KeyboardPlacement.migrate(
                KeyboardAlignment.of(prefs.getString(KEY_KEYBOARD_ALIGNMENT, null)),
                prefs.getFloat(
                    KEY_WIDTH_SCALE,
                    KeyboardPlacement.ALIGNED_WIDTH_FRACTION,
                ),
            )
        set(value) {
            prefs.edit()
                .putString(KEY_KEYBOARD_PLACEMENT, value.name)
                .putString(KEY_KEYBOARD_ALIGNMENT, value.alignment.name)
                .putFloat(KEY_WIDTH_SCALE, value.widthFraction)
                .apply()
            bumpRevision()
        }

    /**
     * What fills the spare column beside a side-parked panel.
     *
     * Only shown beside a side-parked panel (see sparePlacement in the
     * keyboard package): in the full-width placement there is no margin,
     * so the choice simply does not appear rather than squeezing the keys.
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

    /**
     * Candidate strip height as a multiple of the key height. Fixed at
     * 75% by design (the slider was removed); any previously stored
     * value is ignored.
     */
    val candidateStripHeightScale: Float
        get() = DEFAULT_CANDIDATE_STRIP_HEIGHT_SCALE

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

    /**
     * Always insert a half-width space from the space key (Gboard's 半角スペース).
     *
     * Kana planes normally type a full-width space; with this on the space
     * that lands is half-width on every plane. Conversion is untouched:
     * while composing in CONVERT behaviour the press still converts, and
     * only a press that actually inserts a space is forced half-width.
     */
    var halfWidthSpaceAlways: Boolean
        get() = prefs.getBoolean(KEY_HALF_WIDTH_SPACE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_HALF_WIDTH_SPACE, value).apply()
            bumpRevision()
        }

    /**
     * Three-state keyboard （かな／英数／数字）: the 数字 / ?123 key opens a
     * dedicated number plane instead of the symbol plane. Symbols stay one
     * more tap away from the number plane. On by default in this fork —
     * the number plane is the third state the layout switch keys cycle
     * through, and turning it off restores the old symbol-plane target.
     */
    var threeStateKeyboard: Boolean
        get() = prefs.getBoolean(KEY_THREE_STATE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_THREE_STATE, value).apply()
            bumpRevision()
        }

    /**
     * What sliding sideways on the space key does: switch language
     * (Samsung, switch keys disappear) or move the caret (Gboard,
     * switch keys stay). See [SpaceSlideMode]; cursor is the default
     * because it leaves the layout untouched.
     */
    var spaceSlideMode: SpaceSlideMode
        get() = SpaceSlideMode.of(prefs.getString(KEY_SPACE_SLIDE_MODE, null))
        set(value) {
            prefs.edit().putString(KEY_SPACE_SLIDE_MODE, value.name).apply()
            bumpRevision()
        }

    /**
     * Layout family for the symbol/number planes, independent of the
     * kana/alphabet planes. See [SymbolPlaneLayout]; FOLLOW (the
     * historical behaviour) is the default.
     */
    var symbolPlaneLayout: SymbolPlaneLayout
        get() = SymbolPlaneLayout.of(prefs.getString(KEY_SYMBOL_PLANE_LAYOUT, null))
        set(value) {
            prefs.edit().putString(KEY_SYMBOL_PLANE_LAYOUT, value.name).apply()
            bumpRevision()
        }

    /** Key label size multiplier on the theme's label size. */
    var keyLabelFontScale: Float
        get() = coerceKeyLabelFontScale(
            prefs.getFloat(KEY_KEY_LABEL_FONT_SCALE, DEFAULT_KEY_LABEL_FONT_SCALE)
        )
        set(value) {
            prefs.edit()
                .putFloat(KEY_KEY_LABEL_FONT_SCALE, coerceKeyLabelFontScale(value))
                .apply()
            bumpRevision()
        }

    /** Emoji panel glyph size multiplier; the grid thins out as it grows. */
    var emojiSizeScale: Float
        get() = coerceEmojiSizeScale(
            prefs.getFloat(KEY_EMOJI_SIZE_SCALE, DEFAULT_EMOJI_SIZE_SCALE)
        )
        set(value) {
            prefs.edit().putFloat(KEY_EMOJI_SIZE_SCALE, coerceEmojiSizeScale(value)).apply()
            bumpRevision()
        }

    /**
     * Show the comma / period keys on the qwerty planes (Gboard's toggle).
     *
     * Off removes , . (and 、 。 on kana qwerty) from the bottom row and
     * the space key takes the room. The 12-key planes keep theirs — there
     * the punctuation lives on flick directions, not on keys of its own.
     */
    var showCommaPeriodKeys: Boolean
        get() = prefs.getBoolean(KEY_COMMA_PERIOD_KEYS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_COMMA_PERIOD_KEYS, value).apply()
            bumpRevision()
        }

    /**
     * Independent input field at the very top of the keyboard.
     *
     * On a Quest panel, looking at the keys means not looking at the app,
     * so the text being composed (and what precedes it) is mirrored above
     * the candidate strip. Its height comes out of the key area under the
     * total-height cap, so turning it on does not grow the window.
     */
    var showInputPreview: Boolean
        get() = prefs.getBoolean(KEY_INPUT_PREVIEW, true)
        set(value) {
            prefs.edit().putBoolean(KEY_INPUT_PREVIEW, value).apply()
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

    /**
     * Toolbar item ids shown in the idle strip's left/centre row, in
     * order. See ToolbarItems in the service. The strip also has an
     * independent right-hand area ([toolbarRightItems]); an item lives
     * in exactly one of the left row, the right area, or the ☰ menu.
     * Voice is an ordinary item in this scheme — it merely happens to
     * start out in the right area (see [migrateToolbarLists]).
     */
    var toolbarItems: List<String>
        get() {
            ensureToolbarListsMigrated()
            return decodeToolbarIds(prefs.getString(KEY_TOOLBAR_ITEMS, null))
        }
        set(value) {
            ensureToolbarListsMigrated()
            prefs.edit()
                .putString(KEY_TOOLBAR_ITEMS, value.distinct().joinToString(","))
                .apply()
            bumpRevision()
        }

    /**
     * Toolbar item ids shown in the strip's independent right-hand
     * area, in order; the last one is the rightmost thing on the
     * strip. Any item may live there, not just voice.
     */
    var toolbarRightItems: List<String>
        get() {
            ensureToolbarListsMigrated()
            return decodeToolbarIds(prefs.getString(KEY_TOOLBAR_RIGHT_ITEMS, null))
        }
        set(value) {
            ensureToolbarListsMigrated()
            prefs.edit()
                .putString(
                    KEY_TOOLBAR_RIGHT_ITEMS, value.distinct().joinToString(","),
                )
                .apply()
            bumpRevision()
        }

    /**
     * Writes both toolbar lists at once, for a drag that moves an item
     * between them: two separate writes would pass through a state
     * where the item is in both lists (or neither) and the settings
     * listener could rebuild from it. The lists are kept disjoint —
     * the right area wins a duplicate.
     */
    fun setToolbarLists(left: List<String>, right: List<String>) {
        ensureToolbarListsMigrated()
        val rightIds = right.distinct()
        val leftIds = left.distinct().filter { it !in rightIds }
        prefs.edit()
            .putString(KEY_TOOLBAR_ITEMS, leftIds.joinToString(","))
            .putString(KEY_TOOLBAR_RIGHT_ITEMS, rightIds.joinToString(","))
            .apply()
        bumpRevision()
    }

    private fun decodeToolbarIds(stored: String?): List<String> =
        migrateToolbarItemIds(
            stored?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
                ?: emptyList(),
        )

    /**
     * One-time split of the old single toolbar list into left + right.
     *
     * Runs lazily on first read rather than in init so constructing
     * settings stays read-only for the common case. The migration
     * write deliberately does not bump the revision (the old voice
     * migration did not either): it is first read while the input
     * view is being built, and a bump would make the change listener
     * rebuild the view it is in the middle of building.
     */
    private fun ensureToolbarListsMigrated() {
        if (prefs.contains(KEY_TOOLBAR_RIGHT_ITEMS)) return
        val savedLeft = prefs.getString(KEY_TOOLBAR_ITEMS, null)
            ?.let { decodeToolbarIds(it) }
        val (left, right) = migrateToolbarLists(
            savedLeft,
            prefs.getBoolean(KEY_TOOLBAR_VOICE_MIGRATED, false),
        )
        prefs.edit()
            .putString(KEY_TOOLBAR_ITEMS, left.joinToString(","))
            .putString(KEY_TOOLBAR_RIGHT_ITEMS, right.joinToString(","))
            .putBoolean(KEY_TOOLBAR_VOICE_MIGRATED, true)
            .apply()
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
        activeCustomTheme()?.let { customThemeStore.setBackgroundImage(it.id, bytes) }
        bumpRevision()
    }

    fun clearBackgroundImage() {
        File(backgroundDir, BACKGROUND_FILE).delete()
        activeCustomTheme()?.let { customThemeStore.clearBackgroundImage(it.id) }
        bumpRevision()
    }

    // ---- Custom themes -------------------------------------------------
    //
    // A custom theme is the whole look in one record: colours,
    // wallpaper, opacities (see CustomTheme). The live values above
    // (keyOpacity, backgroundImage, ...) remain what the IME actually
    // reads; applying a theme writes them all at once, and editing
    // any of them while a custom theme is active writes through into
    // that theme's record, so the saved theme always matches what is
    // on screen. Presets (Light / Dark) are not records — selecting
    // one just resets the live values and remembers the choice, and
    // editing from there diverges until it is saved as a custom theme.

    /** Active theme id: a custom theme id, a preset id, or null pre-migration. */
    val activeThemeId: String?
        get() = when (val stored = prefs.getString(KEY_ACTIVE_THEME, null)) {
            // The dark preset used to be called Nebia; a stored
            // selection of it is the same look under its new name.
            LEGACY_PRESET_NEBIA_ID -> PRESET_DARK_ID
            else -> stored
        }

    fun customThemes(): List<CustomTheme> = customThemeStore.list()

    fun activeCustomTheme(): CustomTheme? =
        activeThemeId?.takeIf { it.startsWith(CUSTOM_THEME_ID_PREFIX) }
            ?.let { customThemeStore.load(it) }

    /** Colours currently in force, for snapshotting or editing. */
    fun currentKeyboardTheme(fallback: KeyboardTheme): KeyboardTheme =
        activeCustomTheme()?.theme
            ?: when (activeThemeId) {
                PRESET_DARK_ID -> KeyboardTheme.Dark
                PRESET_LIGHT_ID -> KeyboardTheme.Light
                else -> fallback
            }

    /**
     * First-run migration: the look already on screen (colours from
     * [baseTheme], wallpaper, opacities) becomes a custom theme and
     * stays active, so upgrading changes nothing visually and the
     * current look is preserved as an editable, duplicable record.
     */
    fun ensureCustomThemeMigrated(baseTheme: KeyboardTheme) {
        if (prefs.getBoolean(KEY_CUSTOM_THEMES_MIGRATED, false)) return
        prefs.edit().putBoolean(KEY_CUSTOM_THEMES_MIGRATED, true).apply()
        if (customThemeStore.list().isNotEmpty()) return
        val migrated = snapshotCurrentTheme("マイテーマ", baseTheme)
        customThemeStore.save(migrated)
        backgroundImage?.let {
            customThemeStore.setBackgroundImage(migrated.id, it.readBytes())
        }
        // No revision bump: the values are the ones already on
        // screen, and migration can run mid input-view build.
        applyCustomTheme(migrated, bumpRevision = false)
    }

    /** Saves the current look as a new custom theme (not applied). */
    fun createCustomThemeFromCurrent(name: String, baseTheme: KeyboardTheme): CustomTheme {
        val created = snapshotCurrentTheme(name, baseTheme)
        customThemeStore.save(created)
        backgroundImage?.let {
            customThemeStore.setBackgroundImage(created.id, it.readBytes())
        }
        return created
    }

    private fun snapshotCurrentTheme(name: String, baseTheme: KeyboardTheme): CustomTheme {
        val now = System.currentTimeMillis()
        return CustomTheme(
            id = CustomThemeStore.newId(now, (now % 100000).toInt()),
            name = name,
            theme = currentKeyboardTheme(baseTheme).copy(id = "custom", label = name),
            keyOpacity = keyOpacity,
            candidateStripOpacity = candidateStripOpacity,
            backgroundOpacity = backgroundOpacity,
            pureBlack = pureBlack,
            createdAtMs = now,
        )
    }

    /** Applies [theme] wholesale: colours, wallpaper and opacities together. */
    fun applyCustomTheme(theme: CustomTheme, bumpRevision: Boolean = true) {
        val stored = customThemeStore.load(theme.id) ?: theme
        prefs.edit()
            .putString(KEY_ACTIVE_THEME, stored.id)
            .putFloat(KEY_KEY_OPACITY, stored.keyOpacity)
            .putFloat(KEY_CANDIDATE_STRIP_OPACITY, stored.candidateStripOpacity)
            .putFloat(KEY_BACKGROUND_OPACITY, stored.backgroundOpacity)
            .putBoolean(KEY_PURE_BLACK, stored.pureBlack)
            .apply()
        val image = customThemeStore.backgroundImage(stored.id)
        if (image != null) {
            backgroundDir.mkdirs()
            File(backgroundDir, BACKGROUND_FILE).writeBytes(image.readBytes())
        } else {
            File(backgroundDir, BACKGROUND_FILE).delete()
        }
        if (bumpRevision) bumpRevision()
    }

    /** Applies a bundled preset, resetting opacities and wallpaper. */
    fun applyPresetTheme(presetId: String) {
        val normalized =
            if (presetId == LEGACY_PRESET_NEBIA_ID) PRESET_DARK_ID else presetId
        prefs.edit()
            .putString(KEY_ACTIVE_THEME, normalized)
            .putFloat(KEY_KEY_OPACITY, DEFAULT_KEY_OPACITY)
            .putFloat(KEY_CANDIDATE_STRIP_OPACITY, DEFAULT_CANDIDATE_STRIP_OPACITY)
            .putFloat(KEY_BACKGROUND_OPACITY, DEFAULT_BACKGROUND_OPACITY)
            // The dark preset is pure black by definition.
            .putBoolean(KEY_PURE_BLACK, normalized == PRESET_DARK_ID)
            .apply()
        File(backgroundDir, BACKGROUND_FILE).delete()
        bumpRevision()
    }

    /** Saves a preset as an editable custom theme (not applied). */
    fun createCustomThemeFromPreset(presetId: String): CustomTheme {
        val preset = if (presetId == PRESET_LIGHT_ID) {
            KeyboardTheme.Light
        } else {
            KeyboardTheme.Dark
        }
        val now = System.currentTimeMillis()
        val created = CustomTheme(
            id = CustomThemeStore.newId(now, (now % 100000).toInt() + 2),
            name = preset.label + " カスタム",
            theme = preset.copy(id = "custom", label = preset.label + " カスタム"),
            keyOpacity = DEFAULT_KEY_OPACITY,
            candidateStripOpacity = DEFAULT_CANDIDATE_STRIP_OPACITY,
            backgroundOpacity = DEFAULT_BACKGROUND_OPACITY,
            pureBlack = presetId != PRESET_LIGHT_ID,
            createdAtMs = now,
        )
        customThemeStore.save(created)
        return created
    }

    fun duplicateCustomTheme(source: CustomTheme): CustomTheme {
        val now = System.currentTimeMillis()
        return customThemeStore.duplicate(
            source,
            CustomThemeStore.newId(now, (now % 100000).toInt() + 1),
            source.name + " のコピー",
            now,
        )
    }

    fun renameCustomTheme(id: String, name: String) {
        updateCustomTheme(id) { it.copy(name = name.ifBlank { it.name }) }
    }

    /** Edits a theme record; editing the active one rebuilds the IME. */
    fun updateCustomTheme(id: String, transform: (CustomTheme) -> CustomTheme) {
        val current = customThemeStore.load(id) ?: return
        customThemeStore.save(transform(current))
        if (activeThemeId == id) bumpRevision()
    }

    fun deleteCustomTheme(id: String) {
        val wasActive = activeThemeId == id
        customThemeStore.delete(id)
        if (wasActive) applyPresetTheme(PRESET_DARK_ID)
    }

    fun customThemeBackground(id: String): File? =
        customThemeStore.backgroundImage(id)

    private fun syncActiveCustomTheme(transform: (CustomTheme) -> CustomTheme) {
        val active = activeCustomTheme() ?: return
        customThemeStore.save(transform(active))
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
            (backgroundOpacity * 100).toInt() * (1 shl 8)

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
        private const val KEY_CANDIDATE_STRIP_OPACITY = "candidate_strip_opacity"
        private const val KEY_KEY_ANIMATION = "key_animation_enabled"
        private const val KEY_REVISION = "revision"
        const val BACKGROUND_DIR = "backgrounds"
        const val CUSTOM_THEMES_DIR = "custom_themes"
        const val CUSTOM_THEME_ID_PREFIX = "custom-"
        const val PRESET_DARK_ID = "preset_dark"
        const val PRESET_LIGHT_ID = "preset_light"
        private const val LEGACY_PRESET_NEBIA_ID = "preset_nebia"
        private const val KEY_ACTIVE_THEME = "active_theme_id"
        private const val KEY_CUSTOM_THEMES_MIGRATED = "custom_themes_migrated"
        private const val BACKGROUND_FILE = "keyboard_background"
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
        private const val KEY_HALF_WIDTH_SPACE = "half_width_space_always"
        private const val KEY_THREE_STATE = "three_state_keyboard"
        private const val KEY_SPACE_SLIDE_MODE = "space_slide_mode"
        private const val KEY_SYMBOL_PLANE_LAYOUT = "symbol_plane_layout"
        private const val KEY_KEY_LABEL_FONT_SCALE = "key_label_font_scale"
        private const val KEY_EMOJI_SIZE_SCALE = "emoji_size_scale"
        private const val KEY_COMMA_PERIOD_KEYS = "comma_period_keys"
        private const val KEY_INPUT_PREVIEW = "input_preview"
        private const val KEY_TEXT_SHORTCUTS = "text_shortcuts"
        private const val KEY_KEYBOARD_ALIGNMENT = "keyboard_alignment"
        private const val KEY_KEYBOARD_PLACEMENT = "keyboard_placement"
        private const val KEY_SPARE_SPACE_MODE = "spare_space_mode"

        private const val KEY_TOOLBAR_ITEMS = "toolbar_items"
        private const val KEY_TOOLBAR_RIGHT_ITEMS = "toolbar_right_items"
        private const val KEY_TOOLBAR_VOICE_MIGRATED = "toolbar_voice_migrated"
        private const val KEY_CLIPBOARD_POPUP = "clipboard_popup"
        private const val KEY_VOICE_PROVIDER = "voice_provider"
        private const val KEY_VOICE_MINIMIZED = "voice_minimized"
        private const val KEY_RECENT_EMOJIS = "recent_emojis"
        /** Left row on a fresh install; voice starts in the right area. */
        val DEFAULT_TOOLBAR_ITEMS =
            listOf("clipboard", "undo", "settings", "symbols")
        val DEFAULT_TOOLBAR_RIGHT_ITEMS = listOf("voice")

        /**
         * Renames retired toolbar item ids in a saved list.
         *
         * The key-opacity item ("opacity") was replaced by the theme
         * shortcut ("theme"): a saved placement keeps its slot and
         * becomes the shortcut, rather than leaving a dead id that
         * silently renders nothing. Unknown ids pass through (the
         * strip already skips ids it does not know). Pure so the
         * rule can be tested without SharedPreferences.
         */
        fun migrateToolbarItemIds(ids: List<String>): List<String> =
            ids.map { if (it == "opacity") "theme" else it }.distinct()

        /**
         * Splits a pre-right-area saved toolbar list into (left, right).
         *
         * Voice was rendered at the strip's right end wherever it sat
         * in the old list, so it moves to the right area and the rest
         * keep their order on the left. A saved list without voice
         * means one of two things, told apart by [voiceMigrated]:
         * before voice became a toolbar item at all (not migrated —
         * it was a fixed right-end fixture, so the right area gets
         * it), or the user dragged it into the menu (migrated — the
         * right area starts empty and stays that way). A null list is
         * a fresh install and gets the defaults. Pure so the rules
         * can be tested without SharedPreferences.
         */
        fun migrateToolbarLists(
            savedLeft: List<String>?,
            voiceMigrated: Boolean,
        ): Pair<List<String>, List<String>> {
            if (savedLeft == null) {
                return DEFAULT_TOOLBAR_ITEMS to DEFAULT_TOOLBAR_RIGHT_ITEMS
            }
            val saved = savedLeft.distinct()
            return if ("voice" in saved || !voiceMigrated) {
                saved.filter { it != "voice" } to listOf("voice")
            } else {
                saved to emptyList()
            }
        }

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
        const val MIN_KEY_OPACITY = 0f
        const val MAX_KEY_OPACITY = 1.0f

        /** Clamps a stored or slider-supplied key opacity into the supported range. */
        fun coerceKeyOpacity(value: Float): Float =
            value.coerceIn(MIN_KEY_OPACITY, MAX_KEY_OPACITY)

        /**
         * Default matches the band alpha the old key-opacity-following
         * rule produced at the default key opacity (0.85), so the
         * strip looks unchanged until the slider is touched.
         */
        const val DEFAULT_CANDIDATE_STRIP_OPACITY = 0.85f
        const val MIN_CANDIDATE_STRIP_OPACITY = 0f
        const val MAX_CANDIDATE_STRIP_OPACITY = 1.0f

        /** Clamps a stored or slider-supplied strip opacity into the supported range. */
        fun coerceCandidateStripOpacity(value: Float): Float =
            value.coerceIn(MIN_CANDIDATE_STRIP_OPACITY, MAX_CANDIDATE_STRIP_OPACITY)
        /**
         * Fixed multiplier on the theme's key height. This was the old
         * height slider's maximum: past it Quest clips the IME window, and
         * below it the keys stop reading well at ray distance, so the
         * slider is gone and the value stays at that ceiling.
         */
        const val FIXED_KEY_HEIGHT_SCALE = 1.65f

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

        const val DEFAULT_CANDIDATE_STRIP_HEIGHT_SCALE = 0.75f
        const val MIN_CANDIDATE_STRIP_HEIGHT_SCALE = 0.5f
        const val MAX_CANDIDATE_STRIP_HEIGHT_SCALE = 1.6f
        fun coerceCandidateStripHeightScale(value: Float): Float =
            value.coerceIn(MIN_CANDIDATE_STRIP_HEIGHT_SCALE, MAX_CANDIDATE_STRIP_HEIGHT_SCALE)

        const val DEFAULT_REPEAT_INTERVAL_MS = 70
        const val MIN_REPEAT_INTERVAL_MS = 30
        const val MAX_REPEAT_INTERVAL_MS = 200
        fun coerceRepeatIntervalMs(value: Int): Int =
            value.coerceIn(MIN_REPEAT_INTERVAL_MS, MAX_REPEAT_INTERVAL_MS)

        const val DEFAULT_KEY_LABEL_FONT_SCALE = 1.0f
        const val MIN_KEY_LABEL_FONT_SCALE = 0.7f
        const val MAX_KEY_LABEL_FONT_SCALE = 2.0f
        fun coerceKeyLabelFontScale(value: Float): Float =
            value.coerceIn(MIN_KEY_LABEL_FONT_SCALE, MAX_KEY_LABEL_FONT_SCALE)

        const val DEFAULT_EMOJI_SIZE_SCALE = 1.0f
        const val MIN_EMOJI_SIZE_SCALE = 0.7f
        const val MAX_EMOJI_SIZE_SCALE = 1.6f
        fun coerceEmojiSizeScale(value: Float): Float =
            value.coerceIn(MIN_EMOJI_SIZE_SCALE, MAX_EMOJI_SIZE_SCALE)

        /** Emoji grid columns for a size scale: bigger glyphs, fewer across. */
        fun emojiColumns(scale: Float): Int = when {
            scale >= 1.3f -> 5
            scale <= 0.8f -> 8
            else -> 6
        }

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
