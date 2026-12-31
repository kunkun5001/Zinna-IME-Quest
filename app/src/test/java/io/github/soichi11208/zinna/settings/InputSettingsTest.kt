package io.github.soichi11208.zinna.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class InputSettingsTest {

    @Test
    fun coercionsClamp() {
        assertEquals(10f, ImeSettings.coerceFlickThresholdDp(1f))
        assertEquals(48f, ImeSettings.coerceFlickThresholdDp(99f))
        assertEquals(24f, ImeSettings.coerceFlickThresholdDp(24f))
        assertEquals(200, ImeSettings.coerceLongPressMs(50))
        assertEquals(1000, ImeSettings.coerceLongPressMs(5000))
        assertEquals(0.5f, ImeSettings.coerceCandidateStripHeightScale(0.1f))
        assertEquals(1.6f, ImeSettings.coerceCandidateStripHeightScale(9f))
        assertEquals(30, ImeSettings.coerceRepeatIntervalMs(1))
        assertEquals(200, ImeSettings.coerceRepeatIntervalMs(999))
    }

    @Test
    fun fontAndEmojiScaleCoercions() {
        assertEquals(0.7f, ImeSettings.coerceKeyLabelFontScale(0.1f))
        // The ceiling is 200%: past the old 150% passes through.
        assertEquals(1.8f, ImeSettings.coerceKeyLabelFontScale(1.8f))
        assertEquals(2.0f, ImeSettings.coerceKeyLabelFontScale(2.0f))
        assertEquals(2.0f, ImeSettings.coerceKeyLabelFontScale(9f))
        assertEquals(0.7f, ImeSettings.coerceEmojiSizeScale(0.1f))
        assertEquals(1.6f, ImeSettings.coerceEmojiSizeScale(9f))
        assertEquals(8, ImeSettings.emojiColumns(0.7f))
        assertEquals(6, ImeSettings.emojiColumns(1.0f))
        assertEquals(5, ImeSettings.emojiColumns(1.6f))
        // The strip default got thinner; it is the total-height cap's base.
        assertEquals(0.75f, ImeSettings.DEFAULT_CANDIDATE_STRIP_HEIGHT_SCALE)
    }

    @Test
    fun toolbarListsMigration() {
        // Fresh install: defaults, voice in the right area.
        assertEquals(
            ImeSettings.DEFAULT_TOOLBAR_ITEMS to
                ImeSettings.DEFAULT_TOOLBAR_RIGHT_ITEMS,
            ImeSettings.migrateToolbarLists(null, voiceMigrated = false),
        )
        // Saved list with voice: voice moves right, the rest keep
        // their order on the left wherever voice sat.
        assertEquals(
            listOf("clipboard", "settings") to listOf("voice"),
            ImeSettings.migrateToolbarLists(
                listOf("clipboard", "voice", "settings"),
                voiceMigrated = true,
            ),
        )
        // Saved list without voice, already migrated: the user had
        // dragged voice into the menu, so the right area is empty.
        assertEquals(
            listOf("clipboard", "undo") to emptyList<String>(),
            ImeSettings.migrateToolbarLists(
                listOf("clipboard", "undo"),
                voiceMigrated = true,
            ),
        )
        // Saved list without voice, never migrated: voice was still
        // the fixed right-end fixture, so it lands in the right area.
        assertEquals(
            listOf("clipboard", "undo") to listOf("voice"),
            ImeSettings.migrateToolbarLists(
                listOf("clipboard", "undo"),
                voiceMigrated = false,
            ),
        )
        // Empty saved list (everything dragged to the menu) stays empty.
        assertEquals(
            emptyList<String>() to emptyList<String>(),
            ImeSettings.migrateToolbarLists(emptyList(), voiceMigrated = true),
        )
    }

    @Test
    fun toolbarOpacityItemBecomesThemeShortcut() {
        // The retired key-opacity item keeps its slot as the theme
        // shortcut; other ids and order are untouched.
        assertEquals(
            listOf("clipboard", "theme", "voice"),
            ImeSettings.migrateToolbarItemIds(
                listOf("clipboard", "opacity", "voice"),
            ),
        )
        // Already having the shortcut does not duplicate it.
        assertEquals(
            listOf("theme"),
            ImeSettings.migrateToolbarItemIds(listOf("opacity", "theme")),
        )
        assertEquals(
            listOf("clipboard"),
            ImeSettings.migrateToolbarItemIds(listOf("clipboard")),
        )
        assertEquals(
            emptyList<String>(),
            ImeSettings.migrateToolbarItemIds(emptyList()),
        )
    }

    @Test
    fun spaceBehaviorFallback() {
        assertEquals(SpaceKeyBehavior.CONVERT, SpaceKeyBehavior.of(null))
        assertEquals(SpaceKeyBehavior.CONVERT, SpaceKeyBehavior.of("NONSENSE"))
        assertEquals(SpaceKeyBehavior.SPACE, SpaceKeyBehavior.of("SPACE"))
    }
}
