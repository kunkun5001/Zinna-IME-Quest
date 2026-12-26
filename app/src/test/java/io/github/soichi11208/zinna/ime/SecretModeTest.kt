package io.github.soichi11208.zinna.ime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretModeTest {

    @Test
    fun learningFollowsTheSettingWhileSecretModeIsOff() {
        assertTrue(effectiveLearningEnabled(settingEnabled = true, secretMode = false))
        assertFalse(effectiveLearningEnabled(settingEnabled = false, secretMode = false))
    }

    /** Secret mode only subtracts: it pauses learning, and never forces it back on. */
    @Test
    fun secretModePausesLearningWhateverTheSettingSays() {
        assertFalse(effectiveLearningEnabled(settingEnabled = true, secretMode = true))
        assertFalse(effectiveLearningEnabled(settingEnabled = false, secretMode = true))
    }
}
