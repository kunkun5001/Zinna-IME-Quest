package io.github.soichi11208.zinna.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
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
