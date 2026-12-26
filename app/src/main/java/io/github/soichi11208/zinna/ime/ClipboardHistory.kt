package io.github.soichi11208.zinna.ime

import android.content.ClipDescription
import android.content.ClipboardManager
import android.net.Uri
import android.util.Log

/**
 * Recent clipboard entries, offered from the toolbar when there is nothing to convert.
 *
 * **Held in memory only, and deliberately so.** Everything else this keyboard remembers about the
 * user is written to disk under a Keystore key, but the clipboard is different in kind: it is where
 * password managers put passwords, where banking apps put account numbers, and none of it was
 * typed here on purpose. Keeping it for the life of the process gives the feature its use — the
 * clip is still there when you switch apps to paste it — without creating a file of the user's
 * secrets that outlives the reason they were copied. Image clips are held as their content URI
 * only; the bytes stay wherever the copying app put them.
 *
 * The default input method is exempt from the background clipboard-access ban. The service
 * records clipboard changes and also polls every 250 ms for the lifetime of the service,
 * including while the keyboard is hidden. History mutations stay on the UI thread.
 *
 * Pinned entries sit above the history and are exempt from the size limit, so a clipping
 * the user pinned is not pushed out by newer copies. Pins are held in memory like
 * everything else here, for the same reason: a pin is still clipboard content, and this
 * class deliberately never writes clipboard content to disk. Restarting the IME process
 * therefore drops pins along with the history.
 */
class ClipboardHistory(private val limit: Int = LIMIT) {

    sealed interface Entry {
        data class Text(val text: String) : Entry

        /**
         * An image clipping. [isScreenshot] marks one the screenshot
         * watcher (or the clipboard panel's screenshot row) produced,
         * as opposed to an image that arrived via the clipboard: the
         * paste popup labels the two differently, and a clipboard URI
         * alone does not say which it is.
         */
        data class Image(
            val uri: Uri,
            val mimeType: String,
            val isScreenshot: Boolean = false,
        ) : Entry
    }

    /** Unpinned history, most recent first; the only part [limit] applies to. */
    private val entries = ArrayDeque<Entry>()

    /** Pinned entries, most recently pinned (or re-copied) first. Never trimmed. */
    private val pinnedEntries = ArrayDeque<Entry>()

    /** Pinned entries first, then the history, each most recent first. */
    fun items(): List<Entry> = pinnedEntries.toList() + entries.toList()

    fun isPinned(entry: Entry): Boolean = entry in pinnedEntries

    fun clear() {
        entries.clear()
        pinnedEntries.clear()
    }

    /**
     * Pins [entry] above the history, or unpins it back to the front of the history.
     *
     * Works the same for text and image entries; identity is the entry's own equality
     * (the text, or the image URI plus MIME type). Returns whether it is pinned now.
     * Unpinning re-applies the limit to the history, which can drop its oldest entry.
     */
    fun togglePin(entry: Entry): Boolean {
        if (pinnedEntries.remove(entry)) {
            entries.remove(entry)
            entries.addFirst(entry)
            while (entries.size > limit) entries.removeLast()
            return false
        }
        entries.remove(entry)
        pinnedEntries.addFirst(entry)
        return true
    }

    /**
     * Captures the current clip, if there is one worth keeping.
     *
     * Skips clips the source marked sensitive — password managers set that flag precisely so
     * keyboards do not do what this class does.
     */
    fun record(clipboard: ClipboardManager?): Boolean = readEntry(clipboard)?.let(::add) ?: false

    /** The bookkeeping half of [record], separated so it can be tested without a live clipboard. */
    internal fun add(entry: Entry): Boolean {
        if (entry is Entry.Text && entry.text.isEmpty()) return false
        if (entry in pinnedEntries) {
            // Re-copying a pinned clipping moves it to the top of the pinned group rather
            // than duplicating it into the history. Already at the top means this is the
            // poller seeing the same clip again, which is not a change worth reporting.
            if (pinnedEntries.firstOrNull() == entry) return false
            pinnedEntries.remove(entry)
            pinnedEntries.addFirst(entry)
            return true
        }
        if (entries.firstOrNull() == entry) return false
        // A re-copy of something already held moves it to the front instead of duplicating it.
        entries.remove(entry)
        entries.addFirst(entry)
        while (entries.size > limit) entries.removeLast()
        return true
    }

    internal fun add(text: String): Boolean = add(Entry.Text(text))

    companion object {
        /** Reads off the UI thread without touching the history, which stays owned by the UI thread. */
        internal fun readEntry(clipboard: ClipboardManager?): Entry? = runCatching {
            val clip = clipboard?.primaryClip ?: return@runCatching null
            if (isSensitive(clip.description)) return@runCatching null
            // An image clip (a copied screenshot, say) carries a content URI and an image
            // MIME type; prefer it over the text coercion, which would be a file path.
            val mimeTypes = clip.description?.let { description ->
                (0 until description.mimeTypeCount).map { description.getMimeType(it) }
            }.orEmpty()
            val imageMime = mimeTypes.firstOrNull { it.startsWith("image/") }
            if (imageMime != null) {
                val uri = (0 until clip.itemCount)
                    .firstNotNullOfOrNull { clip.getItemAt(it)?.uri }
                if (uri != null) return@runCatching Entry.Image(uri, imageMime)
            }
            val text = (0 until clip.itemCount)
                .mapNotNull { clip.getItemAt(it)?.coerceToText(null)?.toString() }
                .joinToString("\n")
                .trim()
                .takeIf { it.isNotEmpty() }
            text?.let { Entry.Text(it) }
        }.onFailure { Log.w(TAG, "clipboard unreadable", it) }.getOrNull()

        /** Text-only read, kept for callers that only care about text. */
        internal fun readText(clipboard: ClipboardManager?): String? =
            (readEntry(clipboard) as? Entry.Text)?.text

        private fun isSensitive(description: ClipDescription?): Boolean {
            val extras = description?.extras ?: return false
            // ClipDescription.EXTRA_IS_SENSITIVE is API 33; the string is the same on older releases,
            // where an app that knows about it can still set it.
            return extras.getBoolean("android.content.extra.IS_SENSITIVE", false)
        }

        private const val TAG = "ClipboardHistory"
        private const val LIMIT = 20
    }
}
