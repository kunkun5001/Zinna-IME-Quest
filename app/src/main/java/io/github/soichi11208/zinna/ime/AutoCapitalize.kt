package io.github.soichi11208.zinna.ime

/**
 * Whether a letter typed now should be capitalised automatically.
 *
 * Sentence starts only: nothing before the cursor, or a sentence-ending mark
 * followed by whitespace. Deliberately conservative — capitalising after every
 * period in "example.com" or "e.g." would be worse than not capitalising.
 */
fun shouldAutoCapitalize(precedingText: String?): Boolean {
    if (precedingText.isNullOrEmpty()) return true
    val trimmed = precedingText.trimEnd()
    if (trimmed.isEmpty()) return true
    if (trimmed.length == precedingText.length) return false
    return trimmed.last() in charArrayOf('.', '!', '?', '。', '！', '？', '\n')
}
