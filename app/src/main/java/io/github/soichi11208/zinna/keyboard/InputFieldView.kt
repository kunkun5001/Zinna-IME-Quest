package io.github.soichi11208.zinna.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.widget.TextView

/**
 * The independent input field at the top of the keyboard.
 *
 * On a Quest panel the keys fill the view and the app's own field is
 * often behind them, so this field has to work as the input field, not
 * as a caption: it shows the text around the cursor, the live
 * composition (underlined, as the editor shows it), any selection, and
 * a blinking caret at the real insertion point. Long text scrolls
 * sideways to keep the caret in view instead of being ellipsised away —
 * the tail the user is typing is always the part on show.
 */
@SuppressLint("ViewConstructor")
class InputFieldView(context: Context) : TextView(context) {

    /** Insertion point within [text], in characters. */
    var cursorPosition: Int = 0
        set(value) {
            field = value.coerceIn(0, text?.length ?: 0)
            cursorVisible = true
            followCursor()
            invalidate()
        }

    /** Caret colour; set from the theme's accent. */
    var cursorColor: Int = 0xFFFFFFFF.toInt()
        set(value) {
            field = value
            cursorPaint.color = value
            invalidate()
        }

    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private var cursorVisible = true
    private val blinkHandler = Handler(Looper.getMainLooper())
    private val blink = object : Runnable {
        override fun run() {
            cursorVisible = !cursorVisible
            invalidate()
            blinkHandler.postDelayed(this, BLINK_MS)
        }
    }

    init {
        setSingleLine(true)
        // No ellipsize: long text scrolls (see followCursor) rather
        // than being cut off at either end.
        ellipsize = null
        setHorizontallyScrolling(true)
        isHorizontalScrollBarEnabled = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        blinkHandler.removeCallbacks(blink)
        cursorVisible = true
        blinkHandler.postDelayed(blink, BLINK_MS)
        followCursor()
    }

    override fun onDetachedFromWindow() {
        blinkHandler.removeCallbacks(blink)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        followCursor()
    }

    /**
     * Scrolls so the caret sits inside the field with a margin, the way
     * a real editor follows typing. Text that fits never scrolls.
     */
    private fun followCursor() {
        post {
            val layout = layout ?: return@post
            if (width == 0) return@post
            val density = resources.displayMetrics.density
            val margin = (40 * density).toInt()
            val caretX = totalPaddingLeft +
                layout.getPrimaryHorizontal(cursorPosition.coerceIn(0, text?.length ?: 0))
            val maxScroll = (layout.width + totalPaddingLeft + totalPaddingRight - width)
                .coerceAtLeast(0)
            var target = scrollX
            if (caretX - scrollX > width - margin) {
                target = (caretX - (width - margin)).toInt()
            } else if (caretX - scrollX < margin) {
                target = (caretX - margin).toInt()
            }
            scrollTo(target.coerceIn(0, maxScroll), 0)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!cursorVisible) return
        val layout = layout ?: return
        val density = resources.displayMetrics.density
        val x = totalPaddingLeft +
            layout.getPrimaryHorizontal(cursorPosition.coerceIn(0, text?.length ?: 0))
        val top = (height - textSize * 1.25f) / 2f
        val bottom = top + textSize * 1.25f
        canvas.drawRect(x, top, x + 2f * density, bottom, cursorPaint)
    }

    private companion object {
        const val BLINK_MS = 530L
    }
}
