package io.github.soichi11208.zinna.keyboard

import io.github.soichi11208.zinna.settings.ImeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RowAlignmentTest {

    @Test
    fun followResolvesToOverall() {
        assertEquals(
            KeyboardAlignment.LEFT,
            RowAlignment.FOLLOW.resolve(KeyboardAlignment.LEFT),
        )
        assertEquals(
            KeyboardAlignment.RIGHT,
            RowAlignment.FOLLOW.resolve(KeyboardAlignment.RIGHT),
        )
        assertEquals(
            KeyboardAlignment.CENTER,
            RowAlignment.LEFT.resolve(KeyboardAlignment.RIGHT)
                .let { RowAlignment.CENTER.resolve(it) },
        )
    }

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
        assertEquals(RowAlignment.LEFT, RowAlignment.of("LEFT"))
        assertEquals(RowAlignment.FOLLOW, RowAlignment.of(null))
        assertEquals(RowAlignment.FOLLOW, RowAlignment.of("NONSENSE"))
        assertEquals(SpareSpaceMode.CURSOR_PAD, SpareSpaceMode.of("CURSOR_PAD"))
        assertEquals(SpareSpaceMode.NONE, SpareSpaceMode.of(null))
        assertEquals(SpareSpaceMode.NONE, SpareSpaceMode.of("NONSENSE"))
    }

    @Test
    fun rowAlignmentsRoundTrip() {
        val rows = listOf(RowAlignment.LEFT, RowAlignment.RIGHT)
        val decoded = ImeSettings.decodeRowAlignments(ImeSettings.encodeRowAlignments(rows))
        assertEquals(ImeSettings.MAX_ROW_ALIGNMENTS, decoded.size)
        assertEquals(RowAlignment.LEFT, decoded[0])
        assertEquals(RowAlignment.RIGHT, decoded[1])
        assertEquals(RowAlignment.FOLLOW, decoded[2])
        assertEquals(
            List(ImeSettings.MAX_ROW_ALIGNMENTS) { RowAlignment.FOLLOW },
            ImeSettings.decodeRowAlignments(null),
        )
        assertEquals(
            RowAlignment.FOLLOW,
            ImeSettings.decodeRowAlignments("LEFT,BOGUS")[1],
        )
    }
}
