package io.github.soichi11208.zinna.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyboardAlignmentTest {

    @Test
    fun bodyShrinksUnderTotalHeightCap() {
        // Cap 475 = strip 79 + keys 396. Default strip: keys keep natural.
        assertEquals(396, cappedBodyHeight(396, 79, 0, 475))
        // Taller strip: keys give up the difference, total stays at cap.
        assertEquals(317, cappedBodyHeight(396, 158, 0, 475))
        // Preview field also comes out of the key area.
        assertEquals(342, cappedBodyHeight(396, 79, 54, 475))
        // Thinner strip does not stretch the keys past natural.
        assertEquals(396, cappedBodyHeight(396, 40, 0, 475))
        // No cap, and an impossible cap floors at zero rather than negative.
        assertEquals(396, cappedBodyHeight(396, 158, 54, 0))
        assertEquals(0, cappedBodyHeight(396, 500, 54, 475))
    }

    @Test
    fun leftCentreRight() {
        assertEquals(0, alignedChildLeft(1000, 750, KeyboardAlignment.LEFT))
        assertEquals(125, alignedChildLeft(1000, 750, KeyboardAlignment.CENTER))
        assertEquals(250, alignedChildLeft(1000, 750, KeyboardAlignment.RIGHT))
    }

    @Test
    fun fullWidthIsTheSameEverywhere() {
        for (alignment in KeyboardAlignment.entries) {
            assertEquals(0, alignedChildLeft(1000, 1000, alignment))
        }
    }

    @Test
    fun storedValueFallsBackToCentre() {
        assertEquals(KeyboardAlignment.LEFT, KeyboardAlignment.of("LEFT"))
        assertEquals(KeyboardAlignment.RIGHT, KeyboardAlignment.of("RIGHT"))
        assertEquals(KeyboardAlignment.CENTER, KeyboardAlignment.of(null))
        assertEquals(KeyboardAlignment.CENTER, KeyboardAlignment.of("NONSENSE"))
    }

    @Test
    fun placementCycleIsLeftRightFull() {
        assertEquals(KeyboardPlacement.RIGHT, KeyboardPlacement.LEFT.next())
        assertEquals(KeyboardPlacement.FULL, KeyboardPlacement.RIGHT.next())
        assertEquals(KeyboardPlacement.LEFT, KeyboardPlacement.FULL.next())
    }

    @Test
    fun placementMigrationFromAlignmentAndWidthScale() {
        assertEquals(
            KeyboardPlacement.LEFT,
            KeyboardPlacement.migrate(KeyboardAlignment.LEFT, 0.6f),
        )
        assertEquals(
            KeyboardPlacement.RIGHT,
            KeyboardPlacement.migrate(KeyboardAlignment.RIGHT, 1f),
        )
        assertEquals(
            KeyboardPlacement.FULL,
            KeyboardPlacement.migrate(KeyboardAlignment.CENTER, 1f),
        )
        assertEquals(
            KeyboardPlacement.LEFT,
            KeyboardPlacement.migrate(KeyboardAlignment.CENTER, 0.75f),
        )
        assertNull(KeyboardPlacement.of("CENTER"))
    }
}
