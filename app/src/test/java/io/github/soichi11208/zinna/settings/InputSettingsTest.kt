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
        assertEquals(0.6f, ImeSettings.coerceCandidateStripHeightScale(0.1f))
        assertEquals(1.6f, ImeSettings.coerceCandidateStripHeightScale(9f))
        assertEquals(30, ImeSettings.coerceRepeatIntervalMs(1))
        assertEquals(200, ImeSettings.coerceRepeatIntervalMs(999))
    }

    @Test
    fun spaceBehaviorFallback() {
        assertEquals(SpaceKeyBehavior.CONVERT, SpaceKeyBehavior.of(null))
        assertEquals(SpaceKeyBehavior.CONVERT, SpaceKeyBehavior.of("NONSENSE"))
        assertEquals(SpaceKeyBehavior.SPACE, SpaceKeyBehavior.of("SPACE"))
    }
}
