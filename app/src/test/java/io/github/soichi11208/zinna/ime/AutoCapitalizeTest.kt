package io.github.soichi11208.zinna.ime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCapitalizeTest {

    @Test
    fun sentenceStartsCapitalise() {
        assertTrue(shouldAutoCapitalize(null))
        assertTrue(shouldAutoCapitalize(""))
        assertTrue(shouldAutoCapitalize("Hello. "))
        assertTrue(shouldAutoCapitalize("Really? "))
        assertTrue(shouldAutoCapitalize("終わった。 "))
    }

    @Test
    fun midSentenceDoesNot() {
        assertFalse(shouldAutoCapitalize("Hello "))
        assertFalse(shouldAutoCapitalize("example."))
        assertFalse(shouldAutoCapitalize("e.g."))
        assertFalse(shouldAutoCapitalize("word"))
    }
}
