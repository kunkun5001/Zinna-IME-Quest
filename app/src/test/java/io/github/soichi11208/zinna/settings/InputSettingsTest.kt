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
        assertEquals(1.5f, ImeSettings.coerceKeyLabelFontScale(9f))
        assertEquals(0.7f, ImeSettings.coerceEmojiSizeScale(0.1f))
        assertEquals(1.6f, ImeSettings.coerceEmojiSizeScale(9f))
        assertEquals(8, ImeSettings.emojiColumns(0.7f))
        assertEquals(6, ImeSettings.emojiColumns(1.0f))
        assertEquals(5, ImeSettings.emojiColumns(1.6f))
        // The strip default got thinner; it is the total-height cap's base.
        assertEquals(0.75f, ImeSettings.DEFAULT_CANDIDATE_STRIP_HEIGHT_SCALE)
    }

    @Test
    fun spaceBehaviorFallback() {
        assertEquals(SpaceKeyBehavior.CONVERT, SpaceKeyBehavior.of(null))
        assertEquals(SpaceKeyBehavior.CONVERT, SpaceKeyBehavior.of("NONSENSE"))
        assertEquals(SpaceKeyBehavior.SPACE, SpaceKeyBehavior.of("SPACE"))
    }
}
