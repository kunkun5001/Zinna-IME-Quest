package io.github.soichi11208.zinna.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import io.github.soichi11208.zinna.theme.KeyboardTheme
import kotlin.math.max

/**
 * Drag-and-drop toolbar editor, Gboard style: the toolbar items live in
 * a zone at the top, everything else in the menu zone below, and chips
 * are dragged between the zones (and reordered within the toolbar)
 * instead of tapped in and out. Chips are large and the whole chip is
 * the handle, because the pointer is a controller ray, not a finger.
 * Every drop reports the new toolbar order immediately, so the strip
 * behind the menu reflects it before the editor even closes.
 */
@SuppressLint("ViewConstructor")
class ToolbarEditView(
    context: Context,
    private val items: List<Item>,
    initialToolbarIds: List<String>,
    private val theme: KeyboardTheme,
    private val onToolbarChanged: (List<String>) -> Unit,
) : View(context) {

    class Item(val id: String, val label: String, val iconRes: Int)

    private var toolbarIds: List<String> =
        initialToolbarIds.filter { id -> items.any { it.id == id } }

    private val density get() = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val zoneLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val chipLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        chipPaint.color = theme.keyColor
        placeholderPaint.color = theme.keyPressedColor
        zoneLabelPaint.color = theme.candidateTextColor
        zoneLabelPaint.alpha = 180
        zoneLabelPaint.textSize = dp(15f)
        chipLabelPaint.color = theme.candidateTextColor
        chipLabelPaint.textSize = theme.labelSizeSp * resources.displayMetrics.scaledDensity
        dividerPaint.color = theme.candidateTextColor
        dividerPaint.alpha = 90
        dividerPaint.strokeWidth = dp(1.5f)
        isClickable = true
    }

    private fun item(id: String) = items.first { it.id == id }

    private fun chipWidth(item: Item): Float =
        dp(26f) + dp(8f) + chipLabelPaint.measureText(item.label) + dp(36f)

    private val chipHeight get() = dp(64f)
    private val gap get() = dp(10f)
    private val pad get() = dp(14f)
    private val zoneLabelHeight get() = dp(34f)

    private class Layout(
        val rects: Map<String, RectF>,
        val dividerY: Float,
        val totalHeight: Float,
        val placeholderRect: RectF?,
    )

    /**
     * Lays out both zones. [placeholderIndex] reserves a gap in the
     * toolbar flow where the dragged chip would land.
     */
    private fun computeLayout(
        width: Float,
        excludeId: String?,
        placeholderIndex: Int = -1,
        placeholderWidth: Float = 0f,
    ): Layout {
        val rects = mutableMapOf<String, RectF>()
        var y = pad + zoneLabelHeight
        var x = pad
        var placeholderRect: RectF? = null
        val toolbar = toolbarIds.filter { it != excludeId }
        val slots: List<Pair<String?, Float>> = buildList {
            toolbar.forEachIndexed { index, id ->
                if (index == placeholderIndex) add(null to placeholderWidth)
                add(id to chipWidth(item(id)))
            }
            if (placeholderIndex >= toolbar.size) add(null to placeholderWidth)
        }
        if (slots.isEmpty()) {
            // Empty toolbar still needs a drop target tall enough to aim at.
            y += chipHeight + gap
        }
        for ((id, w) in slots) {
            if (x + w > width - pad && x > pad) {
                x = pad
                y += chipHeight + gap
            }
            val rect = RectF(x, y, x + w, y + chipHeight)
            if (id == null) placeholderRect = rect else rects[id] = rect
            x += w + gap
        }
        val dividerY = y + chipHeight + gap + dp(6f)
        var menuY = dividerY + zoneLabelHeight
        val menu = items.filter { it.id !in toolbarIds && it.id != excludeId }
        val columns = 3
        val cellW = (width - pad * 2 - gap * (columns - 1)) / columns
        menu.forEachIndexed { index, menuItem ->
            val col = index % columns
            val row = index / columns
            val left = pad + col * (cellW + gap)
            val top = menuY + row * (chipHeight + gap)
            rects[menuItem.id] = RectF(left, top, left + cellW, top + chipHeight)
        }
        val menuRows = max(1, (menu.size + columns - 1) / columns)
        val total = menuY + menuRows * (chipHeight + gap) + pad
        return Layout(rects, dividerY, total, placeholderRect)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val layout = computeLayout(width.toFloat(), excludeId = null)
        setMeasuredDimension(width, layout.totalHeight.toInt())
    }

    // --- Drag state ---
    private var dragId: String? = null
    private var dragX = 0f
    private var dragY = 0f
    private var grabDx = 0f
    private var grabDy = 0f

    /** Toolbar insertion index for the current drag point, or -1 for the menu zone. */
    private fun dropIndex(layout: Layout): Int {
        val id = dragId ?: return -1
        if (dragY > layout.dividerY) return -1
        val toolbar = toolbarIds.filter { it != id }
        for ((index, otherId) in toolbar.withIndex()) {
            val rect = layout.rects[otherId] ?: continue
            if (dragY < rect.top) return index
            if (dragY <= rect.bottom && dragX < rect.centerX()) return index
        }
        return toolbar.size
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val layout = computeLayout(width.toFloat(), excludeId = null)
                val hit = layout.rects.entries.firstOrNull { (_, rect) ->
                    rect.contains(event.x, event.y)
                } ?: return false
                dragId = hit.key
                grabDx = event.x - hit.value.left
                grabDy = event.y - hit.value.top
                dragX = event.x
                dragY = event.y
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragId == null) return false
                dragX = event.x
                dragY = event.y
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val id = dragId ?: return false
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    val layout = computeLayout(width.toFloat(), excludeId = id)
                    val index = dropIndex(layout)
                    val rest = toolbarIds.filter { it != id }
                    toolbarIds = if (index < 0) {
                        rest
                    } else {
                        rest.toMutableList().apply { add(index.coerceIn(0, size), id) }
                    }
                    onToolbarChanged(toolbarIds)
                }
                dragId = null
                parent?.requestDisallowInterceptTouchEvent(false)
                requestLayout()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun drawChip(canvas: Canvas, item: Item, rect: RectF, alpha: Int = 255) {
        chipPaint.alpha = alpha
        canvas.drawRoundRect(rect, dp(16f), dp(16f), chipPaint)
        chipPaint.alpha = 255
        val iconSize = dp(26f)
        val labelWidth = chipLabelPaint.measureText(item.label)
        val groupWidth = iconSize + dp(8f) + labelWidth
        var left = rect.centerX() - groupWidth / 2f
        ContextCompat.getDrawable(context, item.iconRes)?.mutate()?.let { icon ->
            icon.setTint(theme.candidateTextColor)
            icon.alpha = alpha
            val top = rect.centerY() - iconSize / 2f
            icon.setBounds(
                left.toInt(), top.toInt(),
                (left + iconSize).toInt(), (top + iconSize).toInt(),
            )
            icon.draw(canvas)
        }
        left += iconSize + dp(8f)
        chipLabelPaint.alpha = alpha
        val baseline = rect.centerY() -
            (chipLabelPaint.descent() + chipLabelPaint.ascent()) / 2f
        canvas.drawText(item.label, left, baseline, chipLabelPaint)
        chipLabelPaint.alpha = 255
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val dragging = dragId
        val baseLayout = computeLayout(width.toFloat(), excludeId = dragging)
        val index = if (dragging != null) dropIndex(baseLayout) else -1
        val layout = if (dragging != null && index >= 0) {
            computeLayout(
                width.toFloat(), excludeId = dragging,
                placeholderIndex = index,
                placeholderWidth = chipWidth(item(dragging)),
            )
        } else {
            baseLayout
        }

        canvas.drawText(
            "ツールバー（ドラッグで移動・並び替え）",
            pad, pad + zoneLabelHeight - dp(10f), zoneLabelPaint,
        )
        canvas.drawLine(pad, layout.dividerY, width - pad, layout.dividerY, dividerPaint)
        canvas.drawText(
            "メニュー",
            pad, layout.dividerY + zoneLabelHeight - dp(10f), zoneLabelPaint,
        )
        if (toolbarIds.isEmpty() && dragging == null) {
            canvas.drawText(
                "ここにドラッグするとツールバーに出ます",
                pad, pad + zoneLabelHeight + chipHeight / 2f, zoneLabelPaint,
            )
        }
        layout.placeholderRect?.let {
            canvas.drawRoundRect(it, dp(16f), dp(16f), placeholderPaint)
        }
        for ((id, rect) in layout.rects) {
            drawChip(canvas, item(id), rect)
        }
        // The dragged chip rides on top, slightly translucent.
        if (dragging != null) {
            val dragged = item(dragging)
            val w = chipWidth(dragged)
            val rect = RectF(
                dragX - grabDx, dragY - grabDy,
                dragX - grabDx + w, dragY - grabDy + chipHeight,
            )
            drawChip(canvas, dragged, rect, alpha = 210)
        }
    }
}
