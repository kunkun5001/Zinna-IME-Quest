package io.github.soichi11208.zinna.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.io.File
import kotlin.math.max

/**
 * The keyboard's backdrop: candidate strip and keys sit on top of it.
 *
 * Everything above draws transparently, so this one view owns the panel's appearance. That is what
 * lets a background image run continuously behind the strip and the keys instead of stopping at a
 * seam between them.
 */
@SuppressLint("ViewConstructor")
class KeyboardPanelView(context: Context) : LinearLayout(context) {

    private var bitmap: Bitmap? = null
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val matrix = Matrix()

    init {
        orientation = VERTICAL
        // The flick guide draws outside the keyboard view's bounds, up over the candidate strip.
        clipChildren = false
        clipToPadding = false
        setWillNotDraw(false)
    }

    /**
     * Sets the background image, or clears it with null.
     *
     * @param opacity 0f–1f. A photo at full strength swallows the key labels, so this is how the
     *   user trades legibility against the image.
     */
    fun setBackgroundImage(file: File?, opacity: Float) {
        bitmap?.recycle()
        bitmap = file?.let { decodeScaled(it) }
        bitmapPaint.alpha = (opacity.coerceIn(0f, 1f) * 255).toInt()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val image = bitmap ?: return
        if (width == 0 || height == 0) return

        // Centre-crop: fill the panel without distorting the picture.
        val scale = max(width.toFloat() / image.width, height.toFloat() / image.height)
        matrix.setScale(scale, scale)
        matrix.postTranslate(
            (width - image.width * scale) / 2f,
            (height - image.height * scale) / 2f,
        )
        canvas.drawBitmap(image, matrix, bitmapPaint)
    }

    // Deliberately no recycle on detach: InputMethodService detaches and re-attaches the same input
    // view every time the keyboard hides and shows, so freeing the bitmap there would blank the
    // background for the rest of the session. It is released with the view.

    /**
     * Decodes at roughly panel resolution rather than the camera's.
     *
     * The IME shares a process with nothing that can absorb a 12-megapixel bitmap, and the panel is
     * a few hundred pixels tall — decoding full size would be tens of MB for no visible gain.
     */
    private fun decodeScaled(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val targetWidth = resources.displayMetrics.widthPixels.coerceAtLeast(1)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetWidth) sample *= 2

        return BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )
    }
}

/** Which side of the IME window the width-scaled keyboard panel sits against. */
enum class KeyboardAlignment {
    LEFT,
    CENTER,
    RIGHT;

    companion object {
        fun of(name: String?): KeyboardAlignment =
            entries.firstOrNull { it.name == name } ?: CENTER
    }
}

/**
 * Where the keyboard panel sits, replacing the old width-scale slider and
 * three-way alignment: parked left or right at a fixed width (leaving the
 * spare column beside it), or spread across the whole window. The width is
 * not user-tunable any more — at the fixed aligned width the spare column
 * is wide enough for the cursor pad / candidate panel, and a slider only
 * let it shrink into a sliver or grow until the column vanished.
 */
enum class KeyboardPlacement {
    LEFT,
    RIGHT,
    FULL;

    /** Fraction of the IME window the panel occupies in this placement. */
    val widthFraction: Float
        get() = if (this == FULL) 1f else ALIGNED_WIDTH_FRACTION

    /** Panel alignment this placement lays out as. */
    val alignment: KeyboardAlignment
        get() = when (this) {
            LEFT -> KeyboardAlignment.LEFT
            RIGHT -> KeyboardAlignment.RIGHT
            FULL -> KeyboardAlignment.CENTER
        }

    /** Next placement in the quick-settings cycle: left → right → full. */
    fun next(): KeyboardPlacement = when (this) {
        LEFT -> RIGHT
        RIGHT -> FULL
        FULL -> LEFT
    }

    companion object {
        /** Fixed panel width when parked to a side; the rest is spare column. */
        const val ALIGNED_WIDTH_FRACTION = 0.75f

        fun of(name: String?): KeyboardPlacement? =
            entries.firstOrNull { it.name == name }

        /**
         * Placement for an install that only has the old alignment + width
         * scale: a side alignment keeps its side, a centred full-width
         * panel stays full, and a centred narrower panel parks left at the
         * same fixed width it roughly had.
         */
        fun migrate(
            legacyAlignment: KeyboardAlignment,
            legacyWidthFraction: Float,
        ): KeyboardPlacement = when (legacyAlignment) {
            KeyboardAlignment.LEFT -> LEFT
            KeyboardAlignment.RIGHT -> RIGHT
            KeyboardAlignment.CENTER ->
                if (legacyWidthFraction >= 0.99f) FULL else LEFT
        }
    }
}

