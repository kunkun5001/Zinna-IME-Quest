package io.github.soichi11208.zinna.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

private fun assertFloats(expected: List<Float>, actual: List<Float>) {
    assertEquals(expected.size, actual.size)
    expected.zip(actual).forEach { (e, a) -> assertEquals(e, a, 0.001f) }
}

class CandidateStripViewTest {

    @Test
    fun iconOnlyPaddingCentresTheAnchoredIcon() {
        // 72dp chip, 28dp icon: 22dp each side puts the icon's
        // centre on the chip's centre. The theme's flat 12dp left
        // it 10dp left of centre.
        assertEquals(22, iconOnlySidePaddingPx(72, 28))
        // Mic disc 52, icon 26.
        assertEquals(13, iconOnlySidePaddingPx(52, 26))
        // Icon as wide as the chip, or wider: no padding, no negative.
        assertEquals(0, iconOnlySidePaddingPx(28, 28))
        assertEquals(0, iconOnlySidePaddingPx(20, 28))
    }

    @Test
    fun stripBandBlendsCandidateTowardKeyWithOwnOpacity() {
        // Nebia candidate #1E1830 blended 28% toward key #2E2450.
        // Alpha is the strip's own opacity (0.85 -> 216), whatever
        // alpha the key colour carries: key opacity 0 must not
        // fade the band, and strip opacity 0 clears it outright.
        assertEquals(
            0xD8221B39.toInt(),
            stripBackgroundColor(0xFF1E1830.toInt(), 0x002E2450, 0.85f),
        )
        assertEquals(
            0xFF221B39.toInt(),
            stripBackgroundColor(0xFF1E1830.toInt(), 0x002E2450, 1f),
        )
        assertEquals(
            0,
            stripBackgroundColor(0xFF1E1830.toInt(), 0xFF2E2450.toInt(), 0f) ushr 24,
        )
        // A transparent candidate background stays transparent.
        assertEquals(
            0,
            stripBackgroundColor(0x001E1830, 0xFF2E2450.toInt(), 1f) ushr 24,
        )
    }

    @Test
    fun balancedInsetKeepsToolbarCentredWithEmptyRightArea() {
        // Menu fixture 64dp, right area empty (8dp): both sides
        // reserve 64, so the centred row sits on the strip's true
        // centre instead of sliding right.
        assertEquals(64, balancedToolbarInsetDp(64, 8))
        // Mic present: 64 against 64, unchanged.
        assertEquals(64, balancedToolbarInsetDp(64, 64))
        // A wider right area balances the left side up to match.
        assertEquals(148, balancedToolbarInsetDp(64, 148))
    }

    @Test
    fun dropInsertIndexMatchesServiceRule() {
        val centers = listOf(100f, 200f, 300f)
        assertEquals(0, toolbarDropInsertIndex(centers, 50f))
        assertEquals(1, toolbarDropInsertIndex(centers, 100f))
        assertEquals(2, toolbarDropInsertIndex(centers, 250f))
        assertEquals(3, toolbarDropInsertIndex(centers, 400f))
        assertEquals(0, toolbarDropInsertIndex(emptyList(), 400f))
    }

    @Test
    fun slotCentersForPreviewShift() {
        // Two 84dp slots centred on 500.
        assertFloats(
            listOf(458f, 542f),
            centredSlotCenters(listOf(84f, 84f), 500f),
        )
        // Chip + mic slots flush with a right edge at 1000.
        assertFloats(
            listOf(894f, 968f),
            endAlignedSlotCenters(listOf(84f, 64f), 1000f),
        )
        assertFloats(emptyList(), centredSlotCenters(emptyList(), 500f))
    }

    @Test
    fun micSlotMatchesChipScale() {
        // The disc shrank from 64dp to the voice pills' 52dp; its
        // reserved slot is the disc plus 6dp margins.
        assertEquals(52, CandidateStripView.MIC_DIAMETER_DP)
        assertEquals(64, CandidateStripView.MIC_SLOT_DP)
        assertEquals(84, CandidateStripView.RIGHT_CHIP_SLOT_DP)
    }
}
