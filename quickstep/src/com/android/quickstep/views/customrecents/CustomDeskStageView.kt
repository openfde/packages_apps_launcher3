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
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        val item = currentItem
        if (item == null || item.isFullscreen || isSlideAnimating) {
            if (hoveredTaskId != -1) {
                hoveredTaskId = -1
                invalidate()
            }
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                val hit = hitTestWindow(event.x, event.y)
                val nextId = hit?.window?.taskId ?: -1
                if (hoveredTaskId != nextId) {
                    hoveredTaskId = nextId
                    invalidate()
                }
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                if (hoveredTaskId != -1) {
                    hoveredTaskId = -1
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
                val candidate = candidateDragSlot
                if (activeDraggingTaskId < 0 && candidate != null) {
                    val dist = hypot((event.rawX - downRawX).toDouble(), (event.rawY - downRawY).toDouble())
                    if (dist >= touchSlop) {
                        activeDraggingTaskId = candidate.window.taskId
                        hoveredTaskId = -1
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
                val draggingId = activeDraggingTaskId
                candidateDragSlot = null
                activeDraggingTaskId = -1
                if (draggingId >= 0) {
                    callback?.onWindowDragEnded(draggingId, event.rawX, event.rawY)
                } else if (!isSlideAnimating) {
                    // Clicking anywhere on the stage enters the selected desk / fullscreen app.
                    callback?.onStageCommitClicked()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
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

        // Draw crisp subtle borders around live window holes (hover highlights draggable windows).
        val corner =
            if (item.isFullscreen) {
                CustomRecentsConfig.getFullscreenCornerRadiusPx(context)
            } else {
                CustomRecentsConfig.getFreeformCornerRadiusPx(context)
            }
        for (i in currentSlots.size - 1 downTo 0) {
            val slot = currentSlots[i]
            if (slot.window.taskId == activeDraggingTaskId) continue
            val paint =
                if (!item.isFullscreen && slot.window.taskId == hoveredTaskId) {
                    hoverOutlinePaint
                } else {
                    winOutlinePaint
                }
            canvas.drawRoundRect(slot.localRectF, corner, corner, paint)
        }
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
        bitmapPaint.alpha = alphaInt
        fallbackWinPaint.alpha = alphaInt
        fallbackBarPaint.alpha = alphaInt
        winOutlinePaint.alpha = (alphaInt * 0.35f).toInt()

        // Draw back-to-front so topmost window stays on top.
        for (i in slots.size - 1 downTo 0) {
            val slot = slots[i]
            val rect = slot.localRectF
            val thumb = thumbnails[slot.window.taskId] ?: slot.window.thumbnail
            val sc = canvas.save()
            val clip = Path().apply { addRoundRect(rect, corner, corner, Path.Direction.CW) }
            canvas.clipPath(clip)
            if (thumb != null && !thumb.isRecycled) {
                canvas.drawBitmap(thumb, null, rect, bitmapPaint)
            } else {
                canvas.drawRect(rect, fallbackWinPaint)
                val barH = min(24f * density, rect.height() * 0.14f)
                canvas.drawRect(rect.left, rect.top, rect.right, rect.top + barH, fallbackBarPaint)
            }
            canvas.restoreToCount(sc)
            canvas.drawRoundRect(rect, corner, corner, winOutlinePaint)
        }
        bitmapPaint.alpha = 255
        fallbackWinPaint.alpha = 255
        fallbackBarPaint.alpha = 255
        winOutlinePaint.alpha = 65
        canvas.restoreToCount(saveCount)
    }

    companion object {
        private const val SLIDE_DURATION_MS = 230L
        private val SLIDE_INTERPOLATOR = PathInterpolator(0.2f, 0f, 0f, 1f)
    }
}