/**
 * The panel's left edge inside a container of [containerWidth], for a panel
 * [childWidth] wide. Pure arithmetic so the three alignments are testable
 * without laying out a view.
 */
fun alignedChildLeft(containerWidth: Int, childWidth: Int, alignment: KeyboardAlignment): Int =
    when (alignment) {
        KeyboardAlignment.LEFT -> 0
        KeyboardAlignment.CENTER -> (containerWidth - childWidth) / 2
        KeyboardAlignment.RIGHT -> containerWidth - childWidth
    }.coerceAtLeast(0)

/**
 * Places the keyboard panel at a fraction of the IME window's width, aligned
 * to [alignment] (centred unless the user chose a side).
 *
 * On a Quest the IME window is far wider than a 12-key layout needs, and a panel stretched
 * across all of it turns every key into a long bar. This container measures its single child
 * at [widthFraction] of the available width and places it; the margins either side stay
 * transparent so the world shows through, and taps there land on this container and do
 * nothing rather than falling through to whatever is behind the keyboard.
 *
 * The fraction is of the window, not the display, so it means the same thing whatever size
 * panel the system hands the IME.
 */
@SuppressLint("ViewConstructor")
class CenteredWidthLayout(
    context: Context,
    private val widthFraction: Float,
    private val alignment: KeyboardAlignment = KeyboardAlignment.CENTER,
) : FrameLayout(context) {

    init {
        // The flick guide draws above the keyboard, over the candidate strip; clipping here
        // would cut it off at the panel's edge.
        clipChildren = false
        clipToPadding = false
        // Swallow taps in the transparent margins.
        isClickable = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val child = getChildAt(0)
        if (child == null || MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val availableWidth = MeasureSpec.getSize(widthMeasureSpec)
        val panelWidth = (availableWidth * widthFraction.coerceIn(0f, 1f)).toInt()
            .coerceAtLeast(1)
        child.measure(
            MeasureSpec.makeMeasureSpec(panelWidth, MeasureSpec.EXACTLY),
            heightMeasureSpec,
        )
        setMeasuredDimension(availableWidth, child.measuredHeight)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val child = getChildAt(0) ?: return
        val childLeft = alignedChildLeft(width, child.measuredWidth, alignment)
        child.layout(childLeft, 0, childLeft + child.measuredWidth, child.measuredHeight)
    }
}

/** What fills the spare column beside a side-parked panel. */
enum class SpareSpaceMode {
    /** Nothing; the margins stay transparent, as before. */
    NONE,

    /** Large ◀▶▲▼ buttons for moving the caret. */
    CURSOR_PAD,

    /** Conversion candidates wrapped over several rows, always on show. */
    CANDIDATES;

    companion object {
        fun of(name: String?): SpareSpaceMode =
            entries.firstOrNull { it.name == name } ?: NONE
    }
}

/**
 * Left edge of the key rows, [contentFraction] of the window wide, aligned
 * to the panel's [alignment]. Pure arithmetic, like [alignedChildLeft], so
 * row placement is testable without a view.
 */
fun rowContentLeft(
    containerWidth: Int,
    contentFraction: Float,
    alignment: KeyboardAlignment,
): Int {
    val contentWidth = (containerWidth * contentFraction.coerceIn(0f, 1f)).toInt()
    return alignedChildLeft(containerWidth, contentWidth, alignment)
}

/** The spare column beside the panel: where it starts and how wide it is. */
data class SparePlacement(val left: Int, val width: Int, val onRight: Boolean)

/**
 * The larger of the two margins beside a [panelWidth] panel aligned to
 * [alignment] in a [containerWidth] window, or null when even the larger
 * margin is narrower than [minWidth] — at 100% width, or centred with only
 * slivers either side, there is no column worth putting buttons in, and
 * the caller simply shows nothing rather than squeezing.
 */
fun sparePlacement(
    containerWidth: Int,
    panelWidth: Int,
    alignment: KeyboardAlignment,
    minWidth: Int,
): SparePlacement? {
    val panelLeft = alignedChildLeft(containerWidth, panelWidth, alignment)
    val leftWidth = panelLeft
    val rightWidth = containerWidth - panelLeft - panelWidth
    val placement = if (rightWidth >= leftWidth) {
        SparePlacement(containerWidth - rightWidth, rightWidth, onRight = true)
    } else {
        SparePlacement(0, leftWidth, onRight = false)
    }
    return placement.takeIf { it.width >= minWidth && it.width > 0 }
}

/**
 * Body (key area) height under a total-height cap.
 *
 * The cap is the whole window's budget: preview field + candidate strip +
 * body may not exceed it, so raising the strip height (or showing the
 * preview) shrinks the keys instead of pushing the keyboard past the
 * window's edge, where Quest clips it. A cap of 0 means uncapped, and
 * the body never grows past its natural height just because the strip
 * got thinner. Pure arithmetic so the rule is testable off-device.
 */
fun cappedBodyHeight(
    naturalBodyHeight: Int,
    stripHeight: Int,
    previewHeight: Int,
    maxTotalHeight: Int,
): Int {
    if (maxTotalHeight <= 0) return naturalBodyHeight
    val budget = maxTotalHeight - stripHeight - previewHeight
    return minOf(naturalBodyHeight, budget).coerceAtLeast(0)
}

/**
 * Rows the total-height cap is budgeted for, whatever plane is
 * showing. Every shipped layout has four rows; the qwerty number
 * row makes five, and those five share the four-row budget (rows
 * squeeze) instead of raising it.
 */
const val BASE_KEY_ROWS = 4

/**
 * Total-height cap in pixels for a key height of [keyHeightPx] and
 * a candidate strip [stripHeightScale] keys tall.
 *
 * Deliberately NOT a function of the current plane's row count.
 * It used to be, and that was the sinking keyboard: rebuilding the
 * input view while a five-row plane (qwerty + number row) was
 * current — which any settings change does, vibration strength
 * included, since the service rebuilds on a settings revision —
 * raised the cap by a whole key height, past what the Quest panel
 * shows, and the bottom row slid out of sight. Switching plane to
 * a four-row layout dropped the natural height back under the
 * inflated cap, so it looked fixed until the next rebuild on the
 * five-row plane. A fixed four-row budget makes the window height
 * invariant across rebuilds and plane switches.
 */
fun totalHeightCapPx(keyHeightPx: Float, stripHeightScale: Float): Int =
    (keyHeightPx * (stripHeightScale + BASE_KEY_ROWS)).toInt()

/**
 * Display width below which the offered panel counts as shrunken.
 * Measured after switching from the Oculus keyboard: display
 * itself reported 850x425 at density 1.25 (680dp wide), while
 * switching from Gboard is unaffected — Horizon OS shrinks the
 * whole configuration to the previous IME's panel, so neither
 * MATCH_PARENT nor requesting the display width renegotiates.
 */
const val SHRUNKEN_DISPLAY_WIDTH_THRESHOLD_PX = 1000

/**
 * Explicit IME window width to request when shown: the display's
 * full width in pixels, or MATCH_PARENT (-1) when that is
 * unknown. In the normal case this equals what MATCH_PARENT
 * already produced, so placement fractions and the height cap
 * are unaffected.
 *
 * A fixed oversized width (1700px) for the shrunken case was
 * tried and reverted: the panel surface stayed 850px wide and
 * the content was simply clipped on the right.
 */
fun explicitImeWindowWidthPx(displayWidthPx: Int): Int =
    if (displayWidthPx > 0) displayWidthPx else -1

/** Whether the offered display counts as shrunken (see above). */
fun isShrunkenDisplay(displayWidthPx: Int): Boolean =
    displayWidthPx in 1 until SHRUNKEN_DISPLAY_WIDTH_THRESHOLD_PX

/**
 * Minimum gap between hide-and-reshow attempts for a shrunken
 * panel. The reshow itself re-triggers the shown callbacks, so
 * without a cooldown a still-shrunken panel would loop forever;
 * with one, a failed attempt leaves the small keyboard usable
 * and a later manual reopen can try again.
 */
const val PANEL_RESHOW_COOLDOWN_MS = 15_000L

/**
 * Whether to try hiding and re-showing the IME once so Horizon
 * OS renegotiates the panel: only for a shrunken display, only
 * outside an active composition / voice session / open overlay
 * (hiding runs the finish-view path, which would drop those),
 * and at most once per [PANEL_RESHOW_COOLDOWN_MS].
 * [lastAttemptMs] is 0 when no attempt has been made yet.
 */
fun shouldAttemptPanelReshow(
    displayWidthPx: Int,
    nowMs: Long,
    lastAttemptMs: Long,
    isComposing: Boolean,
    voiceListening: Boolean,
    overlayOpen: Boolean,
): Boolean =
    isShrunkenDisplay(displayWidthPx) &&
        !isComposing && !voiceListening && !overlayOpen &&
        (lastAttemptMs == 0L || nowMs - lastAttemptMs >= PANEL_RESHOW_COOLDOWN_MS)

/**
 * Body height under both the total-height cap and the height the
 * window actually offered ([availableHeight], already net of
 * padding; [Int.MAX_VALUE] when the spec was unspecified).
 *
 * The offered height must bind even when it is smaller than the
 * cap: a rebuilt input view can be measured against the existing
 * window's exact height, and laying children out past it — the
 * old behaviour, which only capped the measured dimension via
 * resolveSize — leaves the bottom of the keyboard outside the
 * window, clipped.
 *
 * It must also be filled when it is a little larger than the cap.
 * The cap is a fixed four-row budget, so whenever the window
 * offers slightly more than that — the Quest panel's height, or
 * an existing window sized by a taller total — the old rule left
 * the difference as a transparent gap above the panel: total
 * height below the offered height, with the window anchored to
 * the bottom of its surface. Growing the body to the offered
 * height cannot sink the keyboard, because the total then equals
 * what was offered instead of exceeding it.
 *
 * The growth is bounded, because an AT_MOST offer is a limit, not
 * a target: on a tall display it can be the whole screen height,
 * and filling that would blow the keyboard up to natural height
 * and past the panel the cap exists to stay inside. So under
 * AT_MOST the body only grows to an offer no larger than
 * [fillLimitHeight] (the cap plus the preview field's height —
 * the natural total with the preview showing) or the natural
 * total, whichever is larger; a larger offer keeps the cap.
 * Under EXACTLY ([exactHeight]) the offered height is the view's
 * actual height — resolveSize already reports it as the measured
 * height — so the body fills it outright rather than leaving the
 * remainder transparent inside the view. A body with no natural
 * height (the minimised bar) never grows: there is no key area
 * to stretch, and the folded bar stays strip-only. Pure
 * arithmetic, like [cappedBodyHeight].
 */
fun windowBodyHeight(
    naturalBodyHeight: Int,
    stripHeight: Int,
    previewHeight: Int,
    maxTotalHeight: Int,
    availableHeight: Int,
    exactHeight: Boolean = false,
    fillLimitHeight: Int = 0,
): Int {
    if (naturalBodyHeight <= 0) return 0
    if (exactHeight) {
        return (availableHeight - stripHeight - previewHeight).coerceAtLeast(0)
    }
    val naturalTotal = previewHeight + stripHeight + naturalBodyHeight
    val cappedTotal = if (maxTotalHeight > 0) {
        minOf(maxTotalHeight, naturalTotal)
    } else {
        naturalTotal
    }
    val targetTotal = when {
        // Unspecified offer: the cap alone decides, as before.
        availableHeight == Int.MAX_VALUE -> cappedTotal
        // Offer below the cap: shrink to it, never sink past it.
        availableHeight <= cappedTotal -> availableHeight
        // Offer a little above the cap: fill it, leaving no gap.
        availableHeight <= maxOf(fillLimitHeight, naturalTotal) -> availableHeight
        // Offer far above the cap is a display-height limit, not a
        // panel height to fill; the cap binds.
        else -> cappedTotal
    }
    return (targetTotal - stripHeight - previewHeight).coerceAtLeast(0)
}

/**
 * The whole IME window: panel background and candidate strip at
 * [widthFraction] of the window aligned to [alignment], the key rows
 * spanning the full window width (placing themselves at the panel's
 * alignment inside that span), an optional side panel in the spare
 * column, and the full-panel overlay over the key area.
 *
 * This replaces the old single centred column because the rows and the
 * spare column need the window's full width, while the strip and the
 * background keep the panel's width and side. The margins stay transparent
 * and swallow taps, as they did before.
 */
@SuppressLint("ViewConstructor")
class KeyboardWindowLayout(
    context: Context,
    private val widthFraction: Float,
    private val alignment: KeyboardAlignment,
    private val panel: View,
    private val preview: View,
    private val strip: View,
    private val keyboard: View,
    private val sidePanel: View,
    private val overlay: View,
) : ViewGroup(context) {

    /** Collapsed candidate strip height, in pixels. */
    var stripHeightPx: Int = 0

    /** Independent input-field height above the strip, in pixels. */
    var previewHeightPx: Int = 0

    /**
     * Cap on preview + strip + body, in pixels; 0 is uncapped. See
     * [cappedBodyHeight]: past the cap the key area shrinks, the window
     * does not grow.
     */
    var maxTotalHeightPx: Int = 0

    /**
     * The expanded candidate list covers the key area: the strip grows to
     * the whole panel height instead of the keyboard shrinking under it.
     */
    var stripExpanded: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    /**
     * Minimised (folded) bar: the strip and its background ignore the
     * placement width and side and sit centred at a stable width,
     * so folding does not drag the bar to wherever the keys were parked.
     */
    var minimized: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    // Measured geometry shared with onLayout.
    private var panelWidth = 0
    private var panelLeft = 0
    private var stripWidth = 0
    private var stripLeft = 0
    private var backdropWidth = 0
    private var backdropLeft = 0
    private var bodyHeight = 0
    private var previewHeight = 0

    /**
     * Strip height actually laid out: [stripHeightPx], unless the
     * window offered less room than preview + strip alone, in which
     * case the strip gives up the difference rather than pushing
     * the body past the window's bottom edge.
     */
    private var measuredStripHeight = 0
    private var side: SparePlacement? = null

    init {
        // The flick guide draws above the keyboard, over the candidate strip.
        clipChildren = false
        clipToPadding = false
        // Swallow taps in the transparent margins.
        isClickable = true
        // Z-order: background, spare column, strip, keys (guide over strip),
        // overlay over everything in the panel.
        addView(panel)
        addView(sidePanel)
        addView(preview)
        addView(strip)
        addView(keyboard)
        addView(overlay)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availableWidth = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight)
            .coerceAtLeast(1)
        panelWidth = (availableWidth * widthFraction.coerceIn(0f, 1f)).toInt().coerceAtLeast(1)
        panelLeft = alignedChildLeft(availableWidth, panelWidth, alignment)

        // Measured even while GONE: the overlay and the expanded strip both
        // borrow the keyboard's height so the panel does not jump.
        keyboard.measure(
            MeasureSpec.makeMeasureSpec(availableWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        val keyboardHeight = keyboard.measuredHeight
        val overlayHeight = overlay.layoutParams?.height?.takeIf { it > 0 } ?: keyboardHeight
        // The height the window actually offered, net of padding
        // (the bottom system-bar inset lives in the padding, so it
        // is inside this budget, not added on top of it). An
        // unspecified spec offers whatever the content wants. This
        // binds alongside the total-height cap: ignoring it and
        // laying children out past the offered height is what left
        // the keyboard's bottom clipped after a rebuild measured
        // against the existing window.
        val availableHeight = if (
            MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED
        ) {
            Int.MAX_VALUE
        } else {
            (MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom)
                .coerceAtLeast(0)
        }
        // The preview field sits above the strip, except minimised, where
        // the folded bar keeps its stable strip-only form.
        previewHeight = if (minimized || preview.visibility == GONE) {
            0
        } else {
            minOf(previewHeightPx, availableHeight)
        }
        measuredStripHeight = minOf(
            stripHeightPx, (availableHeight - previewHeight).coerceAtLeast(0),
        )
        val naturalBody = when {
            stripExpanded -> keyboardHeight
            overlay.visibility != GONE -> overlayHeight
            keyboard.visibility != GONE -> keyboardHeight
            else -> 0
        }
        bodyHeight = windowBodyHeight(
            naturalBody, measuredStripHeight, previewHeight,
            maxTotalHeightPx, availableHeight,
            exactHeight =
                MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY,
            // Grow to an offer up to the natural total with the
            // preview showing (cap + preview height), even while
            // the preview itself is hidden and the natural total
            // is only the cap: that is the range a panel height a
            // little above the cap falls in, and filling it leaves
            // no transparent gap above the panel. See
            // windowBodyHeight for why larger offers keep the cap.
            fillLimitHeight = if (maxTotalHeightPx > 0) {
                maxTotalHeightPx + previewHeightPx
            } else {
                0
            },
        )
        if (overlay.visibility != GONE) {
            overlay.measure(
                MeasureSpec.makeMeasureSpec(panelWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(bodyHeight, MeasureSpec.EXACTLY),
            )
        }
        if (keyboard.visibility != GONE && bodyHeight != keyboardHeight) {
            // Squeezed by the cap, or stretched to fill the offered
            // height: rows share whatever height the body got.
            keyboard.measure(
                MeasureSpec.makeMeasureSpec(availableWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(bodyHeight, MeasureSpec.EXACTLY),
            )
        }
        val totalHeight = previewHeight + measuredStripHeight + bodyHeight
        // The spare column only exists beside a visible key area: minimised,
        // expanded, or overlaid, there is no column to fill.
        side = if (
            sidePanel.visibility != GONE && bodyHeight > 0 &&
            !stripExpanded && overlay.visibility == GONE && !minimized
        ) {
            sparePlacement(
                availableWidth, panelWidth, alignment,
                (MIN_SIDE_WIDTH_DP * resources.displayMetrics.density).toInt(),
            )
        } else {
            null
        }
        side?.let {
            sidePanel.measure(
                MeasureSpec.makeMeasureSpec(it.width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(bodyHeight, MeasureSpec.EXACTLY),
            )
        }
        // Strip placement: normally the panel's width and side; minimised,
        // a stable centred bar that the placement cannot drag around.
        if (minimized) {
            stripWidth = (availableWidth * MINIMIZED_WIDTH_FRACTION).toInt()
                .coerceAtLeast(1)
            stripLeft = alignedChildLeft(
                availableWidth, stripWidth, KeyboardAlignment.CENTER,
            )
        } else {
            stripWidth = panelWidth
            stripLeft = panelLeft
        }
        strip.measure(
            MeasureSpec.makeMeasureSpec(stripWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(
                if (stripExpanded) measuredStripHeight + bodyHeight else measuredStripHeight,
                MeasureSpec.EXACTLY,
            ),
        )
        if (previewHeight > 0) {
            preview.measure(
                MeasureSpec.makeMeasureSpec(panelWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(previewHeight, MeasureSpec.EXACTLY),
            )
        }
        // The backdrop spans the panel plus the spare column when one is
        // showing, so the background image runs continuously behind both
        // instead of stopping at the panel edge and leaving the side
        // column a solid black slab. Minimised, it matches the bar.
        val placement = side
        when {
            minimized -> {
                backdropLeft = stripLeft
                backdropWidth = stripWidth
            }
            placement != null -> {
                backdropLeft = minOf(panelLeft, placement.left)
                backdropWidth =
                    maxOf(panelLeft + panelWidth, placement.left + placement.width) -
                        backdropLeft
            }
            else -> {
                backdropLeft = panelLeft
                backdropWidth = panelWidth
            }
        }
        panel.measure(
            MeasureSpec.makeMeasureSpec(backdropWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(totalHeight + paddingBottom, MeasureSpec.EXACTLY),
        )
        setMeasuredDimension(
            resolveSize(availableWidth + paddingLeft + paddingRight, widthMeasureSpec),
            resolveSize(totalHeight + paddingTop + paddingBottom, heightMeasureSpec),
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val contentLeft = paddingLeft
        val contentTop = paddingTop
        val panelX = contentLeft + panelLeft
        val bodyTop = contentTop + previewHeight + measuredStripHeight
        // The background runs into the bottom inset so the panel reaches the
        // screen edge while the keys sit clear of the navigation bar.
        panel.layout(
            contentLeft + backdropLeft, contentTop,
            contentLeft + backdropLeft + panel.measuredWidth,
            contentTop + panel.measuredHeight,
        )
        if (previewHeight > 0) {
            preview.layout(
                panelX, contentTop,
                panelX + preview.measuredWidth,
                contentTop + preview.measuredHeight,
            )
        } else {
            preview.layout(0, 0, 0, 0)
        }
        strip.layout(
            contentLeft + stripLeft, contentTop + previewHeight,
            contentLeft + stripLeft + strip.measuredWidth,
            contentTop + previewHeight + strip.measuredHeight,
        )
        keyboard.layout(
            contentLeft, bodyTop,
            contentLeft + keyboard.measuredWidth, bodyTop + keyboard.measuredHeight,
        )
        overlay.layout(
            panelX, bodyTop,
            panelX + overlay.measuredWidth, bodyTop + overlay.measuredHeight,
        )
        val placement = side
        if (placement == null) {
            sidePanel.layout(0, 0, 0, 0)
        } else {
            sidePanel.layout(
                contentLeft + placement.left, bodyTop,
                contentLeft + placement.left + sidePanel.measuredWidth,
                bodyTop + sidePanel.measuredHeight,
            )
        }
    }

    override fun generateDefaultLayoutParams(): LayoutParams =
        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)

    companion object {
        /** Narrower than this and the spare column is a sliver, not a panel. */
        const val MIN_SIDE_WIDTH_DP = 120

        /** The minimised bar never shrinks below this share of the window. */
        const val MINIMIZED_WIDTH_FRACTION = 0.75f
    }
}
