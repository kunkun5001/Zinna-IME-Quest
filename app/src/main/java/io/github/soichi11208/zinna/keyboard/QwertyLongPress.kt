package io.github.soichi11208.zinna.keyboard

/**
 * Long-press symbols for the qwerty letter keys, Gboard's arrangement: digits
 * over the top row, then the symbol rows in the order the ?123 page shows
 * them, so what the sub-label promises is where the symbol page also keeps it.
 *
 * Only the two qwerty planes (kana and ascii) carry these. The flick planes
 * already reach their symbols by direction, and the symbol pages are nothing
 * but symbols; putting a second meaning on their keys would only fight the
 * flick guide. Layout-switch keys （英数 / かな / ?123) are not letters and
 * never appear here, so their long-press-to-open-settings keeps priority by
 * construction rather than by a tie-break rule.
 */
private val QWERTY_LONG_PRESS_SYMBOLS: Map<Char, String> = mapOf(
    // Top row: the number row, for when the number-row setting is off. With
    // it on, the hints simply duplicate the row above — harmless, and the
    // long-press stays where the fingers learned it.
    'q' to "1", 'w' to "2", 'e' to "3", 'r' to "4", 't' to "5",
    'y' to "6", 'u' to "7", 'i' to "8", 'o' to "9", 'p' to "0",
    'a' to "@", 's' to "#", 'd' to "$", 'f' to "%", 'g' to "&",
    'h' to "-", 'j' to "+", 'k' to "(", 'l' to ")",
    'z' to "*", 'x' to "\"", 'c' to "'", 'v' to ":", 'b' to ";",
    'n' to "!", 'm' to "?",
)

/**
 * The symbol a long-press on [spec] types on layout [layoutId], or null when
 * the key has none.
 *
 * A key with flick directions is excluded even on a qwerty plane: a
 * hand-written layout that gives a letter flicks has already decided what
 * holding and dragging it means, and a long-press racing the flick guide
 * would make both unreliable.
 */
fun qwertyLongPressSymbol(layoutId: String?, spec: KeySpec): String? {
    if (layoutId != "qwerty_kana" && layoutId != "qwerty_ascii") return null
    if (spec.hasFlicks) return null
    val action = spec.center.action as? KeyAction.Input ?: return null
    if (action.text.length != 1) return null
    return QWERTY_LONG_PRESS_SYMBOLS[action.text[0]]
}
