package io.github.soichi11208.zinna.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class ImeWindowWidthTest {

    @Test
    fun explicitWidthIsDisplayWidth() {
        // The shrunken offer after an Oculus-keyboard switch was
        // 850px wide; the request must be the display's full width,
        // not that offer.
        assertEquals(1280, explicitImeWindowWidthPx(1280))
    }

    @Test
    fun unknownDisplayWidthFallsBackToMatchParent() {
        assertEquals(-1, explicitImeWindowWidthPx(0))
        assertEquals(-1, explicitImeWindowWidthPx(-5))
    }
}
