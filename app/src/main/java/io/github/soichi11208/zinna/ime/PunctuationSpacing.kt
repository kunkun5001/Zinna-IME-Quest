package io.github.soichi11208.zinna.ime

/**
 * The decision half of Gboard-style sentence spacing, kept pure so the edge
 * cases (decimals, ellipses, a space that was already there) are testable
 * without an editor. The service owns the timing and the actual edits; see
 * `doubleSpacePeriod` in ImeSettings for the setting that gates all of this.
 */

/**
 * Whether [layoutId] is an ascii plane the spacing rules may touch.
 *
 * Keyed on the bundled layout ids rather than the input style, because the
 * qwerty symbol pages share QWERTY_HALFWIDTH_ASCII with the ascii plane and
 * must not be spaced — nobody wants ". " while typing a password of symbols.
 * A hand-written layout therefore opts out, which is the safe direction.
 */
fun isAsciiPlaneLayout(layoutId: String?): Boolean =
    layoutId == "qwerty_ascii" || layoutId == "flick_ascii"

/** Sentence punctuation that takes a following space under the setting. */
val AUTO_SPACE_PUNCTUATION: Set<String> = setOf(".", ",", "!", "?", ":", ";")

/**
 * Whether a second space press now should turn the trailing "word " into
 * "word. ". [precedingText] is the editor text left of the cursor.
 *
 * Exactly one space, directly after a word character: two spaces mean the
 * user (or an earlier conversion) already spaced deliberately, and ". "
 * means the sentence already ended. The caller additionally requires the
 * first space to have been typed moments ago, so parking the cursor after
 * an old "word " and pressing space stays a plain second space.
 */
fun shouldDoubleSpacePeriod(precedingText: String?): Boolean {
    if (precedingText.isNullOrEmpty()) return false
    if (!precedingText.endsWith(' ')) return false
    val beforeSpace = precedingText.dropLast(1)
    val last = beforeSpace.lastOrNull() ?: return false
    return last.isLetterOrDigit()
}

/**
 * Whether typing [punctuation] after [precedingChar] should append a space.
 *
 * Only after a word character — punctuation at the start of a line or after
 * another mark (an ellipsis, "?!" ) gets nothing, so runs of punctuation
 * stay runs. A digit before '.', ',' or ':' is a number being written
 * (3.14, 1,000, 12:30), not a sentence ending, and is left alone; "2026!"
 * still spaces, as it should.
 */
fun shouldAutoSpaceAfterPunctuation(punctuation: String, precedingChar: Char?): Boolean {
    if (punctuation !in AUTO_SPACE_PUNCTUATION) return false
    if (precedingChar == null || !precedingChar.isLetterOrDigit()) return false
    if (precedingChar.isDigit() && punctuation in setOf(".", ",", ":")) return false
    return true
}
