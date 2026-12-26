package io.github.soichi11208.zinna.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.TextUtils
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import io.github.soichi11208.zinna.R
import io.github.soichi11208.zinna.ime.MozcSession
import io.github.soichi11208.zinna.theme.KeyboardTheme

/**
 * Horizontal strip of conversion candidates.
 *
 * Built out of plain TextViews rather than a RecyclerView: a candidate list is short and fully
 * replaced on every keystroke, so view recycling buys nothing and costs an adapter's worth of
 * latency on the hottest path in the app.
 */
/**
 * A chip with an icon beside (or instead of) its label.
 *
 * The icon is a compound drawable: that is the one route verified to
 * render on the Quest panel (up to 7ccd45b the toolbar icons showed,
 * merely off-centre). Three later routes all produced empty key faces
 * on device — the icon in [android.view.View.foreground], drawing the
 * vector directly in onDraw, and drawing a pre-rasterised bitmap in
 * onDraw — so this returns to compound drawables and fixes the
 * centring instead: drawable padding is zero when there is no label
 * (TextView centres icon+padding+text as one group, so the padding
 * was what shoved a lone icon off centre), and a fixed gap when
 * there is a label.
 */
@SuppressLint("ViewConstructor")
class IconChipTextView(context: Context) : TextView(context) {

    /** Drawable resource for the icon, or 0 for none. */
    var iconRes: Int = 0
        set(value) {
            field = value
            refreshIcon()
        }

    /** Tint applied to the (white) icon artwork. */
    var iconTint: Int = 0xFFFFFFFF.toInt()
        set(value) {
            field = value
            refreshIcon()
        }

    /** Icon edge length in dp. */
    var iconSizeDp: Float = 28f
        set(value) {
            field = value
            refreshIcon()
        }

    override fun setText(text: CharSequence?, type: BufferType?) {
        super.setText(text, type)
        refreshIconPadding()
    }

    private fun refreshIconPadding() {
        compoundDrawablePadding = if (iconRes == 0 || text.isNullOrEmpty()) {
            0
        } else {
            (8 * resources.displayMetrics.density).toInt()
        }
    }

    private fun refreshIcon() {
        val res = iconRes
        if (res == 0) {
            setCompoundDrawablesRelative(null, null, null, null)
            refreshIconPadding()
            return
        }
        val drawable = ContextCompat.getDrawable(context, res)?.mutate()
        if (drawable == null) {
            setCompoundDrawablesRelative(null, null, null, null)
            refreshIconPadding()
            return
        }
        val size = (iconSizeDp * resources.displayMetrics.density).toInt()
            .coerceAtLeast(1)
        // Force the tint opaque so a translucent theme colour cannot
        // wash the icon out entirely.
        drawable.setTint(iconTint or 0xFF000000.toInt())
        drawable.alpha = 255
        drawable.setBounds(0, 0, size, size)
        setCompoundDrawablesRelative(drawable, null, null, null)
        refreshIconPadding()
    }
}

@SuppressLint("ViewConstructor")
class CandidateStripView(context: Context) : FrameLayout(context) {

    fun interface OnCandidateSelectedListener {
        fun onCandidateSelected(candidate: MozcSession.Candidate)
    }

    /**
     * Something to offer when there is nothing to convert — the clipboard, undo, a clipping to
     * paste. The strip only draws these; what they mean is the input method's business.
     */
    class Action(
        val label: String,
        /** Toolbar item id, for drag editing; empty for non-toolbar actions. */
        val id: String = "",
        /** Drawable to sit before the label, or 0 for none. */
        val iconRes: Int = 0,
        /** Spoken name; the toolbar is icon-only, so this carries the label there. */
        val contentDescription: String = label,
        val onSelected: () -> Unit,
    )

    var listener: OnCandidateSelectedListener? = null

    var theme: KeyboardTheme = KeyboardTheme.Default
        set(value) {
            field = value
            for (i in 0 until container.childCount) {
                applyTheme(container.getChildAt(i) as TextView)
            }
            applyTheme(micButton)
            applyTheme(menuButton)
            applyMenuButtonStyle()
            refreshChipBackgrounds()
            applyPastePopupStyle()
            applyTheme(voiceLabel)
            applyTheme(voiceCancelButton)
            applyTheme(voiceExpandButton)
            applyTheme(voiceSettingsButton)
            applyTheme(voiceDeleteButton)
            applyVoiceButtonStyle()
            waveformView.barColor = value.keyPressedColor
            applyMicState()
            invalidate()
        }

