package io.github.soichi11208.zinna.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyOpacityTest {

    @Test
    fun `default key opacity is slightly translucent`() {
        assertEquals(0.85f, ImeSettings.DEFAULT_KEY_OPACITY, 0f)
    }

    @Test
    fun `values inside the range pass through`() {
        // Fully transparent keys are allowed: labels alone mark them.
        assertEquals(0f, ImeSettings.coerceKeyOpacity(0f), 0f)
        // Below the old 0.3 floor passes through now, so a value
        // stored by any build that could write one survives intact.
        assertEquals(0.1f, ImeSettings.coerceKeyOpacity(0.1f), 0f)
        assertEquals(0.3f, ImeSettings.coerceKeyOpacity(0.3f), 0f)
        assertEquals(0.85f, ImeSettings.coerceKeyOpacity(0.85f), 0f)
        assertEquals(1.0f, ImeSettings.coerceKeyOpacity(1.0f), 0f)
    }

    @Test
    fun `candidate strip opacity is independent and clamps`() {
        // Default matches the old key-following band at default
        // key opacity, so the strip looks unchanged on upgrade.
        assertEquals(0.85f, ImeSettings.DEFAULT_CANDIDATE_STRIP_OPACITY, 0f)
        assertEquals(0f, ImeSettings.coerceCandidateStripOpacity(0f), 0f)
        assertEquals(1f, ImeSettings.coerceCandidateStripOpacity(1f), 0f)
        assertEquals(0f, ImeSettings.coerceCandidateStripOpacity(-1f), 0f)
        assertEquals(1f, ImeSettings.coerceCandidateStripOpacity(2f), 0f)
    }

    @Test
    fun `values outside the range are clamped`() {
        assertEquals(ImeSettings.MIN_KEY_OPACITY, ImeSettings.coerceKeyOpacity(-0.5f), 0f)
        assertEquals(0f, ImeSettings.MIN_KEY_OPACITY, 0f)
        assertEquals(ImeSettings.MAX_KEY_OPACITY, ImeSettings.coerceKeyOpacity(2.0f), 0f)
    }
}
