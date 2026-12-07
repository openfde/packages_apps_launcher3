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

package com.android.quickstep.views.customrecents

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import com.android.launcher3.R
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Single-desktop stage below the top strip (matching virt4 `#stage-wrap`).
 *
 * Responsibilities:
 * - Never renders adjacent left/right RecentsViews — only the single currently selected desk or
 *   centered fullscreen app.
 * - Plays crisp left/right slide-in snapshot transitions when switching cards, then reveals the
 *   live WM Shell surfaces cleanly once settled.
 * - Handles click-anywhere-to-enter the selected desk / fullscreen app.
 * - Handles dragging a freeform desk window (with a screenshot ghost) onto another desk card in the
 *   top strip. Fullscreen apps are never draggable (per spec).
 */
class CustomDeskStageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    interface Callback {
        /** User tapped anywhere on the stage without dragging -> enter the selected item. */
        fun onStageCommitClicked()

        /** User tapped a minimized window card -> enter the desk and unminimize [taskId]. */
        fun onMinimizedWindowClicked(taskId: Int)

        /** User clicked the top-right close button on stage window [taskId]. */
        fun onWindowCloseClicked(taskId: Int)

        /** User began dragging freeform window [taskId] -> hide its live surface/hole. */
        fun onWindowDragStarted(taskId: Int, startRect: Rect, thumbnail: Bitmap?)

        /** Drag pointer moved in screen coordinates -> update ghost & strip highlight. */
        fun onWindowDragMoved(rawX: Float, rawY: Float)

        /** Drag released -> drop onto target desk or cancel back to source desk. */
        fun onWindowDragEnded(taskId: Int, rawX: Float, rawY: Float)

