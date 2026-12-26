package io.github.soichi11208.zinna.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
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
import io.github.soichi11208.zinna.theme.withFullAlpha

/**
 * Horizontal padding that centres a start compound drawable of
 * [iconPx] in a chip [chipWidthPx] wide: the drawable is anchored at
 * the left padding edge, so half the slack on each side centres it.
 * Pure arithmetic so the rule is testable off-device.
 */
fun iconOnlySidePaddingPx(chipWidthPx: Int, iconPx: Int): Int =
    ((chipWidthPx - iconPx) / 2).coerceAtLeast(0)

/**
 * Background colour for the candidate / voice strip band, derived
 * from the theme's candidate background and key colour.
 *
 * The RGB is mostly the candidate background, blended a little
 * toward the key colour: in the Light and Material You themes the
 * candidate background equals the panel background, so the plain
 * colour would draw a band nobody can see, while the blend still
 * reads as a separate surface and stays clearly behind the key
 * faces themselves. The alpha is the strip's own opacity setting
 * ([opacity], 0-1), independent of the key opacity: the keys can
 * vanish over a background image while the strip keeps its
 * surface, or the strip can go clear while the keys stay solid.
 * Only the key colour's RGB feeds the blend; its alpha (which
 * carries the key-opacity setting) is ignored. Pure arithmetic
 * (no android.graphics.Color) so the rule is testable off-device.
 */
fun stripBackgroundColor(candidateBackground: Int, keyColor: Int, opacity: Float): Int {
    fun channel(shift: Int): Int {
        val candidate = (candidateBackground ushr shift) and 0xFF
        val key = (keyColor ushr shift) and 0xFF
        return (candidate * 72 + key * 28 + 50) / 100
    }
    val candidateAlpha = candidateBackground ushr 24
    val alpha = (candidateAlpha * opacity.coerceIn(0f, 1f)).toInt()
    return (alpha shl 24) or (channel(16) shl 16) or
        (channel(8) shl 8) or channel(0)
}

/**
 * Side inset that keeps the centred toolbar row on the strip's true
 * centre: both sides reserve the wider fixture's width. Reserving
 * only each side's own fixture centres the row between the menu
 * button and the right area instead, so emptying the right area
 * (mic removed) slid the whole toolbar right by half the
 * difference.
 */
fun balancedToolbarInsetDp(leftFixtureDp: Int, rightFixtureDp: Int): Int =
    maxOf(leftFixtureDp, rightFixtureDp)

/**
 * Insertion index for a toolbar drop at [rawX] among items whose
 * rest centres are [centers]: before the first centre right of the
 * drop point, appending past the last. This is the same rule the
 * service applies on drop, so the drag preview's gap opens exactly
 * where the item will land.
 */
fun toolbarDropInsertIndex(centers: List<Float>, rawX: Float): Int {
    val index = centers.indexOfFirst { rawX < it }
    return if (index < 0) centers.size else index
}

/** Slot centres for [slotWidths] laid out as a group centred on [centreX]. */
fun centredSlotCenters(slotWidths: List<Float>, centreX: Float): List<Float> {
    var left = centreX - slotWidths.sum() / 2f
    return slotWidths.map { width ->
        val centre = left + width / 2f
        left += width
        centre
    }
}

/** Slot centres for [slotWidths] laid out ending flush at [endX]. */
fun endAlignedSlotCenters(slotWidths: List<Float>, endX: Float): List<Float> =
    centredSlotCenters(slotWidths, endX - slotWidths.sum() / 2f)

