package io.github.soichi11208.zinna.keyboard

import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HitInsetsTest {

    @Test
    fun `zero insets leave the rectangle alone`() {
        assertArrayEquals(
            floatArrayOf(10f, 20f, 110f, 80f),
            HitInsets().applyTo(10f, 20f, 110f, 80f, density = 2f),
            0.001f,
        )
    }

    @Test
    fun `positive insets shrink and negative insets grow, scaled by density`() {
        // Left grows by 6dp, top shrinks by 4dp, at density 2.
        val edges = HitInsets(leftDp = -6f, topDp = 4f)
            .applyTo(100f, 100f, 200f, 160f, density = 2f)
        assertArrayEquals(floatArrayOf(88f, 108f, 200f, 160f), edges, 0.001f)
    }

    @Test
    fun `insets that would invert the rectangle clamp to the centre`() {
        val edges = HitInsets(leftDp = 100f, rightDp = 100f)
            .applyTo(0f, 0f, 100f, 50f, density = 1f)
        assertArrayEquals(floatArrayOf(50f, 0f, 50f, 50f), edges, 0.001f)
    }

    @Test
    fun `layout JSON without hitInset parses with no adjustment`() {
        val layout = Json { ignoreUnknownKeys = true }.decodeFromString<KeyboardLayout>(
            """
            {"id":"t","label":"t","rows":[{"keys":[
              {"center":{"label":"あ","action":{"type":"input","text":"1"}}}
            ]}]}
            """.trimIndent(),
        )
        assertNull(layout.rows[0].keys[0].hitInset)
    }

    @Test
    fun `layout JSON hitInset parses per edge with defaults`() {
        val layout = Json { ignoreUnknownKeys = true }.decodeFromString<KeyboardLayout>(
            """
            {"id":"t","label":"t","rows":[{"keys":[
              {"center":{"label":"⌫","action":{"type":"backspace"}},
               "hitInset":{"leftDp":-6.0,"topDp":4.0}}
            ]}]}
            """.trimIndent(),
        )
        val inset = layout.rows[0].keys[0].hitInset
        assertEquals(-6f, inset?.leftDp)
        assertEquals(4f, inset?.topDp)
        assertEquals(0f, inset?.rightDp)
        assertEquals(0f, inset?.bottomDp)
    }
}
