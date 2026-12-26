package io.github.soichi11208.zinna.ime

/**
 * Where the caret lands after a vertical cursor-pad press.
 *
 * The pad moves the editor caret itself rather than sending DPAD keys:
 * editors disagree about what DPAD does to a composition, and the pad's
 * promise is plain text navigation. The column is preserved as far as the
 * neighbouring line allows, the way every text editor's up/down behaves.
 * Pure arithmetic on the extracted text so it can be tested off-device.
 *
 * @param text the editor's text (the extracted window; offsets are
 *   relative to it, as is [selection]).
 * @param selection current caret offset within [text].
 * @param up true for ▲, false for ▼.
 * @return the new caret offset, or [selection] when there is no line to
 *   move to.
 */
fun verticalCursorTarget(text: String, selection: Int, up: Boolean): Int {
    val caret = selection.coerceIn(0, text.length)
    val lineStart = text.lastIndexOf('\n', caret - 1) + 1
    val column = caret - lineStart
    return if (up) {
        if (lineStart == 0) return caret
        val prevLineEnd = lineStart - 1
        val prevLineStart = text.lastIndexOf('\n', prevLineEnd - 1) + 1
        minOf(prevLineStart + column, prevLineEnd)
    } else {
        val lineEnd = text.indexOf('\n', caret)
        if (lineEnd < 0) return caret
        val nextLineStart = lineEnd + 1
        val nextLineEnd = text.indexOf('\n', nextLineStart)
            .let { if (it < 0) text.length else it }
        minOf(nextLineStart + column, nextLineEnd)
    }
}
