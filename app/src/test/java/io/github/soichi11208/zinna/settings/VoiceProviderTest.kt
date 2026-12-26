package io.github.soichi11208.zinna.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceProviderTest {
    @Test
    fun `stored names round trip`() {
        assertEquals(VoiceProvider.DEFAULT, VoiceProvider.of("DEFAULT"))
        assertEquals(VoiceProvider.HATCH, VoiceProvider.of("HATCH"))
    }

    @Test
    fun `missing or unreadable values fall back to the default recognizer`() {
        assertEquals(VoiceProvider.DEFAULT, VoiceProvider.of(null))
        assertEquals(VoiceProvider.DEFAULT, VoiceProvider.of("bogus"))
    }
}
