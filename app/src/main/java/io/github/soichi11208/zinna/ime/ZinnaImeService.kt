package io.github.soichi11208.zinna.ime

import android.Manifest
import android.content.Context
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.SharedPreferences
import android.database.ContentObserver
import android.content.ContentUris
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.MediaStore
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.SpannableString
import android.text.TextUtils
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.UnderlineSpan
import android.util.Log
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnAttach
import androidx.core.view.updatePadding
import io.github.soichi11208.zinna.R
import io.github.soichi11208.zinna.keyboard.CandidateStripView
import io.github.soichi11208.zinna.keyboard.IconChipTextView
import io.github.soichi11208.zinna.keyboard.InputFieldView
import io.github.soichi11208.zinna.keyboard.FlowLayout
import io.github.soichi11208.zinna.keyboard.KeyboardWindowLayout
import io.github.soichi11208.zinna.keyboard.explicitImeWindowWidthPx
import io.github.soichi11208.zinna.keyboard.shouldAttemptPanelReshow
import io.github.soichi11208.zinna.keyboard.totalHeightCapPx
import io.github.soichi11208.zinna.keyboard.SpareSpaceMode
import io.github.soichi11208.zinna.keyboard.SpaceSlideMode
import io.github.soichi11208.zinna.keyboard.isKanaPlane
import io.github.soichi11208.zinna.keyboard.isLanguagePlane
import io.github.soichi11208.zinna.keyboard.isSymbolAreaLayout
import io.github.soichi11208.zinna.keyboard.resolveLayoutRequest
import io.github.soichi11208.zinna.keyboard.resolveSymbolReturn
import io.github.soichi11208.zinna.keyboard.withoutCommaPeriodKeys
import io.github.soichi11208.zinna.keyboard.withoutLanguageSwitchKeys
import io.github.soichi11208.zinna.keyboard.withSymbolReturnKey
import io.github.soichi11208.zinna.keyboard.withThreeStateSymbolLabel
import io.github.soichi11208.zinna.keyboard.FlickDirection
import io.github.soichi11208.zinna.keyboard.FlickGuideStyle
import io.github.soichi11208.zinna.keyboard.FlickKeyboardView
import io.github.soichi11208.zinna.keyboard.InputStyle
import io.github.soichi11208.zinna.keyboard.KeyAction
import io.github.soichi11208.zinna.keyboard.KeyOutput
import io.github.soichi11208.zinna.keyboard.KeyRow
import io.github.soichi11208.zinna.keyboard.KeySpec
import io.github.soichi11208.zinna.keyboard.InputMode
import io.github.soichi11208.zinna.keyboard.KeyboardLayout
import io.github.soichi11208.zinna.keyboard.KeyboardPlacement
import io.github.soichi11208.zinna.keyboard.KeyboardPanelView
import io.github.soichi11208.zinna.keyboard.LayoutRepository
import io.github.soichi11208.zinna.keyboard.withToggleInput
import io.github.soichi11208.zinna.settings.ImeSettings
import io.github.soichi11208.zinna.settings.SettingsActivity
import io.github.soichi11208.zinna.settings.SpaceKeyBehavior
import io.github.soichi11208.zinna.settings.VoiceProvider
import io.github.soichi11208.zinna.settings.TextShortcut
import io.github.soichi11208.zinna.settings.UserDictionaryActivity
import io.github.soichi11208.zinna.settings.matchingTextShortcuts
import io.github.soichi11208.zinna.theme.KeyboardTheme
import io.github.soichi11208.zinna.theme.MaterialYouTheme
import io.github.soichi11208.zinna.theme.withFullAlpha
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.Context as MozcContext
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.KeyEvent
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The input method itself.
 *
 * Responsibilities are kept narrow on purpose: translate [KeyOutput]s into mozc calls, and push
 * mozc's resulting [MozcSession.State] into the editor and the candidate strip. Flick geometry
 * lives in [FlickKeyboardView], conversion lives in mozc, and layout/theme data lives in
 * [LayoutRepository].
 */
class ZinnaImeService : InputMethodService() {

    private lateinit var repository: LayoutRepository
    private lateinit var settings: ImeSettings
    private lateinit var session: MozcSession

    private var keyboardView: FlickKeyboardView? = null
    private var candidateView: CandidateStripView? = null

    /** Independent input field above the strip; see [refreshInputPreview]. */
    private var inputPreviewView: InputFieldView? = null

    /** The spare-column panel beside the keys, when the setting asks for one. */
    private var sidePanelView: View? = null

    /** The window container, so fold state can reach its layout. */
    private var windowLayoutView: KeyboardWindowLayout? = null

    /** Chip grid inside the side panel in CANDIDATES mode; null otherwise. */
    private var sideCandidateGrid: FlowLayout? = null

    /** Candidates currently on the strip, mirrored into the side panel. */
    private var currentCandidates: List<MozcSession.Candidate> = emptyList()
    private var currentFocusedCandidate = -1
    private var layout: KeyboardLayout? = null

    /**
     * The kana/alphabet plane the symbol area was opened from, so
     * its return keys go back there even when the symbol plane is
     * pinned to the other family. Kept across the number plane
     * and symbol page 2; cleared on leaving the symbol area.
     */
    private var symbolOriginLayoutId: String? = null
    private var theme: KeyboardTheme = KeyboardTheme.Default

    /**
     * Whether mozc currently holds a composition. Mirrors the last rendered state so Enter can
     * decide between 確定 and the editor's action *before* it submits and destroys the evidence.
     */
    private var isComposing = false

    /** Last hide-and-reshow attempt for a shrunken panel; 0 = none yet. */
    private var lastPanelReshowAtMs = 0L
    private val panelReshowHandler = Handler(Looper.getMainLooper())
    private val panelReshowRunnable = Runnable {
        Log.i(TAG, "ime window panel reshow: requestShowSelf")
        requestShowSelf(0)
    }

    /** [ImeSettings.revision] the current input view was built from. */
    private var builtFromRevision = Int.MIN_VALUE

