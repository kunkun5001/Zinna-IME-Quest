package io.github.soichi11208.zinna.keyboard

import org.junit.Assert.assertEquals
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
}
