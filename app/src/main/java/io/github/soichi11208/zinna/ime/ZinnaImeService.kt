package io.github.soichi11208.zinna.ime

import android.Manifest
import android.content.Context
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentUris
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.MediaStore
import android.util.TypedValue
import android.view.Gravity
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
import android.text.Spanned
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
import io.github.soichi11208.zinna.keyboard.CenteredWidthLayout
import io.github.soichi11208.zinna.keyboard.FlickDirection
import io.github.soichi11208.zinna.keyboard.FlickGuideStyle
import io.github.soichi11208.zinna.keyboard.FlickKeyboardView
import io.github.soichi11208.zinna.keyboard.InputStyle
import io.github.soichi11208.zinna.keyboard.KeyAction
import io.github.soichi11208.zinna.keyboard.KeyOutput
import io.github.soichi11208.zinna.keyboard.KeyRow
import io.github.soichi11208.zinna.keyboard.KeySpec
import io.github.soichi11208.zinna.keyboard.KeyboardLayout
import io.github.soichi11208.zinna.keyboard.KeyboardPanelView
import io.github.soichi11208.zinna.keyboard.LayoutRepository
import io.github.soichi11208.zinna.keyboard.resolvePlaneLayout
import io.github.soichi11208.zinna.keyboard.withToggleInput
import io.github.soichi11208.zinna.settings.ImeSettings
import io.github.soichi11208.zinna.settings.SettingsActivity
import io.github.soichi11208.zinna.settings.SpaceKeyBehavior
import io.github.soichi11208.zinna.settings.UserDictionaryActivity
import io.github.soichi11208.zinna.theme.KeyboardTheme
import io.github.soichi11208.zinna.theme.MaterialYouTheme
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.Context as MozcContext
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.KeyEvent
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
    private var layout: KeyboardLayout? = null
    private var theme: KeyboardTheme = KeyboardTheme.Default

    /**
     * Whether mozc currently holds a composition. Mirrors the last rendered state so Enter can
     * decide between 確定 and the editor's action *before* it submits and destroys the evidence.
     */
    private var isComposing = false

    /** [ImeSettings.revision] the current input view was built from. */
    private var builtFromRevision = Int.MIN_VALUE

    private val clipboard = ClipboardHistory()
    private var clipboardManager: ClipboardManager? = null
    private enum class StripContent { IDLE_ACTIONS, CANDIDATES, CLIPBOARD }
    private var stripContent = StripContent.IDLE_ACTIONS
    private val clipboardUiHandler = Handler(Looper.getMainLooper())
    private val clipboardPoller = Executors.newSingleThreadScheduledExecutor()
    private var clipboardPollingActive = false
    private val clipboardListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (clipboard.record(clipboardManager)) {
            onNewClip()
            refreshClipboardDisplay()
        }
    }

    /** Full-panel overlay (toolbar menu / clipboard / phrases) replacing the keys. */
    private var overlayView: LinearLayout? = null
    private var overlayOpen = false

    /** Newest clipping popped up on the idle strip for a one-tap paste, Gboard-style. */
    private var popupEntry: ClipboardHistory.Entry? = null
    private val popupHandler = Handler(Looper.getMainLooper())
    private val clearPopup = Runnable {
        popupEntry = null
        if (stripContent == StripContent.IDLE_ACTIONS) showIdleActions()
    }
    private var inputViewShown = false

    private fun onNewClip() {
        if (!settings.clipboardPopup || !inputViewShown) return
        popupEntry = clipboard.items().firstOrNull() ?: return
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
    private var voiceListening = false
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
        val recognizer = speechRecognizer ?: runCatching {
            SpeechRecognizer.createSpeechRecognizer(this)
        }.getOrNull()?.also { speechRecognizer = it }
        if (recognizer == null) {
            showVoiceMessage("音声認識を使えませんでした")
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
        voiceStatusHandler.removeCallbacks(clearVoiceStatus)
        candidateView?.expanded = false
        candidateView?.setMicListening(true)
        candidateView?.setVoiceStatus("聞き取り中…")
        // Like Gboard, fold the keyboard away while listening: the strip alone — partial
        // text plus the stop button — is all that is needed, and the panel shrinks with it.
        keyboardView?.visibility = View.GONE
        runCatching { recognizer.startListening(intent) }
            .onFailure {
                Log.w(TAG, "startListening failed", it)
                endVoiceInput(message = "音声認識を開始できませんでした")
            }
    }

    /** Restores the keyboard and strip after recognition ends, however it ends. */
    private fun endVoiceInput(message: String? = null) {
        voiceListening = false
        candidateView?.setMicListening(false)
        if (candidateView?.expanded != true) keyboardView?.visibility = View.VISIBLE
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
        if (voiceListening) endVoiceInput()
    }

    private fun showVoiceMessage(message: String) {
        candidateView?.setVoiceStatus(message)
        voiceStatusHandler.removeCallbacks(clearVoiceStatus)
        voiceStatusHandler.postDelayed(clearVoiceStatus, VOICE_MESSAGE_MS)
    }

    private val voiceListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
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
                message = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "聞き取れませんでした"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        "マイクの許可が必要です"
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "音声認識が混み合っています"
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
        session = MozcSession(this)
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
                    onNewClip()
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
        val loaded = (repository.loadLayout(settings.kanaPlaneLayout.kanaLayoutId)
            ?: repository.loadLayout(LayoutRepository.DEFAULT_LAYOUT_ID))
            ?.let { withNumberRow(it) }
        if (loaded == null) Log.e(TAG, "default layout missing from assets")
        layout = loaded
        theme = resolveTheme()

        val root = KeyboardPanelView(this).apply {
            // The IME window runs edge-to-edge from targetSdk 35, so it extends underneath the
            // navigation bar and the bottom key row ends up beneath the gesture pill. Padding the
            // panel lifts the keys clear while its own background keeps covering the strip behind
            // the bar, so the keyboard still reaches the bottom of the screen.
            setBackgroundColor(this@ZinnaImeService.theme.backgroundColor)
            setBackgroundImage(settings.backgroundImage, settings.backgroundOpacity)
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

        val candidates = CandidateStripView(this).apply {
            theme = this@ZinnaImeService.theme
            hapticStrength = settings.hapticStrength
            listener = CandidateStripView.OnCandidateSelectedListener(::onCandidateSelected)
            micListener = ::onMicButton
            menuListener = { showToolbarMenu() }
            // Expanding covers the keyboard rather than squeezing it: a two-row keyboard is not
            // usable, and there is nothing to type while reading the list anyway.
            expandedListener = CandidateStripView.OnExpandedChangeListener { open ->
                keyboardView?.visibility = if (open) View.GONE else View.VISIBLE
                (layoutParams as? LinearLayout.LayoutParams)?.let {
                    it.height =
                        if (open) LinearLayout.LayoutParams.MATCH_PARENT else collapsedStripHeight
                    layoutParams = it
                }
            }
        }
        // A full key-height strip: on a Quest panel the candidates are read at arm's length
        // through a ray, and the old 0.8 factor made them the smallest text on the keyboard.
        val stripHeight = (theme.keyHeightDp * settings.candidateStripHeightScale *
            resources.displayMetrics.density).toInt()
        collapsedStripHeight = stripHeight

        val keyboard = FlickKeyboardView(this).apply {
            theme = this@ZinnaImeService.theme
            layout = loaded
            guideOverflowTop = stripHeight.toFloat()
            guideStyle = guideStyleFor(loaded)
            flickEnabled = settings.inputMode.usesFlick
            flickThresholdDp = settings.flickThresholdDp
            longPressMs = settings.longPressMs.toLong()
            repeatIntervalMs = settings.repeatIntervalMs.toLong()
            hapticStrength = settings.hapticStrength
            listener = FlickKeyboardView.OnKeyOutputListener(::onKeyOutput)
        }

        root.addView(
            candidates,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, stripHeight),
        )
        root.addView(
            keyboard,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        root.addView(
            overlay,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        overlayView = overlay
        overlayOpen = false

        candidateView = candidates
        stripContent = StripContent.IDLE_ACTIONS
        keyboardView = keyboard
        builtFromRevision = settings.revision
        session.learningEnabled = settings.learningEnabled
        loaded?.let { session.applyInputStyle(effectiveInputStyle(it.inputStyle)) }
        // The panel sits centred at a fraction of the window width rather than stretched
        // across it. The candidate strip is inside the panel, so the voice-minimised bar
        // follows the same width without any special casing.
        return CenteredWidthLayout(this, settings.keyboardWidthScale).apply {
            addView(root)
        }
    }

    /**
     * The Nebia look unless the user has dropped a theme file in.
     *
     * A user override wins because they asked for it explicitly. Otherwise this fork defaults
     * to its own black-and-purple theme with Quest-sized keys rather than the system palette:
     * a Quest panel has no wallpaper to derive colours from, and Material You's phone-sized
     * metrics were the thing being replaced.
     */
    private fun resolveTheme(): KeyboardTheme {
        val base = repository.loadTheme(MaterialYouTheme.ID)
            ?: KeyboardTheme.Nebia
        val sized = base.copy(keyHeightDp = base.keyHeightDp * settings.keyHeightScale)
        val coloured = if (settings.pureBlack) sized.asPureBlack() else sized
        return coloured.withKeyOpacity(settings.keyOpacity)
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        // Settings live in another process's Activity, so this is the first moment we can notice
        // they changed. Rebuilding only on a revision bump keeps the common case free.
        if (settings.revision != builtFromRevision) {
            setInputView(onCreateInputView())
        }
        if (!restarting) session.resetContext()
        cancelToggleConfirmTimer()
        lastTableKey = null
        clientContextValid = false
        isComposing = false
        // Also capture the current clip in case it changed while this service was not running.
        clipboard.record(clipboardManager)
        inputViewShown = true
        closeOverlay()
        showIdleActions()
    }

    /**
     * Rebuilds the keyboard so a light/dark switch or a wallpaper recolour is picked up. The
     * dynamic palette is read at view-creation time, so without this the keyboard keeps the colours
     * it was born with until the IME process restarts.
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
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
        popupEntry = null
        popupHandler.removeCallbacks(clearPopup)
        closeOverlay()
        cancelVoiceInput()
        super.onFinishInputView(finishingInput)
    }

    override fun onFinishInput() {
        super.onFinishInput()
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
        popupHandler.removeCallbacksAndMessages(null)
        cancelVoiceInput()
        voiceStatusHandler.removeCallbacksAndMessages(null)
        cancelToggleConfirmTimer()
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
        when (val action = output.action) {
            is KeyAction.Input -> {
                refreshClientContext()
                val text = autoCapitalized(action.text)
                endTogglingIfRepeat(text)
                render(session.sendText(text))
                lastTableKey = text
                restartToggleConfirmTimer()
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
        if (isComposing) render(session.submit())
        currentInputConnection?.commitText(text, 1)
    }

    /**
     * Lets Mozc handle conversion or space insertion, with a fallback for unconsumed keys.
     *
     * With an empty composition, a half-width space is returned unconsumed for the client to
     * insert. Rendering that response alone would silently swallow the keystroke.
     */
    private fun handleSpace() {
        if (settings.spaceKeyBehavior == SpaceKeyBehavior.SPACE) {
            if (isComposing) render(session.submit())
            val fullWidth = layout?.inputStyle?.let { effectiveInputStyle(it) }
                ?.fullWidthSpace ?: false
            currentInputConnection?.commitText(if (fullWidth) FULL_WIDTH_SPACE else " ", 1)
            return
        }
        val state = session.sendSpecialKey(KeyEvent.SpecialKey.SPACE)
        if (state == null || !state.consumed) {
            val fullWidth = layout?.inputStyle?.let { effectiveInputStyle(it) }?.fullWidthSpace ?: false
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
        val ic = currentInputConnection ?: return
        val extracted = ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) ?: return
        val target = (extracted.selectionStart + delta).coerceIn(0, extracted.text?.length ?: 0)
        ic.setSelection(target, target)
    }

    private fun switchLayout(layoutId: String) {
        // The layouts point inside their own family; the user's style decides which family the
        // kana and alphabet planes actually come from, so every switch goes through it.
        val resolved = resolvePlaneLayout(
            layoutId, settings.kanaPlaneLayout, settings.asciiPlaneLayout
        )
        val next = repository.loadLayout(resolved)?.let { withNumberRow(it) }
        if (next == null) {
            Log.w(TAG, "layout $resolved not found; staying on ${layout?.id}")
            return
        }
        // Finalise before swapping planes so a half-typed kana is not silently discarded.
        render(session.submit())
        lastTableKey = null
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

    private fun render(state: MozcSession.State?) {
        val ic = currentInputConnection ?: return
        if (state == null) {
            recoverFromLostSession(ic)
            return
        }

        val hadComposition = isComposing
        val removeOldEditorComposition =
            BackspaceRouting.shouldRemoveOldEditorComposition(
                hadComposition = hadComposition,
                nextHasComposition = state.hasComposition,
                committedText = state.committedText,
            )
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

        isComposing = state.hasComposition
        lastState = state

        if (state.candidates.isEmpty()) {
            candidateView?.expanded = false
            showIdleActions()
        } else {
            stripContent = StripContent.CANDIDATES
            candidateView?.setCandidates(state.candidates, state.focusedCandidateIndex)
        }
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
     * made up is not mozc's to select, so it is committed as plain text after telling mozc to
     * finish what it was composing.
     */
    private fun onCandidateSelected(candidate: MozcSession.Candidate) {
        cancelToggleConfirmTimer()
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

    /** One toolbar/menu entry. [id] is what [ImeSettings.toolbarItems] stores. */
    private class ToolbarItem(
        val id: String,
        val label: String,
        val iconRes: Int = 0,
        val run: () -> Unit,
    )

    private fun toolbarItems(): List<ToolbarItem> = listOf(
        ToolbarItem("clipboard", CLIPBOARD_LABEL, R.drawable.ic_clipboard) {
            showClipboardPanel()
        },
        ToolbarItem("undo", UNDO_LABEL, R.drawable.ic_undo) { handleUndo() },
        ToolbarItem("settings", "⚙ 設定") { openSettings() },
        ToolbarItem("symbols", "記号") {
            val qwerty = layout?.id?.startsWith("qwerty") == true
            switchLayout(if (qwerty) "qwerty_symbol" else "flick_symbol")
        },
        ToolbarItem("phrases", "定型文") { showPhrasesPanel() },
        ToolbarItem("voice", "音声", R.drawable.ic_mic) { onMicButton() },
        ToolbarItem("dictionary", "辞書") {
            runCatching {
                startActivity(
                    Intent(this, UserDictionaryActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.onFailure { Log.w(TAG, "could not open user dictionary", it) }
        },
    )

    /**
     * What the strip shows when there is nothing to convert: the user's toolbar.
     *
     * A just-copied clipping pops in front of it for a few seconds, Gboard-style, so the
     * common copy-then-paste round trip is one tap instead of a trip into history.
     */
    private fun showIdleActions() {
        stripContent = StripContent.IDLE_ACTIONS
        val view = candidateView ?: return
        val actions = mutableListOf<CandidateStripView.Action>()
        popupEntry?.let { entry ->
            val label = when (entry) {
                is ClipboardHistory.Entry.Text -> "貼り付け: " + chipLabel(entry.text)
                is ClipboardHistory.Entry.Image -> "画像を貼り付け"
            }
            actions += CandidateStripView.Action(label, R.drawable.ic_clipboard) {
                pasteEntry(entry)
            }
        }
        val byId = toolbarItems().associateBy { it.id }
        for (id in settings.toolbarItems) {
            val item = byId[id] ?: continue
            actions += CandidateStripView.Action(item.label, item.iconRes) { item.run() }
        }
        view.setActions(actions)
    }

    // --- Full-panel overlays (menu / clipboard / phrases) ---

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun overlayChip(label: String, selected: Boolean, onTap: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, theme.labelSizeSp)
            setTextColor(theme.candidateTextColor)
            setPadding(dp(18), dp(14), dp(18), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(if (selected) theme.keyPressedColor else theme.keyColor)
            }
            setOnClickListener { onTap() }
        }

    /**
     * Shows [content] over the whole key area, Gboard-menu style. The overlay takes the
     * keyboard's measured height so the panel does not jump when it opens.
     */
    private fun showOverlay(title: String, headerExtra: TextView?, content: View) {
        val overlay = overlayView ?: return
        val keyboardHeight = keyboardView?.height?.takeIf { it > 0 }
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
        header.addView(overlayChip("✕ 閉じる", false) { closeOverlay() })
        overlay.addView(header)
        overlay.addView(
            content,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f,
            ),
        )
        (overlay.layoutParams as? LinearLayout.LayoutParams)?.let {
            if (keyboardHeight != null) it.height = keyboardHeight
            overlay.layoutParams = it
        }
        keyboardView?.visibility = View.GONE
        overlay.visibility = View.VISIBLE
        overlayOpen = true
    }

    private fun closeOverlay() {
        if (!overlayOpen) return
        overlayOpen = false
        overlayView?.visibility = View.GONE
        if (!voiceListening && candidateView?.expanded != true) {
            keyboardView?.visibility = View.VISIBLE
        }
        if (stripContent == StripContent.CLIPBOARD) showIdleActions()
    }

    private fun chipGrid(chips: List<TextView>): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(12))
        }
        var row: LinearLayout? = null
        chips.forEachIndexed { index, chip ->
            if (index % 3 == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                column.addView(row)
            }
            row?.addView(
                chip,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) },
            )
        }
        return ScrollView(this).apply { addView(column) }
    }

    /**
     * The ☰ menu: every toolbar item as a chip. The pencil toggles edit mode, where tapping
     * a chip puts it on the toolbar or puts it away — tap instead of Gboard's drag, because
     * dragging with a controller ray is the hard way to do this on Quest.
     */
    private var menuEditMode = false

    private fun showToolbarMenu() {
        val chosen = settings.toolbarItems.toMutableList()
        val pencil = overlayChip(if (menuEditMode) "✎ 編集中" else "✎ 編集", menuEditMode) {
            menuEditMode = !menuEditMode
            showToolbarMenu()
        }
        val chips = toolbarItems().map { item ->
            val onToolbar = item.id in chosen
            val label = if (menuEditMode) {
                (if (onToolbar) "✓ " else "＋ ") + item.label
            } else {
                item.label
            }
            overlayChip(label, menuEditMode && onToolbar) {
                if (menuEditMode) {
                    if (onToolbar) chosen.remove(item.id) else chosen.add(item.id)
                    settings.toolbarItems = chosen
                    showToolbarMenu()
                } else {
                    closeOverlay()
                    item.run()
                }
            }
        }
        showOverlay("メニュー", pencil, chipGrid(chips))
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
        for (entry in entries) {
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
                val thumb = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    runCatching {
                        setImageBitmap(
                            contentResolver.loadThumbnail(uri, android.util.Size(256, 256), null)
                        )
                    }
                    setOnClickListener {
                        pasteEntry(ClipboardHistory.Entry.Image(uri, "image/png"))
                    }
                }
                row?.addView(
                    thumb,
                    LinearLayout.LayoutParams(0, dp(96), 1f)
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

    private fun clipboardRow(entry: ClipboardHistory.Entry): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(theme.keyColor)
            }
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            setOnClickListener { pasteEntry(entry) }
        }
        when (entry) {
            is ClipboardHistory.Entry.Text -> row.addView(TextView(this).apply {
                text = entry.text.replace(Regex("\\s+"), " ").trim()
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(theme.candidateTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, theme.labelSizeSp)
            })
            is ClipboardHistory.Entry.Image -> {
                row.addView(ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    runCatching {
                        setImageBitmap(
                            contentResolver.loadThumbnail(
                                entry.uri, android.util.Size(256, 256), null,
                            )
                        )
                    }
                }, LinearLayout.LayoutParams(dp(96), dp(64)))
                row.addView(TextView(this).apply {
                    text = "画像"
                    setTextColor(theme.candidateTextColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, theme.labelSizeSp)
                    setPadding(dp(16), 0, 0, 0)
                })
            }
        }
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

        /** '*' in mozc's flick/12-key tables. See data/preedit/flick-hiragana.tsv upstream. */
        private const val CYCLE_MODIFIER_KEY = "*"

        /** U+3000 IDEOGRAPHIC SPACE, what a Japanese input mode types for the space key. */
        private const val FULL_WIDTH_SPACE = "　"

        private const val CLIPBOARD_LABEL = "クリップボード"
        private const val UNDO_LABEL = "元に戻す"
        private const val BACK_LABEL = "✕"

        /** How much of a clipping fits on a chip before it stops being readable. */
        private const val CLIP_LABEL_LIMIT = 24

        /**
         * How much text to the left mozc is given. It only takes the last connective token out of
         * this, so a short window is enough and keeps the round trip small.
         */
        private const val PRECEDING_TEXT_CHARS = 64

        /** How long a voice status message stays in the strip. */
        private const val VOICE_MESSAGE_MS = 1800L

        /** How long a just-copied clipping pops up on the idle strip. */
        private const val CLIP_POPUP_MS = 8000L
    }
}
