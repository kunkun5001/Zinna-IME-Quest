package io.github.soichi11208.zinna.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.os.Handler
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import io.github.soichi11208.zinna.theme.KeyboardTheme
import io.github.soichi11208.zinna.theme.withFullAlpha
import kotlin.math.max
import kotlin.math.min

/**
 * Labels a toggle (cycle) key walks through, in press order.
 *
 * The flick outputs are laid out centre/left/up/right/down =
 * あ/い/う/え/お, which is also the toggle order, so the cycle
 * can be read off the layout. One exception: the や key's flick
 * left/right are （ ）, which the toggle table does not cycle
 * through (や→ゆ→よ only) — brackets on a kana key are dropped.
 * Pure so the rule is testable off-device.
 */
fun toggleCycleLabels(spec: KeySpec): List<String> {
    val labels = listOfNotNull(
        spec.center, spec.left, spec.up, spec.right, spec.down,
    ).map { it.label }
    val centreIsKana = spec.center.label.firstOrNull()?.let {
        it in 'ぁ'..'ん' || it in 'ァ'..'ヶ'
    } == true
    return if (centreIsKana) labels.filter { it != "（" && it != "）" } else labels
}

/**
 * The single character a toggle press preview shows: the cycle
 * position this press lands on, so repeated presses walk the
 * preview あ→い→う→え→お one character at a time. Pure so the
 * rule is testable off-device.
 */
fun togglePreviewLabel(spec: KeySpec, index: Int): String? {
    val labels = toggleCycleLabels(spec)
    if (labels.isEmpty()) return null
    return labels[index.coerceIn(0, labels.lastIndex)]
}

/**
 * Toggle cycle index for a press: advances when the same key is
 * pressed again inside the settle window, restarts otherwise.
 * A zero [delayMs] means the cycle never settles by time, so any
 * same-key press advances. Pure so the rule is testable.
 */
fun nextToggleIndex(
    sameKey: Boolean,
    elapsedMs: Long,
    delayMs: Long,
    previousIndex: Int,
    count: Int,
): Int {
    if (count <= 0) return 0
    val continues = sameKey && previousIndex >= 0 &&
        (delayMs <= 0L || elapsedMs <= delayMs)
    return if (continues) (previousIndex + 1) % count else 0
}

/**
 * Renders a [KeyboardLayout] and turns touches into [KeyOutput]s.
 *
 * Flick resolution is deliberately handled here rather than delegated to mozc's toggle table: we
 * know the pointer geometry, so we can commit the moment the finger crosses the threshold and give
 * the user a live guide of where each direction leads. mozc then receives an already-resolved kana.
 *
 * Multi-touch is supported to the extent that matters for typing speed — a second finger landing
 * while the first is still down commits the first key immediately, which is what fast thumb typists
 * expect from Simeji and Gboard.
 */
class FlickKeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    fun interface OnKeyOutputListener {
        fun onKeyOutput(output: KeyOutput, key: KeySpec, direction: FlickDirection)
    }

    var listener: OnKeyOutputListener? = null

    var theme: KeyboardTheme = KeyboardTheme.Default
        set(value) {
            field = value
            applyTheme()
            updateTextSizes()
            invalidate()
        }

    /** What to draw while a finger rests on a flick key. See [FlickGuideStyle]. */
    var guideStyle: FlickGuideStyle = FlickGuideStyle.PREVIEW
        set(value) {
            field = value
            invalidate()
        }

    /**
     * Fraction of this view's (the window's) width each key row occupies.
     *
     * The view spans the whole IME window; the row content keeps the
     * panel's placement width and sits at the panel's alignment
     * ([rowAlignment]), so keys line up under the candidate strip.
     */
    var rowContentFraction: Float = 1f
        set(value) {
            field = value
            refreshPlacement()
            invalidate()
        }

    /** Where the key rows sit: the panel's own alignment. */
    var rowAlignment: KeyboardAlignment = KeyboardAlignment.CENTER
        set(value) {
            field = value
            refreshPlacement()
            invalidate()
        }

    /**
     * Whether flick directions select anything. Off in toggle-only input mode: every press
     * resolves to the centre output however far the pointer travels, and no guide is drawn —
     * the cycle, not the drag, is how the other characters are reached.
     */
    var flickEnabled: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    /** Reused so the preview costs no allocation on a path that redraws as the finger moves. */
    private val previewRect = RectF()

    /** Whether the next letter, or every letter, is capitalised. See [KeyAction.Shift]. */
    private enum class ShiftState { OFF, ONCE, LOCKED }

    private var shift = ShiftState.OFF
    private var lastShiftTapMs = 0L

    var layout: KeyboardLayout? = null
        set(value) {
            field = value
            // A plane switch starts fresh: a shift armed on the symbol page means nothing on the
            // one being switched to, and leaving it latched is the kind of state users cannot see
            // the cause of.
            shift = ShiftState.OFF
            // Recompute here rather than waiting for onSizeChanged: every plane has the same row
            // count, so swapping kana → ascii leaves the view exactly the same size and
            // onSizeChanged never fires. Relying on it left the new layout with no placed keys at
            // all — a blank keyboard that ignores touches.
            activeTouches.clear()
            hoveredKey = null
            hoverProgress = 0f
            tapPulses.clear()
            resetTogglePreview()
            cancelRepeat()
            refreshPlacement()
            requestLayout()
            invalidate()
        }

    /**
     * Distance in dp the finger must travel before a flick registers. Exposed because thumb size
     * and screen density vary enough that a single value annoys somebody; the settings screen maps
     * a slider onto it.
     */
    var flickThresholdDp: Float = DEFAULT_FLICK_THRESHOLD_DP

    /** Hold time before a long-press fires: settings key, symbol keys, repeat start. */
    var longPressMs: Long = LONG_PRESS_MS

    /**
     * Whether qwerty letter keys draw their long-press symbol as a small
     * sub-label in the corner. Display only — hiding the hint never disables
     * the long-press itself. See [qwertyLongPressSymbol].
     */
    /** Key label size multiplier from settings; guide and hints follow. */
    var labelScale: Float = 1f
        set(value) {
            field = value
            updateTextSizes()
            invalidate()
        }

    var showLongPressHints: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    /** Gap between held-key repeats. */
    var repeatIntervalMs: Long = REPEAT_INTERVAL_MS

    /**
     * Vibration strength 0-100 on key press; 0 is off. Still gated by the theme's
     * hapticFeedback flag, so a theme that says no vibration wins.
     */
    var hapticStrength: Int = 50

    /**
     * Hover highlight + press shrink + tap pulse. On by default:
     * at ray distance it is the sign a press landed, especially
     * with transparent key faces. Off leaves the plain pressed
     * colour change.
     */
    var keyAnimationsEnabled: Boolean = true
        set(value) {
            field = value
            if (!value) {
                hoveredKey = null
                hoverProgress = 0f
                tapPulses.clear()
            }
            invalidate()
        }

    /** Whether same-key presses cycle (toggle / both input modes). */
    var toggleEnabled: Boolean = false

    /**
     * What a sideways slide on the space key does: switch language
     * (Samsung) or walk the caret (Gboard). See [SpaceSlideMode].
     * Either way a plain tap still types space/convert on release,
     * and holding still repeats.
     */
    var spaceSlideMode: SpaceSlideMode = SpaceSlideMode.CURSOR

    /** Settle window for the toggle preview's cycle tracking. */
    var toggleConfirmDelayMs: Long = 1000L

    /** Key under the ray/mouse hover, if the panel reports hover. */
    private var hoveredKey: PlacedKey? = null
    private var hoverProgress: Float = 0f
    private var lastAnimFrameMs: Long = 0L

    private class TapPulse(val bounds: RectF, val startMs: Long)
    private val tapPulses = mutableListOf<TapPulse>()

    /** Last toggle key pressed, for the cycle preview. */
    private var lastToggleSpec: KeySpec? = null
    private var lastToggleIndex: Int = -1
    private var lastTogglePressMs: Long = 0L

    /** Ends toggle-preview tracking (candidate picked, voice, …). */
    fun resetTogglePreview() {
        lastToggleSpec = null
        lastToggleIndex = -1
    }

    private fun vibrate(long: Boolean = false) {
        if (!theme.hapticFeedback || hapticStrength <= 0) return
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)
                ?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        } ?: return
        val duration = if (long) 40L else 15L
        val amplitude = (hapticStrength * 255 / 100).coerceIn(1, 255)
        runCatching {
            vibrator.vibrate(VibrationEffect.createOneShot(duration, amplitude))
        }
    }

    /**
     * Pixels above this view that the flick guide may draw into — in practice the height of the
     * candidate strip sitting directly above. Requires the parent to have `clipChildren = false`,
     * otherwise the guide is still cut at this view's top edge.
     */
    var guideOverflowTop: Float = 0f

    /**
     * A key on screen: [bounds] is the drawn face, [hitBounds] the touch target. The two are
     * the same rectangle unless the layout adjusts the target with [KeySpec.hitInset].
     */
    private data class PlacedKey(val spec: KeySpec, val bounds: RectF, val hitBounds: RectF)

    /** State for one finger currently on the keyboard. */
    private class Touch(
        val key: PlacedKey,
        val downX: Float,
        val downY: Float,
        var direction: FlickDirection = FlickDirection.CENTER,
        /** Set for repeatable keys, which emit on press instead of on release. */
        var firedOnPress: Boolean = false,
        /**
         * Long-press symbol currently previewed above the key, or null.
         * While set, releasing types this instead of the letter; sliding
         * off the key cancels it back to the letter.
         */
        var longPressPreview: KeyOutput? = null,
        /** When the finger landed, for the press-shrink animation. */
        val downTimeMs: Long = SystemClock.uptimeMillis(),
        /** Toggle cycle position this press lands on, or -1. */
        var toggleIndex: Int = -1,
        /** Caret steps this space slide has already emitted (cursor mode). */
        var spaceSlideSteps: Int = 0,
        /**
         * The press travelled too far to count as a space tap: a slide
         * fired, or the ray dragged past the flick threshold. Release
         * then types nothing instead of a space nobody asked for.
         */
        var spaceSlideSuppressed: Boolean = false,
        /** Language-slide travel so far, signed dp (language mode). */
        var languageSlideDxDp: Float = 0f,
        /**
         * Snapped language-slide state: ±1 once the neighbouring
         * language has slid to the popup's centre, so releasing
         * switches; 0 while undecided or slid back home.
         */
        var languageSlideSnap: Int = 0,
        /** Carousel track offset in px, eased toward its target each frame. */
        var languagePopupOffsetPx: Float = 0f,
    )

    private var placedKeys: List<PlacedKey> = emptyList()
    private val activeTouches = mutableMapOf<Int, Touch>()

    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyPressedPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val modifierPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.RIGHT }
    private val enterLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val guideBackgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val guideLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val spaceMarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val overlayPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val handler = Handler(Looper.getMainLooper())
    private var repeatRunnable: Runnable? = null
    private var longPressRunnable: Runnable? = null

    private val flickThresholdPx: Float
        get() = flickThresholdDp * resources.displayMetrics.density

    init {
        isFocusable = false
        isClickable = true
        applyTheme()
    }

    private fun applyTheme() {
        keyPaint.color = theme.keyColor
        keyPressedPaint.color = theme.keyPressedColor
        modifierPaint.color = theme.modifierKeyColor
        labelPaint.color = theme.labelColor
        // The hint is a whisper next to the face label: same colour, half the
        // presence, so the letter stays what the eye lands on.
        hintPaint.color = theme.labelColor
        hintPaint.alpha = HINT_ALPHA
        enterLabelPaint.color = theme.labelColor
        guideBackgroundPaint.color = theme.flickGuideColor
        guideLabelPaint.color = theme.flickGuideLabelColor
        // Hover/tap feedback is a readout, not a key face: full
        // alpha so it survives key opacity 0.
        ringPaint.color = theme.keyPressedColor.withFullAlpha()
        spaceMarkPaint.color = theme.labelColor
        overlayPaint.color = theme.flickGuideColor.withFullAlpha()
        // The parent paints the panel — a colour, or the user's background image. Painting it here
        // too would cover that image with an opaque rectangle.
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val rowCount = layout?.rows?.size ?: 4
        val natural = (theme.keyHeightDp * resources.displayMetrics.density * rowCount).toInt()
        // An EXACTLY height is the window's total-height cap squeezing the
        // key area (tall candidate strip, input preview): rows share what
        // is left instead of the keyboard sinking past the window's edge.
        // AT_MOST binds the same way from above — a five-row plane's
        // natural height must not exceed what the window offered.
        val height = when (MeasureSpec.getMode(heightMeasureSpec)) {
            MeasureSpec.EXACTLY -> MeasureSpec.getSize(heightMeasureSpec)
            MeasureSpec.AT_MOST -> minOf(natural, MeasureSpec.getSize(heightMeasureSpec))
            else -> natural
        }
        setMeasuredDimension(width, height)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateTextSizes()
        refreshPlacement()
    }

    private fun updateTextSizes() {
        val sizeSp = theme.labelSizeSp * labelScale
        labelPaint.textSize = sizeSp * resources.displayMetrics.scaledDensity
        hintPaint.textSize = sizeSp * HINT_TEXT_SCALE *
            resources.displayMetrics.scaledDensity
        enterLabelPaint.textSize = sizeSp * 1.7f * resources.displayMetrics.scaledDensity
        guideLabelPaint.textSize = sizeSp * resources.displayMetrics.scaledDensity
    }

    private fun refreshPlacement() {
        placedKeys = if (width > 0 && height > 0) {
            computePlacement(width.toFloat(), height.toFloat())
        } else {
            emptyList()
        }
    }

    private fun computePlacement(width: Float, height: Float): List<PlacedKey> {
        val current = layout ?: return emptyList()
        val totalRowWeight = current.rows.sumOf { it.weight.toDouble() }.toFloat()
        val gap = theme.keyGapDp * resources.displayMetrics.density
        val placed = mutableListOf<PlacedKey>()
        val contentWidth = width * rowContentFraction.coerceIn(0f, 1f)
        var y = 0f
        for (row in current.rows) {
            val rowHeight = height * (row.weight / totalRowWeight)
            val rowWeight = row.totalWeight
            var x = rowContentLeft(width.toInt(), rowContentFraction, rowAlignment) +
                contentWidth * (row.padStart / rowWeight)
            for (key in row.keys) {
                val keyWidth = contentWidth * (key.weight / rowWeight)
                val bounds = RectF(x + gap, y + gap, x + keyWidth - gap, y + rowHeight - gap)
                val hitBounds = key.hitInset?.let { inset ->
                    val edges = inset.applyTo(
                        bounds.left, bounds.top, bounds.right, bounds.bottom,
                        resources.displayMetrics.density,
                    )
                    RectF(edges[0], edges[1], edges[2], edges[3])
                } ?: bounds
                placed += PlacedKey(key, bounds, hitBounds)
                x += keyWidth
            }
            y += rowHeight
        }
        return placed
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val radius = theme.keyCornerRadiusDp * resources.displayMetrics.density
        val now = SystemClock.uptimeMillis()
        val animating = advanceAnimations(now)

        for (placed in placedKeys) {
            // With flat keys only the pressed one gets a shape: the resting keys are their labels
            // and nothing else, so the panel (or the user's background image) shows through.
            val isEnter = placed.spec.center.action is KeyAction.Enter
            val pressed = isPressed(placed)
            val hovered = keyAnimationsEnabled && placed === hoveredKey
            val paint = when {
                pressed -> if (isEnter) modifierPaint else keyPressedPaint
                // Enter carries the accent colour at rest, Gboard-style: it is the one key
                // whose miss costs a sent message, so it should be findable at a glance.
                isEnter -> keyPressedPaint
                theme.flatKeys -> null
                placed.spec.style == KeyStyle.CHARACTER -> keyPaint
                else -> modifierPaint
            }
            // Hover grows the face a touch, a press shrinks it: the
            // ray target answers before, and as, it is hit.
            var scale = 1f
            if (keyAnimationsEnabled) {
                if (hovered) scale += HOVER_GROW * hoverProgress
                if (pressed) {
                    val downMs = activeTouches.values
                        .firstOrNull { it.key === placed }?.downTimeMs ?: now
                    val pressProgress = ((now - downMs).toFloat() / PRESS_SHRINK_MS)
                        .coerceIn(0f, 1f)
                    scale -= PRESS_SHRINK * pressProgress
                }
            }
            val face = scaledRect(placed.bounds, scale)
            if (paint != null) canvas.drawRoundRect(face, radius, radius, paint)
            if (keyAnimationsEnabled && (hovered || pressed)) {
                // Accent wash + ring at full alpha: visible even
                // when the key faces themselves are transparent.
                val strength = if (pressed) 1f else hoverProgress
                overlayPaint.alpha = (OVERLAY_ALPHA * strength).toInt()
                canvas.drawRoundRect(face, radius, radius, overlayPaint)
                ringPaint.alpha = (RING_ALPHA * strength).toInt()
                ringPaint.strokeWidth = RING_WIDTH_DP * resources.displayMetrics.density
                canvas.drawRoundRect(face, radius, radius, ringPaint)
            }
            // The ↵ mark reads small at label size; draw it larger than the other faces.
            val facePaint = if (isEnter) enterLabelPaint else labelPaint
            val label = faceLabel(placed.spec)
            // The language-mode space label ("< 日本語 >") is wider
            // than the 12-key ␣ slot; shrink just that face to fit
            // rather than letting it spill over its neighbours.
            val savedTextSize = facePaint.textSize
            val labelWidth = facePaint.measureText(label)
            val available = placed.bounds.width() * 0.92f
            if (labelWidth > available && labelWidth > 0f) {
                facePaint.textSize = savedTextSize * available / labelWidth
            }
            val languageSpace = isLanguageSpaceFace(placed.spec)
            // The language name alone read as a plain label, not a
            // space key (seen on device): Samsung puts the space-bar
            // underline under the name, so the face carries the
            // ␣ mark's bottom stroke and the key stays recognisable
            // as space. Lift the text a touch to make room for it.
            val baseline = placed.bounds.centerY() -
                (facePaint.descent() + facePaint.ascent()) / 2f -
                if (languageSpace) facePaint.textSize * SPACE_MARK_LIFT else 0f
            canvas.drawText(label, placed.bounds.centerX(), baseline, facePaint)
            if (languageSpace) {
                val nameWidth = facePaint.measureText(spaceSlideLanguageName(layout?.id))
                drawSpaceMark(
                    canvas,
                    centerX = placed.bounds.centerX(),
                    baseline = baseline,
                    textSize = facePaint.textSize,
                    width = min(nameWidth * 1.15f, placed.bounds.width() * 0.7f),
                    color = facePaint.color,
                )
            }
            facePaint.textSize = savedTextSize
            if (showLongPressHints) {
                qwertyLongPressSymbol(layout?.id, placed.spec)?.let { hint ->
                    val inset = HINT_INSET_DP * resources.displayMetrics.density
                    canvas.drawText(
                        hint,
                        placed.bounds.right - inset,
                        placed.bounds.top - hintPaint.ascent() + inset / 2f,
                        hintPaint,
                    )
                }
            }
        }

        // Tap pulses: an expanding ring where a press just landed,
        // so a quick tap still leaves a visible trace.
        if (keyAnimationsEnabled) {
            for (pulse in tapPulses) {
                val t = (now - pulse.startMs).toFloat() / TAP_PULSE_MS
                if (t !in 0f..1f) continue
                ringPaint.alpha = (RING_ALPHA * (1f - t)).toInt()
                ringPaint.strokeWidth = RING_WIDTH_DP * resources.displayMetrics.density
                canvas.drawRoundRect(
                    scaledRect(pulse.bounds, 1f + TAP_PULSE_GROW * t),
                    radius, radius, ringPaint,
                )
            }
        }

        // Long-press symbol preview, enlarged above its key while held.
        for (touch in activeTouches.values) {
            touch.longPressPreview?.let { drawLongPressPreview(canvas, touch, it, radius) }
        }

        // Press previews, separate by plane family: qwerty shows
        // the letter being pressed (the symbol long-press above
        // replaces it once it fires); a toggle key shows the one
        // character this press lands on, walking the cycle as the
        // key is pressed again. Flick planes keep the flick guide
        // below.
        for (touch in activeTouches.values) {
            if (touch.longPressPreview != null) continue
            when {
                isTogglePreviewTouch(touch) -> drawTogglePreview(canvas, touch, radius)
                isQwertyPlane() -> drawQwertyPressPreview(canvas, touch, radius)
            }
        }

        // Language-slide carousel popup, above the space key.
        for (touch in activeTouches.values) {
            if (isLanguageSlideTouch(touch)) drawLanguageSlidePopup(canvas, touch, radius)
        }

        // Guides go on top of every key so a guide near the edge is never clipped by a neighbour.
        for (touch in activeTouches.values) {
            if (!flickEnabled || !touch.key.spec.hasFlicks) continue
            // The toggle preview already answers for a centre
            // press; the flick guide takes over once the finger
            // actually moves into a direction.
            if (isTogglePreviewTouch(touch) &&
                touch.direction == FlickDirection.CENTER
            ) continue
            when (guideStyle) {
                FlickGuideStyle.PREVIEW -> drawFlickPreview(canvas, touch, radius)
                FlickGuideStyle.DIRECTIONS -> drawFlickGuide(canvas, touch, radius)
            }
        }

        if (animating) postInvalidateOnAnimation()
    }

    /**
     * Steps hover/pulse animation state to [now]; true while
     * another frame is needed. Press-shrink needs frames only
     * briefly after a finger lands.
     */
    private fun advanceAnimations(now: Long): Boolean {
        if (!keyAnimationsEnabled) return false
        val elapsed = if (lastAnimFrameMs == 0L) 16L else now - lastAnimFrameMs
        lastAnimFrameMs = now
        val target = if (hoveredKey != null && activeTouches.isEmpty()) 1f else 0f
        val step = elapsed.toFloat() / HOVER_ANIM_MS
        hoverProgress = when {
            hoverProgress < target -> minOf(target, hoverProgress + step)
            hoverProgress > target -> maxOf(target, hoverProgress - step)
            else -> hoverProgress
        }
        tapPulses.removeAll { now - it.startMs > TAP_PULSE_MS }
        val pressAnimating = activeTouches.values.any {
            now - it.downTimeMs < PRESS_SHRINK_MS
        }
        return hoverProgress != target || tapPulses.isNotEmpty() || pressAnimating
    }

    /** [rect] scaled about its centre by [scale]. */
    private fun scaledRect(rect: RectF, scale: Float): RectF {
        if (scale == 1f) return rect
        val dx = rect.width() * (scale - 1f) / 2f
        val dy = rect.height() * (scale - 1f) / 2f
        return RectF(rect.left - dx, rect.top - dy, rect.right + dx, rect.bottom + dy)
    }

    private fun isQwertyPlane(): Boolean =
        layout?.inputStyle == InputStyle.QWERTY_HIRAGANA ||
            layout?.inputStyle == InputStyle.QWERTY_HALFWIDTH_ASCII

    /** A centre press on a cycling character key, previewed as a cycle. */
    private fun isTogglePreviewTouch(touch: Touch): Boolean =
        toggleEnabled && touch.toggleIndex >= 0 &&
            touch.key.spec.center.action is KeyAction.Input &&
            toggleCycleLabels(touch.key.spec).size > 1

    /**
     * Qwerty press preview: the letter enlarged above the key
     * while held, the way phone keyboards confirm a tap. The
     * long-press symbol preview is a separate bubble that takes
     * this one's place once the hold fires.
     */
    private fun drawQwertyPressPreview(canvas: Canvas, touch: Touch, radius: Float) {
        val output = touch.key.spec.center
        if (output.action !is KeyAction.Input) return
        drawPreviewBubble(canvas, touch.key.bounds, shiftApplied(output).label, radius)
    }

    /**
     * Toggle press preview: just the one character this press
     * lands on, enlarged above the key like the qwerty press
     * preview. Pressing the same key again walks it through the
     * cycle (あ→い→う→え→お), so the preview itself is the sign
     * of where the cycle has reached. The whole cycle in a row
     * was tried and dropped: even shrunk to a small strip it
     * read as clutter next to the key. Sized in fixed dp, NOT
     * from the key: 12-key keys are huge on Quest, and a
     * key-sized bubble would swallow the row above.
     */
    private fun drawTogglePreview(canvas: Canvas, touch: Touch, radius: Float) {
        val label = togglePreviewLabel(touch.key.spec, touch.toggleIndex) ?: return
        val density = resources.displayMetrics.density
        val bounds = touch.key.bounds
        val w = TOGGLE_PREVIEW_WIDTH_DP * density
        val h = TOGGLE_PREVIEW_HEIGHT_DP * density
        previewRect.set(
            bounds.centerX() - w / 2f, bounds.top - h - 6f * density,
            bounds.centerX() + w / 2f, bounds.top - 6f * density,
        )
        clampIntoView(previewRect)
        guideBackgroundPaint.alpha = 255
        canvas.drawRoundRect(previewRect, radius, radius, guideBackgroundPaint)
        // The label-size setting can reach 200%; cap the glyph
        // so it stays inside the fixed-size bubble.
        val savedSize = guideLabelPaint.textSize
        guideLabelPaint.textSize = minOf(
            savedSize * 1.5f,
            TOGGLE_PREVIEW_TEXT_SP * resources.displayMetrics.scaledDensity,
        )
        guideLabelPaint.color = theme.flickGuideSelectedLabelColor
        val baseline = previewRect.centerY() -
            (guideLabelPaint.descent() + guideLabelPaint.ascent()) / 2f
        canvas.drawText(label, previewRect.centerX(), baseline, guideLabelPaint)
        guideLabelPaint.textSize = savedSize
    }

    /** A space press that has started sliding in language mode. */
    private fun isLanguageSlideTouch(touch: Touch): Boolean =
        spaceSlideMode == SpaceSlideMode.LANGUAGE &&
            isLanguagePlane(layout?.id) &&
            isSpaceKey(touch.key.spec) &&
            (touch.spaceSlideSuppressed || touch.languageSlideSnap != 0)

    /**
     * The language-slide popup: fixed above the space key — it
     * deliberately does not follow the ray, which read as noise —
     * with the language names on a carousel track inside it. The
     * track follows the slide travel, so the neighbouring
     * language scrolls in from the side; past the threshold it
     * snaps the rest of the way to the centre before release,
     * and sliding back home scrolls it out again. The arrows at
     * the edges stay put.
     */
    private fun drawLanguageSlidePopup(canvas: Canvas, touch: Touch, radius: Float) {
        val density = resources.displayMetrics.density
        val bounds = touch.key.bounds
        val w = min(LANGUAGE_POPUP_WIDTH_DP * density, width * 0.7f)
        val h = LANGUAGE_POPUP_HEIGHT_DP * density
        previewRect.set(
            bounds.centerX() - w / 2f, bounds.top - h - 8f * density,
            bounds.centerX() + w / 2f, bounds.top - 8f * density,
        )
        clampIntoView(previewRect)
        guideBackgroundPaint.alpha = 255
        canvas.drawRoundRect(previewRect, radius, radius, guideBackgroundPaint)

        // Ease the track toward where the gesture says it belongs:
        // snapped, the neighbour centred; otherwise tracking the
        // travel, clamped so it never scrolls past halfway unsnapped.
        val target = if (touch.languageSlideSnap != 0) {
            touch.languageSlideSnap * w
        } else {
            (touch.languageSlideDxDp * density).coerceIn(-w / 2f, w / 2f)
        }
        touch.languagePopupOffsetPx +=
            (target - touch.languagePopupOffsetPx) * LANGUAGE_POPUP_EASE
        if (kotlin.math.abs(target - touch.languagePopupOffsetPx) > 1f) {
            postInvalidateOnAnimation()
        } else {
            touch.languagePopupOffsetPx = target
        }

        val current = spaceSlideLanguageName(layout?.id)
        val other = spaceSlideOtherLanguageName(layout?.id)
        guideLabelPaint.color = theme.flickGuideSelectedLabelColor
        // Same space-bar underline as the key face, under each
        // name on the track, so the popup reads as the space key
        // it belongs to while the names scroll.
        val baseline = previewRect.centerY() -
            (guideLabelPaint.descent() + guideLabelPaint.ascent()) / 2f -
            guideLabelPaint.textSize * SPACE_MARK_LIFT
        canvas.save()
        canvas.clipRect(previewRect)
        // Slots: other | current | other, the track shifted by the
        // eased offset so a rightward slide brings the left slot in.
        for ((index, name) in listOf(other, current, other).withIndex()) {
            val cx = previewRect.centerX() + (index - 1) * w +
                touch.languagePopupOffsetPx
            if (cx > previewRect.left - w / 2f && cx < previewRect.right + w / 2f) {
                canvas.drawText(name, cx, baseline, guideLabelPaint)
                drawSpaceMark(
                    canvas,
                    centerX = cx,
                    baseline = baseline,
                    textSize = guideLabelPaint.textSize,
                    width = guideLabelPaint.measureText(name) * 1.15f,
                    color = guideLabelPaint.color,
                )
            }
        }
        canvas.restore()
        // Fixed arrows at the edges, over the track.
        val inset = 18f * density
        canvas.drawText("<", previewRect.left + inset, baseline, guideLabelPaint)
        canvas.drawText(">", previewRect.right - inset, baseline, guideLabelPaint)
    }

    /** One enlarged label in a bubble above [bounds]. */
    private fun drawPreviewBubble(
        canvas: Canvas,
        bounds: RectF,
        label: String,
        radius: Float,
    ) {
        val density = resources.displayMetrics.density
        val w = max(bounds.width(), 64f * density)
        val h = bounds.height() * 1.05f
        previewRect.set(
            bounds.centerX() - w / 2f, bounds.top - h - 6f * density,
            bounds.centerX() + w / 2f, bounds.top - 6f * density,
        )
        clampIntoView(previewRect)
        guideBackgroundPaint.alpha = 255
        canvas.drawRoundRect(previewRect, radius, radius, guideBackgroundPaint)
        val savedSize = guideLabelPaint.textSize
        guideLabelPaint.textSize = savedSize * 1.5f
        guideLabelPaint.color = theme.flickGuideSelectedLabelColor
        val baseline =
            previewRect.centerY() - (guideLabelPaint.descent() + guideLabelPaint.ascent()) / 2f
        canvas.drawText(label, previewRect.centerX(), baseline, guideLabelPaint)
        guideLabelPaint.textSize = savedSize
    }

    /**
     * A single bubble above the key showing what letting go now would type.
     *
     * The alternative — the full cross — puts a cell over each of the four neighbours, which is
     * exactly where the eye is trying to look. This shows only the answer, and follows the finger
     * as the direction changes.
     */
    private fun drawFlickPreview(canvas: Canvas, touch: Touch, radius: Float) {
        val output = touch.key.spec.output(touch.direction) ?: return
        val bounds = touch.key.bounds
        // Above the key, so the finger is not covering the very thing it is meant to read.
        previewRect.set(bounds)
        previewRect.offset(0f, -bounds.height())
        clampIntoView(previewRect)

        guideBackgroundPaint.alpha = 255
        canvas.drawRoundRect(previewRect, radius, radius, guideBackgroundPaint)
        guideLabelPaint.color = theme.flickGuideSelectedLabelColor
        val baseline =
            previewRect.centerY() - (guideLabelPaint.descent() + guideLabelPaint.ascent()) / 2f
        canvas.drawText(output.label, previewRect.centerX(), baseline, guideLabelPaint)
    }

    /**
     * The qwerty long-press symbol, enlarged in a bubble above the key
     * for as long as the key is held. Nothing is typed yet: releasing
     * commits the symbol, sliding off cancels back to the letter. The
     * old behaviour typed the symbol the moment the timer fired, which
     * gave no chance to see (or change one's mind about) what was coming.
     */
    private fun drawLongPressPreview(
        canvas: Canvas,
        touch: Touch,
        output: KeyOutput,
        radius: Float,
    ) {
        val density = resources.displayMetrics.density
        val bounds = touch.key.bounds
        val w = max(bounds.width(), 76f * density)
        val h = bounds.height() * 1.2f
        previewRect.set(
            bounds.centerX() - w / 2f, bounds.top - h - 6f * density,
            bounds.centerX() + w / 2f, bounds.top - 6f * density,
        )
        clampIntoView(previewRect)
        guideBackgroundPaint.alpha = 255
        canvas.drawRoundRect(previewRect, radius, radius, guideBackgroundPaint)
        val savedSize = guideLabelPaint.textSize
        guideLabelPaint.textSize = savedSize * 1.7f
        guideLabelPaint.color = theme.flickGuideSelectedLabelColor
        val baseline =
            previewRect.centerY() - (guideLabelPaint.descent() + guideLabelPaint.ascent()) / 2f
        canvas.drawText(output.label, previewRect.centerX(), baseline, guideLabelPaint)
        guideLabelPaint.textSize = savedSize
    }

    private fun drawFlickGuide(canvas: Canvas, touch: Touch, radius: Float) {
        val cells = guideCells(touch)
        if (cells.isEmpty()) return

        // The up-cell of a top-row key sits above this view entirely, and the side cells of the
        // outer columns sit beyond its edges. Nudging the whole cross back inside the drawable area
        // keeps every option readable; without it the top row's up-flick — う, く, す … — is simply
        // invisible, which is the one guide a user most needs to see.
        val shift = fitShift(cells.values)

        for ((direction, rect) in cells) {
            val output = touch.key.spec.output(direction) ?: continue
            rect.offset(shift.x, shift.y)
            val selected = direction == touch.direction
            guideBackgroundPaint.alpha = if (selected) 255 else 200
            canvas.drawRoundRect(rect, radius, radius, guideBackgroundPaint)
            guideLabelPaint.color =
                if (selected) theme.flickGuideSelectedLabelColor else theme.flickGuideLabelColor
            val baseline = rect.centerY() - (guideLabelPaint.descent() + guideLabelPaint.ascent()) / 2f
            canvas.drawText(output.label, rect.centerX(), baseline, guideLabelPaint)
        }
        guideBackgroundPaint.alpha = 255
    }

    private fun guideCells(touch: Touch): Map<FlickDirection, RectF> {
        val bounds = touch.key.bounds
        val w = bounds.width()
        val h = bounds.height()
        val cells = LinkedHashMap<FlickDirection, RectF>()
        for (direction in FlickDirection.entries) {
            if (touch.key.spec.output(direction) == null) continue
            val dx = when (direction) {
                FlickDirection.LEFT -> -w
                FlickDirection.RIGHT -> w
                else -> 0f
            }
            val dy = when (direction) {
                FlickDirection.UP -> -h
                FlickDirection.DOWN -> h
                else -> 0f
            }
            cells[direction] = RectF(bounds).apply { offset(dx, dy) }
        }
        return cells
    }

    /**
     * How far the guide has to move to sit inside the drawable area.
     *
     * The area extends [guideOverflowTop] above this view because the parent turns off child
     * clipping, letting the guide spill over the candidate strip rather than being cut off by it.
     */
    /** Moves [rect] the shortest distance that puts it inside the drawable area. */
    private fun clampIntoView(rect: RectF) {
        val dx = when {
            rect.left < 0f -> -rect.left
            rect.right > width -> width - rect.right
            else -> 0f
        }
        val dy = when {
            rect.top < -guideOverflowTop -> -guideOverflowTop - rect.top
            rect.bottom > height -> height - rect.bottom
            else -> 0f
        }
        rect.offset(dx, dy)
    }

    private fun fitShift(cells: Collection<RectF>): PointF {
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        for (rect in cells) {
            left = min(left, rect.left)
            top = min(top, rect.top)
            right = max(right, rect.right)
            bottom = max(bottom, rect.bottom)
        }
        val dx = when {
            left < 0f -> -left
            right > width -> width - right
            else -> 0f
        }
        val dy = when {
            top < -guideOverflowTop -> -guideOverflowTop - top
            bottom > height -> height - bottom
            else -> 0f
        }
        return PointF(dx, dy)
    }

    /** Key whose hit target contains the point, nearest centre winning overlaps. */
    private fun keyAt(x: Float, y: Float): PlacedKey? = placedKeys
        .filter { it.hitBounds.contains(x, y) }
        .minByOrNull { placed ->
            val dx = x - placed.bounds.centerX()
            val dy = y - placed.bounds.centerY()
            dx * dx + dy * dy
        }

    /**
     * Ray / mouse hover: the key under the cursor lights up
     * before it is pressed, so aiming is visible. Panels that
     * never send hover simply never light a key this way; the
     * press feedback still works.
     */
    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (!keyAnimationsEnabled) return super.onHoverEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                val key = keyAt(event.x, event.y)
                if (key !== hoveredKey) {
                    hoveredKey = key
                    lastAnimFrameMs = 0L
                    invalidate()
                }
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                if (hoveredKey != null) {
                    hoveredKey = null
                    lastAnimFrameMs = 0L
                    invalidate()
                }
            }
        }
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val index = event.actionIndex
                // This view spans the window, but the keys may not: a press
                // that lands on no key (the spare column beside a shifted
                // row) is not ours, so the side panel underneath gets it.
                if (!onPointerDown(event.getPointerId(index), event.getX(index), event.getY(index))) {
                    return false
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                onPointerDown(event.getPointerId(index), event.getX(index), event.getY(index))
            }

            MotionEvent.ACTION_MOVE -> {
                for (index in 0 until event.pointerCount) {
                    onPointerMove(event.getPointerId(index), event.getX(index), event.getY(index))
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val index = event.actionIndex
                onPointerUp(event.getPointerId(index))
            }

            MotionEvent.ACTION_CANCEL -> {
                cancelRepeat()
                cancelLongPressTimer()
                activeTouches.clear()
                invalidate()
            }
        }
        return true
    }

    /** True when the press landed on a key and this view owns the gesture. */
    private fun onPointerDown(pointerId: Int, x: Float, y: Float): Boolean {
        // Nearest centre among the targets containing the point, not first match: a target
        // grown with hitInset overlaps its neighbours, and it should win only the ground it
        // is actually closest to. With no insets the targets never overlap and this is the
        // same answer the old first-match gave.
        val key = keyAt(x, y) ?: return false
        // A new finger means the previous key is settled; commit it rather than letting a stray
        // move event on the old pointer rewrite it.
        activeTouches.values.forEach { commit(it) }
        activeTouches.clear()
        cancelRepeat()
        cancelLongPressTimer()

        val touch = Touch(key, x, y)
        activeTouches[pointerId] = touch
        // Cycle tracking for the toggle preview. Any other key
        // ends the run, mirroring mozc's own toggling.
        if (toggleEnabled && key.spec.center.action is KeyAction.Input) {
            val labels = toggleCycleLabels(key.spec)
            if (labels.size > 1) {
                touch.toggleIndex = nextToggleIndex(
                    sameKey = lastToggleSpec === key.spec,
                    elapsedMs = touch.downTimeMs - lastTogglePressMs,
                    delayMs = toggleConfirmDelayMs,
                    previousIndex = lastToggleIndex,
                    count = labels.size,
                )
                lastToggleSpec = key.spec
                lastToggleIndex = touch.toggleIndex
                lastTogglePressMs = touch.downTimeMs
            } else {
                resetTogglePreview()
            }
        } else {
            resetTogglePreview()
        }
        vibrate()

        if (key.spec.center.action is KeyAction.SwitchLayout) {
            // Layout-switch keys keep their settings long-press. They are
            // never letter keys, so this never races the symbol long-press
            // below; checking it first states the priority anyway.
            scheduleLongPress(
                touch,
                KeyOutput(label = "設定", action = KeyAction.OpenSettings),
            )
        } else {
            qwertyLongPressSymbol(layout?.id, key.spec)?.let { symbol ->
                // InsertSymbol, not Input: the symbol is literal on both
                // qwerty planes. Feeding "@" or "1" through mozc's romaji
                // table would reinterpret it (or offer conversions for it),
                // where a long-press promises exactly the glyph on the key.
                // The service settles any composition first, as it does for
                // the symbol pages.
                scheduleLongPress(
                    touch,
                    KeyOutput(label = symbol, action = KeyAction.InsertSymbol(symbol)),
                    previewUntilRelease = true,
                )
            }
        }

        if (isSpaceKey(key.spec)) {
            // The space key is repeatable in the layouts, but firing on
            // press would insert a space (or convert) before a slide
            // could mean anything. So it fires on release like a
            // character key, and only a hold that never slid starts
            // repeating — first emission at the long-press time, then
            // at the repeat interval, as a held space always did.
            scheduleSpaceHold(touch)
        } else if (key.spec.repeatable) {
            // Repeatable keys fire on press, not on release. Backspace has to delete the moment it
            // is touched, and firing again on release would delete one extra character after every
            // hold. Character keys keep firing on release, because the flick is not resolved until
            // the finger lifts.
            touch.firedOnPress = true
            emit(touch)
            scheduleRepeat(key.spec)
        }
        invalidate()
        return true
    }

    /** Space and 空白（convert) keys: the ones a sideways slide acts on. */
    private fun isSpaceKey(spec: KeySpec): Boolean =
        spec.center.action is KeyAction.Space ||
            spec.center.action is KeyAction.Convert

    /**
     * Sideways slide on the space key.
     *
     * Inside the flick threshold the press is still a tap. Past it the
     * tap is suppressed (dragging off a key types nothing, as flick
     * keys already behaved), and further travel fires the slide:
     * language mode switches once at its larger threshold, and only
     * between the kana/alphabet planes; cursor mode emits one step
     * per [SPACE_SLIDE_CURSOR_STEP_DP], tracking back as the ray
     * returns. Sliding back inside the threshold before anything
     * fired restores the tap.
     */
    private fun onSpaceSlideMove(touch: Touch, x: Float, y: Float) {
        val dx = x - touch.downX
        val dy = y - touch.downY
        // A hold that already started repeating is a held space, not
        // the beginning of a slide; sliding away just stops the repeat.
        if (touch.firedOnPress) {
            if (kotlin.math.abs(dx) >= flickThresholdPx) cancelRepeat()
            return
        }
        val density = resources.displayMetrics.density
        val dxDp = dx / density
        val horizontal = kotlin.math.abs(dx) >= kotlin.math.abs(dy)
        if (!horizontal || kotlin.math.abs(dx) < flickThresholdPx) {
            if (touch.spaceSlideSteps == 0) touch.spaceSlideSuppressed = false
            // A language slide brought back home un-snaps and the
            // popup settles back on the current language; releasing
            // then is a cancel (or, fully home, the tap again).
            if (spaceSlideMode == SpaceSlideMode.LANGUAGE &&
                touch.languageSlideSnap != 0 &&
                kotlin.math.abs(dxDp) < SPACE_SLIDE_LANGUAGE_CANCEL_DP
            ) {
                touch.languageSlideSnap = 0
            }
            touch.languageSlideDxDp = dxDp
            invalidate()
            return
        }
        touch.spaceSlideSuppressed = true
        cancelRepeat()
        cancelLongPressTimer()
        when (spaceSlideMode) {
            SpaceSlideMode.LANGUAGE -> {
                // Nothing fires mid-slide any more: the carousel
                // popup tracks the travel, the neighbouring
                // language snaps to its centre past the threshold,
                // and the switch itself happens on release (see
                // commit). Sliding back home cancels.
                if (isLanguagePlane(layout?.id)) {
                    touch.languageSlideDxDp = dxDp
                    val snap = spaceSlideLanguageSnap(dxDp, touch.languageSlideSnap)
                    if (snap != 0 && touch.languageSlideSnap == 0) vibrate()
                    touch.languageSlideSnap = snap
                }
            }
            SpaceSlideMode.CURSOR -> {
                val steps = spaceSlideCursorSteps(dxDp)
                var delta = steps - touch.spaceSlideSteps
                touch.spaceSlideSteps = steps
                while (delta != 0) {
                    val direction = if (delta < 0) -1 else 1
                    listener?.onKeyOutput(
                        KeyOutput(
                            label = if (direction < 0) "◀" else "▶",
                            action = KeyAction.SpaceSlide(direction),
                        ),
                        touch.key.spec,
                        FlickDirection.CENTER,
                    )
                    delta -= direction
                }
            }
        }
        invalidate()
    }

    /**
     * Held space: first emission at the long-press time (release
     * before that is the tap), then repeats. A slide cancels this
     * via [cancelRepeat] before it can fire.
     */
    private fun scheduleSpaceHold(touch: Touch) {
        val runnable = Runnable {
            repeatRunnable = null
            if (!activeTouches.values.contains(touch)) return@Runnable
            if (touch.spaceSlideSuppressed || touch.firedOnPress) return@Runnable
            touch.firedOnPress = true
            emit(touch)
            scheduleRepeat(touch.key.spec)
        }
        repeatRunnable = runnable
        handler.postDelayed(runnable, longPressMs)
    }

    private fun onPointerMove(pointerId: Int, x: Float, y: Float) {
        val touch = activeTouches[pointerId] ?: return
        if (isSpaceKey(touch.key.spec)) {
            onSpaceSlideMove(touch, x, y)
            return
        }
        // Sliding well away from the key while a long-press symbol is
        // previewed cancels the symbol; releasing then types the letter.
        if (touch.longPressPreview != null) {
            val dx = x - touch.downX
            val dy = y - touch.downY
            if (dx * dx + dy * dy > flickThresholdPx * flickThresholdPx * 4f) {
                touch.longPressPreview = null
                invalidate()
            }
        }
        val direction = resolveDirection(touch, x, y)
        if (direction != touch.direction) {
            if (direction != FlickDirection.CENTER) resetTogglePreview()
            touch.direction = direction
            // Once the finger leaves the centre the key is no longer a hold-to-repeat candidate,
            // and a flick is not a long-press either.
            cancelRepeat()
            cancelLongPressTimer()
            invalidate()
        }
    }

    private fun onPointerUp(pointerId: Int) {
        val touch = activeTouches.remove(pointerId) ?: return
        cancelRepeat()
        cancelLongPressTimer()
        if (keyAnimationsEnabled) {
            tapPulses += TapPulse(RectF(touch.key.bounds), SystemClock.uptimeMillis())
            lastAnimFrameMs = 0L
        }
        commit(touch)
        invalidate()
    }

    private fun resolveDirection(touch: Touch, x: Float, y: Float): FlickDirection {
        if (!flickEnabled) return FlickDirection.CENTER
        return FlickResolver.resolve(
            key = touch.key.spec,
            dx = x - touch.downX,
            dy = y - touch.downY,
            thresholdPx = flickThresholdPx,
        )
    }

    private fun commit(touch: Touch) {
        if (touch.firedOnPress) return
        // A snapped language slide switches on release; one that
        // was slid back home (snap 0) is a cancel.
        if (touch.languageSlideSnap != 0) {
            val direction = touch.languageSlideSnap
            touch.languageSlideSnap = 0
            vibrate(long = true)
            listener?.onKeyOutput(
                KeyOutput(
                    label = if (direction < 0) "◀" else "▶",
                    action = KeyAction.SpaceSlide(direction),
                ),
                touch.key.spec,
                FlickDirection.CENTER,
            )
            return
        }
        // A space press that slid (or dragged past the flick
        // threshold) already did its job, or none; releasing it must
        // not also type a space.
        if (touch.spaceSlideSuppressed) return
        val preview = touch.longPressPreview
        if (preview != null) {
            touch.longPressPreview = null
            listener?.onKeyOutput(preview, touch.key.spec, FlickDirection.CENTER)
            return
        }
        emit(touch)
    }

    private fun emit(touch: Touch) {
        val output = touch.key.spec.output(touch.direction) ?: return
        if (output.action is KeyAction.Shift) {
            // Tap cycles off → once → locked, the way every phone keyboard does it. Consumed here:
            // the service has nothing to do with it and never sees the key.
            // One tap arms a single capital; a second tap quickly after locks caps,
            // the Gboard gesture. A slow second tap just disarms.
            val now = android.os.SystemClock.uptimeMillis()
            shift = when (shift) {
                ShiftState.OFF -> ShiftState.ONCE
                ShiftState.ONCE ->
                    if (now - lastShiftTapMs <= SHIFT_DOUBLE_TAP_MS) ShiftState.LOCKED
                    else ShiftState.OFF
                ShiftState.LOCKED -> ShiftState.OFF
            }
            lastShiftTapMs = now
            invalidate()
            return
        }
        listener?.onKeyOutput(shiftApplied(output), touch.key.spec, touch.direction)
        if (shift == ShiftState.ONCE && output.action is KeyAction.Input) {
            shift = ShiftState.OFF
            invalidate()
        }
    }

    /**
     * Whether a finger is currently on [key].
     *
     * Scanned rather than collected into a set: onDraw runs on every touch move, and there are at
     * most a couple of fingers down, so a handful of reference comparisons beats allocating a list
     * and a set on each frame.
     */
    private fun isPressed(key: PlacedKey): Boolean {
        for (touch in activeTouches.values) {
            if (touch.key === key) return true
        }
        return false
    }

    /** The space key wearing its language-mode face (see [faceLabel]). */
    private fun isLanguageSpaceFace(spec: KeySpec): Boolean =
        spaceSlideMode == SpaceSlideMode.LANGUAGE &&
            isLanguagePlane(layout?.id) && isSpaceKey(spec)

    /**
     * The space-bar underline: a horizontal stroke under the
     * language name with a short tick up at each end — the bottom
     * half of ␣, the way Samsung marks its language space key.
     * Sized from the text so it tracks the label-size setting and
     * the shrink-to-fit on the narrow 12-key slot.
     */
    private fun drawSpaceMark(
        canvas: Canvas,
        centerX: Float,
        baseline: Float,
        textSize: Float,
        width: Float,
        color: Int,
    ) {
        val y = baseline + textSize * SPACE_MARK_DROP
        val tick = textSize * SPACE_MARK_TICK
        val left = centerX - width / 2f
        val right = centerX + width / 2f
        spaceMarkPaint.color = color
        spaceMarkPaint.strokeWidth = max(1.5f, textSize * SPACE_MARK_STROKE)
        canvas.drawLine(left, y - tick, left, y, spaceMarkPaint)
        canvas.drawLine(left, y, right, y, spaceMarkPaint)
        canvas.drawLine(right, y, right, y - tick, spaceMarkPaint)
    }

    /**
     * What to draw on a key face, which under shift is not what the layout says.
     *
     * The shift key itself reports the state rather than a fixed glyph — without that, a latched
     * shift is invisible and the next capital looks like a bug.
     */
    private fun faceLabel(spec: KeySpec): String {
        // Language-slide mode only: the space key carries the
        // current language and the slide arrows, Samsung-style,
        // so the gesture advertises itself. Cursor mode keeps
        // the plain ␣ / 空白 face.
        if (isLanguageSpaceFace(spec)) {
            return "< ${spaceSlideLanguageName(layout?.id)} >"
        }
        if (spec.center.action is KeyAction.Shift) {
            return when (shift) {
                ShiftState.OFF -> spec.faceLabel
                ShiftState.ONCE -> SHIFT_ONCE_LABEL
                ShiftState.LOCKED -> SHIFT_LOCKED_LABEL
            }
        }
        return if (shift == ShiftState.OFF) spec.faceLabel else spec.faceLabel.uppercase()
    }

    /** The output as typed under the current shift state. */
    private fun shiftApplied(output: KeyOutput): KeyOutput {
        if (shift == ShiftState.OFF) return output
        val action = output.action
        if (action !is KeyAction.Input) return output
        val upper = action.text.uppercase()
        if (upper == action.text) return output
        return output.copy(label = upper, action = KeyAction.Input(upper))
    }

    private fun scheduleRepeat(key: KeySpec) {
        val runnable = object : Runnable {
            override fun run() {
                listener?.onKeyOutput(key.center, key, FlickDirection.CENTER)
                vibrate()
                handler.postDelayed(this, repeatIntervalMs)
            }
        }
        repeatRunnable = runnable
        handler.postDelayed(runnable, longPressMs)
    }

    private fun cancelRepeat() {
        repeatRunnable?.let { handler.removeCallbacks(it) }
        repeatRunnable = null
    }

    /**
     * Fires [output] if the touch is still resting on its key after
     * [longPressMs]: settings behind a layout-switch key （英数 and its
     * counterparts) fire at once, while a qwerty letter's sub-label
     * symbol is only previewed above the key and typed on release
     * ([previewUntilRelease]). A plain tap still types the key on
     * release. Moving into a flick direction cancels it, like
     * hold-to-repeat.
     */
    private fun scheduleLongPress(
        touch: Touch,
        output: KeyOutput,
        previewUntilRelease: Boolean = false,
    ) {
        val runnable = Runnable {
            longPressRunnable = null
            if (touch.direction != FlickDirection.CENTER) return@Runnable
            if (!activeTouches.values.contains(touch)) return@Runnable
            vibrate(long = true)
            if (previewUntilRelease) {
                // Show, don't type: release commits (see commit()).
                touch.longPressPreview = output
            } else {
                touch.firedOnPress = true
                listener?.onKeyOutput(output, touch.key.spec, FlickDirection.CENTER)
            }
            invalidate()
        }
        longPressRunnable = runnable
        handler.postDelayed(runnable, longPressMs)
    }

    private fun cancelLongPressTimer() {
        longPressRunnable?.let { handler.removeCallbacks(it) }
        longPressRunnable = null
    }

    override fun onDetachedFromWindow() {
        cancelRepeat()
        cancelLongPressTimer()
        super.onDetachedFromWindow()
    }

    companion object {
        private const val DEFAULT_FLICK_THRESHOLD_DP = 24f

        /** Filled arrow while shift is armed for one letter, underlined arrow while it is locked. */
        private const val SHIFT_ONCE_LABEL = "⬆"
        private const val SHIFT_LOCKED_LABEL = "⇪"
        /** How long the key must be held before it starts repeating. */
        private const val REPEAT_DELAY_MS = 400L

        /** How long a layout-switch key must be held before it opens settings instead. */
        private const val LONG_PRESS_MS = 500L

        /**
         * Gap between repeats. Explicit rather than ViewConfiguration.getKeyRepeatDelay(), which
         * despite the name is the initial delay and reads far too short to use as an interval.
         *
         * Slightly slower than a hardware key repeat on purpose: every repeat on a live composition
         * costs a full mozc prediction on this thread, and typing correction made those noticeably
         * more expensive.
         */
        private const val REPEAT_INTERVAL_MS = 70L
        private const val SHIFT_DOUBLE_TAP_MS = 350L

        /** Long-press hint size relative to the face label, and its dimming. */
        private const val HINT_TEXT_SCALE = 0.45f
        private const val HINT_ALPHA = 140
        private const val HINT_INSET_DP = 4f

        /** Hover grow / press shrink amounts and timings. */
        private const val HOVER_GROW = 0.04f
        private const val HOVER_ANIM_MS = 120f
        private const val PRESS_SHRINK = 0.05f
        private const val PRESS_SHRINK_MS = 90f
        private const val TAP_PULSE_MS = 220f
        private const val TAP_PULSE_GROW = 0.12f
        private const val OVERLAY_ALPHA = 70f
        private const val RING_ALPHA = 190f
        private const val RING_WIDTH_DP = 2.5f

        /** Language-slide carousel popup, fixed dp (see drawLanguageSlidePopup). */
        private const val LANGUAGE_POPUP_WIDTH_DP = 220f
        private const val LANGUAGE_POPUP_HEIGHT_DP = 52f

        /** Per-frame easing of the carousel track toward its target. */
        private const val LANGUAGE_POPUP_EASE = 0.35f

        /** Space-bar underline geometry, as fractions of the text size. */
        private const val SPACE_MARK_LIFT = 0.16f
        private const val SPACE_MARK_DROP = 0.34f
        private const val SPACE_MARK_TICK = 0.16f
        private const val SPACE_MARK_STROKE = 0.07f

        /** Single-character toggle preview bubble, fixed dp (see drawTogglePreview). */
        private const val TOGGLE_PREVIEW_WIDTH_DP = 76f
        private const val TOGGLE_PREVIEW_HEIGHT_DP = 68f
        private const val TOGGLE_PREVIEW_TEXT_SP = 36f
    }
}
