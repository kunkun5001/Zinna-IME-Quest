package io.github.soichi11208.zinna.ime

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceTextTest {
    @Test fun dropsFullWidthQuestion() {
        assertEquals("いい感じ", stripTrailingQuestionMark("いい感じ？"))
    }
    @Test fun dropsHalfWidthAndRepeats() {
        assertEquals("本当", stripTrailingQuestionMark("本当??"))
    }
    @Test fun keepsInnerQuestion() {
        assertEquals("何？そう", stripTrailingQuestionMark("何？そう"))
    }
    @Test fun keepsPeriod() {
        assertEquals("終わり。", stripTrailingQuestionMark("終わり。"))
    }
}
