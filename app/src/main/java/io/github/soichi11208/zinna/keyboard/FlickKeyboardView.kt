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
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import io.github.soichi11208.zinna.theme.KeyboardTheme
import kotlin.math.max
import kotlin.math.min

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
     * The view spans the whole IME window so rows can be placed
     * independently ([rowAlignments]); the row content itself keeps the
     * panel's placement width, so key sizes do not change when a row moves.
     */
    var rowContentFraction: Float = 1f
        set(value) {
            field = value
            refreshPlacement()
            invalidate()
        }

    /** Per-row placement, by row index from the top. Missing rows follow. */
    var rowAlignments: List<RowAlignment> = emptyList()
        set(value) {
            field = value
            refreshPlacement()
            invalidate()
        }

    /** Where [RowAlignment.FOLLOW] rows sit: the panel's own alignment. */
    var defaultRowAlignment: KeyboardAlignment = KeyboardAlignment.CENTER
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
        for ((rowIndex, row) in current.rows.withIndex()) {
            val rowHeight = height * (row.weight / totalRowWeight)
            val rowWeight = row.totalWeight
            val alignment = (rowAlignments.getOrNull(rowIndex) ?: RowAlignment.FOLLOW)
                .resolve(defaultRowAlignment)
            var x = rowContentLeft(width.toInt(), rowContentFraction, alignment) +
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

        for (placed in placedKeys) {
            // With flat keys only the pressed one gets a shape: the resting keys are their labels
            // and nothing else, so the panel (or the user's background image) shows through.
            val isEnter = placed.spec.center.action is KeyAction.Enter
            val paint = when {
                isPressed(placed) -> if (isEnter) modifierPaint else keyPressedPaint
                // Enter carries the accent colour at rest, Gboard-style: it is the one key
                // whose miss costs a sent message, so it should be findable at a glance.
                isEnter -> keyPressedPaint
                theme.flatKeys -> null
                placed.spec.style == KeyStyle.CHARACTER -> keyPaint
                else -> modifierPaint
            }
            if (paint != null) canvas.drawRoundRect(placed.bounds, radius, radius, paint)
            // The ↵ mark reads small at label size; draw it larger than the other faces.
            val facePaint = if (isEnter) enterLabelPaint else labelPaint
            val baseline = placed.bounds.centerY() - (facePaint.descent() + facePaint.ascent()) / 2f
            canvas.drawText(faceLabel(placed.spec), placed.bounds.centerX(), baseline, facePaint)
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

        // Long-press symbol preview, enlarged above its key while held.
        for (touch in activeTouches.values) {
            touch.longPressPreview?.let { drawLongPressPreview(canvas, touch, it, radius) }
        }

        // Guides go on top of every key so a guide near the edge is never clipped by a neighbour.
        for (touch in activeTouches.values) {
            if (!flickEnabled || !touch.key.spec.hasFlicks) continue
            when (guideStyle) {
                FlickGuideStyle.PREVIEW -> drawFlickPreview(canvas, touch, radius)
                FlickGuideStyle.DIRECTIONS -> drawFlickGuide(canvas, touch, radius)
            }
        }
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
        val key = placedKeys
            .filter { it.hitBounds.contains(x, y) }
            .minByOrNull { placed ->
                val dx = x - placed.bounds.centerX()
                val dy = y - placed.bounds.centerY()
                dx * dx + dy * dy
            } ?: return false
        // A new finger means the previous key is settled; commit it rather than letting a stray
        // move event on the old pointer rewrite it.
        activeTouches.values.forEach { commit(it) }
        activeTouches.clear()
        cancelRepeat()
        cancelLongPressTimer()

        val touch = Touch(key, x, y)
        activeTouches[pointerId] = touch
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

        if (key.spec.repeatable) {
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

    private fun onPointerMove(pointerId: Int, x: Float, y: Float) {
        val touch = activeTouches[pointerId] ?: return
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

    /**
     * What to draw on a key face, which under shift is not what the layout says.
     *
     * The shift key itself reports the state rather than a fixed glyph — without that, a latched
     * shift is invisible and the next capital looks like a bug.
     */
    private fun faceLabel(spec: KeySpec): String {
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
    }
}
