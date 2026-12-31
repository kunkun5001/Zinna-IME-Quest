package io.github.soichi11208.zinna.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CustomThemeTest {

    private fun sample(id: String = "custom-test", createdAtMs: Long = 1L) = CustomTheme(
        id = id,
        name = "テスト",
        theme = testTheme(),
        keyOpacity = 0.5f,
        candidateStripOpacity = 0.25f,
        backgroundOpacity = 0.75f,
        pureBlack = true,
        createdAtMs = createdAtMs,
    )

    @Test
    fun `store round-trips a theme with its background image`() {
        val dir = Files.createTempDirectory("custom-themes").toFile()
        try {
            val store = CustomThemeStore(dir)
            store.save(sample())
            store.setBackgroundImage("custom-test", byteArrayOf(1, 2, 3))

            val loaded = store.load("custom-test")
            assertEquals(sample(), loaded)
            assertEquals(
                listOf<Byte>(1, 2, 3),
                store.backgroundImage("custom-test")!!.readBytes().toList(),
            )
            assertEquals(listOf("custom-test"), store.list().map { it.id })

            store.delete("custom-test")
            assertNull(store.load("custom-test"))
            assertNull(store.backgroundImage("custom-test"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `duplicate copies the record and the image`() {
        val dir = Files.createTempDirectory("custom-themes").toFile()
        try {
            val store = CustomThemeStore(dir)
            store.save(sample())
            store.setBackgroundImage("custom-test", byteArrayOf(9))
            val copy = store.duplicate(sample(), "custom-copy", "テスト のコピー", 2L)
            assertEquals("テスト のコピー", copy.name)
            assertEquals(sample().theme, store.load("custom-copy")!!.theme)
            assertTrue(store.backgroundImage("custom-copy")!!.isFile)
            // Creation order keeps the original first.
            assertEquals(
                listOf("custom-test", "custom-copy"),
                store.list().map { it.id },
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `sanitized clamps opacities and fills a blank name`() {
        val theme = sample().copy(
            name = " ",
            keyOpacity = 2f,
            candidateStripOpacity = -1f,
        ).sanitized()
        assertEquals("カスタムテーマ", theme.name)
        assertEquals(1f, theme.keyOpacity, 0f)
        assertEquals(0f, theme.candidateStripOpacity, 0f)
    }

    @Test
    fun `colour slots read and write their own element`() {
        val edited = ThemeColorSlot.KEY.set(testTheme(), 0xFF112233.toInt())
        assertEquals(0xFF112233.toInt(), ThemeColorSlot.KEY.get(edited))
        assertEquals(
            testTheme().labelColor,
            ThemeColorSlot.LABEL.get(edited),
        )
    }

    private fun testTheme() = KeyboardTheme(
        id = "test",
        label = "テスト",
        backgroundColor = 0xFF14101D.toInt(),
        keyColor = 0xFF2E2450.toInt(),
        keyPressedColor = 0xFF7C5CFF.toInt(),
        modifierKeyColor = 0xFF241C3D.toInt(),
        labelColor = 0xFFECE7F5.toInt(),
        flickGuideColor = 0xFF7C5CFF.toInt(),
        flickGuideLabelColor = 0xFFD9D0FF.toInt(),
        flickGuideSelectedLabelColor = 0xFFFFFFFF.toInt(),
        candidateBackgroundColor = 0xFF1E1830.toInt(),
        candidateTextColor = 0xFFECE7F5.toInt(),
    )

    @Test
    fun `palette suggestion spreads across the image colours`() {
        val purple = 0xFF7C5CFF.toInt()
        val black = 0xFF000000.toInt()
        val white = 0xFFFFFFFF.toInt()
        val pixels = IntArray(100) { purple } +
            IntArray(60) { black } +
            IntArray(40) { white } +
            IntArray(10) { 0x00112233 } // transparent: ignored
        val suggested = suggestPaletteColors(pixels, maxColors = 3)
        assertEquals(3, suggested.size)
        assertTrue(suggested.contains(purple))
        assertTrue(suggested.contains(black))
        assertTrue(suggested.contains(white))
        assertEquals(emptyList<Int>(), suggestPaletteColors(IntArray(0)))
    }

    @Test
    fun `safe ids stay inside the theme directory`() {
        assertEquals("custom-abc_1", CustomThemeStore.safeId("custom-abc_1"))
        assertEquals("etc", CustomThemeStore.safeId("../etc"))
        assertEquals("theme", CustomThemeStore.safeId("///"))
        assertTrue(File("x").name.isNotEmpty())
    }
}

class ThemeColorCodeTest {

    @org.junit.Test
    fun parsesRgbAndArgbCodes() {
        org.junit.Assert.assertEquals(
            0xFF7C5CFF.toInt(), parseThemeColorCode("#7C5CFF"),
        )
        org.junit.Assert.assertEquals(
            0x807C5CFF.toInt(), parseThemeColorCode("#807c5cff"),
        )
        org.junit.Assert.assertEquals(
            0xFF000000.toInt(), parseThemeColorCode("000000"),
        )
    }

    @org.junit.Test
    fun rejectsHalfTypedOrInvalidCodes() {
        for (bad in listOf("", "#", "#12345", "#1234567", "#GGGGGG", "red")) {
            org.junit.Assert.assertNull(bad, parseThemeColorCode(bad))
        }
    }

    @org.junit.Test
    fun formatsOpaqueAsRgbAndTranslucentAsArgb() {
        org.junit.Assert.assertEquals("#7C5CFF", formatThemeColorCode(0xFF7C5CFF.toInt()))
        org.junit.Assert.assertEquals("#807C5CFF", formatThemeColorCode(0x807C5CFF.toInt()))
        org.junit.Assert.assertEquals(
            0x807C5CFF.toInt(),
            parseThemeColorCode(formatThemeColorCode(0x807C5CFF.toInt())),
        )
    }
}