    /** Vibration strength 0-100, shared with the keyboard; 0 is off. */
    var hapticStrength: Int = 50

    private fun vibrate() {
        if (!theme.hapticFeedback || hapticStrength <= 0) return
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)
                ?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        } ?: return
        runCatching {
            vibrator.vibrate(
                VibrationEffect.createOneShot(15L, (hapticStrength * 255 / 100).coerceIn(1, 255))
            )
        }
    }

    /** Told when the mic button at the strip's right end is tapped. */
    var micListener: (() -> Unit)? = null

    /**
     * Whether the voice item sits on the toolbar. Voice is a toolbar
     * item like any other, rendered at the strip's right end; dragged
     * to the menu, the round button goes away and the candidate area
     * takes its space back.
     */
    var micVisible: Boolean = true
        set(value) {
            field = value
            micButton.visibility = if (value) VISIBLE else GONE
            val density = resources.displayMetrics.density
            val menuWidth = (56 * density).toInt()
            val micWidth = if (value) (64 * density).toInt() else (8 * density).toInt()
            oneLine.setPadding(menuWidth, 0, micWidth, 0)
            wrapped.setPadding(menuWidth, 0, micWidth, 0)
        }

    /** Told when the menu button at the strip's left end is tapped. */
    var menuListener: (() -> Unit)? = null

    /**
     * Toolbar drag editing, Gboard style: while on, toolbar icons (and
     * the mic button) can be dragged directly — sideways to reorder,
     * down into the menu below to take them off the toolbar. The drop
     * is reported in raw screen coordinates; the service decides what
     * it means. Taps do nothing in this mode.
     */
    var toolbarEditMode: Boolean = false

    /** (toolbar item id, rawX, rawY) for a drag that ended on the strip. */
    var onToolbarEditDrop: ((String, Float, Float) -> Unit)? = null

    /** This strip's bounds in raw screen coordinates. */
    fun screenBounds(): android.graphics.Rect {
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        return android.graphics.Rect(loc[0], loc[1], loc[0] + width, loc[1] + height)
    }

    /**
     * Toolbar row items as (id, centreX in raw screen coordinates), in
     * display order. Voice is not here; it is the mic button.
     */
    fun toolbarRowCenters(): List<Pair<String, Float>> {
        if (!showingActions) return emptyList()
        val result = mutableListOf<Pair<String, Float>>()
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            val action = child.tag as? Action ?: continue
            if (action.id.isEmpty()) continue
            val loc = IntArray(2)
            child.getLocationOnScreen(loc)
            result += action.id to (loc[0] + child.width / 2f)
        }
        return result
    }

    /**
     * Makes [view] draggable while [toolbarEditMode] is on. The view
     * follows the ray by translation; on release it snaps back and the
     * drop is reported. Returns false from the touch handler when not
     * editing so ordinary clicks proceed.
     */
    private fun installEditDrag(view: android.view.View, id: () -> String?) {
        var downRawX = 0f
        var downRawY = 0f
        var dragging = false
        view.setOnTouchListener { v, event ->
            if (!toolbarEditMode) return@setOnTouchListener false
            val itemId = id() ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    dragging = false
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging &&
                        kotlin.math.hypot(dx, dy) > 12 * resources.displayMetrics.density
                    ) {
                        dragging = true
                        v.alpha = 0.75f
                        v.bringToFront()
                    }
                    if (dragging) {
                        v.translationX = dx
                        v.translationY = dy
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val wasDragging = dragging
                    dragging = false
                    v.translationX = 0f
                    v.translationY = 0f
                    v.alpha = 1f
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    if (wasDragging && event.actionMasked == MotionEvent.ACTION_UP) {
                        onToolbarEditDrop?.invoke(itemId, event.rawX, event.rawY)
                    }
                    true
                }
                else -> false
            }
        }
    }

    /** Told when the voice bar's cancel (discard) button is tapped. */
    var voiceCancelListener: (() -> Unit)? = null

    /** Told when the voice bar's fold/unfold button is tapped. */
    var voiceToggleMinimizeListener: (() -> Unit)? = null

    /** Told when the voice bar's settings button (far left) is tapped. */
    var voiceSettingsListener: (() -> Unit)? = null

    /** Told when the voice bar's delete button is tapped (and on repeat). */
    var voiceDeleteListener: (() -> Unit)? = null

    /**
     * Shows the voice bar controls (waveform, cancel, fold/unfold).
     *
     * The mic button itself becomes stop-and-commit; cancel discards, and the
     * fold button swaps between the minimised bar and the full keyboard, the
     * way Gboard's dictation does. Minimised is a kept state, not a dictation
     * one: the fold button stays on show after listening ends (and across
     * keyboard close/reopen) until the user expands again, so it is visible
     * whenever [listening] or [minimized]. Waveform and cancel are
     * listening-only.
     */
    fun setVoiceListening(listening: Boolean, minimized: Boolean) {
        voiceControls.visibility = if (listening || minimized) VISIBLE else GONE
        // Settings + delete at the far left while listening, Gboard
        // style; the menu button gives up its spot to them.
        voiceLeftControls.visibility = if (listening) VISIBLE else GONE
        menuButton.visibility = if (listening) GONE else VISIBLE
        voiceCancelButton.visibility = if (listening) VISIBLE else GONE
        waveformView.visibility = if (listening) VISIBLE else GONE
        voiceExpandButton.text = if (minimized) "⌃ 展開" else "⌄ 最小化"
        voiceExpandButton.contentDescription =
            if (minimized) "キーボードを展開" else "キーボードを最小化"
        waveformView.setAnimating(listening)
        val density = resources.displayMetrics.density
        (voiceLabel.layoutParams as? LayoutParams)?.let {
            // Make room for the waveform and the extra buttons on the right:
            // mic 64, fold pill 124, plus cancel 60 and waveform 52 while
            // listening.
            it.rightMargin =
                ((64 + if (listening) 52 + 60 + 124 else if (minimized) 124 else 0) *
                    density).toInt()
            // Settings (56) + delete (64) + gaps on the left while
            // listening; just the menu button otherwise.
            it.leftMargin = ((if (listening) 148 else 56) * density).toInt()
            voiceLabel.layoutParams = it
        }
    }

    /**
     * The fold and cancel buttons wear the mic button's clothes: a rounded
     * pill in the (opacity-adjusted) key colour, so they read as buttons at
     * ray distance instead of bare glyphs.
     */
    private fun applyVoiceButtonStyle() {
        val density = resources.displayMetrics.density
        for (button in listOf(
            voiceExpandButton, voiceCancelButton,
            voiceSettingsButton, voiceDeleteButton,
        )) {
            button.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f * density
                setColor(theme.keyColor)
            }
        }
    }

    /** Feeds the recognizer's RMS level into the waveform. */
    fun setVoiceRms(rmsDb: Float) = waveformView.setRms(rmsDb)

    private var micListening = false

    /**
     * Shows whether voice recognition is running: the button takes the pressed-key colour
     * and swaps its label, so the state reads at a glance from across the panel.
     */
    fun setMicListening(listening: Boolean) {
        micListening = listening
        applyMicState()
    }

    private fun applyMicState() {
        micButton.contentDescription = if (micListening) "音声入力を停止" else "音声入力"
        micButton.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (micListening) theme.keyPressedColor else theme.keyColor)
        }
    }

    /**
     * Covers the strip with a status line — the partial recognition result while listening,
     * or a short message afterwards. Null restores the candidates/actions underneath.
     */
    fun setVoiceStatus(text: String?) {
        if (text == null) {
            voiceLabel.visibility = GONE
            if (pastePopupActive) {
                pastePopup.visibility = VISIBLE
                oneLine.visibility = GONE
                wrapped.visibility = GONE
            } else {
                oneLine.visibility = if (expanded) GONE else VISIBLE
                wrapped.visibility = if (expanded) VISIBLE else GONE
            }
        } else {
            voiceLabel.text = text
            voiceLabel.visibility = VISIBLE
            pastePopup.visibility = GONE
            oneLine.visibility = GONE
            wrapped.visibility = GONE
        }
    }

    /**
     * Whether the strip is showing toolbar actions (key-faced chips) rather
     * than candidates (plain chips). Chips are recycled between the two, so
     * the background each one wears is decided from this, not from the chip.
     */
    private var showingActions = false

    /** Key-faced background for toolbar chips: key colour, key corner radius. */
    private fun toolbarChipBackground(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = theme.keyCornerRadiusDp * resources.displayMetrics.density
        // theme.keyColor already carries the key-opacity setting, so the
        // toolbar faces fade with the keys over a background image.
        setColor(theme.keyColor)
    }

    private fun refreshChipBackgrounds() {
        if (!showingActions) return
        for (i in 0 until container.childCount) {
            container.getChildAt(i).background = toolbarChipBackground()
        }
    }

    /** The ☰ button wears the same key face as the toolbar chips. */
    private fun applyMenuButtonStyle() {
        menuButton.background = toolbarChipBackground()
    }

    // --- Paste popup ---

    private var pastePopupActive = false
    private var pastePopupAction: (() -> Unit)? = null

    /** Preview box at the popup's left: a thumbnail, or the text's head. */
    private val pastePreviewImage = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        visibility = GONE
    }
    private val pastePreviewText = TextView(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        visibility = GONE
    }
    private val pastePopupLabel = TextView(context).apply {
        gravity = Gravity.CENTER
        isSingleLine = true
        text = "貼り付け"
    }

    /**
     * The just-copied clipping as one big centred button, replacing the
     * toolbar outright rather than shoving it aside: copy-then-paste is a
     * single obvious target, and the toolbar comes back when the popup
     * expires. The preview sits at the button's left, where an icon would.
     */
    private val pastePopup = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = GONE
        isClickable = true
        setOnClickListener {
            vibrate()
            pastePopupAction?.invoke()
        }
    }

    private fun applyPastePopupStyle() {
        val density = resources.displayMetrics.density
        pastePopup.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = theme.keyCornerRadiusDp * density
            setColor(theme.keyPressedColor)
        }
        pastePopupLabel.setTextColor(theme.candidateTextColor)
        pastePopupLabel.setTextSize(
            TypedValue.COMPLEX_UNIT_SP, theme.labelSizeSp + 4f,
        )
        pastePreviewText.setTextColor(theme.candidateTextColor)
        pastePreviewText.setTextSize(
            TypedValue.COMPLEX_UNIT_SP, theme.labelSizeSp - 2f,
        )
        val previewBackground = {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = theme.keyCornerRadiusDp * density * 0.7f
                setColor(theme.backgroundColor)
            }
        }
        pastePreviewImage.background = previewBackground()
        pastePreviewText.background = previewBackground()
    }

    /**
     * Shows the big paste button over the toolbar. [thumbnail] for an image
     * clipping, [previewText] (the head of the text) for a text one; either
     * may be null, in which case the button is label-only.
     */
    fun showPastePopup(
        previewText: String?,
        thumbnail: Bitmap?,
        contentDescription: String,
        onPaste: () -> Unit,
    ) {
        pastePopupActive = true
        pastePopupAction = onPaste
        pastePopup.contentDescription = contentDescription
        if (thumbnail != null) {
            pastePreviewImage.setImageBitmap(thumbnail)
            pastePreviewImage.visibility = VISIBLE
            pastePreviewText.visibility = GONE
        } else if (!previewText.isNullOrEmpty()) {
            pastePreviewText.text = previewText
            pastePreviewText.visibility = VISIBLE
            pastePreviewImage.visibility = GONE
        } else {
            pastePreviewImage.visibility = GONE
            pastePreviewText.visibility = GONE
        }
        if (voiceLabel.visibility != VISIBLE) {
            pastePopup.visibility = VISIBLE
            oneLine.visibility = GONE
            wrapped.visibility = GONE
        }
    }

    /** Takes the paste button down and gives the strip back to the toolbar. */
    fun hidePastePopup() {
        if (!pastePopupActive) return
        pastePopupActive = false
        pastePopupAction = null
        pastePopup.visibility = GONE
        if (voiceLabel.visibility != VISIBLE) {
            oneLine.visibility = if (expanded) GONE else VISIBLE
            wrapped.visibility = if (expanded) VISIBLE else GONE
        }
    }

    /** Which chip currently carries the focus highlight, so only the two that change are touched. */
    private var focusedChild = -1

    fun interface OnExpandedChangeListener {
        fun onExpandedChanged(expanded: Boolean)
    }

    /** Told when the user opens or closes the full list, so the keyboard can make room. */
    var expandedListener: OnExpandedChangeListener? = null

    /**
     * Whether the whole candidate list is on show.
     *
     * Collapsed, the chips sit on one line that scrolls sideways — which is the right shape while
     * typing, and the wrong one for reading twenty candidates. Expanded, they wrap into rows over
     * the keyboard, the way every other input method does it.
     */
    var expanded: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            oneLine.visibility = if (value) GONE else VISIBLE
            wrapped.visibility = if (value) VISIBLE else GONE
            // Chips live in exactly one of the two containers, so they move across on every toggle.
            val from = if (value) row else grid
            val to = if (value) grid else row
            while (from.childCount > 0) {
                val chip = from.getChildAt(0)
                from.removeViewAt(0)
                to.addView(chip)
            }
            invalidate()
            expandedListener?.onExpandedChanged(value)
        }

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private val grid = FlowLayout(context)

    private val oneLine = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        isFillViewport = true
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    private val wrapped = ScrollView(context).apply {
        visibility = GONE
        addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    /** Whichever container is on screen; everything else here works through this. */
    private val container: ViewGroup get() = if (expanded) grid else row

    /**
     * Voice input, pinned to the strip's right end on every layout. The candidate area
     * scrolls underneath it, so the scroll views carry right padding of the same width.
     */
    private val micButton = IconChipTextView(context).apply {
        gravity = Gravity.CENTER
        isSingleLine = true
        contentDescription = "音声入力"
        // Self-drawn icon (see IconChipTextView): the foreground drawable
        // this used to use never appeared on the Quest panel.
        iconRes = R.drawable.ic_mic
        iconSizeDp = 30f
        setOnClickListener { clicked ->
            vibrate()
            micListener?.invoke()
        }
    }

    /** Gboard-style menu button pinned to the left end; opens the toolbar menu. */
    private val menuButton = TextView(context).apply {
        gravity = Gravity.CENTER
        isSingleLine = true
        text = "☰"
        contentDescription = "メニュー"
        setOnClickListener { vibrate(); menuListener?.invoke() }
    }

    /** Partial recognition result / status line; see [setVoiceStatus]. */
    private val voiceLabel = TextView(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.START
        visibility = GONE
    }

    /** Discard button on the voice bar; stop-and-commit stays on the mic. */
    private val voiceCancelButton = TextView(context).apply {
        gravity = Gravity.CENTER
        isSingleLine = true
        text = "✕"
        contentDescription = "音声入力をキャンセル"
        setOnClickListener { vibrate(); voiceCancelListener?.invoke() }
    }

    /** Fold/unfold button on the voice bar; labelled, pill-shaped, mic-sized. */
    private val voiceExpandButton = TextView(context).apply {
        gravity = Gravity.CENTER
        isSingleLine = true
        text = "⌄ 最小化"
        contentDescription = "キーボードを最小化"
        setOnClickListener { vibrate(); voiceToggleMinimizeListener?.invoke() }
    }

    /** Voice settings, far left on the voice bar. */
    private val voiceSettingsButton = IconChipTextView(context).apply {
        gravity = Gravity.CENTER
        isSingleLine = true
        contentDescription = "音声入力の設定"
        iconRes = R.drawable.ic_settings
        iconSizeDp = 28f
        setOnClickListener { vibrate(); voiceSettingsListener?.invoke() }
    }

    /**
     * Delete on the voice bar: tap deletes one character, holding
     * repeats — dictation mistakes are rarely one character long.
     */
    private val voiceDeleteButton = IconChipTextView(context).apply {
        gravity = Gravity.CENTER
        isSingleLine = true
        contentDescription = "削除"
        iconRes = R.drawable.ic_backspace
        iconSizeDp = 30f
    }

    private val voiceLeftControls = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = GONE
    }

    private val voiceControls = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = GONE
    }

    private val waveformView = WaveformView(context).apply { visibility = GONE }

    init {
        installEditDrag(micButton) { "voice" }
        val micWidth = (64 * resources.displayMetrics.density).toInt()
        val menuWidth = (56 * resources.displayMetrics.density).toInt()
        // Transparent so the panel behind — colour or the user's background image — shows through.
        addView(oneLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(wrapped, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        oneLine.setPadding(menuWidth, 0, micWidth, 0)
        wrapped.setPadding(menuWidth, 0, micWidth, 0)
        addView(
            voiceLabel,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
                leftMargin = menuWidth
                rightMargin = micWidth
            },
        )
        addView(
            micButton,
            LayoutParams(micWidth, micWidth).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                rightMargin = (8 * resources.displayMetrics.density).toInt()
            },
        )
        addView(
            menuButton,
            LayoutParams(menuWidth, LayoutParams.MATCH_PARENT).apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setMargins(
                    (8 * resources.displayMetrics.density).toInt(),
                    (8 * resources.displayMetrics.density).toInt(),
                    0,
                    (8 * resources.displayMetrics.density).toInt(),
                )
            },
        )
        // Big centred paste button between the menu and mic fixtures. The
        // preview box is square-ish and tall; the label takes the rest.
        val popupDensity = resources.displayMetrics.density
        pastePopup.setPadding(
            (12 * popupDensity).toInt(), (8 * popupDensity).toInt(),
            (24 * popupDensity).toInt(), (8 * popupDensity).toInt(),
        )
        pastePreviewText.setPadding(
            (12 * popupDensity).toInt(), (6 * popupDensity).toInt(),
            (12 * popupDensity).toInt(), (6 * popupDensity).toInt(),
        )
        pastePopup.addView(
            pastePreviewImage,
            LinearLayout.LayoutParams(
                (72 * popupDensity).toInt(), LinearLayout.LayoutParams.MATCH_PARENT,
            ).apply { rightMargin = (16 * popupDensity).toInt() },
        )
        pastePopup.addView(
            pastePreviewText,
            LinearLayout.LayoutParams(
                (180 * popupDensity).toInt(), LinearLayout.LayoutParams.MATCH_PARENT,
            ).apply { rightMargin = (16 * popupDensity).toInt() },
        )
        pastePopup.addView(
            pastePopupLabel,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        addView(
            pastePopup,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply {
                gravity = Gravity.CENTER
                leftMargin = menuWidth
                rightMargin = micWidth
                topMargin = (6 * popupDensity).toInt()
                bottomMargin = (6 * popupDensity).toInt()
            },
        )
        val density = resources.displayMetrics.density
        // Pill buttons at mic-button scale: the bare 48dp glyphs were too
        // small to hit reliably with the ray.
        voiceControls.addView(
            voiceCancelButton,
            LinearLayout.LayoutParams((52 * density).toInt(), (52 * density).toInt()).apply {
                gravity = Gravity.CENTER_VERTICAL
                rightMargin = (8 * density).toInt()
            },
        )
        voiceControls.addView(
            voiceExpandButton,
            LinearLayout.LayoutParams((116 * density).toInt(), (52 * density).toInt()).apply {
                gravity = Gravity.CENTER_VERTICAL
                rightMargin = (8 * density).toInt()
            },
        )
        addView(
            voiceControls,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                rightMargin = micWidth
            },
        )
        addView(
            waveformView,
            LayoutParams((52 * density).toInt(), LayoutParams.MATCH_PARENT).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                rightMargin = micWidth + (184 * density).toInt()
            },
        )
        applyTheme(micButton)
        applyTheme(menuButton)
        applyMenuButtonStyle()
        applyPastePopupStyle()
        // Settings + delete pills at the far left of the voice bar,
        // mic-sized for the ray.
        voiceLeftControls.addView(
            voiceSettingsButton,
            LinearLayout.LayoutParams((56 * density).toInt(), (52 * density).toInt()).apply {
                gravity = Gravity.CENTER_VERTICAL
                rightMargin = (8 * density).toInt()
            },
        )
        voiceLeftControls.addView(
            voiceDeleteButton,
            LinearLayout.LayoutParams((64 * density).toInt(), (52 * density).toInt()).apply {
                gravity = Gravity.CENTER_VERTICAL
            },
        )
        addView(
            voiceLeftControls,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                leftMargin = (8 * density).toInt()
            },
        )
        val deleteRepeat = object : Runnable {
            override fun run() {
                voiceDeleteListener?.invoke()
                postDelayed(this, 80L)
            }
        }
        voiceDeleteButton.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    vibrate()
                    voiceDeleteListener?.invoke()
                    voiceDeleteButton.postDelayed(deleteRepeat, 400L)
                    true
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> {
                    voiceDeleteButton.removeCallbacks(deleteRepeat)
                    true
                }
                else -> false
            }
        }
        applyTheme(voiceLabel)
        applyTheme(voiceCancelButton)
        applyTheme(voiceExpandButton)
        applyTheme(voiceSettingsButton)
        applyTheme(voiceDeleteButton)
        applyVoiceButtonStyle()
        waveformView.barColor = theme.keyPressedColor
        applyMicState()
    }

    /**
     * Replaces the visible candidates.
     *
     * Reuses the chips already on screen instead of rebuilding them. This runs on every keystroke,
     * and constructing a TextView is not cheap — it resolves attributes, allocates layout state and
     * forces a full measure pass. Tearing down twenty of them and building twenty more per key was
     * enough to make fast typing feel like the keyboard was falling behind.
     *
     * Each property is written only when it actually differs: TextView.setText and setBackground
     * invalidate unconditionally, so assigning the same value still costs a layout pass.
     */
    fun setCandidates(candidates: List<MozcSession.Candidate>, focusedIndex: Int) {
        hidePastePopup()
        showingActions = false
        row.gravity = Gravity.CENTER_VERTICAL
        detachTrailing()
        while (container.childCount > candidates.size) {
            container.removeViewAt(container.childCount - 1)
        }
        while (container.childCount < candidates.size) {
            container.addView(
                newChip(),
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.MATCH_PARENT,
                ),
            )
        }

        candidates.forEachIndexed { index, candidate ->
            val view = container.getChildAt(index) as TextView
            view.tag = candidate
            view.contentDescription = candidate.text
            if (view.text != candidate.text) view.text = candidate.text
            // A chip reused from the idle actions still has their icon attached.
            if (view.getTag(R.id.chip_icon) != 0) {
                view.setTag(R.id.chip_icon, 0)
                (view as? IconChipTextView)?.iconRes = 0
            }
            // ...and their key face and spacing. Candidates stay plain; only
            // the focused one is highlighted, below.
            view.background = null
            view.minWidth = 0
            (view.layoutParams as? LinearLayout.LayoutParams)?.let {
                it.setMargins(0, 0, 0, 0)
                view.layoutParams = it
            }
        }

        if (focusedChild != focusedIndex) {
            highlight(focusedChild, false)
            highlight(focusedIndex, true)
            focusedChild = focusedIndex
        }
        oneLine.scrollTo(0, 0)
    }

    /**
     * Fills the strip with [actions] instead of candidates.
     *
     * The strip is the widest piece of idle real estate on the keyboard, and while nothing is being
     * converted it is showing nothing at all. Same chips, same recycling — only what the tag holds
     * differs, so the click path can tell an action from a candidate.
     */
    fun setActions(actions: List<Action>) {
        showingActions = true
        // Centred as a group with air between the faces: icon-only chips
        // packed edge to edge read as one smear at ray distance.
        row.gravity = Gravity.CENTER
        detachTrailing()
        while (container.childCount > actions.size) {
            container.removeViewAt(container.childCount - 1)
        }
        while (container.childCount < actions.size) {
            container.addView(
                newChip(),
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.MATCH_PARENT,
                ),
            )
        }

        actions.forEachIndexed { index, action ->
            val view = container.getChildAt(index) as TextView
            view.tag = action
            view.contentDescription = action.contentDescription
            if (view.text != action.label) view.text = action.label
            if (view.getTag(R.id.chip_icon) != action.iconRes) {
                view.setTag(R.id.chip_icon, action.iconRes)
                // Self-drawn, centred in the key face (see
                // IconChipTextView for why neither compound drawables
                // nor the view foreground can do this on Quest).
                (view as? IconChipTextView)?.apply {
                    iconTint = theme.candidateTextColor
                    iconRes = action.iconRes
                }
            }
            view.gravity = Gravity.CENTER
            // A key face of its own — key colour (opacity included), key
            // corner radius — with margins so the icons breathe.
            view.background = toolbarChipBackground()
            val density = resources.displayMetrics.density
            view.minWidth = (72 * density).toInt()
            (view.layoutParams as? LinearLayout.LayoutParams)?.let {
                it.setMargins(
                    (6 * density).toInt(), (8 * density).toInt(),
                    (6 * density).toInt(), (8 * density).toInt(),
                )
                view.layoutParams = it
            }
        }

        if (focusedChild != -1) {
            highlight(focusedChild, false)
            focusedChild = -1
        }
        oneLine.scrollTo(0, 0)
    }

    /**
     * Puts a single action at the end of the candidates, replacing any previous one.
     *
     * Kept apart from [setCandidates] so the candidate path stays a straight recycle: this is one
     * chip that changes rarely, and rebuilding it per keystroke alongside them would put a layout
     * pass back on the hot path that was taken off it.
     */
    fun setTrailingAction(action: Action?) {
        val existing = trailing
        if (action == null) {
            if (existing != null) {
                (existing.parent as? ViewGroup)?.removeView(existing)
                trailing = null
            }
            return
        }
        val chip = existing ?: newChip().also { trailing = it }
        chip.tag = action
        chip.contentDescription = action.contentDescription
        if (chip.text != action.label) chip.text = action.label
        (chip as? IconChipTextView)?.apply {
            iconTint = theme.candidateTextColor
            iconRes = action.iconRes
        }
        chip.setTag(R.id.chip_icon, action.iconRes)
        val parent = container
        if (chip.parent !== parent) {
            (chip.parent as? ViewGroup)?.removeView(chip)
            parent.addView(chip)
        } else if (parent.indexOfChild(chip) != parent.childCount - 1) {
            parent.removeView(chip)
            parent.addView(chip)
        }
    }

    /** The expand chip, kept out of the recycled pool so the counting stays simple. */
    private var trailing: TextView? = null

    private fun detachTrailing() {
        trailing?.let { (it.parent as? ViewGroup)?.removeView(it) }
    }

    private fun highlight(index: Int, on: Boolean) {
        val view = container.getChildAt(index) ?: return
        if (on) view.setBackgroundColor(theme.keyPressedColor) else view.background = null
    }

    private fun newChip(): TextView = IconChipTextView(context).apply {
        gravity = Gravity.CENTER
        isSingleLine = true
        applyTheme(this)
        installEditDrag(this) { (tag as? Action)?.id?.takeIf { it.isNotEmpty() } }
        setOnClickListener { clicked ->
            // Picking a candidate commits text just as a keypress does, so it gets the same
            // confirmation. Without it the strip is the one part of the keyboard that feels
            // dead under the thumb.
            vibrate()
            // Read through the tag rather than capturing: the chip outlives the candidate it was
            // first built for, so a captured one would commit whatever was showing keystrokes ago.
            when (val tag = clicked.tag) {
                is MozcSession.Candidate -> listener?.onCandidateSelected(tag)
                is Action -> tag.onSelected()
            }
        }
    }

    private fun applyTheme(view: TextView) {
        val padding = (12 * resources.displayMetrics.density).toInt()
        // The partial recognition result is read at a glance while speaking,
        // so it runs a few sp larger than the candidate chips.
        val sizeSp = if (view === voiceLabel) theme.labelSizeSp + 4f else theme.labelSizeSp
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        view.setTextColor(theme.candidateTextColor)
        view.setPadding(padding, padding / 2, padding, padding / 2)
        // The icons ship white so they can take the text colour, whatever the theme sets it to.
        // Compound drawable padding is the chip's own business (it depends
        // on whether a label is present); do not overwrite it here.
        view.compoundDrawableTintList = ColorStateList.valueOf(theme.candidateTextColor)
        (view as? IconChipTextView)?.iconTint = theme.candidateTextColor
    }

    fun clear() = setCandidates(emptyList(), -1)
}

