package io.github.soichi11208.zinna.theme

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.abs

/**
 * A user-made theme kept on this device, Samsung-style: the wallpaper
 * travels with the colours.
 *
 * [theme] carries the colours (and key metrics) in the same shape as a
 * bundled theme file; the opacities and the background image live here
 * alongside it because they were per-device settings before custom
 * themes existed, and a theme switch has to move all of them together
 * or the look it was saved with is not the look that comes back. The
 * image bytes themselves are a sibling file in [CustomThemeStore] —
 * JSON is a poor place for a JPEG.
 */
@Serializable
data class CustomTheme(
    val id: String,
    val name: String,
    val theme: KeyboardTheme,
    val keyOpacity: Float = 0.85f,
    val candidateStripOpacity: Float = 0.85f,
    val backgroundOpacity: Float = 0.45f,
    val pureBlack: Boolean = false,
    /** Creation order, so the list does not reshuffle on every edit. */
    val createdAtMs: Long = 0L,
) {
    fun sanitized(): CustomTheme = copy(
        name = name.ifBlank { "カスタムテーマ" },
        keyOpacity = keyOpacity.coerceIn(0f, 1f),
        candidateStripOpacity = candidateStripOpacity.coerceIn(0f, 1f),
        backgroundOpacity = backgroundOpacity.coerceIn(0f, 1f),
    )
}

/**
 * On-device storage for [CustomTheme]s: one JSON per theme plus an
 * optional `<id>.bg` image beside it, under filesDir/custom_themes.
 * Deliberately no export/import — these stay on the device, like
 * Samsung's, and the profile backup is a separate concern.
 */
class CustomThemeStore(private val dir: File) {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    fun list(): List<CustomTheme> =
        dir.listFiles { file -> file.isFile && file.name.endsWith(".json") }
            .orEmpty()
            .mapNotNull { file ->
                runCatching {
                    json.decodeFromString<CustomTheme>(file.readText()).sanitized()
                }.getOrNull()
            }
            .sortedWith(compareBy({ it.createdAtMs }, { it.name }))

    fun load(id: String): CustomTheme? {
        val file = themeFile(id)
        if (!file.isFile) return null
        return runCatching {
            json.decodeFromString<CustomTheme>(file.readText()).sanitized()
        }.getOrNull()
    }

    fun save(theme: CustomTheme) {
        dir.mkdirs()
        themeFile(theme.id).writeText(
            json.encodeToString(CustomTheme.serializer(), theme.sanitized())
        )
    }

    fun delete(id: String) {
        themeFile(id).delete()
        backgroundFile(id).delete()
    }

    fun backgroundImage(id: String): File? =
        backgroundFile(id).takeIf { it.isFile }

    fun setBackgroundImage(id: String, bytes: ByteArray) {
        dir.mkdirs()
        backgroundFile(id).writeBytes(bytes)
    }

    fun clearBackgroundImage(id: String) {
        backgroundFile(id).delete()
    }

    /** Copies [source]'s record and image under a fresh id/name. */
    fun duplicate(source: CustomTheme, newId: String, newName: String, nowMs: Long): CustomTheme {
        val copy = source.copy(id = newId, name = newName, createdAtMs = nowMs)
        save(copy)
        backgroundImage(source.id)?.let { setBackgroundImage(newId, it.readBytes()) }
        return copy
    }

    private fun themeFile(id: String) = File(dir, "${safeId(id)}.json")
    private fun backgroundFile(id: String) = File(dir, "${safeId(id)}.bg")

    companion object {
        /** Ids become file names; keep them to a safe alphabet. */
        fun safeId(id: String): String =
            id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
                .ifEmpty { "theme" }

        fun newId(nowMs: Long, salt: Int): String =
            "custom-${nowMs.toString(36)}-${(salt and 0xFFFF).toString(36)}"
    }
}

/** The editable colour slots of a theme, in editor order. */
enum class ThemeColorSlot(val label: String) {
    BACKGROUND("背景"),
    KEY("キー"),
    KEY_PRESSED("押下時・アクセント"),
    MODIFIER_KEY("修飾キー"),
    LABEL("キーの文字"),
    FLICK_GUIDE("フリックガイド"),
    FLICK_GUIDE_LABEL("ガイドの文字"),
    FLICK_GUIDE_SELECTED_LABEL("ガイドの選択文字"),
    CANDIDATE_BACKGROUND("候補バーの背景"),
    CANDIDATE_TEXT("候補の文字"),
    ;

