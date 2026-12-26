package io.github.soichi11208.zinna.ime

/**
 * Drops trailing question marks from a voice result.
 *
 * Quest's recognizer ends plain statements with ？ often enough that the user asked for
 * this. It is a blunt instrument — a genuine question loses its mark too — which is why
 * it sits behind a setting whose description says exactly that.
 */
internal fun stripTrailingQuestionMark(text: String): String =
    text.trimEnd().trimEnd('？', '?').trimEnd()
