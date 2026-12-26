package io.github.soichi11208.zinna.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyboardAlignmentTest {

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