    fun get(theme: KeyboardTheme): Int = when (this) {
        BACKGROUND -> theme.backgroundColor
        KEY -> theme.keyColor
        KEY_PRESSED -> theme.keyPressedColor
        MODIFIER_KEY -> theme.modifierKeyColor
        LABEL -> theme.labelColor
        FLICK_GUIDE -> theme.flickGuideColor
        FLICK_GUIDE_LABEL -> theme.flickGuideLabelColor
        FLICK_GUIDE_SELECTED_LABEL -> theme.flickGuideSelectedLabelColor
        CANDIDATE_BACKGROUND -> theme.candidateBackgroundColor
        CANDIDATE_TEXT -> theme.candidateTextColor
    }

    fun set(theme: KeyboardTheme, color: Int): KeyboardTheme = when (this) {
        BACKGROUND -> theme.copy(backgroundColor = color)
        KEY -> theme.copy(keyColor = color)
        KEY_PRESSED -> theme.copy(keyPressedColor = color)
        MODIFIER_KEY -> theme.copy(modifierKeyColor = color)
        LABEL -> theme.copy(labelColor = color)
        FLICK_GUIDE -> theme.copy(flickGuideColor = color)
        FLICK_GUIDE_LABEL -> theme.copy(flickGuideLabelColor = color)
        FLICK_GUIDE_SELECTED_LABEL -> theme.copy(flickGuideSelectedLabelColor = color)
        CANDIDATE_BACKGROUND -> theme.copy(candidateBackgroundColor = color)
        CANDIDATE_TEXT -> theme.copy(candidateTextColor = color)
    }
}

/**
 * Suggested colours from a background image's pixels, Theme Park
 * style but without a palette library: quantise to 4 bits per
 * channel, count, then walk the ranking keeping colours that are
 * visibly different from the ones already picked, so the row is a
 * spread of the image rather than five near-identical purples.
 * Transparent pixels are ignored. Pure over the pixel array so it
 * can be tested without a Bitmap.
 */
fun suggestPaletteColors(pixels: IntArray, maxColors: Int = 6): List<Int> {
    if (pixels.isEmpty() || maxColors <= 0) return emptyList()
    val counts = HashMap<Int, Int>()
    val sums = HashMap<Int, LongArray>()
    for (pixel in pixels) {
        if ((pixel ushr 24) < 128) continue
        val red = (pixel shr 16) and 0xFF
        val green = (pixel shr 8) and 0xFF
        val blue = pixel and 0xFF
        val key = ((red shr 4) shl 8) or ((green shr 4) shl 4) or (blue shr 4)
        counts[key] = (counts[key] ?: 0) + 1
        val sum = sums.getOrPut(key) { LongArray(3) }
        sum[0] += red
        sum[1] += green
        sum[2] += blue
    }
    val ranked = counts.entries.sortedByDescending { it.value }.map { (key, count) ->
        val sum = sums.getValue(key)
        (0xFF shl 24) or
            ((sum[0] / count).toInt() shl 16) or
            ((sum[1] / count).toInt() shl 8) or
            (sum[2] / count).toInt()
    }
    val picked = mutableListOf<Int>()
    for (color in ranked) {
        if (picked.size >= maxColors) break
        if (picked.all { colorDistance(it, color) >= 48 }) picked += color
    }
    // A near-monochrome image may not yield a spread; top up with the
    // next most common colours rather than showing a short row.
    if (picked.size < maxColors) {
        for (color in ranked) {
            if (picked.size >= maxColors) break
            if (color !in picked) picked += color
        }
    }
    return picked
}

private fun colorDistance(a: Int, b: Int): Int =
    abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)) +
        abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)) +
        abs((a and 0xFF) - (b and 0xFF))

/**
 * Parses a colour code as typed/pasted in the theme editor:
 * `#RRGGBB` or `#AARRGGBB`, with or without the leading `#`, any case.
 * Anything else is null so a half-typed code never applies.
 */
fun parseThemeColorCode(text: String): Int? {
    val hex = text.trim().removePrefix("#")
    if (hex.length != 6 && hex.length != 8) return null
    val value = hex.toLongOrNull(16) ?: return null
    return if (hex.length == 6) {
        (0xFF000000L or value).toInt()
    } else {
        value.toInt()
    }
}

/** `#RRGGBB`, or `#AARRGGBB` when the colour is not fully opaque. */
fun formatThemeColorCode(color: Int): String =
    if ((color ushr 24) == 0xFF) {
        "#%06X".format(color and 0xFFFFFF)
    } else {
        "#%08X".format(color)
    }
