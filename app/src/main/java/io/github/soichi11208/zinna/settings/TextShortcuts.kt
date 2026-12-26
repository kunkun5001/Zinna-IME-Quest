package io.github.soichi11208.zinna.settings

/**
 * A text shortcut: typing [reading] offers [expansion] as a candidate.
 *
 * Deliberately separate from the mozc user dictionary. A dictionary entry is
 * conversion input — it carries a part of speech, participates in learning,
 * and mozc decides when to surface it. A shortcut is a canned phrase (an
 * address, a greeting with newlines) that the IME itself puts on the
 * candidate strip the moment the composition matches the reading exactly, and
 * commits verbatim when tapped. Nothing here is ever fed to mozc.
 */
data class TextShortcut(val reading: String, val expansion: String)

/**
 * Serialises [shortcuts] for SharedPreferences: one entry per line,
 * `reading<TAB>expansion`, with `\`, tab and newline backslash-escaped in
 * both fields so a multi-line expansion survives the line-per-entry form.
 *
 * A hand-rolled form rather than JSON because the whole list is a handful of
 * short strings in a preferences file that profile backup already carries;
 * it stays readable in a backup dump, and the escape rules are small enough
 * to test exhaustively.
 */
fun encodeTextShortcuts(shortcuts: List<TextShortcut>): String =
    shortcuts
        .filter { it.reading.isNotBlank() && it.expansion.isNotBlank() }
        .joinToString("\n") { "${escapeShortcutField(it.reading)}\t${escapeShortcutField(it.expansion)}" }

/** Inverse of [encodeTextShortcuts]; malformed lines are dropped, never fatal. */
fun decodeTextShortcuts(stored: String?): List<TextShortcut> {
    if (stored.isNullOrEmpty()) return emptyList()
    return stored.split("\n").mapNotNull { line ->
        val tab = line.indexOf('\t')
        if (tab <= 0) return@mapNotNull null
        val reading = unescapeShortcutField(line.substring(0, tab))
        val expansion = unescapeShortcutField(line.substring(tab + 1))
        if (reading.isBlank() || expansion.isBlank()) null
        else TextShortcut(reading, expansion)
    }
}

private fun escapeShortcutField(field: String): String = buildString {
    for (char in field) {
        when (char) {
            '\\' -> append("\\\\")
            '\t' -> append("\\t")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            else -> append(char)
        }
    }
}

private fun unescapeShortcutField(field: String): String = buildString {
    var index = 0
    while (index < field.length) {
        val char = field[index]
        if (char == '\\' && index + 1 < field.length) {
            when (field[index + 1]) {
                't' -> append('\t')
                'n' -> append('\n')
                'r' -> append('\r')
                '\\' -> append('\\')
                // An unknown escape keeps both characters: better to show the
                // user what is stored than to silently eat a backslash.
                else -> {
                    append(char)
                    append(field[index + 1])
                }
            }
            index += 2
        } else {
            append(char)
            index++
        }
    }
}

/**
 * [current] with [shortcut] added, or replacing [replacing] when editing.
 *
 * Several expansions may share one reading — each becomes its own candidate —
 * but an exact duplicate is folded away so re-adding the same pair does not
 * stack identical chips on the strip.
 */
fun upsertTextShortcut(
    current: List<TextShortcut>,
    shortcut: TextShortcut,
    replacing: TextShortcut? = null,
): List<TextShortcut> {
    val kept = current.filter { it != replacing && it != shortcut }
    return kept + shortcut
}

/** Shortcuts whose reading the current composition [preedit] matches exactly. */
fun matchingTextShortcuts(
    shortcuts: List<TextShortcut>,
    preedit: String,
): List<TextShortcut> {
    if (preedit.isEmpty()) return emptyList()
    // Case-insensitive so an ascii reading matches however shift left it;
    // kana has no case, so Japanese readings are unaffected.
    return shortcuts.filter { it.reading.equals(preedit, ignoreCase = true) }
}
