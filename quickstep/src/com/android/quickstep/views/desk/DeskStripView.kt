/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.quickstep.views.desk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.SoundEffectConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.android.launcher3.R
import kotlin.math.max
import kotlin.math.min

/**
 * The desk switcher shown at the top of overview.
 *
 * Overview renders a single desk at a time (see [DeskOverview]), so this strip is the only place
 * where desks are listed: one thumbnail per desk with its live miniature, the current desk
 * highlighted, a close affordance on hover and a "+" card to create a new desk.
 *
 * The strip is data driven - [submit] replaces the whole model - so it never has to reason about
 * shell callbacks itself. Interactions are reported through [Callback] to
 * [com.android.quickstep.views.RecentsView], which owns the page model and the shell calls.
 */
class DeskStripView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    /**
     * Receives the interactions of the strip. Implemented by
     * [com.android.quickstep.views.RecentsView].
     */
    interface Callback {
        /** The user wants [deskId] to be displayed in the centre of overview. */
        fun onDeskSelected(deskId: Int)

        /** The user wants to switch to the fullscreen window [taskId]. */
        fun onFullscreenSelected(taskId: Int)

        /** The user wants [deskId] to be removed. */
        fun onDeskCloseRequested(deskId: Int)

        /** The user wants the fullscreen window [taskId] to be closed. */
        fun onFullscreenCloseRequested(taskId: Int)

        /** The user wants a new desk. */
        fun onCreateDeskRequested()

        /** A window was dropped on the thumbnail of [deskId]. */
        fun onTaskDroppedOnDesk(taskId: Int, deskId: Int)
    }

    var callback: Callback? = null

    private val scrollView =
        HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            isFillViewport = true
            clipChildren = false
            clipToPadding = false
        }

    private val row =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }

    private val cards = LinkedHashMap<Int, DeskCardView>()

    private val addCard =
        AddDeskCardView(context).apply {
            contentDescription = context.getString(R.string.desk_card_add_content_description)
            onAddRequested = {  callback?.onCreateDeskRequested() }
        }

    private var currentItemKey = DeskCardView.INVALID_DESK_ID
    private var canRemoveDesks = true
    private var topInset = 0
    private var hasSubmitted = false

    /** Last submitted model; lets interactions update one miniature before the shell answers. */
    private var model: List<DeskCardInfo> = emptyList()

    private var dropTargetDeskId = DeskCardView.INVALID_DESK_ID
    private var isDropMode = false

    private val separatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SEPARATOR_COLOR }

    /** Measured height of the separator line, in pixels. */
    private var separatorHeight = 1f

    private val cardStyle: DeskCardStyle by lazy { buildStyle() }

    init {
        setWillNotDraw(false)
        addView(scrollView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        scrollView.addView(
            row,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        visibility = GONE
    }

    /**
     * Replaces the strip content.
     *
     * @param items desks and fullscreen windows, in the order they should be shown
     * @param currentItemKey [DeskCardInfo.getItemKey] of the card rendered in the centre of overview
     * @param canCreateDesk whether the shell allows creating another desk
     * @param canRemoveDesks false when the last remaining desk must be kept
     */
    fun submit(
        items: List<DeskCardInfo>,
        currentItemKey: Int,
        canCreateDesk: Boolean,
        canRemoveDesks: Boolean,
    ) {
        val style = cardStyle
        val animate = hasSubmitted
        val firstSubmit = !hasSubmitted
        val selectionChanged = this.currentItemKey != currentItemKey
        this.currentItemKey = currentItemKey
        this.canRemoveDesks = canRemoveDesks
        model = items

        // Drop cards that are gone.
        val iterator = cards.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (items.none { it.itemKey == entry.key }) {
                row.removeView(entry.value)
                entry.value.release()
                iterator.remove()
            }
        }

        // Bind (and create) the cards, keeping them in the requested order.
        items.forEachIndexed { index, item ->
            val card =
                cards[item.itemKey]
                    ?: DeskCardView(context)
                        .also { newCard ->
                            newCard.onSelected = { card ->
                                if (card.isFullscreenCard) {
                                    callback?.onFullscreenSelected(card.fullscreenTaskId)
                                } else {
                                    callback?.onDeskSelected(card.deskId)
                                }
                            }
                            newCard.onCloseRequested = { card ->
                                if (card.isFullscreenCard) {
                                    callback?.onFullscreenCloseRequested(card.fullscreenTaskId)
                                } else {
                                    callback?.onDeskCloseRequested(card.deskId)
                                }
                            }
                            cards[item.itemKey] = newCard
                            newCard.layoutParams = layoutParamsFor(style)
                            newCard.alpha = 0f
                            row.addView(newCard, index.coerceAtMost(row.childCount))
                            newCard.animate().alpha(1f).setDuration(FADE_IN_DURATION).start()
                        }
            if (row.indexOfChild(card) != index) {
                row.removeView(card)
                row.addView(card, index.coerceAtMost(row.childCount))
            }
            card.layoutParams = layoutParamsFor(style)
            card.bind(
                info = item,
                style = style,
                isCurrentDesk = item.itemKey == currentItemKey,
                canRemove = item.isFullscreenWindow || canRemoveDesks,
                animateSelection = animate && selectionChanged,
            )
        }

        // The "+" card always sits last.
        row.removeView(addCard)
        row.addView(addCard)
        addCard.layoutParams = addCardParams(style)
        addCard.isEnabled = canCreateDesk
        addCard.visibility = if (canCreateDesk) VISIBLE else GONE
        addCard.update(style)

        row.setPadding(style.gap, 0, style.gap, 0)
        hasSubmitted = true
        requestLayout()
        if (selectionChanged || firstSubmit) {
            post { scrollCurrentIntoView(animate) }
        }
    }

    /** True when the strip has something to show. */
    fun hasContent(): Boolean = cards.isNotEmpty()

    /**
     * Optimistically moves the selection ring, used when the user taps a thumbnail so the strip
     * reacts before the page settles.
     */
    fun setSelectedDesk(itemKey: Int) {
        if (currentItemKey == itemKey) return
        currentItemKey = itemKey
        cards.forEach { (key, card) -> card.setSelected(key == itemKey) }
        scrollCurrentIntoView(animate = true)
    }

    /**
     * Moves the window [taskId] from [fromDeskId] to [toDeskId] in the miniatures, so the strip
     * reflects the drop immediately. The next [submit] replaces this with the shell's state.
     */
    fun moveWindowLocally(taskId: Int, fromDeskId: Int, toDeskId: Int) {
        val from = model.firstOrNull { it.deskId == fromDeskId } ?: return
        val to = model.firstOrNull { it.deskId == toDeskId } ?: return
        val window = from.windows.firstOrNull { it.taskId == taskId } ?: return
        val newFrom = from.withWindows(from.windows.filterNot { it.taskId == taskId })
        val newTo = to.withWindows(to.windows + window)
        model = model.map { info ->
            when (info.deskId) {
                fromDeskId -> newFrom
                toDeskId -> newTo
                else -> info
            }
        }
        val style = cardStyle
        model.forEach { info ->
            cards[info.itemKey]?.bind(
                info = info,
                style = style,
                isCurrentDesk = info.itemKey == currentItemKey,
                canRemove = info.isFullscreenWindow || canRemoveDesks,
                animateSelection = false,
            )
        }
    }

    /**
     * Removes the window [taskId] from the miniature of whichever desk holds it, used right after
     * the user closed that window in overview. The next [submit] replaces this with the shell's
     * state.
     */
    fun removeWindowLocally(taskId: Int) {
        var changed = false
        val updated =
            model.map { info ->
                if (info.windows.none { it.taskId == taskId }) {
                    info
                } else {
                    changed = true
                    info.withWindows(info.windows.filterNot { it.taskId == taskId })
                }
            }
        if (!changed) return
        model = updated
        val style = cardStyle
        updated.forEach { info ->
            cards[info.itemKey]?.bind(
                info = info,
                style = style,
                isCurrentDesk = info.itemKey == currentItemKey,
                canRemove = info.isFullscreenWindow || canRemoveDesks,
                animateSelection = false,
            )
        }
    }

    /**
     * Reveals or hides the strip. Driven by the overview content alpha so the strip fades in and
     * out with the rest of overview, and slides a little while doing so.
     */
    fun setRevealProgress(progress: Float) {
        val bounded = progress.coerceIn(0f, 1f)
        alpha = bounded
        translationY = (1f - bounded) * -resources.displayMetrics.density * REVEAL_OFFSET_DP
        visibility = if (bounded > 0f) VISIBLE else GONE
    }

    /** Extra space reserved above the cards, normally the status bar. */
    fun setTopInset(inset: Int) {
        if (topInset == inset) return
        topInset = inset
        requestLayout()
    }

    /**
     * Attaches a freshly loaded window snapshot to whichever desk holds [taskId]. Only the
     * minature of that window changes, the rest of the strip is left untouched.
     */
    fun updateWindowThumbnail(taskId: Int, thumbnail: Bitmap) {
        var changed = false
        val updated =
            model.map { info ->
                val next = info.withWindowThumbnail(taskId, thumbnail)
                if (next !== info) changed = true
                next
            }
        if (!changed) return
        model = updated
        val style = cardStyle
        updated.forEach { info ->
            cards[info.itemKey]?.bind(
                info = info,
                style = style,
                isCurrentDesk = info.itemKey == currentItemKey,
                canRemove = info.isFullscreenWindow || canRemoveDesks,
                animateSelection = false,
            )
        }
    }

    /** Marks [deskId] as the card a dragged window would be dropped on. */
    private fun setDropTarget(deskId: Int) {
        if (dropTargetDeskId == deskId) return
        dropTargetDeskId = deskId
        cards.forEach { (cardDeskId, card) -> card.setDropTarget(cardDeskId == deskId) }
    }

    private fun setDropMode(active: Boolean) {
        if (isDropMode == active) return
        isDropMode = active
        if (!active) {
            setDropTarget(DeskCardView.INVALID_DESK_ID)
        }
    }

    private fun layoutParamsFor(style: DeskCardStyle) =
        LinearLayout.LayoutParams(style.width, style.height).apply {
            marginStart = style.gap / 2
            marginEnd = style.gap / 2
        }

    private fun addCardParams(style: DeskCardStyle) = layoutParamsFor(style)

    private fun scrollCurrentIntoView(animate: Boolean) {
        val card = cards[currentItemKey] ?: return
        if (scrollView.width == 0 || row.width == 0) {
            post { scrollCurrentIntoView(animate = false) }
            return
        }
        val target = (card.left + card.right) / 2 - scrollView.width / 2
        val maxScroll = max(row.width - scrollView.width, 0)
        val clamped = target.coerceIn(0, maxScroll)
        if (animate) {
            scrollView.smoothScrollTo(clamped, 0)
        } else {
            scrollView.scrollTo(clamped, 0)
        }
    }

    // region window drag from overview

    /** Called when a window starts being dragged out of a desk in overview. */
    fun beginExternalWindowDrag() {
        setDropMode(true)
    }

    /**
     * Updates the drop target for a pointer at the given screen coordinates.
     *
     * @return the desk the pointer is over, or [DeskCardView.INVALID_DESK_ID].
     */
    fun updateExternalWindowDrag(screenX: Float, screenY: Float): Int {
        val location = IntArray(2)
        getLocationOnScreen(location)
        val x = screenX - location[0]
        val y = screenY - location[1]
        val inside = x >= 0f && y >= 0f && x <= width && y <= height
        // A fullscreen window card is not a desk: windows can neither be moved into nor out of it,
        // so it never becomes a drop target.
        val card = if (inside) findCardAt(x, y)?.takeUnless { it.isFullscreenCard } else null
        setDropTarget(card?.deskId ?: DeskCardView.INVALID_DESK_ID)
        if (card != null) {
            autoScrollForDrag(x.toInt())
        }
        return card?.deskId ?: DeskCardView.INVALID_DESK_ID
    }

    /** Ends the drag started with [beginExternalWindowDrag]. */
    fun endExternalWindowDrag() {
        setDropMode(false)
    }

    private fun autoScrollForDrag(x: Int) {
        val edge = dp(DRAG_SCROLL_EDGE_DP)
        when {
            x < edge -> scrollView.scrollBy(-dp(DRAG_SCROLL_STEP_DP), 0)
            x > width - edge -> scrollView.scrollBy(dp(DRAG_SCROLL_STEP_DP), 0)
        }
    }

    private fun findCardAt(x: Float, y: Float): DeskCardView? {
        val stripLocation = IntArray(2)
        getLocationInWindow(stripLocation)
        val windowX = stripLocation[0] + x.toInt()
        val windowY = stripLocation[1] + y.toInt()
        val location = IntArray(2)
        for (card in cards.values) {
            card.getLocationInWindow(location)
            if (windowX >= location[0] && windowX < location[0] + card.width &&
                windowY >= location[1] && windowY < location[1] + card.height
            ) {
                return card
            }
        }
        return null
    }

    // endregion

    // region layout and drawing

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val style = cardStyle
        val contentHeight = style.height + style.verticalPadding * 2
        scrollView.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(contentHeight, MeasureSpec.EXACTLY),
        )
        setMeasuredDimension(width, contentHeight + topInset)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val contentHeight = scrollView.measuredHeight
        scrollView.layout(0, topInset, right - left, topInset + contentHeight)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        separatorHeight = dpf(SEPARATOR_HEIGHT_DP).coerceAtLeast(1f)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        // Full width separator between the desk strip and the stage below it.
        canvas.drawRect(
            0f,
            height - separatorHeight,
            width.toFloat(),
            height.toFloat(),
            separatorPaint,
        )
    }

    // endregion

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
            val horizontal = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
            if (horizontal != 0f) {
                scrollView.scrollBy((-horizontal * dp(SCROLL_STEP_DP)).toInt(), 0)
                return true
            }
            if (event.isFromSource(InputDevice.SOURCE_MOUSE)) {
                val vertical = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                if (vertical != 0f) {
                    scrollView.scrollBy((-vertical * dp(SCROLL_STEP_DP)).toInt(), 0)
                    return true
                }
            }
        }
        return super.onGenericMotionEvent(event)
    }

    private fun buildStyle() = DeskCardStyle(
        width = resources.getDimensionPixelSize(R.dimen.desk_strip_card_width),
        height = resources.getDimensionPixelSize(R.dimen.desk_strip_card_height),
        gap = resources.getDimensionPixelSize(R.dimen.desk_strip_card_gap),
        cornerRadius = resources.getDimensionPixelSize(R.dimen.desk_strip_card_corner).toFloat(),
        labelTextSize = resources.getDimensionPixelSize(R.dimen.desk_strip_label_size).toFloat(),
        horizontalPadding = resources.getDimensionPixelSize(R.dimen.desk_strip_padding),
        verticalPadding = resources.getDimensionPixelSize(R.dimen.desk_strip_padding),
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun dpf(value: Float): Float = value * resources.displayMetrics.density

    companion object {
        private const val FADE_IN_DURATION = 180L
        private const val REVEAL_OFFSET_DP = 10f
        private const val DRAG_SCROLL_EDGE_DP = 48
        private const val DRAG_SCROLL_STEP_DP = 14
        private const val SCROLL_STEP_DP = 60

        /** Height of the separator line drawn at the bottom of the strip. */
        private const val SEPARATOR_HEIGHT_DP = 1f
        private const val SEPARATOR_COLOR = 0x4DFFFFFF
    }
}

