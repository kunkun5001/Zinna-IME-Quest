package io.github.soichi11208.zinna.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class ImeWindowWidthTest {

    @Test
    fun explicitWidthIsDisplayWidth() {
        assertEquals(1280, explicitImeWindowWidthPx(1280))
        assertEquals(1000, explicitImeWindowWidthPx(1000))
    }

    @Test
    fun shrunkenDisplayRequestsFixedWidth() {
        // Measured after an Oculus-keyboard switch: display itself
        // reported 850x425, so the request must overshoot it.
        assertEquals(1700, explicitImeWindowWidthPx(850))
        assertEquals(1700, explicitImeWindowWidthPx(999))
    }

    @Test
    fun unknownDisplayWidthFallsBackToMatchParent() {
        assertEquals(-1, explicitImeWindowWidthPx(0))
        assertEquals(-1, explicitImeWindowWidthPx(-5))
    }
}
