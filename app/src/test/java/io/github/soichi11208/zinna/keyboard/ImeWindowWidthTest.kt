package io.github.soichi11208.zinna.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class ImeWindowWidthTest {

    @Test
    fun explicitWidthIsDisplayWidth() {
        assertEquals(1280, explicitImeWindowWidthPx(1280))
        assertEquals(1000, explicitImeWindowWidthPx(1000))
        // The fixed oversized width for a shrunken display was
        // reverted: the panel stayed 850px and content clipped.
        assertEquals(850, explicitImeWindowWidthPx(850))
    }

    @Test
    fun unknownDisplayWidthFallsBackToMatchParent() {
        assertEquals(-1, explicitImeWindowWidthPx(0))
        assertEquals(-1, explicitImeWindowWidthPx(-5))
    }
}