/**
 * The trailing "+" card of [DeskStripView]. Drawn by hand so it matches the size and corner radius
 * of the desk cards without inflating a layout.
 */
private class AddDeskCardView(context: Context) : View(context) {

    var onAddRequested: (() -> Unit)? = null

    private var style = DeskCardStyle(0, 0, 0, 0f, 0f, 0, 0)
    private var hovered = false

    private val bounds = RectF()

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFFFFFFF.toInt()
        pathEffect = DashPathEffect(floatArrayOf(6f, 5f), 0f)
    }
    private val plusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = 0xFFFFFFFF.toInt()
    }
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }

    init {
        isClickable = true
        isFocusable = true
    }

    fun update(style: DeskCardStyle) {
        this.style = style
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val radius = style.cornerRadius
        val inset = dp(1).toFloat()
        bounds.set(inset, inset, width - inset, height - inset)
        backgroundPaint.alpha = if (hovered) 0x2E else 0x14
        canvas.drawRoundRect(bounds, radius, radius, backgroundPaint)

        borderPaint.strokeWidth = dp(1).toFloat()
        borderPaint.alpha = if (hovered) 0xB3 else 0x66
        canvas.drawRoundRect(bounds, radius, radius, borderPaint)

        val size = min(width, height) * 0.2f
        val cx = width / 2f
        val cy = height / 2f
        plusPaint.strokeWidth = dp(2).toFloat()
        plusPaint.alpha = if (hovered) 0xFF else 0xB3
        canvas.drawLine(cx - size, cy, cx + size, cy, plusPaint)
        canvas.drawLine(cx, cy - size, cx, cy + size, plusPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_UP -> {
                if (isEnabled) {
                    playSoundEffect(SoundEffectConstants.CLICK)
                    performClick()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> return true
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        onAddRequested?.invoke()
        return true
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        val hover = event.actionMasked != MotionEvent.ACTION_HOVER_EXIT
        if (hover != hovered) {
            hovered = hover
            invalidate()
        }
        return true
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.35f
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