        /** Slide transition finished -> open live cutouts for the newly settled item. */
        fun onSlideTransitionFinished()
    }

    var callback: Callback? = null

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var currentItem: OverviewItemInfo? = null
    private var currentSlots: List<WindowPresentationSlot> = emptyList()
    private var thumbnails: Map<Int, Bitmap> = emptyMap()
    private var displayWidth: Int = 1920
    private var displayHeight: Int = 1080
    private var stageRect: Rect = Rect()
    private var hoveredTaskId: Int = -1
    private var lastHoveredTaskId: Int = -1
    private var lastHoverExitTimeMs: Long = 0L
    private var closeHoveredTaskId: Int = -1
    private var pressedCloseTaskId: Int = -1
    private val closeRadiusPx = 14f * density
    private val closeInsetPx = 18f * density

    // Left/right slide-in transition state (draws snapshot proxies while underlying live surfaces swap).
    private var slideAnimator: ValueAnimator? = null
    private var slideProgress: Float = 1f
    private var slideDirection: Int = 0
    private var outgoingItem: OverviewItemInfo? = null
    private var outgoingSlots: List<WindowPresentationSlot> = emptyList()

    // Pointer tracking for tap-to-enter vs freeform-window drag.
    private var downRawX: Float = 0f
    private var downRawY: Float = 0f
    private var candidateDragSlot: WindowPresentationSlot? = null
    private var activeDraggingTaskId: Int = -1

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fallbackWinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(245, 246, 248)
    }
    private val fallbackBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(232, 235, 240)
    }
    private val winOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = Color.argb(65, 255, 255, 255)
    }
    private val hoverOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = Color.argb(220, 255, 255, 255)
    }
    private val emptyHintPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(165, 255, 255, 255)
        textSize = 15f * density
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        setShadowLayer(4f * density, 0f, 1f * density, Color.argb(130, 0, 0, 0))
    }
    private val minimizedBadgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(195, 18, 24, 36)
    }
    private val minimizedBadgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.argb(75, 255, 255, 255)
    }
    private val minimizedBadgeIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 255, 255, 255)
        strokeWidth = 1.6f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val minimizedBadgeTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11.5f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val fallbackTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(60, 68, 82)
        textSize = 13f * density
        textAlign = Paint.Align.CENTER
    }
    private val minimizedScrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(28, 12, 18, 28)
    }
    private val closeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(215, 36, 42, 52)
    }
    private val closeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.argb(95, 255, 255, 255)
    }
    private val closeCrossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 1.8f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val badgeRectTmp = RectF()

    val isSlideAnimating: Boolean
        get() = slideAnimator?.isRunning == true

    fun setStageGeometry(stage: Rect, displayW: Int, displayH: Int) {
        stageRect = Rect(stage)
        displayWidth = displayW.coerceAtLeast(1)
        displayHeight = displayH.coerceAtLeast(1)
        invalidate()
    }

    fun updateThumbnails(thumbMap: Map<Int, Bitmap>) {
        thumbnails = thumbMap
        if (isSlideAnimating) {
            invalidate()
        }
    }

    /** Immediately binds [item] and its resolved [slots] without slide animation. */
    fun bindImmediate(item: OverviewItemInfo?, slots: List<WindowPresentationSlot>) {
        cancelSlideAnimation()
        outgoingItem = null
        outgoingSlots = emptyList()
        currentItem = item
        currentSlots = slots
        slideProgress = 1f
        slideDirection = 0
        hoveredTaskId = -1
        lastHoveredTaskId = -1
        closeHoveredTaskId = -1
        pressedCloseTaskId = -1
        invalidate()
    }

    /**
     * Plays a left/right slide-in transition from the currently shown item to [nextItem].
     *
     * @param direction `+1` when switching to a card on the right (incoming slides in from right),
     *   `-1` when switching to a card on the left (incoming slides in from left).
     */
    fun animateToItem(
        nextItem: OverviewItemInfo?,
        nextSlots: List<WindowPresentationSlot>,
        direction: Int,
    ) {
        cancelSlideAnimation()
        outgoingItem = currentItem
        outgoingSlots = currentSlots
        currentItem = nextItem
        currentSlots = nextSlots
        hoveredTaskId = -1
        lastHoveredTaskId = -1
        closeHoveredTaskId = -1
        pressedCloseTaskId = -1
        slideDirection = if (direction >= 0) 1 else -1
        slideProgress = 0f

        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SLIDE_DURATION_MS
            interpolator = SLIDE_INTERPOLATOR
            addUpdateListener {
                slideProgress = it.animatedValue as Float
                invalidate()
            }
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (slideAnimator === animation) {
                            slideAnimator = null
                            outgoingItem = null
                            outgoingSlots = emptyList()
                            slideProgress = 1f
                            slideDirection = 0
                            invalidate()
                            callback?.onSlideTransitionFinished()
                        }
                    }
                }
            )
        }
        slideAnimator = anim
        anim.start()
        invalidate()
    }

    fun cancelSlideAnimation() {
        slideAnimator?.cancel()
        slideAnimator = null
    }

    fun resetDragState() {
        candidateDragSlot = null
        activeDraggingTaskId = -1
        pressedCloseTaskId = -1
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        val item = currentItem
        if (item == null || isSlideAnimating || activeDraggingTaskId >= 0) {
            if (hoveredTaskId != -1 || closeHoveredTaskId != -1) {
                hoveredTaskId = -1
                closeHoveredTaskId = -1
                invalidate()
            }
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                val hit = hitTestWindow(event.x, event.y)
                val nextId = hit?.window?.taskId ?: -1
                val nextCloseHover =
                    if (hit != null && isInsideCloseButton(hit, event.x, event.y, slopMultiplier = 1.15f)) {
                        nextId
                    } else {
                        -1
                    }
                if (hoveredTaskId != nextId || closeHoveredTaskId != nextCloseHover) {
                    hoveredTaskId = nextId
                    closeHoveredTaskId = nextCloseHover
                    invalidate()
                }
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                if (hoveredTaskId != -1 || closeHoveredTaskId != -1) {
                    // Android dispatches ACTION_HOVER_EXIT immediately before ACTION_DOWN on a
                    // mouse click; remember the hovered window briefly so ACTION_DOWN hits ×.
                    lastHoveredTaskId = hoveredTaskId
                    lastHoverExitTimeMs = event.eventTime
                    hoveredTaskId = -1
                    closeHoveredTaskId = -1
                    invalidate()
                }
            }
        }
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val item = currentItem ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downRawX = event.rawX
                downRawY = event.rawY
                activeDraggingTaskId = -1
                pressedCloseTaskId = -1
                if (!isSlideAnimating) {
                    val effectiveHoverId =
                        when {
                            hoveredTaskId >= 0 -> hoveredTaskId
                            lastHoveredTaskId >= 0 && (event.eventTime - lastHoverExitTimeMs) <= 300L ->
                                lastHoveredTaskId
                            event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE ->
                                hitTestWindow(event.x, event.y)?.window?.taskId ?: -1
                            else -> -1
                        }
                    if (effectiveHoverId >= 0) {
                        val hoveredSlot = currentSlots.firstOrNull { it.window.taskId == effectiveHoverId }
                        if (hoveredSlot != null && isInsideCloseButton(hoveredSlot, event.x, event.y, slopMultiplier = 1.4f)) {
                            pressedCloseTaskId = effectiveHoverId
                            candidateDragSlot = null
                            invalidate()
                            return true
                        }
                    }
                }
                // Fullscreen apps are never draggable; freeform desk windows can be dragged.
                candidateDragSlot =
                    if (!item.isFullscreen && !isSlideAnimating) {
                        hitTestWindow(event.x, event.y)
                    } else {
                        null
                    }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (pressedCloseTaskId >= 0) {
                    return true
                }
                val candidate = candidateDragSlot
                if (activeDraggingTaskId < 0 && candidate != null) {
                    val dist = hypot((event.rawX - downRawX).toDouble(), (event.rawY - downRawY).toDouble())
                    if (dist >= touchSlop) {
                        activeDraggingTaskId = candidate.window.taskId
                        hoveredTaskId = -1
                        closeHoveredTaskId = -1
                        val thumb = thumbnails[activeDraggingTaskId] ?: candidate.window.thumbnail
                        callback?.onWindowDragStarted(
                            activeDraggingTaskId,
                            Rect(candidate.localRect),
                            thumb,
                        )
                        callback?.onWindowDragMoved(event.rawX, event.rawY)
                        invalidate()
                    }
                } else if (activeDraggingTaskId >= 0) {
                    callback?.onWindowDragMoved(event.rawX, event.rawY)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val pressedClose = pressedCloseTaskId
                pressedCloseTaskId = -1
                if (pressedClose >= 0) {
                    val slot = currentSlots.firstOrNull { it.window.taskId == pressedClose }
                    if (slot != null && isInsideCloseButton(slot, event.x, event.y, slopMultiplier = 1.5f)) {
                        hoveredTaskId = -1
                        closeHoveredTaskId = -1
                        callback?.onWindowCloseClicked(pressedClose)
                    }
                    invalidate()
                    return true
                }
                val draggingId = activeDraggingTaskId
                candidateDragSlot = null
                activeDraggingTaskId = -1
                if (draggingId >= 0) {
                    callback?.onWindowDragEnded(draggingId, event.rawX, event.rawY)
                } else if (!isSlideAnimating) {
                    val tappedSlot = hitTestWindow(event.x, event.y)
                    if (!item.isFullscreen && tappedSlot != null && tappedSlot.window.isMinimized) {
                        callback?.onMinimizedWindowClicked(tappedSlot.window.taskId)
                    } else {
                        // Clicking anywhere else on the stage enters the selected desk / fullscreen app.
                        callback?.onStageCommitClicked()
                    }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                pressedCloseTaskId = -1
                val draggingId = activeDraggingTaskId
                candidateDragSlot = null
                activeDraggingTaskId = -1
                if (draggingId >= 0) {
                    callback?.onWindowDragEnded(draggingId, -1f, -1f)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun isCloseButtonVisibleFor(slot: WindowPresentationSlot): Boolean =
        slot.localRectF.width() >= 56f * density && slot.localRectF.height() >= 48f * density

    private fun closeButtonCenterX(slot: WindowPresentationSlot): Float =
        slot.localRectF.right - closeInsetPx

    private fun closeButtonCenterY(slot: WindowPresentationSlot): Float =
        slot.localRectF.top + closeInsetPx

    private fun isInsideCloseButton(
        slot: WindowPresentationSlot,
        x: Float,
        y: Float,
        slopMultiplier: Float,
    ): Boolean {
        if (!isCloseButtonVisibleFor(slot)) return false
        val dx = x - closeButtonCenterX(slot)
        val dy = y - closeButtonCenterY(slot)
        val r = closeRadiusPx * slopMultiplier
        return dx * dx + dy * dy <= r * r
    }

    /** Slots are ordered front-to-back, so the first matching slot is the topmost window. */
    private fun hitTestWindow(x: Float, y: Float): WindowPresentationSlot? {
        for (slot in currentSlots) {
            if (slot.localRectF.contains(x, y)) {
                return slot
            }
        }
        return null
    }

    override fun onDraw(canvas: Canvas) {
        if (stageRect.isEmpty) return

        // During left/right switch transition: draw sliding snapshot proxies so the underlying
        // live desk/fullscreen swap happens cleanly behind the opaque blurred wallpaper.
        if (isSlideAnimating && slideDirection != 0) {
            val travel = max(stageRect.width() * 0.42f, 240f * density)
            val outOffset = -slideDirection * travel * slideProgress
            val outAlpha = ((1f - slideProgress) * 255f).toInt().coerceIn(0, 255)
            val inOffset = slideDirection * travel * (1f - slideProgress)
            val inAlpha = (slideProgress * 255f).toInt().coerceIn(0, 255)

            outgoingItem?.let { out ->
                drawSnapshotLayer(canvas, out, outgoingSlots, outOffset, outAlpha)
            }
            currentItem?.let { inc ->
                drawSnapshotLayer(canvas, inc, currentSlots, inOffset, inAlpha)
            }
            return
        }

        // Settled state: live windows shine through the backdrop cutouts underneath!
        val item = currentItem ?: return
        if (currentSlots.isEmpty()) {
            if (!item.isFullscreen) {
                val hint = resources.getString(R.string.desk_empty_hint)
                val cx = stageRect.exactCenterX()
                val cy = stageRect.exactCenterY() - (emptyHintPaint.ascent() + emptyHintPaint.descent()) / 2f
                canvas.drawText(hint, cx, cy, emptyHintPaint)
            }
            return
        }

        // Draw crisp borders around live window holes, and render snapshot + badge directly for
        // minimized windows (which are stopped in MinimizedDesk and have no live cutout hole).
        val corner =
            if (item.isFullscreen) {
                CustomRecentsConfig.getFullscreenCornerRadiusPx(context)
            } else {
                CustomRecentsConfig.getFreeformCornerRadiusPx(context)
            }
        for (i in currentSlots.size - 1 downTo 0) {
            val slot = currentSlots[i]
            if (slot.window.taskId == activeDraggingTaskId) continue
            if (slot.window.isMinimized) {
                drawWindowSnapshotCard(canvas, slot, corner, alphaInt = 255)
                drawMinimizedBadge(canvas, slot.localRectF, alphaInt = 255)
            }
            val showClose =
                (slot.window.taskId == hoveredTaskId || slot.window.taskId == pressedCloseTaskId) &&
                    isCloseButtonVisibleFor(slot)
            val paint =
                if (slot.window.taskId == hoveredTaskId || slot.window.taskId == pressedCloseTaskId) {
                    hoverOutlinePaint
                } else {
                    winOutlinePaint
                }
            canvas.drawRoundRect(slot.localRectF, corner, corner, paint)
            if (showClose) {
                drawWindowCloseButton(canvas, slot)
            }
        }
    }

    private fun drawWindowCloseButton(canvas: Canvas, slot: WindowPresentationSlot) {
        val cx = closeButtonCenterX(slot)
        val cy = closeButtonCenterY(slot)
        val isRed =
            closeHoveredTaskId == slot.window.taskId || pressedCloseTaskId == slot.window.taskId
        closeBgPaint.color =
            if (isRed) Color.rgb(235, 78, 72) else Color.argb(215, 36, 42, 52)
        canvas.drawCircle(cx, cy, closeRadiusPx, closeBgPaint)
        if (!isRed) {
            canvas.drawCircle(cx, cy, closeRadiusPx, closeBorderPaint)
        }
        val d = 4.8f * density
        canvas.drawLine(cx - d, cy - d, cx + d, cy + d, closeCrossPaint)
        canvas.drawLine(cx + d, cy - d, cx - d, cy + d, closeCrossPaint)
    }

    private fun drawWindowSnapshotCard(
        canvas: Canvas,
        slot: WindowPresentationSlot,
        corner: Float,
        alphaInt: Int,
    ) {
        val rect = slot.localRectF
        val thumb = thumbnails[slot.window.taskId] ?: slot.window.thumbnail
        val sc = canvas.save()
        val clip = Path().apply { addRoundRect(rect, corner, corner, Path.Direction.CW) }
        canvas.clipPath(clip)
        bitmapPaint.alpha = alphaInt
        fallbackWinPaint.alpha = alphaInt
        fallbackBarPaint.alpha = alphaInt
        if (thumb != null && !thumb.isRecycled) {
            canvas.drawBitmap(thumb, null, rect, bitmapPaint)
        } else {
            canvas.drawRect(rect, fallbackWinPaint)
            val barH = min(24f * density, rect.height() * 0.14f)
            canvas.drawRect(rect.left, rect.top, rect.right, rect.top + barH, fallbackBarPaint)
            if (slot.window.title.isNotBlank()) {
                fallbackTitlePaint.alpha = alphaInt
                val cy = rect.centerY() - (fallbackTitlePaint.ascent() + fallbackTitlePaint.descent()) / 2f
                canvas.drawText(slot.window.title, rect.centerX(), cy, fallbackTitlePaint)
            }
        }
        if (slot.window.isMinimized) {
            minimizedScrimPaint.alpha = (28 * alphaInt / 255).coerceIn(0, 255)
            canvas.drawRect(rect, minimizedScrimPaint)
        }
        canvas.restoreToCount(sc)
        bitmapPaint.alpha = 255
        fallbackWinPaint.alpha = 255
        fallbackBarPaint.alpha = 255
    }

    private fun drawMinimizedBadge(canvas: Canvas, rect: RectF, alphaInt: Int) {
        if (alphaInt <= 2 || rect.width() < 64f * density || rect.height() < 48f * density) return
        val badgeText = resources.getString(R.string.desk_window_minimized_badge)
        val padH = 9f * density
        val padV = 4.5f * density
        val iconW = 8f * density
        val iconGap = 5f * density
        val textW = minimizedBadgeTextPaint.measureText(badgeText)
        val fm = minimizedBadgeTextPaint.fontMetrics
        val badgeH = (fm.descent - fm.ascent) + padV * 2f
        val badgeW = padH * 2f + iconW + iconGap + textW
        val margin = 10f * density
        val left = rect.left + margin
        val bottom = rect.bottom - margin
        if (left + badgeW > rect.right - margin * 0.5f) return

        badgeRectTmp.set(left, bottom - badgeH, left + badgeW, bottom)
        val r = badgeH * 0.5f
        minimizedBadgeBgPaint.alpha = (195 * alphaInt / 255).coerceIn(0, 255)
        minimizedBadgeBorderPaint.alpha = (75 * alphaInt / 255).coerceIn(0, 255)
        minimizedBadgeIconPaint.alpha = (235 * alphaInt / 255).coerceIn(0, 255)
        minimizedBadgeTextPaint.alpha = alphaInt

        canvas.drawRoundRect(badgeRectTmp, r, r, minimizedBadgeBgPaint)
        canvas.drawRoundRect(badgeRectTmp, r, r, minimizedBadgeBorderPaint)

        // Small horizontal minimize dash icon on the left inside the pill.
        val iconLeft = badgeRectTmp.left + padH
        val iconY = badgeRectTmp.centerY() + 1.5f * density
        canvas.drawLine(iconLeft, iconY, iconLeft + iconW, iconY, minimizedBadgeIconPaint)

        val textX = iconLeft + iconW + iconGap
        val textY = badgeRectTmp.top + padV - fm.ascent
        canvas.drawText(badgeText, textX, textY, minimizedBadgeTextPaint)
    }

    private fun drawSnapshotLayer(
        canvas: Canvas,
        item: OverviewItemInfo,
        slots: List<WindowPresentationSlot>,
        offsetX: Float,
        alphaInt: Int,
    ) {
        if (alphaInt <= 2) return
        val saveCount = canvas.save()
        canvas.translate(offsetX, 0f)
        if (slots.isEmpty()) {
            if (!item.isFullscreen) {
                emptyHintPaint.alpha = (alphaInt * 0.65f).toInt()
                val hint = resources.getString(R.string.desk_empty_hint)
                val cx = stageRect.exactCenterX()
                val cy = stageRect.exactCenterY() - (emptyHintPaint.ascent() + emptyHintPaint.descent()) / 2f
                canvas.drawText(hint, cx, cy, emptyHintPaint)
                emptyHintPaint.alpha = 165
            }
            canvas.restoreToCount(saveCount)
            return
        }
        val corner =
            if (item.isFullscreen) {
                CustomRecentsConfig.getFullscreenCornerRadiusPx(context)
            } else {
                CustomRecentsConfig.getFreeformCornerRadiusPx(context)
            }
        winOutlinePaint.alpha = (alphaInt * 0.35f).toInt()

        // Draw back-to-front so topmost window stays on top.
        for (i in slots.size - 1 downTo 0) {
            val slot = slots[i]
            drawWindowSnapshotCard(canvas, slot, corner, alphaInt)
            if (slot.window.isMinimized) {
                drawMinimizedBadge(canvas, slot.localRectF, alphaInt)
            }
            canvas.drawRoundRect(slot.localRectF, corner, corner, winOutlinePaint)
        }
        winOutlinePaint.alpha = 65
        canvas.restoreToCount(saveCount)
    }

    companion object {
        private const val SLIDE_DURATION_MS = 230L
        private val SLIDE_INTERPOLATOR = PathInterpolator(0.2f, 0f, 0f, 1f)
    }
}
