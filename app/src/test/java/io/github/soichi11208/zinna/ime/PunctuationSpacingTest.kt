package io.github.soichi11208.zinna.ime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PunctuationSpacingTest {

    @Test
    fun onlyAsciiPlanesAreSpaced() {
        assertTrue(isAsciiPlaneLayout("qwerty_ascii"))
        assertTrue(isAsciiPlaneLayout("flick_ascii"))
        assertFalse(isAsciiPlaneLayout("qwerty_kana"))
        assertFalse(isAsciiPlaneLayout("flick_kana"))
        assertFalse(isAsciiPlaneLayout("qwerty_symbol"))
        assertFalse(isAsciiPlaneLayout("flick_symbol"))
        assertFalse(isAsciiPlaneLayout(null))
        assertFalse(isAsciiPlaneLayout("my_layout"))
    }

    @Test
    fun doubleSpaceNeedsWordThenSingleSpace() {
        assertTrue(shouldDoubleSpacePeriod("hello "))
        assertTrue(shouldDoubleSpacePeriod("abc123 "))
        assertFalse(shouldDoubleSpacePeriod("hello"))
        assertFalse(shouldDoubleSpacePeriod("hello  "))
        assertFalse(shouldDoubleSpacePeriod("hello. "))
        assertFalse(shouldDoubleSpacePeriod(" "))
        assertFalse(shouldDoubleSpacePeriod(""))
        assertFalse(shouldDoubleSpacePeriod(null))
    }

    @Test
    fun punctuationAfterWordSpaces() {
        assertTrue(shouldAutoSpaceAfterPunctuation(".", 'o'))
        assertTrue(shouldAutoSpaceAfterPunctuation(",", 'o'))
        assertTrue(shouldAutoSpaceAfterPunctuation("!", 'o'))
        assertTrue(shouldAutoSpaceAfterPunctuation("?", 'o'))
        assertTrue(shouldAutoSpaceAfterPunctuation(":", 'o'))
        assertTrue(shouldAutoSpaceAfterPunctuation(";", 'o'))
        assertTrue(shouldAutoSpaceAfterPunctuation("!", '6'))
    }

    @Test
    fun numbersAndPunctuationRunsDoNotSpace() {
        // Decimals, thousands, times.
        assertFalse(shouldAutoSpaceAfterPunctuation(".", '3'))
        assertFalse(shouldAutoSpaceAfterPunctuation(",", '1'))
        assertFalse(shouldAutoSpaceAfterPunctuation(":", '2'))
        // Ellipsis / "?!" runs and line starts.
        assertFalse(shouldAutoSpaceAfterPunctuation(".", '.'))
        assertFalse(shouldAutoSpaceAfterPunctuation("!", '?'))
        assertFalse(shouldAutoSpaceAfterPunctuation(".", ' '))
        assertFalse(shouldAutoSpaceAfterPunctuation(".", null))
        // Not sentence punctuation at all.
        assertFalse(shouldAutoSpaceAfterPunctuation("/", 'o'))
        assertFalse(shouldAutoSpaceAfterPunctuation("。", 'あ'))
    }
}