/**
 * Five bars that dance with the recognizer's RMS level while dictating.
 *
 * A level meter, not a recording: the bars are the recent RMS smoothed into
 * per-bar phases, plus a slow idle sway so the bar never looks frozen when
 * the room is quiet. Redraws on a short handler loop only while listening.
 */
private class WaveformView(context: Context) : android.view.View(context) {
    var barColor: Int = 0
        set(value) {
            field = value
            paint.color = value
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private var level = 0f
    private var phase = 0f
    private var animating = false
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            if (!animating) return
            phase += 0.35f
            level *= 0.82f
            invalidate()
            handler.postDelayed(this, 50L)
        }
    }

    fun setAnimating(on: Boolean) {
        if (animating == on) return
        animating = on
        handler.removeCallbacks(tick)
        if (on) handler.post(tick) else invalidate()
    }

    /** RMS in dB, roughly -2 (quiet) to 10 (loud) from the platform recognizer. */
    fun setRms(rmsDb: Float) {
        level = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        setAnimating(false)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bars = 5
        val slot = width.toFloat() / bars
        val barWidth = slot * 0.45f
        val centerY = height / 2f
        val maxHalf = height * 0.38f
        for (i in 0 until bars) {
            val sway = 0.18f + 0.12f * kotlin.math.sin(phase + i * 1.1f)
            val amp = (sway + level * (0.55f + 0.3f * kotlin.math.sin(phase * 1.7f + i)))
                .coerceIn(0.08f, 1f)
            val half = maxHalf * amp
            val left = i * slot + (slot - barWidth) / 2f
            canvas.drawRoundRect(
                left, centerY - half, left + barWidth, centerY + half,
                barWidth / 2f, barWidth / 2f, paint,
            )
        }
    }
}