/**
 * A chip with an icon beside (or instead of) its label.
 *
 * The icon is a compound drawable: that is the one route verified to
 * render on the Quest panel (up to 7ccd45b the toolbar icons showed,
 * merely off-centre). Three later routes all produced empty key faces
 * on device — the icon in [android.view.View.foreground], drawing the
 * vector directly in onDraw, and drawing a pre-rasterised bitmap in
 * onDraw — so this returns to compound drawables and fixes the
 * centring instead.
 *
 * The off-centre cause: TextView does NOT centre icon+text as a
 * group. A start compound drawable is drawn anchored at the view's
 * left padding edge, and only the text layout is centred in the
 * space remaining after it. With the theme's 12dp padding a lone
 * 28dp icon in a 72dp chip therefore sat at x=12..40, its centre
 * 10dp left of the chip's. Zeroing the drawable padding (the
 * previous attempt) changed nothing for a lone icon, because the
 * anchor is the view padding. The fix stays with compound
 * drawables: for an icon-only chip, [onMeasure] sets the horizontal
 * padding to exactly half the slack, which puts the anchored icon
 * in the middle. With a label the drawable padding is a fixed gap.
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

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (iconRes == 0 || !text.isNullOrEmpty()) return
        // Centre the anchored icon (see the class comment): half the
        // slack as padding on each side. Setting padding requests a
        // new layout pass, which converges immediately — the measured
        // width is either exact or the chip's minimum, and neither
        // moves when the padding becomes half the slack.
        val iconPx = (iconSizeDp * resources.displayMetrics.density).toInt()
        val side = iconOnlySidePaddingPx(measuredWidth, iconPx)
        if (paddingLeft != side || paddingRight != side) {
            setPadding(side, paddingTop, side, paddingBottom)
        }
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

/**
 * Horizontal strip of conversion candidates.
 *
 * Built out of plain TextViews rather than a RecyclerView: a candidate list is short and fully
 * replaced on every keystroke, so view recycling buys nothing and costs an adapter's worth of
 * latency on the hottest path in the app.
 */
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
            applyStripBackground()
            for (i in 0 until container.childCount) {
                applyTheme(container.getChildAt(i) as TextView)
            }
            for (i in 0 until rightArea.childCount) {
                val child = rightArea.getChildAt(i) as? TextView ?: continue
                applyTheme(child)
                if (child !== micButton) child.background = toolbarChipBackground()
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
            waveformView.barColor = value.keyPressedColor.withFullAlpha()
            applyMicState()
            invalidate()
        }

    /** Vibration strength 0-100, shared with the keyboard; 0 is off. */
    var hapticStrength: Int = 50

    /**
     * Opacity of the strip's background band, from its own setting.
     * Independent of the key opacity the theme colours carry.
     */
    var stripOpacity: Float = 0.85f
        set(value) {
            field = value
            applyStripBackground()
        }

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

    /** Told when the mic button is tapped. */
    var micListener: (() -> Unit)? = null

    /**
     * Items in the strip's independent right-hand area, in order.
     *
     * The right end is not voice's fixture: it is an area any toolbar
     * item can be dragged into, and voice merely starts out there.
     * Voice in this list renders as the round mic button at its
     * position in the area (so something else can be rightmost);
     * every other item renders as an icon chip like the left row's.
     * Voice in the left row is an ordinary icon chip there, and in
     * the menu it has no button at all — except while dictating,
     * when the mic is forced into the right area regardless (see
     * [setVoiceListening]).
     */
    private var rightActions: List<Action> = emptyList()

    fun setRightActions(actions: List<Action>) {
        rightActions = actions
        renderRightArea()
    }

    /** Width the right area currently reserves, in dp. */
    private fun rightAreaWidthDp(): Int = when {
        // Dictating: the mic alone, at the right end, whatever the
        // stored arrangement is.
        voiceListeningFlag -> MIC_SLOT_DP
        else -> rightActions.sumOf {
            if (it.id == "voice") MIC_SLOT_DP else RIGHT_CHIP_SLOT_DP
        }
    }

    /**
     * Rebuilds the right area's chips from [rightActions] (or, while
     * dictating, just the mic). Rebuilt rather than recycled: this
     * changes on toolbar edits and voice start/stop, never per
     * keystroke, and the area holds a handful of chips.
     */
    private fun renderRightArea() {
        // Rebuilt chips (and the reused mic) must not inherit a
        // drag preview's translations; this also ends an external
        // (menu-origin) preview when a drop refreshes the area.
        clearDragPreview()
        rightArea.removeAllViews()
        if (voiceListeningFlag) {
            micButton.tag =
                rightActions.firstOrNull { it.id == "voice" }
            rightArea.addView(micButton, micLayoutParams())
        } else {
            for (action in rightActions) {
                if (action.id == "voice") {
                    micButton.tag = action
                    rightArea.addView(micButton, micLayoutParams())
                } else {
                    rightArea.addView(rightChip(action), rightChipLayoutParams())
                }
            }
        }
        micButton.visibility = VISIBLE
        applyMicState()
        updateStripInsets()
    }

    private fun micLayoutParams(): LinearLayout.LayoutParams {
        val density = resources.displayMetrics.density
        return LinearLayout.LayoutParams(
            (MIC_DIAMETER_DP * density).toInt(),
            (MIC_DIAMETER_DP * density).toInt(),
        ).apply {
            gravity = Gravity.CENTER_VERTICAL
            leftMargin = (6 * density).toInt()
            rightMargin = (6 * density).toInt()
        }
    }

    private fun rightChipLayoutParams(): LinearLayout.LayoutParams {
        val density = resources.displayMetrics.density
        // Fixed face height, not MATCH_PARENT: the strip grows to
        // cover the keyboard when the candidate list expands, and
        // the right chips must stay chip-sized at its centre rather
        // than stretching into bars. The collapsed strip is 0.75
        // key heights (the fixed strip scale) less 8dp margins.
        val faceHeightDp = (theme.keyHeightDp * 0.75f - 16f).coerceAtLeast(40f)
        return LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            (faceHeightDp * density).toInt(),
        ).apply {
            gravity = Gravity.CENTER_VERTICAL
            setMargins(
                (6 * density).toInt(), (8 * density).toInt(),
                (6 * density).toInt(), (8 * density).toInt(),
            )
        }
    }

    /** One right-area icon chip, wearing the left row's key face. */
    private fun rightChip(action: Action): TextView =
        IconChipTextView(context).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            tag = action
            contentDescription = action.contentDescription
            applyTheme(this)
            iconTint = theme.candidateTextColor
            iconRes = action.iconRes
            background = toolbarChipBackground()
            minWidth = (72 * resources.displayMetrics.density).toInt()
            installEditDrag(this) { action.id.takeIf { it.isNotEmpty() } }
            setOnClickListener {
                vibrate()
                action.onSelected()
            }
        }

    /**
     * Reserves the menu button's and right area's widths as padding
     * on the scrolling candidate/action area, so chips never slide
     * under either fixture, and re-lays the voice label / paste
     * popup between them.
     *
     * The menu fixture is its face plus its 8dp left margin. While
     * the toolbar actions are on show the row centres as a group
     * inside this padding (fill-viewport stretches it to the padded
     * width), so both sides reserve the wider fixture: with each
     * side reserving only its own, the group centred between the
     * fixtures and slid right by half the difference when the right
     * area emptied (mic removed). Candidates are left-aligned and
     * keep the exact fixture widths, so they use the full width.
     */
    private fun updateStripInsets() {
        val density = resources.displayMetrics.density
        val leftFixtureDp = MENU_WIDTH_DP + 8
        val rightFixtureDp = rightAreaWidthDp().coerceAtLeast(8)
        val leftInsetDp: Int
        val rightInsetDp: Int
        if (showingActions) {
            val balanced = balancedToolbarInsetDp(leftFixtureDp, rightFixtureDp)
            leftInsetDp = balanced
            rightInsetDp = balanced
        } else {
            leftInsetDp = leftFixtureDp
            rightInsetDp = rightFixtureDp
        }
        oneLine.setPadding(
            (leftInsetDp * density).toInt(), 0, (rightInsetDp * density).toInt(), 0,
        )
        wrapped.setPadding(
            (leftInsetDp * density).toInt(), 0, (rightInsetDp * density).toInt(), 0,
        )
        refreshStripLayers()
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
        set(value) {
            field = value
            // Edit mode ending mid-drag (menu closed, input view
            // rebuilt) must not leave neighbours shifted aside.
            if (!value) clearDragPreview()
        }

    /** (toolbar item id, rawX, rawY) for a drag that ended on the strip. */
    var onToolbarEditDrop: ((String, Float, Float) -> Unit)? = null

    /** This strip's bounds in raw screen coordinates. */
    fun screenBounds(): android.graphics.Rect {
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        return android.graphics.Rect(loc[0], loc[1], loc[0] + width, loc[1] + height)
    }

    /**
     * A chip's centre in raw screen coordinates at rest. The
     * current translation is subtracted: during drag editing the
     * neighbours are translated aside to open the drop gap, and
     * the drop arithmetic must keep reading the layout positions,
     * not the animated ones, or the target slot would chase its
     * own preview.
     */
    private fun restCenterX(child: View): Float {
        val loc = IntArray(2)
        child.getLocationOnScreen(loc)
        return loc[0] + child.width / 2f - child.translationX
    }

    /**
     * Left toolbar row items as (id, centreX in raw screen
     * coordinates), in display order. Voice is here only when it
     * lives in the left row, as an ordinary chip.
     */
    fun toolbarRowCenters(): List<Pair<String, Float>> {
        if (!showingActions) return emptyList()
        val result = mutableListOf<Pair<String, Float>>()
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            val action = child.tag as? Action ?: continue
            if (action.id.isEmpty()) continue
            result += action.id to restCenterX(child)
        }
        return result
    }

    /**
     * Right-area items as (id, centreX in raw screen coordinates), in
     * display order — the mic included, through its tag.
     */
    fun rightAreaCenters(): List<Pair<String, Float>> {
        val result = mutableListOf<Pair<String, Float>>()
        for (i in 0 until rightArea.childCount) {
            val child = rightArea.getChildAt(i)
            val action = child.tag as? Action ?: continue
            if (action.id.isEmpty()) continue
            result += action.id to restCenterX(child)
        }
        return result
    }

    /**
     * Raw screen X where the right area's drop zone starts. With
     * items in it, the zone is the area itself (plus a little slack
     * on its left edge, where the ray is aiming at the first chip);
     * empty, it is the strip's rightmost stretch, so dragging an
     * item to the far right still lands it in the area.
     */
    fun rightZoneLeftScreenX(): Float {
        val density = resources.displayMetrics.density
        val bounds = screenBounds()
        if (rightActions.isEmpty()) return bounds.right - 96f * density
        val loc = IntArray(2)
        rightArea.getLocationOnScreen(loc)
        return loc[0] - 12f * density
    }

    // --- Drag-edit preview: neighbours make room, launcher style ---

    private enum class DragZone { LEFT, RIGHT, MENU }

    /** One chip's slot as captured when a drag starts. */
    private class DragSlot(
        val view: View,
        val id: String,
        /** Face width plus horizontal margins: the space it reserves. */
        val slotWidthPx: Float,
        /** Centre in raw screen coordinates, translation excluded. */
        val restCenterX: Float,
    )

    private class DragPreview(
        val draggedId: String,
        /** The dragged chip, or null when the drag started in the menu. */
        val draggedView: View?,
        val leftSlots: List<DragSlot>,
        val rightSlots: List<DragSlot>,
    ) {
        /** Last (zone, index) the neighbours were shifted for. */
        var targetZone: DragZone? = null
        var targetIndex: Int = -1
    }

    private var dragPreview: DragPreview? = null

    private fun captureSlots(parent: ViewGroup): List<DragSlot> {
        val slots = mutableListOf<DragSlot>()
        for (i in 0 until parent.childCount) {
            val child = parent.getChildAt(i)
            val params = child.layoutParams as? ViewGroup.MarginLayoutParams
            val margins = (params?.leftMargin ?: 0) + (params?.rightMargin ?: 0)
            slots += DragSlot(
                view = child,
                id = (child.tag as? Action)?.id ?: "",
                slotWidthPx = (child.width + margins).toFloat(),
                restCenterX = restCenterX(child),
            )
        }
        return slots
    }

    private fun captureDragPreview(draggedId: String, draggedView: View?) {
        dragPreview = DragPreview(
            draggedId = draggedId,
            draggedView = draggedView,
            // The left row only holds toolbar items while actions
            // are on show; beside candidates there is no row to
            // open a gap in (a drop there appends, as before).
            leftSlots = if (showingActions) captureSlots(container) else emptyList(),
            rightSlots = captureSlots(rightArea),
        )
    }

    /**
     * Shifts the neighbours to where they will sit if the dragged
     * item drops at ([rawX], [rawY]), animated, the way a phone
     * launcher makes room: items between the old slot and the drop
     * slot slide one slot over, a cross-zone drag closes the gap
     * behind it and opens one in the other zone, and dragging down
     * into the menu closes the gap with nothing opening. Layout
     * itself never changes during the drag — only translations —
     * so the dragged chip's own position stays exactly the ray's
     * movement from where it was grabbed, and the zone/index rule
     * is the service's drop rule, so the gap matches the result.
     */
    private fun updateDragPreview(rawX: Float, rawY: Float) {
        val preview = dragPreview ?: return
        val density = resources.displayMetrics.density
        val bounds = screenBounds()
        val zone = when {
            rawY > bounds.bottom + 24 * density -> DragZone.MENU
            rawX >= rightZoneLeftScreenX() -> DragZone.RIGHT
            else -> DragZone.LEFT
        }
        fun othersOf(slots: List<DragSlot>): List<DragSlot> = slots.filter {
            it.view !== preview.draggedView && it.id != preview.draggedId
        }
        val leftOthers = othersOf(preview.leftSlots)
        val rightOthers = othersOf(preview.rightSlots)
        // Insertion position among all slots, but decided by the
        // id-bearing ones only — the service's drop rule reads
        // those centres, and a fixture chip without an id (the
        // secret-mode notice) still occupies its slot in the row
        // the gap opens in.
        fun slotInsertAt(others: List<DragSlot>): Int {
            val bearing = others.filter { it.id.isNotEmpty() }
            val at = toolbarDropInsertIndex(bearing.map { it.restCenterX }, rawX)
            return if (at < bearing.size) {
                others.indexOf(bearing[at])
            } else {
                others.size
            }
        }
        val index = when (zone) {
            DragZone.LEFT -> slotInsertAt(leftOthers)
            DragZone.RIGHT -> slotInsertAt(rightOthers)
            DragZone.MENU -> -1
        }
        if (preview.targetZone == zone && preview.targetIndex == index) return
        preview.targetZone = zone
        preview.targetIndex = index

        // The slot the dragged item will reserve in the target
        // zone: voice is the round mic in the right area and an
        // ordinary chip everywhere else.
        val draggedSlotPx = when {
            zone == DragZone.RIGHT && preview.draggedId == "voice" ->
                MIC_SLOT_DP * density
            zone != DragZone.MENU ->
                RIGHT_CHIP_SLOT_DP * density
            else -> 0f
        }
        fun finalWidths(others: List<DragSlot>, insertAt: Int): List<Float> {
            val widths = others.map { it.slotWidthPx }.toMutableList()
            if (insertAt >= 0) {
                widths.add(insertAt.coerceIn(0, widths.size), draggedSlotPx)
            }
            return widths
        }
        // Final centres: the left row re-centres on the strip (or,
        // wider than the space between the fixtures, keeps its
        // current left edge and scrolls, as its layout does); the
        // right area stays flush with the strip's right edge.
        val leftWidths = finalWidths(leftOthers, if (zone == DragZone.LEFT) index else -1)
        val balancedInsetPx =
            balancedToolbarInsetDp(MENU_WIDTH_DP + 8, rightAreaWidthDp()) * density
        val leftCenters = if (leftWidths.sum() <= width - 2 * balancedInsetPx) {
            centredSlotCenters(leftWidths, bounds.left + width / 2f)
        } else {
            // Overflow: keep the group's current left edge (scroll
            // offset included) rather than snapping it to the inset.
            val currentLeftEdge = preview.leftSlots
                .minOfOrNull { it.restCenterX - it.slotWidthPx / 2f }
                ?: (bounds.left + balancedInsetPx)
            centredSlotCenters(
                leftWidths,
                currentLeftEdge + leftWidths.sum() / 2f,
            )
        }
        val rightWidths =
            finalWidths(rightOthers, if (zone == DragZone.RIGHT) index else -1)
        val rightCenters = endAlignedSlotCenters(rightWidths, bounds.right.toFloat())

        fun shift(others: List<DragSlot>, centers: List<Float>, insertAt: Int) {
            others.forEachIndexed { i, slot ->
                val centre = centers[if (insertAt >= 0 && i >= insertAt) i + 1 else i]
                slot.view.animate().cancel()
                slot.view.animate()
                    .translationX(centre - slot.restCenterX)
                    .setDuration(180L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        }
        shift(leftOthers, leftCenters, if (zone == DragZone.LEFT) index else -1)
        shift(rightOthers, rightCenters, if (zone == DragZone.RIGHT) index else -1)
    }

    /**
     * Ends the drag preview at once: neighbours back to their
     * layout positions, no animation. Instant, not animated,
     * because the drop that follows rebuilds/recycles these very
     * chips — a still-running shift would ride onto the next item
     * a chip becomes. The dragged chip's own transform belongs to
     * [installEditDrag] and is reset there.
     */
    private fun clearDragPreview() {
        val preview = dragPreview ?: return
        dragPreview = null
        for (slot in preview.leftSlots + preview.rightSlots) {
            if (slot.view === preview.draggedView) continue
            slot.view.animate().cancel()
            slot.view.translationX = 0f
        }
        if (preview.draggedView != null) translationZ = 0f
    }

    /**
     * Preview for a drag that started outside the strip — a menu
     * chip being dragged up onto the toolbar. The strip's
     * neighbours make room exactly as for a strip-origin drag.
     * Call on every move; [clearExternalToolbarDragPreview] on
     * release/cancel. (A drop that refreshes the strip clears the
     * preview by itself, via the rebuild paths.)
     */
    fun previewExternalToolbarDrag(itemId: String, rawX: Float, rawY: Float) {
        val current = dragPreview
        if (current == null || current.draggedId != itemId ||
            current.draggedView != null
        ) {
            clearDragPreview()
            captureDragPreview(itemId, draggedView = null)
        }
        updateDragPreview(rawX, rawY)
    }

    /** Ends an external drag preview; see [previewExternalToolbarDrag]. */
    fun clearExternalToolbarDragPreview() {
        if (dragPreview?.draggedView == null) clearDragPreview()
    }

    /**
     * Makes [view] draggable while [toolbarEditMode] is on. The view
     * follows the ray by translation, keeping the grab offset, so
     * the chip stays under the ray point that picked it up; on
     * release it snaps back and the drop is reported. Returns false
     * from the touch handler when not editing so ordinary clicks
     * proceed.
     *
     * The chip is raised with translationZ, never bringToFront():
     * in a LinearLayout bringToFront() also moves the child to the
     * end of the child order, so the layout reflowed under the
     * drag — the chip's slot jumped to the row's end and the
     * translation then applied on top of the new slot, which put
     * the preview a slot-width or more away from the ray. With
     * translation only, layout is untouched and the preview tracks
     * the ray exactly.
     */
    private fun installEditDrag(view: View, id: () -> String?) {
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
                        v.alpha = 0.85f
                        v.scaleX = 1.06f
                        v.scaleY = 1.06f
                        v.translationZ = 24 * resources.displayMetrics.density
                        // Raise the whole strip over the menu overlay
                        // below it, so the chip stays visible while
                        // dragged down into the menu.
                        translationZ = 24 * resources.displayMetrics.density
                        captureDragPreview(itemId, v)
                    }
                    if (dragging) {
                        v.translationX = dx
                        v.translationY = dy
                        // A rebuild mid-drag clears the preview;
                        // recapture from the new layout and carry on.
                        if (dragPreview == null) captureDragPreview(itemId, v)
                        updateDragPreview(event.rawX, event.rawY)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val wasDragging = dragging
                    dragging = false
                    v.translationX = 0f
                    v.translationY = 0f
                    v.alpha = 1f
                    v.scaleX = 1f
                    v.scaleY = 1f
                    v.translationZ = 0f
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    // Neighbours home before the drop is reported:
                    // the service saves and rebuilds immediately,
                    // recycling these chips.
                    clearDragPreview()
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

    /** Whether dictation is running; drives the forced mic layout. */
    private var voiceListeningFlag = false

    /** Whether the keyboard is folded to the strip (kept state). */
    private var voiceMinimizedFlag = false

    /** Partial result / status line text, or null for none. */
    private var voiceStatusText: String? = null

    /**
     * Shows the voice bar controls (waveform, cancel, fold/unfold).
     *
     * The mic button itself becomes stop-and-commit; cancel discards, and the
     * fold button swaps between the minimised bar and the full keyboard, the
     * way Gboard's dictation does. Minimised is a kept state, not a dictation
     * one: the fold button stays on show after listening ends (and across
     * keyboard close/reopen) until the user expands again, so it is visible
     * whenever [listening] or [minimized]. Waveform and cancel are
     * listening-only. While [listening], the mic is forced alone into
     * the right area; the stored arrangement returns when it ends.
     */
    fun setVoiceListening(listening: Boolean, minimized: Boolean) {
        val wasListening = voiceListeningFlag
        voiceListeningFlag = listening
        voiceMinimizedFlag = minimized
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
        // Dictation always uses the familiar layout — mic alone at
        // the right end — wherever voice normally lives (left row,
        // menu, or not rightmost in the right area). Ending dictation
        // restores the stored right area exactly as it was. The voice
        // bar's other buttons anchor to the right area's width, so
        // they sit immediately left of whatever is there.
        if (wasListening != listening) renderRightArea()
        val density = resources.displayMetrics.density
        val rightInsetDp = rightAreaWidthDp()
        (voiceControls.layoutParams as? LayoutParams)?.let {
            it.rightMargin = (rightInsetDp * density).toInt()
            voiceControls.layoutParams = it
        }
        (waveformView.layoutParams as? LayoutParams)?.let {
            // Right area + cancel (52+8) + fold pill (116+8).
            it.rightMargin = ((rightInsetDp + 184) * density).toInt()
            waveformView.layoutParams = it
        }
        updateStripInsets()
    }

    /**
     * The fold and cancel buttons wear the mic button's clothes: a rounded
     * pill in the key colour at full alpha, so they read as buttons at
     * ray distance instead of bare glyphs. Full alpha on purpose: the
     * voice bar is a readout/control surface, not key faces, and at
     * key opacity 0 it must not vanish with the keys.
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
                setColor(theme.keyColor.withFullAlpha())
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
            // Full alpha either way: the mic is the voice surface,
            // not a key face, so key opacity 0 must not erase it.
            setColor(
                if (micListening) theme.keyPressedColor.withFullAlpha()
                else theme.keyColor.withFullAlpha()
            )
        }
    }

    /**
     * Covers the strip with a status line — the partial recognition result while listening,
     * or a short message afterwards. Null restores the candidates/actions underneath.
     * A paste popup on show shares the strip with it instead of being
     * hidden by it; see [refreshStripLayers].
     */
    fun setVoiceStatus(text: String?) {
        voiceStatusText = text
        if (text != null) voiceLabel.text = text
        refreshStripLayers()
    }

    /**
     * Lays out the strip's competing centre layers: the voice status
     * line and the paste popup.
     *
     * Either alone takes the centre between the left fixture (menu
     * button, or the voice bar's settings/delete) and the right
     * fixtures (right area, plus the voice bar's waveform/cancel/
     * fold buttons while dictating). Together — a screenshot taken
     * mid-dictation is the case that matters — they split the centre:
     * partial result on the left, popup on the right, popup taking
     * the larger share. The voice bar's buttons are outside the
     * centre either way, so they stay tappable, and the popup never
     * covers them. With neither on show, the candidates/actions
     * underneath come back.
     */
    private fun refreshStripLayers() {
        val density = resources.displayMetrics.density
        val popupVisible = pastePopupActive
        val labelVisible = voiceStatusText != null
        pastePopup.visibility = if (popupVisible) VISIBLE else GONE
        voiceLabel.visibility = if (labelVisible) VISIBLE else GONE
        val centreFree = !popupVisible && !labelVisible
        oneLine.visibility = if (centreFree && !expanded) VISIBLE else GONE
        wrapped.visibility = if (centreFree && expanded) VISIBLE else GONE
        if (!popupVisible && !labelVisible) return

        // Settings (56) + delete (64) + gaps on the left while
        // listening; just the menu button (face + left margin)
        // otherwise.
        var leftInsetDp = if (voiceListeningFlag) 148 else MENU_WIDTH_DP + 8
        // Right area, plus waveform (52) + cancel (60) + fold pill
        // (124) while listening, or just the fold pill while folded.
        var rightInsetDp = rightAreaWidthDp() + when {
            voiceListeningFlag -> 236
            voiceMinimizedFlag -> 124
            else -> 0
        }
        if (!voiceListeningFlag && !voiceMinimizedFlag) {
            // Idle centre layers (the paste popup) centre on the
            // strip itself, like the toolbar row: balancing the
            // insets keeps an empty right area from sliding them
            // right. While listening/folded the space beside the
            // voice buttons is used as-is instead.
            val balanced = balancedToolbarInsetDp(leftInsetDp, rightInsetDp)
            leftInsetDp = balanced
            rightInsetDp = balanced
        }
        val leftInset = (leftInsetDp * density).toInt()
        val rightInset = (rightInsetDp.coerceAtLeast(8) * density).toInt()
        val centreWidth = width - leftInset - rightInset

        (voiceLabel.layoutParams as? LayoutParams)?.let { params ->
            if (popupVisible && labelVisible && centreWidth > 0) {
                params.width = (centreWidth * 0.42f).toInt().coerceAtLeast(1)
                params.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                params.leftMargin = leftInset
                params.rightMargin = 0
            } else {
                params.width = LayoutParams.MATCH_PARENT
                params.gravity = Gravity.CENTER_VERTICAL
                params.leftMargin = leftInset
                params.rightMargin = rightInset
            }
            voiceLabel.layoutParams = params
        }
        (pastePopup.layoutParams as? LayoutParams)?.let { params ->
            if (popupVisible && labelVisible && centreWidth > 0) {
                val labelWidth = (centreWidth * 0.42f).toInt()
                params.width = (centreWidth - labelWidth - (12 * density).toInt())
                    .coerceAtLeast(1)
                params.gravity = Gravity.END or Gravity.CENTER_VERTICAL
                params.leftMargin = 0
                params.rightMargin = rightInset
            } else {
                params.width = LayoutParams.WRAP_CONTENT
                params.gravity = Gravity.CENTER
                params.leftMargin = leftInset
                params.rightMargin = rightInset
            }
            pastePopup.layoutParams = params
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // The voice-label / popup split is computed from the strip's
        // width, which is only known once laid out.
        if (w != oldw) refreshStripLayers()
    }

    /**
     * Whether the strip is showing toolbar actions (key-faced chips) rather
     * than candidates (plain chips). Chips are recycled between the two, so
     * the background each one wears is decided from this, not from the chip.
     */
    private var showingActions = false

    /**
     * The strip's own background band, behind candidates, the voice
     * bar and the toolbar alike. The strip used to be transparent
     * over the panel, so candidate and voice text floated straight
     * on the panel colour / background image with nothing marking
     * the area as its own surface; the toolbar read fine only
     * because its chips carry key faces. A rounded band inset a
     * few dp from the strip's edges separates the whole row from
     * the input field above and the keys below, in a colour derived
     * from the candidate background (see [stripBackgroundColor] for
     * the blend; the alpha is the strip's own opacity setting). The chips'
     * key faces are untouched and sit on top of it. The band is the
     * view background, so it never clips a chip being drag-edited
     * below the strip.
     */
    private fun applyStripBackground() {
        val density = resources.displayMetrics.density
        val band = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = theme.keyCornerRadiusDp * density
            setColor(
                stripBackgroundColor(
                    theme.candidateBackgroundColor, theme.keyColor, stripOpacity,
                )
            )
        }
        val inset = (4 * density).toInt()
        // LayerDrawable rather than InsetDrawable's four-inset
        // constructor, which needs API 26 against minSdk 24.
        background = LayerDrawable(arrayOf<Drawable>(band)).apply {
            setLayerInset(0, inset, inset, inset, inset)
        }
    }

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

    /** Clipboard mark at a text popup's left, where a preview would sit. */
    private val pasteIcon = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        visibility = GONE
    }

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
        // Centred both ways: beside the voice label the popup gets
        // an exact width wider than its content.
        gravity = Gravity.CENTER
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
            // An alert button, not a key face: full alpha even at
            // key opacity 0, or the one-tap paste vanishes.
            setColor(theme.keyPressedColor.withFullAlpha())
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
        pasteIcon.setColorFilter(theme.candidateTextColor)
    }

    /**
     * Shows the big paste button over the toolbar, in the shape the
     * clipping calls for:
     *
     * - screenshot: [thumbnail] preview at the left, label
     *   「スクリーンショット」 at the right;
     * - text: clipboard mark ([iconRes]) at the left, the text
     *   itself ([previewText]) at the right, no label;
     * - other image: [thumbnail] preview at the left, label
     *   「貼り付け」 at the right.
     *
     * The service picks the combination; this only lays it out. The
     * popup shows even mid-dictation, sharing the centre with the
     * partial result (see [refreshStripLayers]).
     */
    fun showPastePopup(
        previewText: String?,
        thumbnail: Bitmap?,
        label: String,
        iconRes: Int = 0,
        contentDescription: String,
        onPaste: () -> Unit,
    ) {
        pastePopupActive = true
        pastePopupAction = onPaste
        pastePopup.contentDescription = contentDescription
        pastePopupLabel.text = label
        pastePopupLabel.visibility = if (label.isEmpty()) GONE else VISIBLE
        if (iconRes != 0) {
            pasteIcon.setImageResource(iconRes)
            pasteIcon.visibility = VISIBLE
        } else {
            pasteIcon.visibility = GONE
        }
        if (thumbnail != null) {
            pastePreviewImage.setImageBitmap(thumbnail)
            pastePreviewImage.visibility = VISIBLE
            pastePreviewText.visibility = GONE
        } else if (!previewText.isNullOrEmpty()) {
            pastePreviewText.text = previewText
            pastePreviewText.visibility = VISIBLE
            pastePreviewImage.visibility = GONE
            // With no label beside it the text is the popup's right
            // side and gets the width; squeezed beside the voice
            // label it ellipsises instead of pushing the buttons.
            (pastePreviewText.layoutParams as? LinearLayout.LayoutParams)?.let {
                it.width = if (label.isEmpty()) {
                    (400 * resources.displayMetrics.density).toInt()
                } else {
                    (180 * resources.displayMetrics.density).toInt()
                }
                pastePreviewText.layoutParams = it
            }
        } else {
            pastePreviewImage.visibility = GONE
            pastePreviewText.visibility = GONE
        }
        refreshStripLayers()
    }

    /** Takes the paste button down and gives the strip back. */
    fun hidePastePopup() {
        if (!pastePopupActive) return
        pastePopupActive = false
        pastePopupAction = null
        refreshStripLayers()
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
            // Chips live in exactly one of the two containers, so they move across on every toggle.
            val from = if (value) row else grid
            val to = if (value) grid else row
            while (from.childCount > 0) {
                val chip = from.getChildAt(0)
                from.removeViewAt(0)
                to.addView(chip)
            }
            refreshStripLayers()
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
     * The round mic button: voice's rendering inside the right area
     * (and, while dictating, forced there). Sized to sit with the
     * toolbar chips' key faces — their face is the strip height
     * minus 16dp of margins, about 58dp, and the voice bar's pills
     * are 52dp tall — rather than the old 64dp disc that dwarfed
     * both. See [MIC_DIAMETER_DP].
     */
    private val micButton = IconChipTextView(context).apply {
        gravity = Gravity.CENTER
        isSingleLine = true
        contentDescription = "音声入力"
        // Compound-drawable icon (see IconChipTextView): the
        // foreground drawable this used to use never appeared on the
        // Quest panel.
        iconRes = R.drawable.ic_mic
        iconSizeDp = 26f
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

    /** The independent right-hand area; see [setRightActions]. */
    private val rightArea = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
    }

    init {
        installEditDrag(micButton) { "voice" }
        // A chip being drag-edited follows the ray below the strip
        // into the menu; clipping it at the strip's edge would hide
        // exactly the part that shows where it will land. Every
        // ancestor between the chip and the strip must opt out, not
        // just the strip: the scroll views and the row/grid clip by
        // default, which cut the dragged chip off at the strip's
        // bottom edge (and at the scroll padding) mid-drag.
        clipChildren = false
        clipToPadding = false
        rightArea.clipChildren = false
        rightArea.clipToPadding = false
        row.clipChildren = false
        row.clipToPadding = false
        grid.clipChildren = false
        grid.clipToPadding = false
        oneLine.clipChildren = false
        oneLine.clipToPadding = false
        wrapped.clipChildren = false
        wrapped.clipToPadding = false
        // The candidate / voice band (see applyStripBackground);
        // the service re-applies it by setting the real theme.
        applyStripBackground()
        val menuWidth = (MENU_WIDTH_DP * resources.displayMetrics.density).toInt()
        addView(oneLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(wrapped, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(
            voiceLabel,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
                leftMargin = menuWidth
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
            pasteIcon,
            LinearLayout.LayoutParams(
                (44 * popupDensity).toInt(), (44 * popupDensity).toInt(),
            ).apply {
                gravity = Gravity.CENTER_VERTICAL
                leftMargin = (4 * popupDensity).toInt()
                rightMargin = (12 * popupDensity).toInt()
            },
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
                topMargin = (6 * popupDensity).toInt()
                bottomMargin = (6 * popupDensity).toInt()
            },
        )
        // Above the popup: the right area's buttons stay tappable
        // whatever the centre layers are doing.
        addView(
            rightArea,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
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
            },
        )
        addView(
            waveformView,
            LayoutParams((52 * density).toInt(), LayoutParams.MATCH_PARENT).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                rightMargin = (184 * density).toInt()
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
        waveformView.barColor = theme.keyPressedColor.withFullAlpha()
        // Empty until the service hands over the stored right area;
        // this also sets the scroll padding and layer margins.
        renderRightArea()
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
        // Chips are recycled below; a drag preview's translations
        // must not ride onto whatever a chip becomes next.
        clearDragPreview()
        showingActions = false
        updateStripInsets()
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
            // the focused one is highlighted, below. The padding goes
            // back to the theme's too: an icon-only chip's padding was
            // widened to centre its icon (see IconChipTextView).
            view.background = null
            view.minWidth = 0
            val chipPadding = (12 * resources.displayMetrics.density).toInt()
            if (view.paddingLeft != chipPadding || view.paddingRight != chipPadding) {
                view.setPadding(chipPadding, chipPadding / 2, chipPadding, chipPadding / 2)
            }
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
        clearDragPreview()
        showingActions = true
        updateStripInsets()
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
                // Compound-drawable icon, centred in the key face by
                // IconChipTextView's padding adjustment.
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
        if (on) view.setBackgroundColor(theme.keyPressedColor.withFullAlpha())
        else view.background = null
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

    companion object {
        /** Menu button width; the candidate area pads past it. */
        const val MENU_WIDTH_DP = 56

        /**
         * Mic disc diameter. The toolbar chips' key face is about
         * 58dp tall (strip height less margins) and the voice bar's
         * pills are 52dp; the disc matches the pills so the right
         * end reads as one row of buttons. It was 64dp and dwarfed
         * the chips beside it.
         */
        const val MIC_DIAMETER_DP = 52

        /** Mic disc plus its 6dp margins: the slot it reserves. */
        const val MIC_SLOT_DP = MIC_DIAMETER_DP + 12

        /** Right-area chip (72dp face + 6dp margins) slot width. */
        const val RIGHT_CHIP_SLOT_DP = 84
    }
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