    /**
     * Live settings application, for the settings screen's preview.
     *
     * The settings activity shares this process, so a preference change can
     * rebuild the input view on the spot instead of waiting for the next
     * input session. Two guards: while an overlay is open (toolbar edit mode
     * writes the toolbar list, picking an emoji records it) a rebuild would
     * slam the panel shut, so the strip is refreshed in place instead; and
     * mid-dictation a rebuild would drop the voice bar. In both cases the
     * revision is noted so the next open does not rebuild either — the
     * change either already shows or is cosmetic until then.
     */
    private val settingsChangeListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            if (!::settings.isInitialized) return@OnSharedPreferenceChangeListener
            if (settings.revision == builtFromRevision) return@OnSharedPreferenceChangeListener
            when {
                overlayOpen -> {
                    builtFromRevision = settings.revision
                    if (!isComposing) showIdleActions()
                }
                voiceListening -> builtFromRevision = settings.revision
                inputViewShown -> {
                    setInputView(onCreateInputView())
                    showIdleActions()
                }
                // Hidden: onStartInputView rebuilds on the revision check.
            }
        }

    private val clipboard = ClipboardHistory()
    private var clipboardManager: ClipboardManager? = null
    private enum class StripContent { IDLE_ACTIONS, CANDIDATES, CLIPBOARD }
    private var stripContent = StripContent.IDLE_ACTIONS
    private val clipboardUiHandler = Handler(Looper.getMainLooper())
    private val clipboardPoller = Executors.newSingleThreadScheduledExecutor()
    private var clipboardPollingActive = false
    private val clipboardListener = ClipboardManager.OnPrimaryClipChangedListener {
        val entry = ClipboardHistory.readEntry(clipboardManager)
        if (entry != null && clipboard.add(entry)) {
            onNewClip(entry)
            refreshClipboardDisplay()
        }
    }

    /**
     * Watches MediaStore for new screenshots while the service lives.
     *
     * Quest screenshots land as files, not on the clipboard, and the keyboard
     * closes the moment anything else is tapped — so the shot is taken while
     * the keyboard is hidden, and only a watcher that runs then can offer it
     * as a paste popup when the keyboard next opens. Needs the photo
     * permission to read anything back; without it the query is empty and
     * this stays silent.
     */
    private var lastScreenshotId = -1L
    private val screenshotObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            val latest = latestScreenshot() ?: return
            if (latest.first == lastScreenshotId) return
            val isFirstSeen = lastScreenshotId < 0L
            lastScreenshotId = latest.first
            // The first sighting is the baseline (whatever was newest when the
            // service started), not a fresh shot to pop up.
            if (!isFirstSeen) {
                onNewClip(
                    ClipboardHistory.Entry.Image(
                        latest.second,
                        runCatching { contentResolver.getType(latest.second) }
                            .getOrNull() ?: "image/png",
                        isScreenshot = true,
                    )
                )
                refreshClipboardDisplay()
            }
        }
    }

    /** Newest screenshot as (MediaStore id, uri), or null without permission/none. */
    private fun latestScreenshot(): Pair<Long, Uri>? {
        if (checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        return runCatching {
            contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID),
                "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?",
                arrayOf("%Screenshots%"),
                "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val id = cursor.getLong(
                    cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                )
                id to ContentUris.withAppendedId(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id,
                )
            }
        }.onFailure { Log.w(TAG, "screenshot watch query failed", it) }.getOrNull()
    }

    /** Full-panel overlay (toolbar menu / clipboard / phrases) replacing the keys. */
    private var overlayView: LinearLayout? = null
    private var overlayOpen = false

    /**
     * Secret mode: learning paused for now, whatever the setting says.
     *
     * Deliberately only a field of the service — not persisted, and separate from
     * [ImeSettings.learningEnabled] — so it clears when the IME process restarts and
     * toggling it never rewrites the user's standing preference. See
     * [effectiveLearningEnabled] for how the two combine.
     */
    private var secretMode = false

    /** Pushes the combined learning state into mozc. The only writer of that flag. */
    private fun applyLearningSetting() {
        session.learningEnabled =
            effectiveLearningEnabled(settings.learningEnabled, secretMode)
    }

    private fun toggleSecretMode() {
        secretMode = !secretMode
        applyLearningSetting()
        // Mid-composition the strip belongs to the candidates; the label there would
        // cost the user the list they are reading. The message still shows either way.
        if (!isComposing) showIdleActions()
        showVoiceMessage(
            if (secretMode) "シークレットモード ON（学習を一時停止）"
            else "シークレットモード OFF"
        )
    }

    /**
     * Newest clipping popped up on the idle strip for a one-tap paste, Gboard-style.
     *
     * Quest closes the keyboard the moment anything else is tapped, so a copy
     * almost always happens while the keyboard is hidden. The popup therefore
     * cannot require the input view to be up: a clipping caught while hidden
     * is held as pending and offered when the keyboard next opens, as long as
     * that is soon enough that it is still "the thing I just copied".
     */
    private var popupEntry: ClipboardHistory.Entry? = null
    private var popupExpiresAtMs = 0L
    private val popupHandler = Handler(Looper.getMainLooper())
    private val clearPopup = Runnable {
        popupEntry = null
        // Taken down directly, not only via showIdleActions: a popup
        // shown mid-dictation over the candidates is not the idle
        // strip's to clear, and it must still expire on time.
        candidateView?.hidePastePopup()
        if (stripContent == StripContent.IDLE_ACTIONS) showIdleActions()
    }
    private var inputViewShown = false

    private fun onNewClip(entry: ClipboardHistory.Entry) {
        if (!settings.clipboardPopup) return
        // The entry just copied, not items().first(): pinned entries sit above the
        // history there, and the popup must offer the new clipping, not a pin.
        popupEntry = entry
        popupHandler.removeCallbacks(clearPopup)
        if (inputViewShown) {
            popupExpiresAtMs = System.currentTimeMillis() + CLIP_POPUP_MS
            popupHandler.postDelayed(clearPopup, CLIP_POPUP_MS)
        } else {
            // Held until the keyboard opens; onStartInputView arms the timer.
            popupExpiresAtMs = System.currentTimeMillis() + CLIP_POPUP_PENDING_MS
        }
        // Mid-dictation the popup goes up at once, sharing the strip
        // with the partial result. The idle path would also show it,
        // but only when the strip is idle — dictating over a
        // composition leaves the candidates in charge of the strip,
        // and a screenshot taken then still deserves its popup.
        if (voiceListening && inputViewShown) {
            candidateView?.let { showPastePopupFor(entry, it) }
        }
    }

    /** Arms (or expires) the pending paste popup as the keyboard opens. */
    private fun armPendingPopup() {
        val entry = popupEntry ?: return
        if (!settings.clipboardPopup ||
            System.currentTimeMillis() > popupExpiresAtMs
        ) {
            popupEntry = null
            return
        }
        popupHandler.removeCallbacks(clearPopup)
        popupHandler.postDelayed(clearPopup, CLIP_POPUP_MS)
    }

    private fun refreshClipboardDisplay() {
        // Composition can still exist while the strip shows actions or clipboard history.
        // Refresh what is actually displayed, even if the input window is temporarily hidden.
        when (stripContent) {
            StripContent.CLIPBOARD -> showClipboardPanel()
            StripContent.IDLE_ACTIONS -> showIdleActions()
            StripContent.CANDIDATES -> Unit
        }
    }

    /** The table key the previous keystroke sent, for [endTogglingIfRepeat]. */
    private var lastTableKey: String? = null

    /**
     * When the last space landed right after a word on an ascii plane, for
     * double-space-to-period; 0 when no such space is pending. Any non-space
     * key clears it, and [tryDoubleSpacePeriod] additionally requires the
     * press to fall inside a short window, so an old "word " the cursor
     * happens to sit after never converts.
     */
    private var lastWordSpaceAtMs = 0L

    /** Text shortcuts, re-read only when the settings revision moves. */
    private var shortcutCacheRevision = Int.MIN_VALUE
    private var shortcutCache: List<TextShortcut> = emptyList()

    private fun textShortcuts(): List<TextShortcut> {
        val revision = settings.revision
        if (revision != shortcutCacheRevision) {
            shortcutCache = settings.textShortcuts
            shortcutCacheRevision = revision
        }
        return shortcutCache
    }

    /**
     * Settles a pending toggle character after [ImeSettings.toggleConfirmDelayMs] of quiet.
     *
     * The feature-phone behaviour: お chosen by five presses of あ stays お when the next あ
     * comes after a pause, instead of wrapping the cycle back to あ. Restarted by every
     * character keystroke, cancelled by anything else. See [restartToggleConfirmTimer].
     */
    private val toggleConfirmHandler = Handler(Looper.getMainLooper())
    private val toggleConfirmRunnable = Runnable {
        lastTableKey = null
        if (settings.inputMode.usesToggle && isComposing) {
            // A null state here must not go through render(): that path treats it as a lost
            // session and finishes the composition, which a mere timer expiry never warrants.
            session.stopKeyToggling()?.let { render(it) }
        }
    }

    private fun restartToggleConfirmTimer() {
        toggleConfirmHandler.removeCallbacks(toggleConfirmRunnable)
        val delayMs = settings.toggleConfirmDelayMs
        if (settings.inputMode.usesToggle && delayMs > 0) {
            toggleConfirmHandler.postDelayed(toggleConfirmRunnable, delayMs.toLong())
        }
    }

    private fun cancelToggleConfirmTimer() {
        toggleConfirmHandler.removeCallbacks(toggleConfirmRunnable)
    }

    /**
     * Voice input through the platform [SpeechRecognizer] — on Quest that is Meta's system
     * recognizer, verified on device to return Japanese partial and final results (with
     * punctuation) for the default service. The on-device recognizer has no Japanese, and
     * checkRecognitionSupport reports no languages at all, so neither is consulted: the
     * default recognizer is simply asked, and errors surface in the strip.
     */
    private var speechRecognizer: SpeechRecognizer? = null
    private var recognizerProvider: VoiceProvider? = null
    private var voiceListening = false

    /**
     * Whether the keyboard is folded away to just the strip.
     *
     * A kept state, not a dictation one: once folded it stays folded after
     * voice input ends and across keyboard close/reopen, until the user
     * taps expand. Persisted in settings; seeded from there on create and
     * on every input-view start.
     */
    private var voiceMinimized = false
    private val voiceStatusHandler = Handler(Looper.getMainLooper())
    private val clearVoiceStatus = Runnable {
        if (!voiceListening) candidateView?.setVoiceStatus(null)
    }

    private fun onMicButton() {
        if (voiceListening) {
            // Second tap: stop and take whatever was heard so far as the final result.
            runCatching { speechRecognizer?.stopListening() }
            return
        }
        cancelToggleConfirmTimer()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            // An IME service cannot request permissions; the settings screen can.
            showVoiceMessage("マイクの許可が必要です。設定画面を開きます")
            openSettings()
            return
        }
        startVoiceInput()
    }

    /**
     * The voice bar's settings button: straight to the voice category.
     * Recognition is cancelled first — leaving it running behind the
     * settings screen would keep the mic hot for no one.
     */
    private fun openVoiceSettings() {
        cancelVoiceInput()
        runCatching {
            startActivity(
                Intent(this, SettingsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(SettingsActivity.EXTRA_CATEGORY, "VOICE")
            )
        }.onFailure { Log.w(TAG, "could not open voice settings", it) }
    }

    /**
     * The toolbar theme shortcut: straight to 外観 with the active
     * custom theme open in the editor (or the theme list when a
     * preset is active, where 複製して編集 is one tap away).
     */
    private fun openThemeSettings() {
        runCatching {
            startActivity(
                Intent(this, SettingsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(SettingsActivity.EXTRA_CATEGORY, "APPEARANCE")
                    .putExtra(SettingsActivity.EXTRA_EDIT_ACTIVE_THEME, true)
            )
        }.onFailure { Log.w(TAG, "could not open theme settings", it) }
    }

    /** Opens the settings screen. From a service this needs a new task. */
    private fun openSettings() {
        runCatching {
            startActivity(
                Intent(this, SettingsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { Log.w(TAG, "could not open settings", it) }
    }

    private fun startVoiceInput() {
        val provider = settings.voiceProvider
        if (speechRecognizer != null && recognizerProvider != provider) {
            // The provider setting moved since the recognizer was bound; a
            // SpeechRecognizer is tied to one service for its whole life.
            speechRecognizer?.destroy()
            speechRecognizer = null
            recognizerProvider = null
        }
        val recognizer = speechRecognizer ?: runCatching {
            when (provider) {
                VoiceProvider.DEFAULT -> SpeechRecognizer.createSpeechRecognizer(this)
                VoiceProvider.HATCH -> SpeechRecognizer.createSpeechRecognizer(
                    this,
                    ComponentName(
                        "com.facebook.aura",
                        "com.facebook.aura.assist.HatchRecognitionService",
                    ),
                )
            }
        }.getOrNull()?.also {
            speechRecognizer = it
            recognizerProvider = provider
        }
        if (recognizer == null) {
            showVoiceMessage(
                if (provider == VoiceProvider.HATCH) {
                    "Hatchの音声認識を使えませんでした。設定で既定に戻せます"
                } else {
                    "音声認識を使えませんでした"
                }
            )
            return
        }
        recognizer.setRecognitionListener(voiceListener)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ja-JP")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        voiceListening = true
        // Gboard's logic: dictation starts with the keyboard up unless the user
        // folded it away last time; the fold state is remembered across sessions.
        voiceMinimized = settings.voiceMinimized
        voiceStatusHandler.removeCallbacks(clearVoiceStatus)
        candidateView?.expanded = false
        candidateView?.setMicListening(true)
        candidateView?.setVoiceListening(true, voiceMinimized)
        candidateView?.setVoiceStatus("聞き取り中…")
        // A clipping still inside its popup window (copied just
        // before dictation started, over a composition) shares the
        // strip with the partial result rather than waiting for
        // dictation to end.
        popupEntry?.let { entry ->
            candidateView?.let { showPastePopupFor(entry, it) }
        }
        updateKeyboardVisibility()
        runCatching { recognizer.startListening(intent) }
            .onFailure {
                Log.w(TAG, "startListening failed", it)
                endVoiceInput(message = "音声認識を開始できませんでした")
            }
    }

    /**
     * The one place that decides whether the keys are on show: hidden while an
     * overlay or the expanded candidate list covers them, or while the
     * keyboard is minimised (dictating or not); visible otherwise.
     */
    private fun updateKeyboardVisibility() {
        val hidden = overlayOpen ||
            candidateView?.expanded == true ||
            voiceMinimized
        keyboardView?.visibility = if (hidden) View.GONE else View.VISIBLE
        // The folded bar keeps a stable centred place of its own; the
        // container needs the fold state to stop applying the placement
        // width and side to it.
        windowLayoutView?.minimized = voiceMinimized
        refreshSideVisibility()
    }

    /**
     * The spare column only exists beside a visible key area: an overlay,
     * the expanded candidate list, or the minimised bar each take the whole
     * panel, and the side panel would be left floating beside nothing.
     * Whether the margin is wide enough at all is the container's call.
     */
    private fun refreshSideVisibility() {
        val show = settings.spareSpaceMode != SpareSpaceMode.NONE &&
            !overlayOpen &&
            candidateView?.expanded != true &&
            !voiceMinimized
        sidePanelView?.visibility = if (show) View.VISIBLE else View.GONE
    }

    /**
     * Folds/unfolds the keyboard and remembers the choice. Works outside
     * dictation too: the expand button is the way back from a minimised
     * bar after voice input has ended.
     */
    private fun toggleVoiceMinimized() {
        voiceMinimized = !voiceMinimized
        settings.voiceMinimized = voiceMinimized
        // Saving bumps the settings revision; noting it here keeps the change
        // listener from rebuilding the view in the middle of dictation.
        builtFromRevision = settings.revision
        candidateView?.setVoiceListening(voiceListening, voiceMinimized)
        updateKeyboardVisibility()
    }

    /** Restores the keyboard and strip after recognition ends, however it ends. */
    private fun endVoiceInput(message: String? = null) {
        voiceListening = false
        candidateView?.setMicListening(false)
        candidateView?.setVoiceListening(false, voiceMinimized)
        updateKeyboardVisibility()
        if (message != null) {
            showVoiceMessage(message)
        } else {
            candidateView?.setVoiceStatus(null)
            if (!isComposing) showIdleActions()
        }
    }

    /** Cancels recognition without committing anything, and frees the recognizer. */
    private fun cancelVoiceInput() {
        if (voiceListening) runCatching { speechRecognizer?.cancel() }
        speechRecognizer?.destroy()
        speechRecognizer = null
        recognizerProvider = null
        if (voiceListening) endVoiceInput()
    }

    /** The voice bar's ✕: discard whatever was heard, unlike the mic's stop. */
    private fun cancelVoiceByUser() {
        if (!voiceListening) return
        runCatching { speechRecognizer?.cancel() }
        endVoiceInput(message = "キャンセルしました")
    }

    private fun showVoiceMessage(message: String) {
        candidateView?.setVoiceStatus(message)
        voiceStatusHandler.removeCallbacks(clearVoiceStatus)
        voiceStatusHandler.postDelayed(clearVoiceStatus, VOICE_MESSAGE_MS)
    }

    private val voiceListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) {
            candidateView?.setVoiceRms(rmsdB)
        }
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
            if (!text.isNullOrEmpty()) candidateView?.setVoiceStatus(text)
        }

        override fun onResults(results: Bundle?) {
            val text = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
            if (text.isNullOrEmpty()) {
                endVoiceInput(message = "聞き取れませんでした")
                return
            }
            // Settle whatever was being typed first, then commit the recognised text.
            // Quest's recognizer loves ending statements with ？; optionally drop it.
            val committed = if (settings.stripVoiceQuestionMark) {
                stripTrailingQuestionMark(text)
            } else {
                text
            }
            if (isComposing) render(session.submit())
            if (committed.isNotEmpty()) currentInputConnection?.commitText(committed, 1)
            lastTableKey = null
            clientContextValid = false
            endVoiceInput()
        }

        override fun onError(error: Int) {
            Log.w(TAG, "speech recognition error $error")
            endVoiceInput(
                message = when {
                    error == SpeechRecognizer.ERROR_NO_MATCH ||
                        error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                        "聞き取れませんでした"
                    error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        "マイクの許可が必要です"
                    error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                        "音声認識が混み合っています"
                    settings.voiceProvider == VoiceProvider.HATCH ->
                        "Hatchで認識できませんでした。設定で既定に戻せます"
                    else -> "音声認識でエラーが起きました"
                }
            )
        }
    }

    /**
     * Whether [MozcSession.clientContext] still describes where the cursor actually is.
     *
     * Reading the text around the cursor is a round trip to the edited app, so it is not something
     * to do per keystroke. It only has to be right when a composition *starts* — that is the moment
     * mozc rebuilds its history from it — and the cursor cannot move under us while one is in
     * progress without [onUpdateSelection] saying so.
     */
    private var clientContextValid = false

    /** What the strip is worth when it is not covering the keyboard. */
    private var collapsedStripHeight = 0

    /** The last state mozc rendered, so the expand chip can redraw from it. */
    private var lastState: MozcSession.State? = null

    /**
     * The system-bar insets last dispatched to us.
     *
     * Kept because a view built mid-session may never be handed them again: the window's insets
     * have not changed, so nothing re-dispatches, and a fresh panel would sit at zero padding with
     * its bottom row under the navigation bar. Seeding from these makes the rebuilt view correct on
     * its first frame instead of waiting for a dispatch that may not come.
     */
    private var systemInsetLeft = 0
    private var systemInsetRight = 0
    private var systemInsetBottom = 0

    override fun onCreate() {
        super.onCreate()
        repository = LayoutRepository(this)
        settings = ImeSettings(this)
        voiceMinimized = settings.voiceMinimized
        session = MozcSession(this)
        instance = WeakReference(this)
        settings.addChangeListener(settingsChangeListener)
        // Baseline for the screenshot watcher, so the newest existing shot is
        // not offered as a fresh popup on the first keyboard open.
        lastScreenshotId = latestScreenshot()?.first ?: -1L
        runCatching {
            contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, screenshotObserver,
            )
        }.onFailure { Log.w(TAG, "screenshot observer registration failed", it) }
        // Whatever is on the clipboard now is history, not a fresh copy: record
        // it without arming the popup.
        clipboard.record(
            getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        )
        clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboardManager?.addPrimaryClipChangedListener(clipboardListener)
        clipboardPollingActive = true
        val manager = clipboardManager
        // Capture while the keyboard is hidden too. Clipboard IPC runs off the UI thread so
        // missing notifications or a slow clipboard service cannot delay keystrokes.
        clipboardPoller.scheduleWithFixedDelay({
            val entry = ClipboardHistory.readEntry(manager)
            if (entry != null) clipboardUiHandler.post {
                if (clipboardPollingActive && clipboard.add(entry)) {
                    onNewClip(entry)
                    refreshClipboardDisplay()
                }
            }
        }, 0, 250, TimeUnit.MILLISECONDS)
        if (!session.isAvailable) {
            // Without the native engine there is nothing useful to do; the keyboard still renders
            // so the user can switch away rather than being stuck with a dead input field.
            Log.e(TAG, "mozc engine unavailable — conversion disabled")
        }
    }

    override fun onCreateInputView(): View {
        // A rebuild closes whatever overlay was up, ☰ menu included,
        // so edit mode ends with it. Callers that want the menu back
        // (a toggle item tapped in it) re-show it explicitly.
        toolbarMenuOpen = false
        endToolbarEditMode()
        // A rebuild (settings preview, configuration change) keeps the plane
        // the user was on instead of bouncing back to kana every slider move.
        val loaded = (layout?.id?.let { repository.loadLayout(it) }
            ?: repository.loadLayout(settings.kanaPlaneLayout.kanaLayoutId)
            ?: repository.loadLayout(LayoutRepository.DEFAULT_LAYOUT_ID))
            ?.let { prepareLayout(it) }
        if (loaded == null) Log.e(TAG, "default layout missing from assets")
        layout = loaded
        theme = resolveTheme()

        // The panel background: candidate strip and keys sit on it at the
        // placement's fixed width, parked as the user chose. It is a backdrop only now —
        // the strip, keys, side panel and overlay are siblings placed by
        // KeyboardWindowLayout, because key rows move within the whole
        // window and the spare column lives outside the panel.
        val panel = KeyboardPanelView(this).apply {
            setBackgroundColor(this@ZinnaImeService.theme.backgroundColor)
            setBackgroundImage(settings.backgroundImage, settings.backgroundOpacity)
        }

        var windowLayout: KeyboardWindowLayout? = null
        val candidates = CandidateStripView(this).apply {
            theme = this@ZinnaImeService.theme
            stripOpacity = settings.candidateStripOpacity
            hapticStrength = settings.hapticStrength
            listener = CandidateStripView.OnCandidateSelectedListener(::onCandidateSelected)
            micListener = ::onMicButton
            // ☰ toggles: tapping it again closes the menu (and with
            // it, edit mode — see closeOverlay).
            menuListener = {
                if (toolbarMenuOpen) closeOverlay() else showToolbarMenu()
            }
            toolbarEditMode = menuEditMode
            onToolbarEditDrop = { id, rawX, rawY -> onToolbarStripDrop(id, rawX, rawY) }
            voiceCancelListener = { cancelVoiceByUser() }
            voiceToggleMinimizeListener = { toggleVoiceMinimized() }
            voiceSettingsListener = { openVoiceSettings() }
            voiceDeleteListener = {
                // Same routing as the keyboard's backspace: composition
                // first, then the editor character before the cursor.
                handleBackspace()
                refreshInputPreview()
            }
            // Expanding covers the keyboard rather than squeezing it: a two-row keyboard is not
            // usable, and there is nothing to type while reading the list anyway.
            expandedListener = CandidateStripView.OnExpandedChangeListener { open ->
                updateKeyboardVisibility()
                windowLayout?.stripExpanded = open
            }
        }
        // A full key-height strip: on a Quest panel the candidates are read at arm's length
        // through a ray, and the old 0.8 factor made them the smallest text on the keyboard.
        val stripHeight = (theme.keyHeightDp * settings.candidateStripHeightScale *
            resources.displayMetrics.density).toInt()
        collapsedStripHeight = stripHeight

        // Independent input field at the very top: on a Quest panel the
        // keys fill the view, so what is being typed is mirrored here
        // instead of only in the app behind the keyboard. Its height and
        // any strip growth come out of the key area under the total cap
        // below, so the window itself never grows past the default size.
        val preview = InputFieldView(this).apply {
            setTextColor(this@ZinnaImeService.theme.candidateTextColor)
            setHintTextColor(this@ZinnaImeService.theme.candidateTextColor)
            // Caret/selection are readouts: full alpha, never
            // faded by the key-opacity setting.
            cursorColor = this@ZinnaImeService.theme.keyPressedColor.withFullAlpha()
            selectionColor = this@ZinnaImeService.theme.keyPressedColor.withFullAlpha()
            onSelectOffsets = { start, end -> onInputFieldSelect(start, end) }
            setTextSize(
                TypedValue.COMPLEX_UNIT_SP,
                this@ZinnaImeService.theme.labelSizeSp + 2f,
            )
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(16), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(this@ZinnaImeService.theme.candidateBackgroundColor)
            }
            visibility = if (settings.showInputPreview) View.VISIBLE else View.GONE
        }
        inputPreviewView = preview
        val previewHeight = (theme.keyHeightDp * INPUT_PREVIEW_HEIGHT_FRACTION *
            resources.displayMetrics.density).toInt()
        // Total-height cap: the strip at its (thinner) default plus a
        // four-row key area, whatever plane is current. Showing the
        // preview (or a fifth row, qwerty + number row) shrinks the
        // keys rather than sinking the keyboard. The row count must
        // NOT come from the loaded plane: a rebuild while the
        // five-row plane was current — any settings change rebuilds,
        // vibration strength included — raised the cap by a key
        // height past what the Quest panel shows and the bottom row
        // slid out of sight, until a plane switch dropped the
        // natural height again. See totalHeightCapPx.
        val maxTotalHeight = totalHeightCapPx(
            theme.keyHeightDp * resources.displayMetrics.density,
            ImeSettings.DEFAULT_CANDIDATE_STRIP_HEIGHT_SCALE,
        )

        val keyboard = FlickKeyboardView(this).apply {
            theme = this@ZinnaImeService.theme
            layout = loaded
            guideOverflowTop = stripHeight.toFloat()
            guideStyle = guideStyleFor(loaded)
            flickEnabled = settings.inputMode.usesFlick
            toggleEnabled = settings.inputMode.usesToggle
            spaceSlideMode = settings.spaceSlideMode
            toggleConfirmDelayMs = settings.toggleConfirmDelayMs.toLong()
            keyAnimationsEnabled = settings.keyAnimationEnabled
            flickThresholdDp = settings.flickThresholdDp
            longPressMs = settings.longPressMs.toLong()
            showLongPressHints = settings.showQwertyLongPressHints
            labelScale = settings.keyLabelFontScale
            repeatIntervalMs = settings.repeatIntervalMs.toLong()
            hapticStrength = settings.hapticStrength
            // Rows keep the panel's width and sit at its alignment,
            // under the strip.
            rowContentFraction = settings.keyboardPlacement.widthFraction
            rowAlignment = settings.keyboardPlacement.alignment
            listener = FlickKeyboardView.OnKeyOutputListener(::onKeyOutput)
        }

        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        overlayView = overlay
        overlayOpen = false

        val sidePanel = buildSidePanel()
        sidePanelView = sidePanel

        candidateView = candidates
        // The right area is part of the strip from the first frame,
        // not something showIdleActions adds later: candidates can
        // be what a rebuild lands on.
        refreshRightActions()
        stripContent = StripContent.IDLE_ACTIONS
        keyboardView = keyboard
        // A rebuild (settings preview, configuration change) must not unfold
        // a minimised keyboard: re-apply the kept fold state to the new views.
        voiceMinimized = settings.voiceMinimized
        candidates.setVoiceListening(voiceListening, voiceMinimized)
        updateKeyboardVisibility()
        builtFromRevision = settings.revision
        applyLearningSetting()
        loaded?.let { session.applyInputStyle(effectiveInputStyle(it.inputStyle)) }
        refreshSideCandidates()
        val window = KeyboardWindowLayout(
            this,
            settings.keyboardPlacement.widthFraction,
            settings.keyboardPlacement.alignment,
            panel,
            preview,
            candidates,
            keyboard,
            sidePanel,
            overlay,
        ).apply {
            stripHeightPx = stripHeight
            previewHeightPx = previewHeight
            maxTotalHeightPx = maxTotalHeight
            // The IME window runs edge-to-edge from targetSdk 35, so it extends underneath the
            // navigation bar and the bottom key row ends up beneath the gesture pill. Padding
            // lifts the keys clear while the panel background keeps covering the strip behind
            // the bar, so the keyboard still reaches the bottom of the screen.
            // Start from what we already know, so a rebuild triggered by a settings change is
            // padded before it draws rather than after the next dispatch — which, since the
            // window's insets did not change, may never arrive.
            updatePadding(
                left = systemInsetLeft,
                right = systemInsetRight,
                bottom = systemInsetBottom,
            )
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val bars = insets.getInsets(
                    WindowInsetsCompat.Type.navigationBars() or
                        WindowInsetsCompat.Type.displayCutout()
                )
                systemInsetLeft = bars.left
                systemInsetRight = bars.right
                systemInsetBottom = bars.bottom
                view.updatePadding(left = bars.left, right = bars.right, bottom = bars.bottom)
                WindowInsetsCompat.CONSUMED
            }
            // And ask for a fresh dispatch once attached, so a stale seed (after a rotation, say)
            // is corrected rather than persisting for the rest of the session.
            doOnAttach { ViewCompat.requestApplyInsets(it) }
        }
        windowLayout = window
        windowLayoutView = window
        window.minimized = voiceMinimized
        return window
    }


    /**
     * The active custom theme's colours, a preset's, or — before
     * migration — a dropped-in theme file / the dark look.
     *
     * A user override wins because they asked for it explicitly. Otherwise this fork defaults
     * to its own black-and-purple theme with Quest-sized keys rather than the system palette:
     * a Quest panel has no wallpaper to derive colours from, and Material You's phone-sized
     * metrics were the thing being replaced.
     */
    private fun resolveTheme(): KeyboardTheme {
        val legacy = repository.loadTheme(MaterialYouTheme.ID)
            ?: KeyboardTheme.Dark
        // First run after custom themes landed: the current look
        // becomes an active custom theme, unchanged on screen.
        settings.ensureCustomThemeMigrated(legacy)
        val base = settings.currentKeyboardTheme(legacy)
        val sized = base.copy(keyHeightDp = base.keyHeightDp * ImeSettings.FIXED_KEY_HEIGHT_SCALE)
        // The dark preset is pure black always, even if the
        // toggle was flipped off while it was active.
        val pureBlack = settings.pureBlack ||
            settings.activeThemeId == ImeSettings.PRESET_DARK_ID
        val coloured = if (pureBlack) sized.asPureBlack() else sized
        return coloured.withKeyOpacity(settings.keyOpacity)
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        // Settings live in another process's Activity, so this is the first moment we can notice
        // they changed. Rebuilding only on a revision bump keeps the common case free.
        if (settings.revision != builtFromRevision) {
            setInputView(onCreateInputView())
        }
        // The learning setting may have been flipped in SettingsActivity without a
        // rebuild being due for any other reason; secret mode still ANDs over it.
        applyLearningSetting()
        if (!restarting) session.resetContext()
        cancelToggleConfirmTimer()
        lastTableKey = null
        lastWordSpaceAtMs = 0L
        clientContextValid = false
        isComposing = false
        inputViewShown = true
        // Capture the current clip in case it changed while this service was
        // not running (or while the keyboard was hidden and the poller could
        // not read it); a genuinely new one earns the paste popup.
        if (clipboard.record(clipboardManager)) {
            clipboard.items().firstOrNull { !clipboard.isPinned(it) }
                ?.let { onNewClip(it) }
        }
        armPendingPopup()
        closeOverlay()
        // Reopening the keyboard keeps the minimised state until expand is
        // tapped; closeOverlay already re-applied visibility, but the strip
        // also needs its expand button back on show.
        voiceMinimized = settings.voiceMinimized
        candidateView?.setVoiceListening(voiceListening, voiceMinimized)
        updateKeyboardVisibility()
        showIdleActions()
        reassertWindowSize("startInputView")
    }

    override fun onWindowShown() {
        super.onWindowShown()
        reassertWindowSize("windowShown")
    }

    // Never fullscreen/extract: the Quest panel is the whole surface
    // already, and an extract view would hand sizing to the system.
    override fun onEvaluateFullscreenMode(): Boolean = false

    /**
     * Switching from the Oculus keyboard can leave this keyboard
     * displayed shrunken, as if Horizon OS kept the previous IME's
     * panel size (switching from Gboard is unaffected, so it is
     * the Oculus panel, not this layout). Measured on device: the
     * offered window was 850x425 and the display itself reported
     * 850x425 at density 1.25, so neither MATCH_PARENT nor
     * requesting the display width renegotiated anything — the
     * whole configuration is shrunk. A fixed oversized width
     * (1700px) was also tried and reverted: the panel surface
     * stayed 850px and the content was clipped on the right.
     *
     * The width is therefore requested as the display's full
     * width (what MATCH_PARENT produces in the normal case, so
     * placement and the height cap are untouched), height stays
     * WRAP_CONTENT, and a shrunken display instead triggers one
     * guarded hide-and-reshow (see [maybeReshowForShrunkenPanel])
     * to test whether a fresh show renegotiates the panel. The
     * size log is the diagnostic.
     */
    private fun reassertWindowSize(where: String) {
        setExtractViewShown(false)
        val metrics = resources.displayMetrics
        window?.window?.setLayout(
            explicitImeWindowWidthPx(metrics.widthPixels),
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        val root = windowLayoutView ?: return
        root.requestLayout()
        root.post {
            root.requestLayout()
            Log.i(
                TAG,
                "ime window $where root=${root.width}x${root.height} " +
                    "decor=${window?.window?.decorView?.width}x" +
                    "${window?.window?.decorView?.height} " +
                    "display=${metrics.widthPixels}x${metrics.heightPixels} " +
                    "density=${metrics.density}",
            )
            maybeReshowForShrunkenPanel(metrics.widthPixels)
        }
    }

    /**
     * One guarded hide-and-reshow for a shrunken panel, in the
     * hope Horizon OS renegotiates the panel size on a fresh
     * show. Guards (see [shouldAttemptPanelReshow]): shrunken
     * display only, never mid-composition / mid-voice / with an
     * overlay open — hiding runs the finish-view path, which
     * cancels voice and closes overlays, and the following
     * start-input-view resets the mozc context when not
     * restarting, so an active composition would be dropped.
     * Committed editor text is not touched by hide/show. At most
     * one attempt per cooldown, so a still-shrunken reshow does
     * not loop; the pending reshow is cancelled if the input
     * session finishes or the service is destroyed first.
     */
    private fun maybeReshowForShrunkenPanel(displayWidthPx: Int) {
        val nowMs = System.currentTimeMillis()
        if (!shouldAttemptPanelReshow(
                displayWidthPx = displayWidthPx,
                nowMs = nowMs,
                lastAttemptMs = lastPanelReshowAtMs,
                isComposing = isComposing,
                voiceListening = voiceListening,
                overlayOpen = overlayOpen,
            )
        ) {
            return
        }
        lastPanelReshowAtMs = nowMs
        Log.i(
            TAG,
            "ime window panel reshow: hide-and-reshow attempt " +
                "displayWidth=$displayWidthPx",
        )
        if (!requestHideSelf(0)) {
            Log.i(TAG, "ime window panel reshow: requestHideSelf refused")
            return
        }
        panelReshowHandler.removeCallbacks(panelReshowRunnable)
        panelReshowHandler.postDelayed(panelReshowRunnable, PANEL_RESHOW_DELAY_MS)
    }

    /**
     * Rebuilds the keyboard so a light/dark switch or a wallpaper recolour is picked up. The
     * dynamic palette is read at view-creation time, so without this the keyboard keeps the colours
     * it was born with until the IME process restarts.
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // The rebuild closes whatever overlay was up, menu included,
        // so edit mode ends with it rather than surviving into a
        // strip with no menu under it.
        toolbarMenuOpen = false
        endToolbarEditMode()
        setInputView(onCreateInputView())
    }

    /**
     * The cursor moved, or the app changed the text under us.
     *
     * Two things go stale at once: what mozc was told is to the left of the cursor, and our own
     * belief that a composition is in progress. Neither survives the editor being edited by anyone
     * but us, and a composition that the app has already dropped must not keep Backspace routed
     * into mozc.
     */
    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(
            oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd,
        )
        clientContextValid = false
        // The caret may have moved without us typing (ray tap in the
        // app, cursor pad); the field must follow it.
        refreshInputPreview()
        // candidatesStart < 0 means the editor is no longer showing a composing region.
        if (candidatesStart < 0 && isComposing) {
            cancelToggleConfirmTimer()
            session.resetContext()
            isComposing = false
            lastTableKey = null
            showIdleActions()
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        inputViewShown = false
        // Keep a still-fresh popup pending for the next open instead of
        // dropping it: closing and reopening the keyboard is exactly the
        // copy-then-paste round trip the popup exists for.
        popupHandler.removeCallbacks(clearPopup)
        if (popupEntry != null) {
            popupExpiresAtMs = System.currentTimeMillis() + CLIP_POPUP_PENDING_MS
        }
        closeOverlay()
        cancelVoiceInput()
        super.onFinishInputView(finishingInput)
    }

    override fun onFinishInput() {
        super.onFinishInput()
        // The editor went away; a pending panel reshow must not
        // resurrect the keyboard over whatever comes next.
        panelReshowHandler.removeCallbacks(panelReshowRunnable)
        cancelVoiceInput()
        cancelToggleConfirmTimer()
        // Anything half-composed at this point can no longer be committed anywhere sensible.
        session.resetContext()
        currentInputConnection?.finishComposingText()
        lastTableKey = null
        candidateView?.clear()
        stripContent = StripContent.IDLE_ACTIONS
    }

    override fun onDestroy() {
        clipboardPollingActive = false
        clipboardPoller.shutdownNow()
        clipboardUiHandler.removeCallbacksAndMessages(null)
        panelReshowHandler.removeCallbacksAndMessages(null)
        popupHandler.removeCallbacksAndMessages(null)
        cancelVoiceInput()
        voiceStatusHandler.removeCallbacksAndMessages(null)
        cancelToggleConfirmTimer()
        if (::settings.isInitialized) {
            settings.removeChangeListener(settingsChangeListener)
        }
        runCatching { contentResolver.unregisterContentObserver(screenshotObserver) }
        if (instance?.get() === this) instance = null
        clipboardManager?.removePrimaryClipChangedListener(clipboardListener)
        clipboardManager = null
        session.close()
        super.onDestroy()
    }

    private fun onKeyOutput(output: KeyOutput, key: KeySpec, direction: FlickDirection) {
        // Typing takes over from dictation; the two must not write into the editor at once.
        if (voiceListening) cancelVoiceInput()
        if (settings.keySoundEnabled) {
            val audio = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            audio?.playSoundEffect(
                AudioManager.FX_KEYPRESS_STANDARD, settings.keySoundVolume
            )
        }
        // Character keys restart the settle timer below; everything else cancels it, because
        // the action itself already ends (or moves past) any pending toggle cycle.
        if (output.action !is KeyAction.Input && output.action !is KeyAction.ModifyChar) {
            cancelToggleConfirmTimer()
        }
        // Only a space press may complete a double-space; anything else
        // typed in between means the two spaces were never a pair.
        if (output.action !is KeyAction.Space) lastWordSpaceAtMs = 0L
        when (val action = output.action) {
            is KeyAction.Input -> {
                if (tryAutoSpacePunctuation(action.text)) {
                    lastTableKey = null
                } else {
                    refreshClientContext()
                    val text = autoCapitalized(action.text)
                    endTogglingIfRepeat(text)
                    render(session.sendText(text))
                    lastTableKey = text
                    restartToggleConfirmTimer()
                }
            }

            // The dakuten/small-kana cycle is a table entry, not a session command: mozc's flick
            // table maps '*' onto "advance the preceding kana one step" (あ→ぁ→あ, は→ば→ぱ→は).
            // Deliberately outside endTogglingIfRepeat: the cycle *is* mozc's toggling, so ending
            // it between two presses of this key resets は→ば→ぱ back to は.
            is KeyAction.ModifyChar -> {
                render(session.sendText(CYCLE_MODIFIER_KEY))
                restartToggleConfirmTimer()
            }

            is KeyAction.InsertSymbol -> handleSymbol(action.text)

            is KeyAction.Undo -> handleUndo()

            is KeyAction.Backspace -> handleBackspace()

            is KeyAction.Space -> handleSpace()

            // With something composing, this converts; with nothing to convert it behaves as
            // Enter. Inserting a space there would be the desktop behaviour and is not what a
            // 確定 key on a phone should do.
            is KeyAction.Convert -> when {
                settings.spaceKeyBehavior == SpaceKeyBehavior.SPACE -> handleSpace()
                isComposing -> render(session.sendSpecialKey(KeyEvent.SpecialKey.SPACE))
                else -> handleEnter()
            }

            is KeyAction.Enter -> handleEnter()

            is KeyAction.MoveCursor -> handleCursorMove(action.delta)

            is KeyAction.SpaceSlide -> handleSpaceSlide(action.direction)

            is KeyAction.SwitchLayout -> switchLayout(action.layoutId)

            // Consumed by the keyboard view, which owns the shift state because it has to draw it.
            // Reaching here would mean the view stopped intercepting it.
            is KeyAction.Shift -> Log.w(TAG, "shift reached the service; view did not consume it")

            is KeyAction.ShowImePicker -> {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showInputMethodPicker()
            }

            // Long-press on a layout-switch key, emitted by the view.
            is KeyAction.OpenSettings -> openSettings()

            // The blank slot left where a language-switch key was.
            is KeyAction.None -> Unit
        }
        // Anything that is not a character ends the run, so the key after it starts a new one.
        if (output.action !is KeyAction.Input) lastTableKey = null
    }

    /**
     * Tells mozc what is to the left of the cursor, so it can convert in context.
     *
     * mozc turns `preceding_text` into history segments the moment a composition begins, and ranks
     * against them. That is the difference between "main" + にまーじしました coming out as
     * mainにマージしました and as main二マージしました — without it every phrase is converted from a
     * standing start, and a short particle loses to whatever homophone has the better unigram cost.
     *
     * Only refreshed when no composition is in progress: that is the only moment mozc reads it, and
     * `getTextBeforeCursor` is an IPC round trip to the app being typed into.
     *
     * Password fields get the type but no text. mozc adjusts its own behaviour for them, and the
     * contents of a password box are not something to feed a converter that learns.
     */
    private fun refreshClientContext() {
        if (clientContextValid && isComposing) return

        val info = currentInputEditorInfo
        val password = isPasswordField(info?.inputType ?: 0)
        val builder = MozcContext.newBuilder().setInputFieldType(
            if (password) MozcContext.InputFieldType.PASSWORD else MozcContext.InputFieldType.NORMAL
        )
        if (!password) {
            val before = currentInputConnection?.getTextBeforeCursor(PRECEDING_TEXT_CHARS, 0)
            if (!before.isNullOrEmpty()) builder.precedingText = before.toString()
        }
        session.clientContext = builder.build()
        clientContextValid = true
    }

    /**
     * mozc must not see, learn from, or convert with what is typed into a password box. The four
     * variations below are every way Android says "this is a password".
     */
    private fun isPasswordField(inputType: Int): Boolean {
        val variation = inputType and EditorInfo.TYPE_MASK_VARIATION
        return when (inputType and EditorInfo.TYPE_MASK_CLASS) {
            EditorInfo.TYPE_CLASS_TEXT -> variation == EditorInfo.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD
            EditorInfo.TYPE_CLASS_NUMBER -> variation == EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    /**
     * The mozc table for a layout's declared style under the current settings.
     *
     * Every read of a layout's [InputStyle] goes through here so the initial load, plane
     * switches and the guide/space decisions can never disagree about which table is live.
     */
    private fun effectiveInputStyle(style: InputStyle): InputStyle =
        style.withToggleInput(settings.inputMode.usesToggle)

    /**
     * Stops mozc's toggling when the same table key arrives twice in a row.
     *
     * A 12-key plane sends mozc a table key, and the same one twice advances that key's cycle
     * instead of repeating it: "22" gives b rather than aa, and "11" on the symbol plane gives ☆
     * rather than 11. That is how a phone without flick input reaches the other characters — but
     * every one of them is on a flick direction here, so the cycle only ever gets in the way.
     *
     * STOP_KEY_TOGGLING is mozc's own command for it: it settles the pending character so the next
     * press begins a new one. Sent only on a repeat, so an ordinary keystroke still costs one round
     * trip.
     *
     * With toggle input on, the cycle is the point — あ→い→う is how the user types — so this
     * does nothing and mozc's toggling runs. The cursor keys still settle a pending character
     * (see [handleCursorMove]), which is the 区切り for typing あああ on one key.
     *
     * The dakuten key is deliberately not routed through here. Its cycle は→ば→ぱ *is* mozc's
     * toggling, and ending it between presses drops the character back to は.
     */
    private fun endTogglingIfRepeat(tableKey: String) {
        if (settings.inputMode.usesToggle) return
        if (lastTableKey == tableKey) session.stopKeyToggling()
    }

    /**
     * Uppercases a single ascii letter at a sentence start, when enabled.
     *
     * Only on the qwerty ascii plane and only with nothing composing: mid-composition
     * the preceding text is mozc's, not the editor's, and kana planes must never see
     * uppercase table keys.
     */
    private fun autoCapitalized(text: String): String {
        if (!settings.autoCapitalize || isComposing) return text
        if (layout?.inputStyle != InputStyle.QWERTY_HALFWIDTH_ASCII) return text
        if (text.length != 1 || text[0] !in 'a'..'z') return text
        val before = currentInputConnection?.getTextBeforeCursor(PRECEDING_TEXT_CHARS, 0)
        return if (shouldAutoCapitalize(before?.toString())) text.uppercase() else text
    }

    /**
     * Symbols finalise whatever is composing and then go straight into the editor.
     *
     * They are not conversion input — nobody wants "あ(" offered as a candidate — and committing
     * first means the symbol lands after the kana rather than in the middle of it.
     */
    private fun handleSymbol(text: String) {
        // Sentence punctuation on an ascii plane may take a following space
        // (doubleSpacePeriod). Decided before submitting, while the
        // composition still says what character the symbol follows.
        val autoSpace = settings.doubleSpacePeriod &&
            isAsciiPlaneLayout(layout?.id) &&
            shouldAutoSpaceAfterPunctuation(text, precedingChar())
        if (isComposing) render(session.submit())
        currentInputConnection?.commitText(if (autoSpace) "$text " else text, 1)
        if (autoSpace) clientContextValid = false
    }

    /** The character the next commit would follow: composition first, then editor. */
    private fun precedingChar(): Char? =
        if (isComposing) {
            lastState?.preedit?.lastOrNull()
        } else {
            currentInputConnection?.getTextBeforeCursor(1, 0)?.lastOrNull()
        }

    /**
     * Sentence punctuation typed through mozc on an ascii plane (the 12-key
     * plane's . , ! ? flicks), when the spacing setting wants a space after
     * it. Committed directly like a symbol — settling the composition first —
     * rather than fed to mozc, which would keep it in the preedit where no
     * following space can be attached. Returns false when the key should
     * take the ordinary mozc path: setting off, kana/symbol plane, not
     * sentence punctuation, or a number being written (3.14).
     */
    private fun tryAutoSpacePunctuation(text: String): Boolean {
        if (!settings.doubleSpacePeriod) return false
        if (!isAsciiPlaneLayout(layout?.id)) return false
        if (!shouldAutoSpaceAfterPunctuation(text, precedingChar())) return false
        cancelToggleConfirmTimer()
        if (isComposing) render(session.submit())
        currentInputConnection?.commitText("$text ", 1)
        clientContextValid = false
        return true
    }

    /**
     * Lets Mozc handle conversion or space insertion, with a fallback for unconsumed keys.
     *
     * With an empty composition, a half-width space is returned unconsumed for the client to
     * insert. Rendering that response alone would silently swallow the keystroke.
     */
    private fun handleSpace() {
        if (tryDoubleSpacePeriod()) return
        insertSpace()
        armDoubleSpacePeriod()
    }

    /**
     * The second of two quick spaces after a word becomes ". ", Gboard-style.
     *
     * Never while composing: the first space settles an ascii composition, so
     * a composition still standing at the second press means mozc is doing
     * something the rewrite should not second-guess. The kana planes are
     * excluded by layout, so 日本語の空白 never grows a period.
     */
    private fun tryDoubleSpacePeriod(): Boolean {
        if (!settings.doubleSpacePeriod) return false
        if (!isAsciiPlaneLayout(layout?.id) || isComposing) return false
        val last = lastWordSpaceAtMs
        lastWordSpaceAtMs = 0L
        if (last == 0L) return false
        if (android.os.SystemClock.uptimeMillis() - last > DOUBLE_SPACE_WINDOW_MS) {
            return false
        }
        val ic = currentInputConnection ?: return false
        val before = ic.getTextBeforeCursor(4, 0)?.toString()
        if (!shouldDoubleSpacePeriod(before)) return false
        ic.deleteSurroundingText(1, 0)
        ic.commitText(". ", 1)
        clientContextValid = false
        return true
    }

    /** Notes a just-inserted "word " so the next space can become the period. */
    private fun armDoubleSpacePeriod() {
        lastWordSpaceAtMs =
            if (settings.doubleSpacePeriod &&
                isAsciiPlaneLayout(layout?.id) &&
                !isComposing &&
                shouldDoubleSpacePeriod(
                    currentInputConnection?.getTextBeforeCursor(4, 0)?.toString()
                )
            ) {
                android.os.SystemClock.uptimeMillis()
            } else {
                0L
            }
    }

    private fun insertSpace() {
        // 半角スペース固定: a press that inserts a space inserts a half-width
        // one on every plane. While composing in CONVERT behaviour the press
        // still converts — no space lands, so there is nothing to force.
        val fullWidth = !settings.halfWidthSpaceAlways &&
            (layout?.inputStyle?.let { effectiveInputStyle(it) }?.fullWidthSpace ?: false)
        if (settings.spaceKeyBehavior == SpaceKeyBehavior.SPACE) {
            if (isComposing) render(session.submit())
            currentInputConnection?.commitText(if (fullWidth) FULL_WIDTH_SPACE else " ", 1)
            return
        }
        if (settings.halfWidthSpaceAlways && !isComposing) {
            currentInputConnection?.commitText(" ", 1)
            showIdleActions()
            return
        }
        val state = session.sendSpecialKey(KeyEvent.SpecialKey.SPACE)
        if (state == null || !state.consumed) {
            currentInputConnection?.commitText(if (fullWidth) FULL_WIDTH_SPACE else " ", 1)
        }
        render(state)
    }

    private fun handleBackspace() {
        // Route from the state before sending Backspace. Deleting the final composing character
        // returns an empty Mozc state, but that must not turn the same key into an editor delete.
        val hadComposition = isComposing
        val state = session.sendSpecialKey(KeyEvent.SpecialKey.BACKSPACE)
        val ic = currentInputConnection
        if (ic != null) {
            // Asked rather than remembered: the editor moves its own selection — a long-press, a
            // drag of the handles, Select All from its own menu — and only some of that reaches
            // onUpdateSelection. A null answer means the editor will not say, so the ordinary
            // single-character delete stands.
            val hasSelection = !ic.getSelectedText(0).isNullOrEmpty()
            when (BackspaceRouting.editorDeletion(hadComposition, hasSelection)) {
                EditorDeletion.NONE -> Unit
                // Committing empty text is what replaces a selection; deleting around it would not.
                EditorDeletion.SELECTION -> ic.commitText("", 1)
                EditorDeletion.PRECEDING_CHARACTER -> ic.deleteSurroundingText(1, 0)
            }
        }
        render(state)
    }

    /** Undo belongs to the edited app: Mozc has no history of paste, cut, or direct insertions. */
    private fun handleUndo() {
        val ic = currentInputConnection ?: return
        // Finish the active composition before the app restores its own edit history. Keeping
        // the engine's old preedit would reinsert the undone text on the next keystroke.
        ic.finishComposingText()
        session.resetContext()
        isComposing = false
        lastState = null
        lastTableKey = null
        clientContextValid = false

        val now = android.os.SystemClock.uptimeMillis()
        // Context-menu Undo is not implemented by every InputConnection (including some web
        // editors). The standard shortcut reaches the editor's own keyboard handler instead.
        for (action in intArrayOf(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP)) {
            ic.sendKeyEvent(android.view.KeyEvent(
                now, now, action, android.view.KeyEvent.KEYCODE_Z, 0,
                android.view.KeyEvent.META_CTRL_ON,
                android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
                android.view.KeyEvent.FLAG_SOFT_KEYBOARD,
                android.view.InputDevice.SOURCE_KEYBOARD,
            ))
        }
        showIdleActions()
    }

    /**
     * 確定 when something is composing, otherwise the editor's own Enter.
     *
     * The composing check has to happen *before* submitting — after a successful SUBMIT the
     * composition is by definition gone, so inspecting the resulting state would make every Enter
     * also fire the editor action and send the message you were only trying to finalise.
     */
    private fun handleEnter() {
        val ic = currentInputConnection ?: return
        if (isComposing) {
            render(session.submit())
            return
        }
        val info = currentInputEditorInfo
        val imeOptions = info?.imeOptions ?: 0
        val inputType = info?.inputType ?: 0
        val target = EnterRouting.targetFor(imeOptions, inputType)

        // Logged because which branch a field lands in is not knowable from here — the descriptor
        // is whatever the app chose to declare. When Enter misbehaves somewhere, this says why.
        Log.d(TAG, "enter: imeOptions=0x${imeOptions.toString(16)} " +
            "inputType=0x${inputType.toString(16)} -> $target")

        when (target) {
            EnterRouting.Target.ACTION ->
                ic.performEditorAction(imeOptions and EditorInfo.IME_MASK_ACTION)

            EnterRouting.Target.NEWLINE -> ic.commitText("\n", 1)

            EnterRouting.Target.KEY_EVENT -> {
                val now = android.os.SystemClock.uptimeMillis()
                val enter = android.view.KeyEvent.KEYCODE_ENTER
                ic.sendKeyEvent(
                    android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, enter, 0)
                )
                ic.sendKeyEvent(
                    android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, enter, 0)
                )
            }
        }
    }

    private fun handleCursorMove(delta: Int) {
        // With toggle input on, ▶ during a composition is the 区切り key: it settles the
        // pending toggle character and nothing else. Sending RIGHT on to mozc as well would
        // move the segment focus, wrapping from the last segment back to the first — the
        // composition appears to jump to its beginning instead of settling.
        if (settings.inputMode.usesToggle && delta > 0 && isComposing) {
            session.stopKeyToggling()?.let { render(it) }
            return
        }
        session.stopKeyToggling()
        val special = if (delta < 0) KeyEvent.SpecialKey.LEFT else KeyEvent.SpecialKey.RIGHT
        val state = session.sendSpecialKey(special)
        if (state != null && state.hasComposition) {
            render(state)
            return
        }
        // Outside a composition, move the editor caret instead.
        moveEditorCaret(delta)
    }

    /** Moves the editor caret by [delta] characters, clamped to the text. */
    private fun moveEditorCaret(delta: Int) {
        val ic = currentInputConnection ?: return
        val extracted = ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) ?: return
        val target = (extracted.selectionStart + delta).coerceIn(0, extracted.text?.length ?: 0)
        ic.setSelection(target, target)
    }

    /**
     * A sideways slide on the space key, one emission per step.
     *
     * Language mode toggles kana/alphabet whichever way the slide
     * went — with two languages, Samsung's next/previous cycle lands
     * on the other one either way — and only from those planes; the
     * symbol/number planes keep their return keys instead. Cursor
     * mode walks the editor caret a step per emission, committing
     * any composition first (like the cursor pad) so the caret the
     * user sees is the one that moves, rather than mozc's segment
     * focus wrapping inside a half-typed word.
     */
    private fun handleSpaceSlide(direction: Int) {
        when (settings.spaceSlideMode) {
            SpaceSlideMode.LANGUAGE -> {
                if (!isLanguagePlane(layout?.id)) return
                switchLayout(
                    if (isKanaPlane(layout?.id)) {
                        settings.asciiPlaneLayout.asciiLayoutId
                    } else {
                        settings.kanaPlaneLayout.kanaLayoutId
                    },
                )
            }
            SpaceSlideMode.CURSOR -> {
                if (isComposing) {
                    render(session.submit())
                    lastTableKey = null
                    keyboardView?.resetTogglePreview()
                }
                moveEditorCaret(direction)
            }
        }
    }

    private fun switchLayout(layoutId: String) {
        // A return key inside the symbol area goes back to the
        // plane the area was opened from, not to the symbol
        // family's own kana/alphabet plane. That target is exact,
        // so it skips the per-plane resolution below.
        val returnTarget = resolveSymbolReturn(layoutId, layout?.id, symbolOriginLayoutId)
        // The layouts point inside their own family; the user's style decides which family the
        // kana and alphabet planes actually come from, so every switch goes through it.
        val resolved = if (returnTarget != layoutId) {
            returnTarget
        } else {
            resolveLayoutRequest(
                requested = layoutId,
                kana = settings.kanaPlaneLayout,
                ascii = settings.asciiPlaneLayout,
                symbolPlane = settings.symbolPlaneLayout,
                threeState = settings.threeStateKeyboard,
                currentLayoutId = layout?.id,
            )
        }
        // Where the symbol area's return key will go after this
        // switch, computed before loading so the loaded plane can
        // be labelled for it.
        val nextOrigin = when {
            isSymbolAreaLayout(resolved) && isLanguagePlane(layout?.id) -> layout?.id
            isSymbolAreaLayout(resolved) -> symbolOriginLayoutId
            else -> null
        }
        val next = repository.loadLayout(resolved)?.let { prepareLayout(it, nextOrigin) }
        if (next == null) {
            Log.w(TAG, "layout $resolved not found; staying on ${layout?.id}")
            return
        }
        // Finalise before swapping planes so a half-typed kana is not silently discarded.
        render(session.submit())
        lastTableKey = null
        symbolOriginLayoutId = nextOrigin
        layout = next
        keyboardView?.layout = next
        // Set alongside the layout, not once at view creation: the guide depends on which plane is
        // showing, and switching planes never rebuilds the view.
        keyboardView?.guideStyle = guideStyleFor(next)
        session.applyInputStyle(effectiveInputStyle(next.inputStyle))
    }

    /**
     * The guide to draw on [layout], which is the user's choice everywhere except the symbol plane.
     *
     * Keyed on the input style rather than the layout id so a hand-written layout gets the same
     * treatment, and so the plain number pad — where no key offers a flick worth previewing — is
     * left out.
     */
    /**
     * Prepends a 1-0 row to the qwerty planes when the setting is on.
     *
     * Done here rather than in the layout JSON so the toggle needs no second pair of layout
     * files, and a user-supplied qwerty layout gets the row too. Digits go through Input so
     * mozc can still offer conversions for them on the kana plane.
     */
    /** Settings-driven layout transforms, applied on every plane load. */
    private fun prepareLayout(
        layout: KeyboardLayout,
        symbolOrigin: String? = symbolOriginLayoutId,
    ): KeyboardLayout =
        withSymbolReturnKey(
            withThreeStateSymbolLabel(
                withoutLanguageSwitchKeys(
                    withoutCommaPeriodKeys(withNumberRow(layout), settings.showCommaPeriodKeys),
                    settings.spaceSlideMode == SpaceSlideMode.LANGUAGE,
                ),
                settings.threeStateKeyboard,
            ),
            symbolOrigin,
        )

    private fun withNumberRow(layout: KeyboardLayout): KeyboardLayout {
        if (!settings.qwertyNumberRow) return layout
        if (layout.id != "qwerty_kana" && layout.id != "qwerty_ascii") return layout
        if (layout.rows.firstOrNull()?.keys?.firstOrNull()?.center?.label == "1") return layout
        val digits = KeyRow(
            keys = "1234567890".map { digit ->
                KeySpec(
                    center = KeyOutput(
                        label = digit.toString(),
                        action = KeyAction.Input(digit.toString()),
                    ),
                )
            },
        )
        return layout.copy(rows = listOf(digits) + layout.rows)
    }

    private fun guideStyleFor(layout: KeyboardLayout?): FlickGuideStyle =
        if (settings.showAllDirectionsOnSymbolPlane &&
            layout?.inputStyle?.let { effectiveInputStyle(it) } == InputStyle.TOGGLE_FLICK_NUMBER
        ) {
            FlickGuideStyle.DIRECTIONS
        } else {
            settings.flickGuideStyle
        }

    /**
     * Moves the caret to where mozc put it inside the composition.
     *
     * `setComposingText` cannot do this itself: its `newCursorPosition` is measured from outside
     * the span — past its end for a positive value, before its start for anything else — so the
     * one place it cannot leave the caret is in the middle. Pressing ◀ over a half-typed word
     * therefore moved mozc's cursor while the editor kept drawing the caret at the end, and the
     * next keystroke appeared somewhere the user was not looking.
     *
     * Only runs when the caret is not already at the end, which is every ordinary keystroke, so
     * typing pays nothing for it. Must follow `endBatchEdit`, or the position read back is the one
     * from before this render.
     */
    private fun placeComposingCaret(ic: InputConnection, state: MozcSession.State) {
        if (state.preedit.isEmpty() || state.preeditCursor >= state.preedit.length) return
        val extracted = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return
        // setComposingText left the caret just past the composition, which is the only fixed point
        // we can measure its start from — the editor never tells us where it put the span.
        val start = extracted.startOffset + extracted.selectionStart - state.preedit.length
        if (start < 0) return
        val target = start + state.preeditCursor
        ic.setSelection(target, target)
    }

    /**
     * Tap / drag in the independent input field: move the editor's
     * cursor (or selection) to the tapped character, like the
     * Quest stock keyboard's field.
     *
     * Display offsets translate by delta from the field's current
     * caret position, which needs no absolute mapping: the field
     * shows text before + composition + selection + text after,
     * length-preserving (newlines become one ⏎ each), so a display
     * delta is an editor delta. A live composition is submitted
     * first — tapping elsewhere is a decision to leave it — and
     * the delta is measured from the pre-submit caret, which sits
     * at the same text position after the commit.
     */
    private fun onInputFieldSelect(displayStart: Int, displayEnd: Int) {
        val view = inputPreviewView ?: return
        if (isPasswordField(currentInputEditorInfo?.inputType ?: 0)) return
        val ic = currentInputConnection ?: return
        val caretDisplay = view.cursorPosition
        val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)
        // Editor caret the display caret corresponds to: selection
        // end (the field draws its caret there), or the composing
        // caret, where start == end.
        val base = extracted?.selectionEnd
        if (isComposing) {
            cancelToggleConfirmTimer()
            render(session.submit())
            lastTableKey = null
            keyboardView?.resetTogglePreview()
        }
        if (base != null && base >= 0) {
            val start = (base + (displayStart - caretDisplay)).coerceAtLeast(0)
            val end = (base + (displayEnd - caretDisplay)).coerceAtLeast(0)
            ic.setSelection(minOf(start, end), maxOf(start, end))
        } else {
            // Editor would not report its selection: walk the
            // caret with DPAD keys instead. Selection via
            // shift+DPAD from the start offset.
            fun sendDpad(keyCode: Int, shift: Boolean) {
                val meta = if (shift) {
                    android.view.KeyEvent.META_SHIFT_ON or
                        android.view.KeyEvent.META_SHIFT_LEFT_ON
                } else {
                    0
                }
                ic.sendKeyEvent(
                    android.view.KeyEvent(
                        0L, 0L, android.view.KeyEvent.ACTION_DOWN, keyCode, 0, meta,
                    )
                )
                ic.sendKeyEvent(
                    android.view.KeyEvent(
                        0L, 0L, android.view.KeyEvent.ACTION_UP, keyCode, 0, meta,
                    )
                )
            }
            val startDelta = displayStart - caretDisplay
            val keyCode = if (startDelta < 0) {
                android.view.KeyEvent.KEYCODE_DPAD_LEFT
            } else {
                android.view.KeyEvent.KEYCODE_DPAD_RIGHT
            }
            repeat(kotlin.math.abs(startDelta).coerceAtMost(1000)) {
                sendDpad(keyCode, shift = false)
            }
            repeat((displayEnd - displayStart).coerceIn(0, 1000)) {
                sendDpad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT, shift = true)
            }
        }
        refreshInputPreview()
    }

    /**
     * Fills the independent input field with the editor text around the
     * cursor.
     *
     * This field is the input field as far as the user is concerned —
     * the app's own is behind the keys — so it shows the whole picture:
     * text before the cursor, the live composition underlined at its
     * real place, any selection highlighted, text after the cursor, and
     * the caret at the insertion point (inside the composition while
     * converting). Long text is fetched generously and the field
     * scrolls sideways to keep the caret in view; nothing is ellipsised
     * away. Password fields show dots only — the whole point of the
     * field is that it is readable, which is exactly what a password
     * must not be.
     */
    private fun refreshInputPreview() {
        val view = inputPreviewView ?: return
        if (!settings.showInputPreview) return
        if (isPasswordField(currentInputEditorInfo?.inputType ?: 0)) {
            view.text = "••••••••"
            view.cursorPosition = view.text.length
            return
        }
        val ic = currentInputConnection
        val preedit = if (isComposing) lastState?.preedit.orEmpty() else ""
        var before = ic?.getTextBeforeCursor(INPUT_PREVIEW_CHARS, 0)?.toString().orEmpty()
        // The editor's composing span is part of the text before the
        // cursor; drop it there so it is not shown twice.
        if (preedit.isNotEmpty() && before.endsWith(preedit)) {
            before = before.dropLast(preedit.length)
        }
        val selected = if (preedit.isEmpty()) {
            ic?.getSelectedText(0)?.toString().orEmpty()
        } else {
            ""
        }
        val after = ic?.getTextAfterCursor(INPUT_PREVIEW_AFTER_CHARS, 0)
            ?.toString().orEmpty()
        // Newlines would break the single-line field; show them as a
        // visible mark so paragraph breaks still read as breaks.
        fun shown(part: String) = part.replace("\n", "⏎")
        val beforeShown = shown(before)
        val preeditShown = shown(preedit)
        val selectedShown = shown(selected)
        val afterShown = shown(after)
        val full = SpannableString(
            beforeShown + preeditShown + selectedShown + afterShown
        )
        if (preeditShown.isNotEmpty()) {
            val start = beforeShown.length
            val end = start + preeditShown.length
            full.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            full.setSpan(
                ForegroundColorSpan(theme.keyPressedColor.withFullAlpha()),
                start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        if (selectedShown.isNotEmpty()) {
            val start = beforeShown.length + preeditShown.length
            full.setSpan(
                BackgroundColorSpan(theme.keyPressedColor.withFullAlpha()),
                start, start + selectedShown.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        view.text = full
        view.cursorPosition = when {
            preeditShown.isNotEmpty() -> beforeShown.length +
                (lastState?.preeditCursor ?: preeditShown.length)
                    .coerceIn(0, preeditShown.length)
            selectedShown.isNotEmpty() ->
                beforeShown.length + selectedShown.length
            else -> beforeShown.length
        }
    }

    private fun render(state: MozcSession.State?) {
        // No editor connection happens in the settings preview (the real IME
        // shown with no input field): composition and candidates still render
        // so keys feel alive, only the writes into an editor are skipped.
        val ic = currentInputConnection
        if (state == null) {
            if (ic != null) recoverFromLostSession(ic) else showIdleActions()
            return
        }

        val hadComposition = isComposing
        val removeOldEditorComposition =
            BackspaceRouting.shouldRemoveOldEditorComposition(
                hadComposition = hadComposition,
                nextHasComposition = state.hasComposition,
                committedText = state.committedText,
            )
        if (ic != null) {
            ic.beginBatchEdit()
            if (state.committedText.isNotEmpty()) {
                ic.commitText(state.committedText, 1)
            }
            if (state.preedit.isEmpty()) {
                if (removeOldEditorComposition) {
                    // finishComposingText would confirm the stale one-character span instead.
                    ic.commitText("", 1)
                } else {
                    ic.finishComposingText()
                }
            } else {
                val styled = SpannableString(state.preedit).apply {
                    setSpan(UnderlineSpan(), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                ic.setComposingText(styled, 1)
            }
            ic.endBatchEdit()

            placeComposingCaret(ic, state)
        }

        isComposing = state.hasComposition
        lastState = state

        // Text shortcuts ride at the head of the strip when the composition
        // is exactly a registered reading. Negative ids mark them as ours:
        // onCandidateSelected commits those verbatim instead of asking mozc
        // to select (and learn from) a candidate it never made. An expansion
        // mozc already offers is not duplicated.
        val shortcutCandidates = if (state.hasComposition) {
            matchingTextShortcuts(textShortcuts(), state.preedit)
                .filter { shortcut ->
                    state.candidates.none { it.text == shortcut.expansion }
                }
                .mapIndexed { index, shortcut ->
                    MozcSession.Candidate(id = -(index + 1), text = shortcut.expansion)
                }
        } else {
            emptyList()
        }
        val candidates = shortcutCandidates + state.candidates
        if (candidates.isEmpty()) {
            candidateView?.expanded = false
            showIdleActions()
        } else {
            stripContent = StripContent.CANDIDATES
            val focused = if (state.focusedCandidateIndex >= 0) {
                state.focusedCandidateIndex + shortcutCandidates.size
            } else {
                -1
            }
            candidateView?.setCandidates(candidates, focused)
            currentCandidates = candidates
            currentFocusedCandidate = focused
            refreshSideCandidates()
        }
        refreshInputPreview()
    }


    /**
     * Puts the keyboard back into a usable state after mozc failed to answer.
     *
     * A null response means the call across JNI did not complete, so what mozc believes is now
     * unknown — but the editor is still showing the composing span from the last successful render,
     * and [isComposing] still says a composition exists. Leaving both is what wedges the keyboard:
     * Backspace routes to mozc because a composition is believed to exist, mozc has nothing to
     * delete, and the key stops doing anything at all.
     *
     * The composition is finished rather than dropped. The characters were typed on purpose, so
     * they stay in the editor as ordinary text; only the ability to keep converting them is lost.
     */
    private fun recoverFromLostSession(ic: android.view.inputmethod.InputConnection) {
        Log.w(TAG, "no response from mozc; finishing the composition and resetting state")
        if (isComposing) ic.finishComposingText()
        isComposing = false
        lastTableKey = null
        showIdleActions()
    }

    /**
     * Commits a candidate the user tapped.
     *
     * mozc's candidates are selected by id so it can learn from the choice. Anything with an id we
     * made up (a text shortcut's negative id) is not mozc's to select, so it is committed as
     * plain text after telling mozc to finish what it was composing.
     */
    private fun onCandidateSelected(candidate: MozcSession.Candidate) {
        keyboardView?.resetTogglePreview()
        cancelToggleConfirmTimer()
        lastWordSpaceAtMs = 0L
        candidateView?.expanded = false
        if (candidate.id >= 0) {
            render(session.selectCandidate(candidate.id))
            return
        }
        session.revert()
        isComposing = false
        currentInputConnection?.commitText(candidate.text, 1)
        lastTableKey = null
        showIdleActions()
    }

    /**
     * One toolbar/menu entry. [id] is what [ImeSettings.toolbarItems] stores.
     *
     * [selected] marks a toggle that is currently on (secret mode): the menu chip takes
     * the pressed-key colour, and the label itself carries the state for the strip.
     * Items absent from the stored toolbar list live in the menu only, so adding an
     * item here never rearranges an existing user's toolbar.
     */
    private class ToolbarItem(
        val id: String,
        val label: String,
        /** Icon shown on the icon-only toolbar and beside the menu label. */
        val iconRes: Int,
        val selected: Boolean = false,
        val run: () -> Unit,
    )

    private fun toolbarItems(): List<ToolbarItem> = listOf(
        ToolbarItem("clipboard", CLIPBOARD_LABEL, R.drawable.ic_clipboard) {
            showClipboardPanel()
        },
        ToolbarItem("undo", UNDO_LABEL, R.drawable.ic_undo) { handleUndo() },
        ToolbarItem("settings", "設定", R.drawable.ic_settings) { openSettings() },
        // The old quick-settings panel, dissolved into individual items
        // so each can be dragged onto the toolbar or left in the menu.
        // Cycling items show their current value in the menu label.
        ToolbarItem(
            "placement",
            "配置: " + when (settings.keyboardPlacement) {
                KeyboardPlacement.LEFT -> "左寄せ"
                KeyboardPlacement.RIGHT -> "右寄せ"
                KeyboardPlacement.FULL -> "いっぱい"
            },
            R.drawable.ic_placement,
        ) {
            settings.keyboardPlacement = settings.keyboardPlacement.next()
            rebuildInputView()
        },
        ToolbarItem(
            "spare",
            "余りスペース: " + when (settings.spareSpaceMode) {
                SpareSpaceMode.NONE -> "なし"
                SpareSpaceMode.CURSOR_PAD -> "カーソルパッド"
                SpareSpaceMode.CANDIDATES -> "候補の展開表示"
            },
            R.drawable.ic_spare,
        ) {
            settings.spareSpaceMode = when (settings.spareSpaceMode) {
                SpareSpaceMode.NONE -> SpareSpaceMode.CURSOR_PAD
                SpareSpaceMode.CURSOR_PAD -> SpareSpaceMode.CANDIDATES
                SpareSpaceMode.CANDIDATES -> SpareSpaceMode.NONE
            }
            rebuildInputView()
        },
        ToolbarItem(
            "inputmode",
            "入力方式: " + when (settings.inputMode) {
                InputMode.TOGGLE -> "トグル"
                InputMode.FLICK -> "フリック"
                InputMode.BOTH -> "両方"
            },
            R.drawable.ic_input_mode,
        ) {
            settings.inputMode = when (settings.inputMode) {
                InputMode.TOGGLE -> InputMode.FLICK
                InputMode.FLICK -> InputMode.BOTH
                InputMode.BOTH -> InputMode.TOGGLE
            }
            rebuildInputView()
        },
        // Shortcut straight into theme editing. This replaced the
        // key-opacity slider item; saved placements of the old item
        // become this one (see ImeSettings.migrateToolbarItemIds).
        // Opacity itself is edited in 外観 / the theme editor.
        ToolbarItem("theme", "テーマ編集", R.drawable.ic_theme) {
            openThemeSettings()
        },
        ToolbarItem("symbols", "記号", R.drawable.ic_symbols) {
            val qwerty = layout?.id?.startsWith("qwerty") == true
            switchLayout(if (qwerty) "qwerty_symbol" else "flick_symbol")
        },
        ToolbarItem("phrases", "定型文", R.drawable.ic_phrases) { showPhrasesPanel() },
        ToolbarItem("emoji", "絵文字", R.drawable.ic_emoji) { showEmojiPanel() },
        ToolbarItem("kaomoji", "顔文字", R.drawable.ic_kaomoji) { showKaomojiPanel() },
        ToolbarItem(
            "secret",
            if (secretMode) "シークレット ON" else "シークレット OFF",
            if (secretMode) R.drawable.ic_lock else R.drawable.ic_lock_open,
            selected = secretMode,
        ) { toggleSecretMode() },
        // Voice is an ordinary toolbar item: in the right area it
        // renders as the round mic button, in the left row as an
        // icon chip, in the menu not at all (except mid-dictation,
        // when the mic is forced to the right end).
        ToolbarItem("voice", "音声入力", R.drawable.ic_mic) { onMicButton() },
        ToolbarItem("dictionary", "辞書", R.drawable.ic_dictionary) {
            runCatching {
                startActivity(
                    Intent(this, UserDictionaryActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.onFailure { Log.w(TAG, "could not open user dictionary", it) }
        },
    )

    /** A toolbar item as an icon-only strip action. */
    private fun toolbarAction(
        item: ToolbarItem,
    ): CandidateStripView.Action = CandidateStripView.Action(
        // Icon-only on the strip; the label survives as the spoken
        // name and in the ☰ menu chips, where there is room to read it.
        label = "",
        id = item.id,
        iconRes = item.iconRes,
        contentDescription = item.label,
    ) { item.run() }

    /** Pushes the stored right-area list into the strip. */
    private fun refreshRightActions() {
        val byId = toolbarItems().associateBy { it.id }
        candidateView?.setRightActions(
            settings.toolbarRightItems.mapNotNull { byId[it] }
                .map { toolbarAction(it) }
        )
    }

    /**
     * The paste popup for [entry], in the shape the clipping calls
     * for: a screenshot is preview + 「スクリーンショット」, a text
     * clip is clipboard mark + the text, any other image is preview
     * + 「貼り付け」.
     */
    private fun showPastePopupFor(
        entry: ClipboardHistory.Entry,
        view: CandidateStripView,
    ) {
        when (entry) {
            is ClipboardHistory.Entry.Text -> view.showPastePopup(
                previewText = chipLabel(entry.text),
                thumbnail = null,
                label = "",
                iconRes = R.drawable.ic_clipboard,
                contentDescription = "貼り付け: " + chipLabel(entry.text),
            ) { pasteEntry(entry) }
            is ClipboardHistory.Entry.Image -> {
                val thumbnail = runCatching {
                    contentResolver.loadThumbnail(
                        entry.uri, android.util.Size(256, 256), null,
                    )
                }.getOrNull()
                view.showPastePopup(
                    previewText = null,
                    thumbnail = thumbnail,
                    label = if (entry.isScreenshot) {
                        "スクリーンショット"
                    } else {
                        "貼り付け"
                    },
                    // No preview to show: the clipboard mark stands
                    // in at the left so the button still reads as a
                    // clipping, not a bare label.
                    iconRes = if (thumbnail == null) {
                        R.drawable.ic_clipboard
                    } else {
                        0
                    },
                    contentDescription = if (entry.isScreenshot) {
                        "スクリーンショットを貼り付け"
                    } else {
                        "画像を貼り付け"
                    },
                ) { pasteEntry(entry) }
            }
        }
    }

    /**
     * What the strip shows when there is nothing to convert: the user's toolbar.
     *
     * A just-copied clipping pops in front of it for a few seconds, Gboard-style, so the
     * common copy-then-paste round trip is one tap instead of a trip into history.
     */
    private fun showIdleActions() {
        refreshInputPreview()
        stripContent = StripContent.IDLE_ACTIONS
        currentCandidates = emptyList()
        currentFocusedCandidate = -1
        refreshSideCandidates()
        val view = candidateView ?: return
        refreshRightActions()
        // A just-copied clipping takes the centre of the strip as one
        // big paste button — toolbar gone — until it expires or is
        // pasted, when the toolbar comes back. It used to be a chip
        // shoving the toolbar aside, which was easy to miss and
        // cramped everything else. The left row is still refreshed
        // underneath, so expiry reveals the current toolbar, not a
        // stale one (and mid-dictation the popup shares the centre
        // with the partial result instead of replacing the row).
        val actions = mutableListOf<CandidateStripView.Action>()
        // Secret mode must be visible even when its toggle is not on the toolbar —
        // learning being silently off is exactly the state that needs announcing.
        // Tapping the notice turns it off. Skipped when the toggle itself is already
        // on the strip, where its ON label says the same thing.
        if (secretMode &&
            "secret" !in settings.toolbarItems &&
            "secret" !in settings.toolbarRightItems
        ) {
            actions += CandidateStripView.Action(
                "", iconRes = R.drawable.ic_lock, contentDescription = "学習停止中",
            ) { toggleSecretMode() }
        }
        val byId = toolbarItems().associateBy { it.id }
        for (id in settings.toolbarItems) {
            val item = byId[id] ?: continue
            actions += toolbarAction(item)
        }
        view.setActions(actions)
        popupEntry?.let { entry ->
            showPastePopupFor(entry, view)
            return
        }
        view.hidePastePopup()
    }

    // --- Spare column (cursor pad / expanded candidates) ---

    /**
     * Builds the side panel for the current [SpareSpaceMode]. The container
     * decides whether the margin beside the panel is wide enough to show
     * it; this only decides what is in it. NONE still gets an empty view so
     * the container's child set never changes shape.
     */
    private fun buildSidePanel(): View {
        sideCandidateGrid = null
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            // No fill of its own: the backdrop (background image included)
            // now spans the spare column too, and an opaque panel here
            // would black it out again. Buttons carry their own key faces.
            // The column is ours: taps between its buttons should not fall
            // through to whatever is behind the keyboard.
            isClickable = true
        }
        when (settings.spareSpaceMode) {
            SpareSpaceMode.NONE -> Unit
            SpareSpaceMode.CURSOR_PAD -> {
                // 2x2 of large targets: ray aim wants area, not a phone's
                // cross. ▲▼ on top, ◀▶ below, matching reading order.
                val rows = listOf(
                    listOf("▲" to CursorPadDirection.UP, "▼" to CursorPadDirection.DOWN),
                    listOf("◀" to CursorPadDirection.LEFT, "▶" to CursorPadDirection.RIGHT),
                )
                for (row in rows) {
                    val rowView = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                    }
                    for ((glyph, direction) in row) {
                        rowView.addView(
                            cursorPadButton(glyph, direction),
                            LinearLayout.LayoutParams(
                                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f,
                            ).apply {
                                setMargins(dp(4), dp(4), dp(4), dp(4))
                            },
                        )
                    }
                    panel.addView(
                        rowView,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f,
                        ),
                    )
                }
            }
            SpareSpaceMode.CANDIDATES -> {
                val grid = FlowLayout(this).apply { rowSpacing = dp(8) }
                sideCandidateGrid = grid
                panel.addView(
                    ScrollView(this).apply {
                        isVerticalScrollBarEnabled = false
                        addView(
                            grid,
                            ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ),
                        )
                    },
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.MATCH_PARENT,
                    ),
                )
            }
        }
        return panel
    }

    private enum class CursorPadDirection { LEFT, RIGHT, UP, DOWN }

    /**
     * One cursor-pad button. Fires on press and repeats while held, with
     * the same hold time and interval as the keyboard's repeatable keys, so
     * crossing a long line is one hold rather than thirty taps.
     */
    private fun cursorPadButton(glyph: String, direction: CursorPadDirection): TextView {
        val handler = Handler(Looper.getMainLooper())
        var repeat: Runnable? = null
        fun stopRepeat() {
            repeat?.let { handler.removeCallbacks(it) }
            repeat = null
        }
        return TextView(this).apply {
            text = glyph
            gravity = Gravity.CENTER
            contentDescription = when (direction) {
                CursorPadDirection.LEFT -> "カーソルを左へ"
                CursorPadDirection.RIGHT -> "カーソルを右へ"
                CursorPadDirection.UP -> "カーソルを上へ"
                CursorPadDirection.DOWN -> "カーソルを下へ"
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, theme.labelSizeSp + 8f)
            setTextColor(theme.labelColor)
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(theme.keyColor)
            }
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        view.isPressed = true
                        moveCursorFromPad(direction)
                        stopRepeat()
                        val runnable = object : Runnable {
                            override fun run() {
                                moveCursorFromPad(direction)
                                handler.postDelayed(
                                    this, settings.repeatIntervalMs.toLong(),
                                )
                            }
                        }
                        repeat = runnable
                        handler.postDelayed(runnable, settings.longPressMs.toLong())
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        view.isPressed = false
                        stopRepeat()
                        true
                    }
                    else -> true
                }
            }
        }
    }

    /**
     * Moves the editor caret from the pad. A composition is settled first:
     * the pad promises plain caret movement, not mozc segment focus or the
     * toggle 区切り that ▶ on the keys means.
     */
    private fun moveCursorFromPad(direction: CursorPadDirection) {
        cancelToggleConfirmTimer()
        if (isComposing) render(session.submit())
        session.stopKeyToggling()
        val ic = currentInputConnection ?: return
        val extracted = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return
        val text = extracted.text?.toString() ?: return
        val caret = extracted.selectionStart
        val target = when (direction) {
            CursorPadDirection.LEFT -> (caret - 1).coerceAtLeast(0)
            CursorPadDirection.RIGHT -> (caret + 1).coerceAtMost(text.length)
            CursorPadDirection.UP -> verticalCursorTarget(text, caret, up = true)
            CursorPadDirection.DOWN -> verticalCursorTarget(text, caret, up = false)
        }
        if (target != caret) ic.setSelection(target, target)
    }

    /**
     * Mirrors the strip's candidates into the side panel, wrapped over as
     * many rows as they need — the always-on version of the expanded list.
     * Rebuilt per render; the side column is narrow and the list short, and
     * this only runs while the mode is on.
     */
    private fun refreshSideCandidates() {
        val grid = sideCandidateGrid ?: return
        grid.removeAllViews()
        if (currentCandidates.isEmpty()) {
            grid.addView(
                TextView(this).apply {
                    text = "候補なし"
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, theme.labelSizeSp)
                    setTextColor(theme.candidateTextColor)
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                },
            )
            return
        }
        currentCandidates.forEachIndexed { index, candidate ->
            grid.addView(
                overlayChip(
                    candidate.text,
                    selected = index == currentFocusedCandidate,
                    horizontalPaddingDp = 14,
                    verticalPaddingDp = 10,
                ) { onCandidateSelected(candidate) },
            )
        }
    }

    // --- Full-panel overlays (menu / clipboard / phrases) ---

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun overlayChip(
        label: String,
        selected: Boolean,
        textSizeSp: Float? = null,
        horizontalPaddingDp: Int = 18,
        verticalPaddingDp: Int = 14,
        iconRes: Int = 0,
        onTap: () -> Unit,
    ): TextView =
        IconChipTextView(this).apply {
            text = label
            // Same self-drawn icon as the strip, so menu and toolbar
            // read as one set; centred with the label as a group.
            this.iconRes = iconRes
            iconTint = theme.candidateTextColor
            iconSizeDp = 26f
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp ?: theme.labelSizeSp)
            setTextColor(theme.candidateTextColor)
            setPadding(
                dp(horizontalPaddingDp), dp(verticalPaddingDp),
                dp(horizontalPaddingDp), dp(verticalPaddingDp),
            )
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(if (selected) theme.keyPressedColor else theme.keyColor)
            }
            setOnClickListener { onTap() }
        }

    /**
     * Ends toolbar drag editing. Every path that closes the ☰ menu
     * goes through here — the close chip, ☰ again, picking an item,
     * another overlay replacing the menu, the keyboard closing, a
     * configuration rebuild — so edit mode can never outlive the
     * menu it belongs to and leave the strip's taps dead.
     */
    private fun endToolbarEditMode() {
        if (!menuEditMode) return
        menuEditMode = false
        candidateView?.toolbarEditMode = false
    }

    /**
     * Shows [content] over the whole key area, Gboard-menu style. The overlay takes the
     * keyboard's measured height so the panel does not jump when it opens.
     *
     * [isToolbarMenu] marks the ☰ menu itself; any other overlay
     * replacing it closes the menu, and with it edit mode.
     */
    private fun showOverlay(
        title: String,
        headerExtra: TextView?,
        content: View,
        isToolbarMenu: Boolean = false,
    ) {
        val overlay = overlayView ?: return
        if (!isToolbarMenu && toolbarMenuOpen) {
            toolbarMenuOpen = false
            endToolbarEditMode()
        }
        // While minimised the keyboard has no height to lend; four strip
        // heights keeps the panel usable instead of wrapping to the header.
        val keyboardHeight = keyboardView?.height?.takeIf { it > 0 }
            ?: (collapsedStripHeight * 4).takeIf { it > 0 }
        overlay.removeAllViews()
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        header.addView(TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, theme.labelSizeSp + 2)
            setTextColor(theme.candidateTextColor)
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerExtra?.let { header.addView(it) }
        header.addView(overlayChip("閉じる", false, iconRes = R.drawable.ic_close) { closeOverlay() })
        overlay.addView(header)
        overlay.addView(
            content,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f,
            ),
        )
        overlay.layoutParams?.let {
            if (keyboardHeight != null) it.height = keyboardHeight
            overlay.layoutParams = it
        }
        keyboardView?.visibility = View.GONE
        overlay.visibility = View.VISIBLE
        overlayOpen = true
        refreshSideVisibility()
    }

    private fun closeOverlay() {
        toolbarMenuOpen = false
        if (menuEditMode) {
            endToolbarEditMode()
            if (!isComposing) showIdleActions()
        }
        if (!overlayOpen) return
        overlayOpen = false
        overlayView?.visibility = View.GONE
        updateKeyboardVisibility()
        if (stripContent == StripContent.CLIPBOARD) showIdleActions()
    }

    private fun chipGrid(chips: List<TextView>, columns: Int = 3): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(12))
        }
        var row: LinearLayout? = null
        chips.forEachIndexed { index, chip ->
            if (index % columns == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                column.addView(row)
            }
            row?.addView(
                chip,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) },
            )
        }
        // Pad a short last row so its chips keep the same width as every other row
        // instead of stretching across the panel (very visible in a 6-wide emoji grid).
        val remainder = if (columns > 0) chips.size % columns else 0
        if (remainder != 0) {
            repeat(columns - remainder) {
                row?.addView(
                    View(this),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) },
                )
            }
        }
        return ScrollView(this).apply { addView(column) }
    }

    /**
     * The ☰ menu: every toolbar item as a chip. The pencil toggles edit
     * mode, where chips are dragged between the menu, the left toolbar
     * row and the right area (and reordered within each), Gboard style.
     * Every drop saves and refreshes the strip behind the menu at once.
     * Closing the menu by any route ends edit mode with it.
     */
    private var menuEditMode = false

    /** True while the ☰ menu overlay is the one on show. */
    private var toolbarMenuOpen = false

    /** Items that cycle a setting in place; the menu stays open for them. */
    private val toggleItemIds = setOf("placement", "spare", "inputmode", "secret")

    private fun showToolbarMenu() {
        toolbarMenuOpen = true
        candidateView?.toolbarEditMode = menuEditMode
        val pencil = overlayChip(
            if (menuEditMode) "編集中" else "編集", menuEditMode,
            iconRes = R.drawable.ic_pencil,
        ) {
            menuEditMode = !menuEditMode
            candidateView?.toolbarEditMode = menuEditMode
            if (!isComposing) showIdleActions()
            showToolbarMenu()
        }
        if (menuEditMode) {
            // Direct drag editing, Gboard style: the menu below holds
            // only what is on neither the left row nor the right area.
            // Drag a chip up onto the actual strip above to put it
            // there — onto the right end for the right area; drag a
            // strip icon sideways to reorder or move between the row
            // and the area, or down into this menu to take it off.
            // No separate zone copy of the toolbar.
            val menuItems = toolbarItems().filter {
                it.id !in settings.toolbarItems &&
                    it.id !in settings.toolbarRightItems
            }
            val hint = TextView(this).apply {
                text = "項目を上のツールバーへドラッグ（右端へ落とすと右エリア）。アイコンは横ドラッグで並び替え・左右移動、下へドラッグでメニューへ戻ります"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, theme.labelSizeSp - 2)
                setTextColor(theme.candidateTextColor)
                setPadding(dp(16), dp(8), dp(16), dp(4))
            }
            val chips = menuItems.map { item ->
                overlayChip(item.label, item.selected, iconRes = item.iconRes) { }
            }
            chips.forEachIndexed { index, chip ->
                installMenuChipDrag(chip, menuItems[index].id, chips)
            }
            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(hint)
                addView(
                    chipGrid(chips),
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f,
                    ),
                )
            }
            showOverlay("メニュー", pencil, column, isToolbarMenu = true)
            return
        }
        val chips = toolbarItems().map { item ->
            overlayChip(
                item.label, item.selected,
                iconRes = item.iconRes,
            ) {
                if (item.id in toggleItemIds) {
                    // Cycling a setting must not slam the menu shut:
                    // run it, then re-show the menu so the label's
                    // current value updates in place. Some toggles
                    // rebuild the whole input view (which closes the
                    // menu and ends edit mode); re-showing after that
                    // lands the menu on the new views.
                    val menuWasOpen = toolbarMenuOpen
                    item.run()
                    if (menuWasOpen) showToolbarMenu()
                } else {
                    closeOverlay()
                    item.run()
                }
            }
        }
        showOverlay("メニュー", pencil, chipGrid(chips), isToolbarMenu = true)
    }

    /**
     * Drag handling for a menu chip in edit mode: the chip follows the
     * ray, and dropping it on the toolbar strip above adds the item
     * there at the drop position. Dropping anywhere else leaves it in
     * the menu.
     */
    private fun installMenuChipDrag(
        chip: TextView,
        itemId: String,
        siblings: List<TextView>,
    ) {
        var downRawX = 0f
        var downRawY = 0f
        var dragging = false
        // Rest centres of every menu slot, captured at drag start so
        // the launcher-style shuffle below never reads its own
        // animated positions back.
        var slotCenters: List<Pair<Float, Float>> = emptyList()
        var previewTarget = -1
        fun animateSiblings(target: Int) {
            if (target == previewTarget) return
            previewTarget = target
            val draggedIndex = siblings.indexOf(chip)
            siblings.forEachIndexed { index, sibling ->
                if (sibling === chip) return@forEachIndexed
                // Slot this sibling ends up in if the dragged chip
                // lands at [target]: everything between the two
                // indices slides one slot toward the vacated place
                // (sideways within a row, down/up across rows).
                val slot = when {
                    target < 0 -> index
                    draggedIndex < target && index in (draggedIndex + 1)..target ->
                        index - 1
                    target < draggedIndex && index in target until draggedIndex ->
                        index + 1
                    else -> index
                }
                val from = slotCenters.getOrNull(index)
                val to = slotCenters.getOrNull(slot)
                val tx = if (from != null && to != null) to.first - from.first else 0f
                val ty = if (from != null && to != null) to.second - from.second else 0f
                sibling.animate().cancel()
                sibling.animate().translationX(tx).translationY(ty)
                    .setDuration(180).start()
            }
        }
        chip.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    dragging = false
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging &&
                        kotlin.math.hypot(dx, dy) >
                        12 * resources.displayMetrics.density
                    ) {
                        dragging = true
                        v.alpha = 0.85f
                        // Never bringToFront(): in a LinearLayout it
                        // also moves the child to the end, jumping
                        // the slot (and the preview) sideways.
                        v.translationZ = dp(8).toFloat()
                        v.scaleX = 1.06f
                        v.scaleY = 1.06f
                        var parent = v.parent
                        while (parent is android.view.ViewGroup) {
                            parent.clipChildren = false
                            parent.clipToPadding = false
                            parent = parent.parent
                        }
                        val location = IntArray(2)
                        slotCenters = siblings.map { sibling ->
                            sibling.getLocationOnScreen(location)
                            (location[0] + sibling.width / 2f) to
                                (location[1] + sibling.height / 2f)
                        }
                        previewTarget = -1
                    }
                    if (dragging) {
                        v.translationX = dx
                        v.translationY = dy
                        candidateView?.previewExternalToolbarDrag(
                            itemId, event.rawX, event.rawY,
                        )
                        // Shuffle the menu grid only while the chip
                        // is still over it; once it is up on the
                        // strip, the strip preview takes over and
                        // the grid settles back.
                        val stripBottom = candidateView?.screenBounds()?.bottom
                        if (stripBottom != null &&
                            event.rawY <= stripBottom + dp(24)
                        ) {
                            animateSiblings(-1)
                        } else if (slotCenters.isNotEmpty()) {
                            val nearest = slotCenters.indices.minByOrNull { i ->
                                val c = slotCenters[i]
                                val ddx = event.rawX - c.first
                                val ddy = event.rawY - c.second
                                ddx * ddx + ddy * ddy
                            } ?: -1
                            animateSiblings(nearest)
                        }
                    }
                    true
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> {
                    val wasDragging = dragging
                    dragging = false
                    v.translationX = 0f
                    v.translationY = 0f
                    v.alpha = 1f
                    v.translationZ = 0f
                    v.scaleX = 1f
                    v.scaleY = 1f
                    animateSiblings(-1)
                    previewTarget = -1
                    candidateView?.clearExternalToolbarDragPreview()
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    if (wasDragging &&
                        event.actionMasked == android.view.MotionEvent.ACTION_UP
                    ) {
                        onMenuChipDrop(itemId, event.rawX, event.rawY)
                    }
                    true
                }
                else -> false
            }
        }
    }

    /**
     * Insertion index in a stored list for a drop at [rawX], given
     * the on-screen [centers] of that list's items. The drop lands
     * before the first item whose centre is right of it; past the
     * last centre it appends. [excludingId] is the item being
     * dragged, already out of both lists for the calculation.
     */
    private fun toolbarInsertIndex(
        centers: List<Pair<String, Float>>,
        stored: List<String>,
        rawX: Float,
        excludingId: String?,
    ): Int {
        val visible = centers.filter { it.first != excludingId }
        val rest = stored.filter { it != excludingId }
        val rowIndex = visible.indexOfFirst { rawX < it.second }
            .let { if (it < 0) visible.size else it }
        if (rowIndex >= visible.size) return rest.size
        val anchorAt = rest.indexOf(visible[rowIndex].first)
        return if (anchorAt >= 0) anchorAt else rest.size
    }

    /** Saves both lists and refreshes strip + menu after a drop. */
    private fun finishToolbarEditDrop(left: List<String>, right: List<String>) {
        settings.setToolbarLists(left, right)
        // The right area refreshes even mid-composition: its chips
        // are on show beside the candidates, and the next drop's
        // zone arithmetic reads their positions.
        refreshRightActions()
        if (!isComposing) showIdleActions()
        if (toolbarMenuOpen) showToolbarMenu()
    }

    private fun onMenuChipDrop(itemId: String, rawX: Float, rawY: Float) {
        val strip = candidateView ?: return
        val bounds = strip.screenBounds()
        // The strip sits directly above the overlay; allow a little
        // slack below it so aiming at its bottom edge still counts.
        if (rawY > bounds.bottom + dp(24)) return
        if (itemId in settings.toolbarItems ||
            itemId in settings.toolbarRightItems
        ) {
            return
        }
        val left = settings.toolbarItems.toMutableList()
        val right = settings.toolbarRightItems.toMutableList()
        if (rawX >= strip.rightZoneLeftScreenX()) {
            val index = toolbarInsertIndex(
                strip.rightAreaCenters(), right, rawX, excludingId = null,
            )
            right.add(index.coerceIn(0, right.size), itemId)
        } else {
            val index = toolbarInsertIndex(
                strip.toolbarRowCenters(), left, rawX, excludingId = null,
            )
            left.add(index.coerceIn(0, left.size), itemId)
        }
        finishToolbarEditDrop(left, right)
    }

    /**
     * A strip icon (left row, right area, or the mic) was dragged:
     * below the strip means back to the menu; on the strip, the
     * drop zone decides — right area or left row — and the position
     * within it the order. Voice moves like anything else.
     */
    private fun onToolbarStripDrop(itemId: String, rawX: Float, rawY: Float) {
        val strip = candidateView ?: return
        val bounds = strip.screenBounds()
        val left = settings.toolbarItems.filter { it != itemId }.toMutableList()
        val right = settings.toolbarRightItems.filter { it != itemId }
            .toMutableList()
        if (rawY <= bounds.bottom + dp(24)) {
            if (rawX >= strip.rightZoneLeftScreenX()) {
                val index = toolbarInsertIndex(
                    strip.rightAreaCenters(), right, rawX, excludingId = itemId,
                )
                right.add(index.coerceIn(0, right.size), itemId)
            } else {
                val index = toolbarInsertIndex(
                    strip.toolbarRowCenters(), left, rawX, excludingId = itemId,
                )
                left.add(index.coerceIn(0, left.size), itemId)
            }
        }
        finishToolbarEditDrop(left, right)
    }

    /** Rebuilds the input view after a toolbar-item setting change. */
    private fun rebuildInputView() {
        setInputView(onCreateInputView())
        if (!isComposing) showIdleActions()
    }

    private fun showPhrasesPanel() {
        val phrases = listOf(
            "ありがとうございます", "よろしくお願いします", "お疲れ様です", "了解です",
            "少々お待ちください", "確認します", "すみません", "おはようございます",
            "こんばんは", "おやすみなさい",
        )
        val chips = phrases.map { phrase ->
            overlayChip(phrase, false) {
                closeOverlay()
                cancelToggleConfirmTimer()
                if (isComposing) render(session.submit())
                currentInputConnection?.commitText(phrase, 1)
                showIdleActions()
            }
        }
        showOverlay("定型文", null, chipGrid(chips))
    }

    /** The tab each panel was last left on, remembered for the life of the service. */
    private var emojiTabLabel = "顔"
    private var kaomojiTabLabel = KaomojiCatalog.categories.first().label

    private fun showEmojiPanel() {
        val categories = listOf(PanelCategory("最近", settings.recentEmojis)) +
            EmojiCatalog.categories
        if (categories.none { it.label == emojiTabLabel }) emojiTabLabel = "顔"
        showCategorizedPanel(
            title = "絵文字",
            categories = categories,
            selectedLabel = emojiTabLabel,
            columns = ImeSettings.emojiColumns(settings.emojiSizeScale),
            chipTextSizeSp = (theme.labelSizeSp + 10f) * settings.emojiSizeScale,
            emptyMessage = "最近使った絵文字はまだありません",
            onSelectCategory = { label ->
                emojiTabLabel = label
                showEmojiPanel()
            },
            onPick = { emoji ->
                insertPanelText(emoji)
                settings.recordRecentEmoji(emoji)
                // Recording bumps the settings revision; noting it here keeps the next
                // input session from rebuilding the whole view over one picked emoji.
                builtFromRevision = settings.revision
                // On the 最近 tab the pick just moved to the front; redraw to show it.
                if (emojiTabLabel == "最近") showEmojiPanel()
            },
        )
    }

    private fun showKaomojiPanel() {
        if (KaomojiCatalog.categories.none { it.label == kaomojiTabLabel }) {
            kaomojiTabLabel = KaomojiCatalog.categories.first().label
        }
        showCategorizedPanel(
            title = "顔文字",
            categories = KaomojiCatalog.categories,
            selectedLabel = kaomojiTabLabel,
            columns = 2,
            chipTextSizeSp = theme.labelSizeSp,
            emptyMessage = "顔文字はありません",
            onSelectCategory = { label ->
                kaomojiTabLabel = label
                showKaomojiPanel()
            },
            onPick = { kaomoji -> insertPanelText(kaomoji) },
        )
    }

    /**
     * Category tabs over a chip grid, shared by the emoji and kaomoji panels.
     *
     * Picking an item leaves the panel open — emoji especially are picked several at a
     * time — so closing stays with the header's ✕, as in the other overlays.
     */
    private fun showCategorizedPanel(
        title: String,
        categories: List<PanelCategory>,
        selectedLabel: String,
        columns: Int,
        chipTextSizeSp: Float,
        emptyMessage: String,
        onSelectCategory: (String) -> Unit,
        onPick: (String) -> Unit,
    ) {
        val selected = categories.firstOrNull { it.label == selectedLabel }
            ?: categories.first()
        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        var selectedTab: TextView? = null
        for (category in categories) {
            val tab = overlayChip(
                category.label,
                category.label == selected.label,
                horizontalPaddingDp = 14,
                verticalPaddingDp = 10,
            ) { onSelectCategory(category.label) }
            if (category.label == selected.label) selectedTab = tab
            tabRow.addView(
                tab,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) },
            )
        }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tabScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(tabRow)
        }
        content.addView(tabScroll)
        // The panel is rebuilt on every tab switch, which would otherwise scroll the
        // tab row back to the start and leave a right-hand tab off-screen.
        selectedTab?.let { tab ->
            tabScroll.post { tabScroll.scrollTo(maxOf(0, tab.left - dp(12)), 0) }
        }
        if (selected.items.isEmpty()) {
            content.addView(TextView(this).apply {
                text = emptyMessage
                setTextColor(theme.candidateTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, theme.labelSizeSp)
                setPadding(dp(20), dp(16), dp(20), dp(16))
            })
        } else {
            content.addView(
                chipGrid(
                    selected.items.map { item ->
                        overlayChip(
                            item,
                            false,
                            textSizeSp = chipTextSizeSp,
                            horizontalPaddingDp = 6,
                            verticalPaddingDp = 12,
                        ) { onPick(item) }
                    },
                    columns,
                ),
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f,
                ),
            )
        }
        showOverlay(title, null, content)
    }

    /** Commits panel text (emoji / kaomoji) after settling any composition. */
    private fun insertPanelText(text: String) {
        cancelToggleConfirmTimer()
        if (isComposing) render(session.submit())
        currentInputConnection?.commitText(text, 1)
        lastTableKey = null
        clientContextValid = false
    }

    /**
     * Clipboard history over the whole key area: text clips, image clips, and — when the
     * photo permission is granted — recent screenshots from MediaStore, since Quest
     * screenshots land as files rather than on the clipboard.
     */
    private fun showClipboardPanel() {
        clipboard.record(clipboardManager)
        stripContent = StripContent.CLIPBOARD
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(12))
        }
        val entries = clipboard.items()
        if (entries.isEmpty()) {
            column.addView(TextView(this).apply {
                text = "クリップボード履歴はまだありません"
                setTextColor(theme.candidateTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, theme.labelSizeSp)
                setPadding(dp(8), dp(12), dp(8), dp(12))
            })
        }
        // Pinned entries come first in items(); head each group so the split is visible.
        var headerShownForPinned: Boolean? = null
        for (entry in entries) {
            val pinned = clipboard.isPinned(entry)
            if (pinned != headerShownForPinned) {
                headerShownForPinned = pinned
                column.addView(TextView(this).apply {
                    text = if (pinned) "📌 ピン留め" else "履歴"
                    setTextColor(theme.candidateTextColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, theme.labelSizeSp)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(8), dp(12), dp(8), dp(4))
                })
            }
            column.addView(clipboardRow(entry))
        }
        val screenshots = recentScreenshots()
        if (screenshots.isNotEmpty()) {
            column.addView(TextView(this).apply {
                text = "最近のスクリーンショット"
                setTextColor(theme.candidateTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, theme.labelSizeSp)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8), dp(16), dp(8), dp(8))
            })
            var row: LinearLayout? = null
            screenshots.forEachIndexed { index, uri ->
                if (index % 4 == 0) {
                    row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    column.addView(row)
                }
                // Square centre-cropped preview, larger than before: the
                // thumbnail is for recognising the shot, the pasted file
                // itself is untouched.
                val thumb = SquareImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = borderedBackground(accent = false)
                    setPadding(dp(2), dp(2), dp(2), dp(2))
                    runCatching {
                        setImageBitmap(
                            contentResolver.loadThumbnail(uri, android.util.Size(384, 384), null)
                        )
                    }
                    setOnClickListener {
                        pasteEntry(
                            ClipboardHistory.Entry.Image(
                                uri, "image/png", isScreenshot = true,
                            )
                        )
                    }
                }
                row?.addView(
                    thumb,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) },
                )
            }
        } else if (checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            column.addView(TextView(this).apply {
                text = "スクリーンショットも出すには、設定の「クリップボード」で写真へのアクセスを許可してください"
                setTextColor(theme.candidateTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, theme.labelSizeSp - 2)
                setPadding(dp(8), dp(16), dp(8), dp(8))
            })
        }
        showOverlay(
            CLIPBOARD_LABEL, null,
            ScrollView(this).apply { addView(column) },
        )
    }

    /**
     * Rounded border for clipboard entries, Nebia-toned: a muted purple edge
     * normally, the theme accent for pinned entries, so each clipping reads
     * as its own card over any background image.
     */
    private fun borderedBackground(accent: Boolean, filled: Boolean = false): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(if (filled) theme.keyColor else Color.TRANSPARENT)
            setStroke(
                dp(2),
                if (accent) theme.keyPressedColor else CLIP_BORDER_COLOR,
            )
        }

    private fun clipboardRow(entry: ClipboardHistory.Entry): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // A visible border per entry: on a translucent panel over a
            // background image, fill alone did not separate one clipping
            // from the next. Pinned entries take the accent border.
            background = borderedBackground(
                accent = clipboard.isPinned(entry), filled = true,
            )
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            setOnClickListener { pasteEntry(entry) }
        }
        // The clipping itself takes the row's spare width; the pin button keeps its own.
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        when (entry) {
            is ClipboardHistory.Entry.Text -> content.addView(TextView(this).apply {
                text = entry.text.replace(Regex("\\s+"), " ").trim()
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(theme.candidateTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, theme.labelSizeSp)
            })
            is ClipboardHistory.Entry.Image -> {
                content.addView(SquareImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = borderedBackground(accent = false)
                    setPadding(dp(2), dp(2), dp(2), dp(2))
                    runCatching {
                        setImageBitmap(
                            contentResolver.loadThumbnail(
                                entry.uri, android.util.Size(256, 256), null,
                            )
                        )
                    }
                }, LinearLayout.LayoutParams(dp(96), dp(96)))
                content.addView(TextView(this).apply {
                    text = if (entry.isScreenshot) "スクリーンショット" else "画像"
                    setTextColor(theme.candidateTextColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, theme.labelSizeSp)
                    setPadding(dp(16), 0, 0, 0)
                })
            }
        }
        row.addView(
            content,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        // Pin / unpin without pasting: the button's own click listener keeps the tap
        // from reaching the row, and the panel redraws with the entry in its new group.
        val pinned = clipboard.isPinned(entry)
        row.addView(
            overlayChip(
                if (pinned) "📌 ピン留め中" else "📌 ピン留め",
                pinned,
                horizontalPaddingDp = 14,
                verticalPaddingDp = 10,
            ) {
                clipboard.togglePin(entry)
                showClipboardPanel()
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(dp(12), 0, 0, 0) },
        )
        return row
    }

    /** Recent screenshot URIs, or empty without the photo permission. */
    private fun recentScreenshots(): List<Uri> {
        if (checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return emptyList()
        }
        return runCatching {
            val uris = mutableListOf<Uri>()
            contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID),
                "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?",
                arrayOf("%Screenshots%"),
                "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                while (cursor.moveToNext() && uris.size < 12) {
                    uris += ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        cursor.getLong(idColumn),
                    )
                }
            }
            uris
        }.onFailure { Log.w(TAG, "screenshot query failed", it) }.getOrDefault(emptyList())
    }

    private fun pasteEntry(entry: ClipboardHistory.Entry) {
        cancelToggleConfirmTimer()
        popupEntry = null
        popupHandler.removeCallbacks(clearPopup)
        closeOverlay()
        if (isComposing) render(session.submit())
        when (entry) {
            is ClipboardHistory.Entry.Text ->
                currentInputConnection?.commitText(entry.text, 1)
            is ClipboardHistory.Entry.Image -> pasteImage(entry)
        }
        lastTableKey = null
        clientContextValid = false
        showIdleActions()
    }

    private fun pasteImage(entry: ClipboardHistory.Entry.Image) {
        val ic = currentInputConnection ?: return
        val editorInfo = currentInputEditorInfo
        val mime = runCatching { contentResolver.getType(entry.uri) }
            .getOrNull() ?: entry.mimeType
        val supported = editorInfo?.contentMimeTypes?.any {
            ClipDescription.compareMimeTypes(mime, it)
        } == true
        if (!supported) {
            showVoiceMessage("このアプリには画像を貼り付けできません")
            return
        }
        val info = InputContentInfoCompat(
            entry.uri,
            ClipDescription("image", arrayOf(mime)),
            null,
        )
        val ok = runCatching {
            InputConnectionCompat.commitContent(
                ic, editorInfo, info,
                InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null,
            )
        }.getOrDefault(false)
        if (!ok) showVoiceMessage("画像を貼り付けできませんでした")
    }

    private fun chipLabel(text: String): String {
        val flattened = text.replace(Regex("\\s+"), " ").trim()
        return if (flattened.length <= CLIP_LABEL_LIMIT) flattened
        else flattened.take(CLIP_LABEL_LIMIT) + "…"
    }

    companion object {
        private const val TAG = "ZinnaImeService"

        /** Gap between hiding a shrunken panel and re-showing it. */
        private const val PANEL_RESHOW_DELAY_MS = 400L

        /** '*' in mozc's flick/12-key tables. See data/preedit/flick-hiragana.tsv upstream. */
        private const val CYCLE_MODIFIER_KEY = "*"

        /** U+3000 IDEOGRAPHIC SPACE, what a Japanese input mode types for the space key. */
        private const val FULL_WIDTH_SPACE = "　"

        private const val CLIPBOARD_LABEL = "クリップボード"
        private const val UNDO_LABEL = "元に戻す"
        private const val BACK_LABEL = "✕"

        /** How much of a clipping the paste popup previews before it stops being readable. */
        private const val CLIP_LABEL_LIMIT = 60

        /**
         * How much text to the left mozc is given. It only takes the last connective token out of
         * this, so a short window is enough and keeps the round trip small.
         */
        private const val PRECEDING_TEXT_CHARS = 64
        private const val INPUT_PREVIEW_CHARS = 500
        private const val INPUT_PREVIEW_AFTER_CHARS = 200

        /** Preview field height as a fraction of one key height. */
        private const val INPUT_PREVIEW_HEIGHT_FRACTION = 0.55f

        /** How long a voice status message stays in the strip. */
        private const val VOICE_MESSAGE_MS = 1800L

        /** How long a just-copied clipping pops up on the idle strip. */
        private const val CLIP_POPUP_MS = 8000L

        /**
         * How long a clipping caught while the keyboard was hidden stays
         * pending for the next open. Long enough for copy → switch app →
         * tap field; short enough that yesterday's copy never pops up.
         */
        private const val CLIP_POPUP_PENDING_MS = 120_000L

        /** Muted Nebia purple for clipboard entry borders. */
        private val CLIP_BORDER_COLOR = Color.rgb(0x4A, 0x3A, 0x7A)

        /**
         * The running service, for the settings screen's live preview.
         *
         * requestShowSelf/requestHideSelf are InputMethodService methods, so
         * the settings activity — same process — asks through here. Weak, and
         * cleared in onDestroy; null means this IME is not the selected one
         * (or has not run yet), which the settings screen reports instead of
         * pretending the preview opened.
         */
        private var instance: WeakReference<ZinnaImeService>? = null

        /** Shows the real IME over the settings screen. False if not running. */
        fun requestPreviewShow(): Boolean {
            val service = instance?.get() ?: return false
            if (android.os.Build.VERSION.SDK_INT < 28) return false
            return runCatching {
                service.requestShowSelf(0)
                true
            }.getOrDefault(false)
        }

        /** Hides the preview IME again. */
        fun requestPreviewHide() {
            val service = instance?.get() ?: return
            if (android.os.Build.VERSION.SDK_INT < 28) return
            runCatching { service.requestHideSelf(0) }
        }

        /** Whether the service is alive, i.e. this IME is the selected one. */
        fun isRunning(): Boolean = instance?.get() != null

        /**
         * How soon the second space must follow the first to become ". ".
         * Long enough for a deliberate double-tap on a ray-aimed panel,
         * short enough that pausing after a word and spacing again is safe.
         */
        private const val DOUBLE_SPACE_WINDOW_MS = 800L
    }
}

/**
 * Whether mozc may learn right now: the standing setting AND not secret mode.
 *
 * Secret mode only ever subtracts — turning it off returns to whatever the setting
 * says, including "off", rather than forcing learning back on.
 */
internal fun effectiveLearningEnabled(settingEnabled: Boolean, secretMode: Boolean): Boolean =
    settingEnabled && !secretMode

/**
 * An [ImageView] that measures itself square: height follows the width the
 * grid column gives it. With CENTER_CROP the preview is a centre square of
 * the image; the underlying file is never modified.
 */
private class SquareImageView(context: Context) : ImageView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        if (width > 0) {
            val square = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)
            super.onMeasure(square, square)
        } else {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }
}
