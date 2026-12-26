package io.github.soichi11208.zinna.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RowPlacementTest {

    @Test
    fun rowLeftFollowsFractionAndAlignment() {
        assertEquals(0, rowContentLeft(1000, 0.75f, KeyboardAlignment.LEFT))
        assertEquals(125, rowContentLeft(1000, 0.75f, KeyboardAlignment.CENTER))
        assertEquals(250, rowContentLeft(1000, 0.75f, KeyboardAlignment.RIGHT))
        assertEquals(0, rowContentLeft(1000, 1f, KeyboardAlignment.RIGHT))
    }

    @Test
    fun spareIsTheLargerMargin() {
        // Panel hugging the left leaves the whole spare quarter on the right.
        assertEquals(
            SparePlacement(750, 250, onRight = true),
            sparePlacement(1000, 750, KeyboardAlignment.LEFT, minWidth = 120),
        )
        assertEquals(
            SparePlacement(0, 250, onRight = false),
            sparePlacement(1000, 750, KeyboardAlignment.RIGHT, minWidth = 120),
        )
        // Centred, the margins split; the right one wins the tie.
        assertEquals(
            SparePlacement(875, 125, onRight = true),
            sparePlacement(1000, 750, KeyboardAlignment.CENTER, minWidth = 120),
        )
    }

    @Test
    fun spareDisappearsWhenTooNarrow() {
        assertNull(sparePlacement(1000, 1000, KeyboardAlignment.LEFT, minWidth = 120))
        assertNull(sparePlacement(1000, 750, KeyboardAlignment.CENTER, minWidth = 200))
    }

    @Test
    fun storedValuesFallBack() {
        assertEquals(SpareSpaceMode.CURSOR_PAD, SpareSpaceMode.of("CURSOR_PAD"))
        assertEquals(SpareSpaceMode.NONE, SpareSpaceMode.of(null))
        assertEquals(SpareSpaceMode.NONE, SpareSpaceMode.of("NONSENSE"))
    }
}
