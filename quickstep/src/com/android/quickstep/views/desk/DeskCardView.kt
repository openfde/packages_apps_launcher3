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

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import com.android.app.animation.Interpolators.DECELERATE_2
import com.android.app.animation.Interpolators.EMPHASIZED_DECELERATE
import com.android.launcher3.R
import kotlin.math.max
import kotlin.math.min

/** Sizes shared by all the cards of one strip; owned by [DeskStripView]. */
class DeskCardStyle(
    @JvmField val width: Int,
    @JvmField val height: Int,
    @JvmField val gap: Int,
    @JvmField val cornerRadius: Float,
    @JvmField val labelTextSize: Float,
    @JvmField val horizontalPadding: Int,
    @JvmField val verticalPadding: Int,
)

/**
 * One desk thumbnail: a miniature of the desk (background gradient plus its windows) with the desk
 * name, an active ring and a close affordance.
 *
 * The view draws itself instead of inflating a layout. A strip can hold a fair number of desks and
 * the preview is repainted while the pointer moves over it, so keeping the hierarchy flat is what
 * keeps the strip cheap.
 */
class DeskCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** Invoked when the card is tapped, i.e. the user wants to look at that desk. */
    var onSelected: ((DeskCardView) -> Unit)? = null

    /** Invoked when the close affordance is activated. */
    var onCloseRequested: ((DeskCardView) -> Unit)? = null

    var deskId: Int = INVALID_DESK_ID
        private set

    private var info: DeskCardInfo? = null
    private var style: DeskCardStyle? = null

    /** True when this card stands for a fullscreen window instead of a desk. */
    val isFullscreenCard: Boolean
        get() = info?.isFullscreenWindow == true

    /** Task of the fullscreen window this card stands for, or [DeskCardInfo.INVALID_TASK_ID]. */
    val fullscreenTaskId: Int
        get() = info?.fullscreenTaskId ?: DeskCardInfo.INVALID_TASK_ID

    private var isCurrentDesk = false
    private var canRemove = false
    private var isDropTarget = false
    private var isHovered = false
    private var isPressed = false

    private var selectionProgress = 0f
    private var hoverProgress = 0f
    private var dropProgress = 0f

    private var selectionAnimator: ValueAnimator? = null
    private var hoverAnimator: ValueAnimator? = null
    private var dropAnimator: ValueAnimator? = null

    private val bounds = RectF()
    private val ringBounds = RectF()
    private val clipPath = Path()
    private val windowRect = RectF()
    private val closeHitRect = Rect()

    private var backgroundShader: Shader? = null
    private var labelScrimShader: Shader? = null
    private var cachedShaderKey = 0

    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val windowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val thumbnailPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val windowClipPath = Path()
    private val windowTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66FFFFFF }
    private val emptyDashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x4DFFFFFF
        pathEffect = DashPathEffect(floatArrayOf(4f, 4f), 0f)
    }
    private val labelScrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val hairlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x33000000
    }
    private val closeBackgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xB3000000.toInt()
    }
    private val closeGlyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = 0xFFFFFFFF.toInt()
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE6FFFFFF.toInt()
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    init {
        isClickable = true
        isFocusable = true
    }

    /** Binds the card to [info], animating the selection ring if [animateSelection] is set. */
    fun bind(
        info: DeskCardInfo,
        style: DeskCardStyle,
        isCurrentDesk: Boolean,
        canRemove: Boolean,
        animateSelection: Boolean,
    ) {
        val deskChanged = deskId != info.deskId
        deskId = info.deskId
        this.info = info
        this.style = style
        this.canRemove = canRemove
        if (deskChanged) {
            cachedShaderKey = 0
            backgroundShader = null
            labelScrimShader = null
        }
        setCurrentDesk(isCurrentDesk, animate = animateSelection)
        updateCloseHitRect()
        invalidate()
    }

    /** Moves the selection ring of this card, without rebinding the desk model. */
    fun setSelected(current: Boolean, animate: Boolean = true) {
        setCurrentDesk(current, animate)
    }

    fun setCanRemove(canRemove: Boolean) {
        if (this.canRemove == canRemove) return
        this.canRemove = canRemove
        updateCloseHitRect()
        invalidate()
    }

    private fun setCurrentDesk(current: Boolean, animate: Boolean) {
        val target = if (current) 1f else 0f
        if (isCurrentDesk == current && selectionProgress == target) return
        isCurrentDesk = current
        selectionAnimator?.cancel()
        if (!animate) {
            selectionProgress = target
            applyScale()
            invalidate()
            return
        }
        selectionAnimator =
            ValueAnimator.ofFloat(selectionProgress, target).apply {
                duration = SELECTION_DURATION
                interpolator = EMPHASIZED_DECELERATE
                addUpdateListener {
                    selectionProgress = it.animatedValue as Float
                    applyScale()
                    invalidate()
                }
                start()
            }
    }

    /** Green highlight shown while a window is dragged over this card. */
    fun setDropTarget(dropTarget: Boolean, animate: Boolean = true) {
        if (isDropTarget == dropTarget) return
        isDropTarget = dropTarget
        val target = if (dropTarget) 1f else 0f
        dropAnimator?.cancel()
        if (!animate) {
            dropProgress = target
            invalidate()
            return
        }
        dropAnimator =
            ValueAnimator.ofFloat(dropProgress, target).apply {
                duration = DROP_DURATION
                interpolator = DECELERATE_2
                addUpdateListener {
                    dropProgress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
    }

    private fun updateHovered(hovered: Boolean) {
        if (isHovered == hovered) return
        isHovered = hovered
        hoverAnimator?.cancel()
        hoverAnimator =
            ValueAnimator.ofFloat(hoverProgress, if (hovered) 1f else 0f).apply {
                duration = HOVER_DURATION
                addUpdateListener {
                    hoverProgress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
    }

    private fun applyScale() {
        val base = SCALE_IDLE + (SCALE_CURRENT - SCALE_IDLE) * selectionProgress
        val pressed = if (isPressed) SCALE_PRESSED else 1f
        scaleX = base * pressed
        scaleY = base * pressed
    }

    private fun updateCloseHitRect() {
        val touchSize = dp(TOUCH_TARGET_DP)
        val centerInset = dpf(CLOSE_CENTER_INSET_DP)
        val cx = (width - centerInset).toInt()
        val cy = centerInset.toInt()
        closeHitRect.set(
            cx - touchSize / 2,
            cy - touchSize / 2,
            cx + touchSize / 2,
            cy + touchSize / 2,
        )
    }

    fun release() {
        selectionAnimator?.cancel()
        hoverAnimator?.cancel()
        dropAnimator?.cancel()
        selectionAnimator = null
        hoverAnimator = null
        dropAnimator = null
        animate().cancel()
        onSelected = null
        onCloseRequested = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        bounds.set(0f, 0f, w.toFloat(), h.toFloat())
        cachedShaderKey = 0
        updateCloseHitRect()
    }

    override fun onDraw(canvas: Canvas) {
        val info = info ?: return
        val style = style ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        ensureShaders(w, h, info)

        val radius = style.cornerRadius
        clipPath.reset()
        clipPath.addRoundRect(bounds, radius, radius, Path.Direction.CW)

        backgroundPaint.shader = backgroundShader
        canvas.drawRoundRect(bounds, radius, radius, backgroundPaint)

        val save = canvas.save()
        canvas.clipPath(clipPath)
        drawWindows(canvas, info, w, h)
        drawLabel(canvas, info, style)
        if (canRemove && shouldShowCloseButton()) {
            drawCloseButton(canvas)
        }
        canvas.restoreToCount(save)

        drawBorder(canvas, radius)
    }

    private fun ensureShaders(w: Float, h: Float, info: DeskCardInfo) {
        val key = (w.toInt() shl 20) xor (h.toInt() shl 4) xor info.deskId
        if (backgroundShader != null && cachedShaderKey == key) return
        cachedShaderKey = key
        val colors = paletteFor(info.deskId)
        backgroundShader =
            LinearGradient(
                0f,
                0f,
                w,
                h,
                intArrayOf(colors[0], colors[1]),
                null,
                Shader.TileMode.CLAMP,
            )
        labelScrimShader =
            LinearGradient(
                0f,
                h * 0.58f,
                0f,
                h,
                intArrayOf(0x00000000, 0x99000000.toInt()),
                null,
                Shader.TileMode.CLAMP,
            )
    }

    private fun drawWindows(canvas: Canvas, info: DeskCardInfo, w: Float, h: Float) {
        if (info.windows.isEmpty()) {
            drawEmptyHint(canvas, w, h)
            return
        }
        val inset = dpf(PREVIEW_INSET_DP)
        val availableWidth = w - inset * 2
        val availableHeight = h - inset * 2
        val displayWidth = max(info.displayWidth, 1)
        val displayHeight = max(info.displayHeight, 1)
        val scaleX = availableWidth / displayWidth
        val scaleY = availableHeight / displayHeight
        val radius = dpf(WINDOW_CORNER_DP)
        val minWidth = dpf(MIN_WINDOW_WIDTH_DP)
        val minHeight = dpf(MIN_WINDOW_HEIGHT_DP)
        val maxRight = w - inset
        val maxBottom = h - inset

        for (window in info.windows) {
            val b = window.bounds
            var left = inset + b.left * scaleX
            var top = inset + b.top * scaleY
            var right = inset + b.right * scaleX
            var bottom = inset + b.bottom * scaleY
            if (right - left < minWidth) right = left + minWidth
            if (bottom - top < minHeight) bottom = top + minHeight
            left = left.coerceIn(inset, max(inset, maxRight - minWidth))
            top = top.coerceIn(inset, max(inset, maxBottom - minHeight))
            right = right.coerceAtMost(maxRight)
            bottom = bottom.coerceAtMost(maxBottom)
            if (right <= left || bottom <= top) continue

            windowPaint.alpha = if (window.isMinimized) MINIMIZED_WINDOW_ALPHA else WINDOW_ALPHA
            windowRect.set(left, top, right, bottom)
            val thumbnail = window.thumbnail
            if (thumbnail != null && !thumbnail.isRecycled) {
                // The windows snapshot is drawn instead of the plain plate: the miniature reads as
                // the real window, including the state it was in when it was last captured.
                windowClipPath.reset()
                windowClipPath.addRoundRect(windowRect, radius, radius, Path.Direction.CW)
                val save = canvas.save()
                canvas.clipPath(windowClipPath)
                thumbnailPaint.alpha = windowPaint.alpha
                canvas.drawBitmap(thumbnail, null, windowRect, thumbnailPaint)
                canvas.restoreToCount(save)
                thumbnailPaint.alpha = 255
            } else {
                canvas.drawRoundRect(windowRect, radius, radius, windowPaint)
            }

            // A hint of a title bar makes the miniature read as a window even when it is tiny.
            // The snapshot already contains the title bar, so it is only drawn for the fallback.
            val titleHeight = min((bottom - top) * 0.2f, dpf(WINDOW_TITLE_DP))
            if (thumbnail == null && titleHeight > 1f) {
                windowTitlePaint.alpha = windowPaint.alpha
                windowRect.set(left, top, right, top + titleHeight)
                canvas.drawRoundRect(windowRect, radius, radius, windowTitlePaint)
            }
        }
        windowPaint.alpha = 255
        windowTitlePaint.alpha = 255
    }

    private fun drawEmptyHint(canvas: Canvas, w: Float, h: Float) {
        val inset = dpf(PREVIEW_INSET_DP)
        emptyDashPaint.strokeWidth = dpf(1f).coerceAtLeast(1f)
        canvas.drawRoundRect(
            inset,
            inset,
            w - inset,
            h - inset,
            dpf(EMPTY_RADIUS_DP),
            dpf(EMPTY_RADIUS_DP),
            emptyDashPaint,
        )
    }

    private fun drawLabel(canvas: Canvas, info: DeskCardInfo, style: DeskCardStyle) {
        labelScrimPaint.shader = labelScrimShader
        canvas.drawRect(0f, height * 0.58f, width.toFloat(), height.toFloat(), labelScrimPaint)

        labelPaint.textSize = style.labelTextSize
        val text =
            if (info.isFullscreenWindow) {
                info.label ?: context.getString(R.string.desk_card_fullscreen_badge)
            } else {
                context.getString(R.string.desk_card_title, info.number)
            }
        val textY = height - dpf(LABEL_BOTTOM_PADDING_DP) - labelPaint.descent()
        canvas.drawText(
            android.text.TextUtils.ellipsize(
                text,
                android.text.TextPaint(labelPaint),
                width - dpf(LABEL_START_PADDING_DP) * 2,
                android.text.TextUtils.TruncateAt.END,
            ).toString(),
            dpf(LABEL_START_PADDING_DP),
            textY,
            labelPaint,
        )

        val badge =
            when {
                info.isFullscreenWindow -> context.getString(R.string.desk_card_fullscreen_badge)
                info.isPrimary -> context.getString(R.string.desk_card_primary_badge)
                else -> null
            }
        if (badge != null) {
            // Top start, opposite to the close affordance which lives in the top end corner.
            badgePaint.textSize = style.labelTextSize * 0.92f
            canvas.drawText(
                badge,
                dpf(LABEL_START_PADDING_DP),
                dpf(LABEL_TOP_PADDING_DP) - badgePaint.ascent(),
                badgePaint,
            )
        }
    }

    private fun drawCloseButton(canvas: Canvas) {
        val cx = width - dpf(CLOSE_CENTER_INSET_DP)
        val cy = dpf(CLOSE_CENTER_INSET_DP)
        val alpha = max(hoverProgress, selectionProgress * 0.8f)
        val radius = dpf(CLOSE_RADIUS_DP)
        closeBackgroundPaint.alpha = (0.6f * alpha * 255).toInt()
        canvas.drawCircle(cx, cy, radius, closeBackgroundPaint)

        closeGlyphPaint.alpha = (alpha * 255).toInt()
        closeGlyphPaint.strokeWidth = dpf(1.4f)
        val arm = radius * 0.42f
        canvas.drawLine(cx - arm, cy - arm, cx + arm, cy + arm, closeGlyphPaint)
        canvas.drawLine(cx + arm, cy - arm, cx - arm, cy + arm, closeGlyphPaint)
    }

    private fun drawBorder(canvas: Canvas, radius: Float) {
        val hairline = dpf(1f).coerceAtLeast(1f)
        hairlinePaint.strokeWidth = hairline
        ringBounds.set(
            hairline / 2,
            hairline / 2,
            width - hairline / 2,
            height - hairline / 2,
        )
        canvas.drawRoundRect(ringBounds, radius, radius, hairlinePaint)

        if (dropProgress > 0f) {
            drawRing(canvas, radius, DROP_TARGET_COLOR, dropProgress, DROP_RING_WIDTH_DP)
        }
        if (selectionProgress > 0f) {
            // Soft halo first, then the crisp ring, so the current desk pops out of the strip.
            drawRing(
                canvas,
                radius,
                0xFFFFFFFF.toInt(),
                selectionProgress * 0.16f,
                SELECTED_RING_WIDTH_DP + 5f,
            )
            drawRing(canvas, radius, 0xFFFFFFFF.toInt(), selectionProgress, SELECTED_RING_WIDTH_DP)
        } else if (hoverProgress > 0f) {
            drawRing(
                canvas,
                radius,
                0xFFFFFFFF.toInt(),
                hoverProgress * 0.45f,
                HOVER_RING_WIDTH_DP,
            )
        }
        if (isFocused) {
            drawRing(canvas, radius, FOCUS_COLOR, 1f, FOCUS_RING_WIDTH_DP)
        }
    }

    private fun drawRing(
        canvas: Canvas,
        radius: Float,
        color: Int,
        alpha: Float,
        widthDp: Float,
    ) {
        val stroke = dpf(widthDp)
        val inset = stroke / 2 + dpf(0.5f)
        ringPaint.color = color
        ringPaint.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
        ringPaint.strokeWidth = stroke
        ringBounds.set(inset, inset, width - inset, height - inset)
        canvas.drawRoundRect(ringBounds, radius - inset / 2, radius - inset / 2, ringPaint)
    }

    private fun shouldShowCloseButton(): Boolean =
        canRemove && (isHovered || isCurrentDesk || hoverProgress > 0.01f || isFocused)

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isPressed = true
                applyScale()
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val inside = event.x >= 0 && event.y >= 0 && event.x <= width && event.y <= height
                if (isPressed && !inside) {
                    isPressed = false
                    applyScale()
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val wasPressed = isPressed
                isPressed = false
                applyScale()
                invalidate()
                if (!wasPressed) return true
                if (canRemove && closeHitRect.contains(event.x.toInt(), event.y.toInt())) {
                    playSoundEffect(SoundEffectConstants.CLICK)
                    onCloseRequested?.invoke(this)
                } else {
                    playSoundEffect(SoundEffectConstants.CLICK)
                    performClick()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                isPressed = false
                applyScale()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        onSelected?.invoke(this)
        return true
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER -> updateHovered(true)
            MotionEvent.ACTION_HOVER_EXIT -> updateHovered(false)
        }
        return true
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        invalidate()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        val desk = this.info ?: return
        info.className = "android.widget.Button"
        info.isClickable = true
        info.isSelected = isCurrentDesk
        var description =
            context.getString(
                R.string.desk_card_content_description,
                desk.number,
                desk.windows.size,
            )
        if (isCurrentDesk) {
            description += context.getString(R.string.desk_card_current_suffix)
        }
        info.contentDescription = description
        if (canRemove) {
            info.addAction(
                AccessibilityAction(
                    CLOSE_DESK_ACTION_ID,
                    context.getString(R.string.desk_card_close_action, desk.number),
                )
            )
        }
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (action == CLOSE_DESK_ACTION_ID && canRemove) {
            onCloseRequested?.invoke(this)
            return true
        }
        return super.performAccessibilityAction(action, arguments)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun dpf(value: Float): Float = value * resources.displayMetrics.density

    private fun paletteFor(deskId: Int): IntArray = PALETTE[deskId.mod(PALETTE.size)]

    companion object {
        const val INVALID_DESK_ID = -1

        private const val SELECTION_DURATION = 220L
        private const val HOVER_DURATION = 140L
        private const val DROP_DURATION = 120L

        private const val SCALE_IDLE = 0.94f
        private const val SCALE_CURRENT = 1f
        private const val SCALE_PRESSED = 0.97f

        private const val PREVIEW_INSET_DP = 6f
        private const val WINDOW_CORNER_DP = 1.8f
        private const val MIN_WINDOW_WIDTH_DP = 6f
        private const val MIN_WINDOW_HEIGHT_DP = 4f
        private const val WINDOW_TITLE_DP = 4f
        private const val WINDOW_ALPHA = 232
        private const val MINIMIZED_WINDOW_ALPHA = 96
        private const val EMPTY_RADIUS_DP = 8f
        private const val LABEL_START_PADDING_DP = 9f
        private const val LABEL_BOTTOM_PADDING_DP = 8f
        private const val LABEL_TOP_PADDING_DP = 20f
        private const val CLOSE_CENTER_INSET_DP = 13f
        private const val CLOSE_RADIUS_DP = 8f
        private const val TOUCH_TARGET_DP = 34
        private const val DROP_RING_WIDTH_DP = 2.5f
        private const val SELECTED_RING_WIDTH_DP = 2f
        private const val HOVER_RING_WIDTH_DP = 1.5f
        private const val FOCUS_RING_WIDTH_DP = 2f

        private const val CLOSE_DESK_ACTION_ID = 0x0FDE0001

        private const val DROP_TARGET_COLOR = 0xFF7EE08A.toInt()
        private const val FOCUS_COLOR = 0xFF8AB4F8.toInt()

        /**
         * Muted gradients used for the desk background. A desk keeps its colour because the palette
         * is indexed by the desk number, which is stable for the lifetime of the desk.
         */
        private val PALETTE =
            arrayOf(
                intArrayOf(0xFF6C8EBF.toInt(), 0xFF2E4263.toInt()),
                intArrayOf(0xFF9A79BF.toInt(), 0xFF45325F.toInt()),
                intArrayOf(0xFF4FA89B.toInt(), 0xFF1F4E48.toInt()),
                intArrayOf(0xFFCB8A5B.toInt(), 0xFF6B4426.toInt()),
                intArrayOf(0xFFC06B7C.toInt(), 0xFF5B2C38.toInt()),
                intArrayOf(0xFF6E9C5B.toInt(), 0xFF2F4A28.toInt()),
                intArrayOf(0xFF5C93B5.toInt(), 0xFF284353.toInt()),
                intArrayOf(0xFFB08A5E.toInt(), 0xFF54401F.toInt()),
            )
    }
}
