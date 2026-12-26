package io.github.soichi11208.zinna.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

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
    fun micSlotMatchesChipScale() {
        // The disc shrank from 64dp to the voice pills' 52dp; its
        // reserved slot is the disc plus 6dp margins.
        assertEquals(52, CandidateStripView.MIC_DIAMETER_DP)
        assertEquals(64, CandidateStripView.MIC_SLOT_DP)
        assertEquals(84, CandidateStripView.RIGHT_CHIP_SLOT_DP)
    }
}
