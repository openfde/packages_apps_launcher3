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

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import com.android.launcher3.R
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A single thumbnail card in the top desktop strip (styled after virt4 `.thumb`).
 *
 * Displays:
 * - Rounded preview screen showing wallpaper tint + miniature windows (with real thumbnails once
 *   loaded, or crisp window frames while loading).
 * - For fullscreen apps: fills the preview screen + a subtle "全屏" badge.
 * - Selected white ring glow, hover lift, and green drag-over ring (desks only).
 * - Top-right close (`×`) button on desks when [canClose] is true (hidden on the last desk).
 * - Top-left restore-to-freeform button on fullscreen cards when [canUnfullscreen] is true.
 * - Centered label below the thumbnail ("桌面 1" or fullscreen app title).
 */
class CustomDeskCardView(context: Context) : View(context) {

    interface Listener {
        fun onCardClicked(item: OverviewItemInfo)
        fun onCardCloseClicked(item: OverviewItemInfo)
        fun onCardUnfullscreenClicked(item: OverviewItemInfo)
    }

    var listener: Listener? = null

    private var item: OverviewItemInfo? = null
    private var displayWidth: Int = 1920
    private var displayHeight: Int = 1080
    private var selectedState: Boolean = false
    private var dragOverState: Boolean = false
    private var canClose: Boolean = false
    private var canUnfullscreen: Boolean = false
    private var hoveredState: Boolean = false
    private var closeHoveredState: Boolean = false
    private var unfullscreenHoveredState: Boolean = false
    private var wallpaperBitmap: Bitmap? = null
    private var thumbnails: Map<Int, Bitmap> = emptyMap()

    private val density = resources.displayMetrics.density
    private val cardWidthPx = resources.getDimensionPixelSize(R.dimen.desk_strip_card_width)
    private val cardHeightPx = resources.getDimensionPixelSize(R.dimen.desk_strip_card_height)
    private val cornerRadiusPx = 8f * density
    private val labelGapPx = 6f * density
    private val labelSizePx = resources.getDimensionPixelSize(R.dimen.desk_strip_label_size).toFloat()
    private val labelHeightPx = (labelSizePx * 1.45f).roundToInt()
    private val closeRadiusPx = 10f * density
    private val closeHitRadiusPx = 16f * density
    private val ringInsetPx = 4f * density

    private val screenRect = RectF()
    private val clipPath = Path()
    private val miniRect = RectF()
    private val unfullscreenIconPath = Path()
    private val closeCenterX: Float get() = screenRect.right - 2f * density
    private val closeCenterY: Float get() = screenRect.top + 2f * density
    private val unfullscreenCenterX: Float get() = screenRect.left + 2f * density
    private val unfullscreenCenterY: Float get() = screenRect.top + 2f * density

    private val screenBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * density
    }
    private val miniWinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 245, 246, 248)
    }
    private val miniBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(255, 224, 228, 234)
    }
    private val miniBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.8f * density
        color = Color.argb(75, 0, 0, 0)
    }
    private val closeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val closeCrossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 1.6f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val unfullscreenIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(170, 18, 24, 34)
    }
    private val badgeTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 10f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = labelSizePx
        textAlign = Paint.Align.CENTER
        setShadowLayer(4f * density, 0f, 1f * density, Color.argb(160, 0, 0, 0))
    }

    private var cachedBgShaderIndex = -1
    private var cachedBgShader: Shader? = null

    init {
        isClickable = true
        isFocusable = true
    }

    fun bind(
        info: OverviewItemInfo,
        displayW: Int,
        displayH: Int,
        isSelected: Boolean,
        canCloseCard: Boolean,
        canUnfullscreenCard: Boolean,
        wallpaper: Bitmap?,
        thumbMap: Map<Int, Bitmap>,
    ) {
        item = info
        displayWidth = displayW.coerceAtLeast(1)
        displayHeight = displayH.coerceAtLeast(1)
        selectedState = isSelected
        canClose = canCloseCard
        canUnfullscreen = canUnfullscreenCard
        wallpaperBitmap = wallpaper
        thumbnails = thumbMap
        contentDescription = buildLabel(info)
        invalidate()
    }

    fun getItem(): OverviewItemInfo? = item

    fun setDragOver(over: Boolean) {
        if (dragOverState != over) {
            dragOverState = over
            invalidate()
        }
    }

    fun updateThumbnails(thumbMap: Map<Int, Bitmap>) {
        thumbnails = thumbMap
        invalidate()
    }

    fun updateWallpaper(wallpaper: Bitmap?) {
        if (wallpaperBitmap !== wallpaper) {
            wallpaperBitmap = wallpaper
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val totalW = cardWidthPx + (ringInsetPx * 2f).roundToInt()
        val totalH = cardHeightPx + (ringInsetPx * 2f).roundToInt() + labelGapPx.roundToInt() + labelHeightPx
        setMeasuredDimension(totalW, totalH)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        screenRect.set(
            ringInsetPx,
            ringInsetPx,
            ringInsetPx + cardWidthPx,
            ringInsetPx + cardHeightPx,
        )
        clipPath.reset()
        clipPath.addRoundRect(screenRect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)
        cachedBgShader = null
        cachedBgShaderIndex = -1
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                val nowCloseHover = canClose && isPointOnClose(event.x, event.y)
                val nowUnfsHover = canUnfullscreen && isPointOnUnfullscreen(event.x, event.y)
                if (!hoveredState || closeHoveredState != nowCloseHover || unfullscreenHoveredState != nowUnfsHover) {
                    hoveredState = true
                    closeHoveredState = nowCloseHover
                    unfullscreenHoveredState = nowUnfsHover
                    animate().translationY(-2f * density).setDuration(120).start()
                    invalidate()
                }
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                hoveredState = false
                closeHoveredState = false
                unfullscreenHoveredState = false
                animate().translationY(0f).setDuration(120).start()
                invalidate()
            }
        }
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val current = item ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_UP -> {
                if (event.x >= 0f && event.x <= width && event.y >= 0f && event.y <= height) {
                    if (canClose && isPointOnClose(event.x, event.y)) {
                        listener?.onCardCloseClicked(current)
                    } else if (canUnfullscreen && isPointOnUnfullscreen(event.x, event.y)) {
                        listener?.onCardUnfullscreenClicked(current)
                    } else {
                        listener?.onCardClicked(current)
                    }
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun isPointOnClose(x: Float, y: Float): Boolean =
        hypot((x - closeCenterX).toDouble(), (y - closeCenterY).toDouble()) <= closeHitRadiusPx

    private fun isPointOnUnfullscreen(x: Float, y: Float): Boolean =
        hypot((x - unfullscreenCenterX).toDouble(), (y - unfullscreenCenterY).toDouble()) <= closeHitRadiusPx

    override fun onDraw(canvas: Canvas) {
        val info = item ?: return

        // 1. Outer active / drag-over glow ring (matching virt4 .thumb.active / .thumb.drag-over).
        if (dragOverState && !info.isFullscreen) {
            glowPaint.color = Color.argb(140, 126, 224, 138)
            canvas.drawRoundRect(
                screenRect.left - 1.5f * density,
                screenRect.top - 1.5f * density,
                screenRect.right + 1.5f * density,
                screenRect.bottom + 1.5f * density,
                cornerRadiusPx + 1.5f * density,
                cornerRadiusPx + 1.5f * density,
                glowPaint,
            )
        } else if (selectedState) {
            glowPaint.color = Color.argb(95, 255, 255, 255)
            canvas.drawRoundRect(
                screenRect.left - 1.5f * density,
                screenRect.top - 1.5f * density,
                screenRect.right + 1.5f * density,
                screenRect.bottom + 1.5f * density,
                cornerRadiusPx + 1.5f * density,
                cornerRadiusPx + 1.5f * density,
                glowPaint,
            )
        }

        // 2. Clipped thumbnail screen body.
        val saveCount = canvas.save()
        canvas.clipPath(clipPath)
        drawScreenBackground(canvas, info)
        if (info.isFullscreen) {
            drawFullscreenMini(canvas, info)
        } else {
            drawDeskMiniWindows(canvas, info)
        }
        canvas.restoreToCount(saveCount)

        // 3. Crisp card border.
        borderPaint.color =
            when {
                dragOverState && !info.isFullscreen -> Color.rgb(126, 224, 138)
                selectedState -> Color.WHITE
                hoveredState -> Color.argb(180, 255, 255, 255)
                else -> Color.argb(95, 255, 255, 255)
            }
        canvas.drawRoundRect(screenRect, cornerRadiusPx, cornerRadiusPx, borderPaint)

        // 4. Close button at top-right (desks) / restore-to-freeform button at top-left (fullscreen).
        if (canClose && (hoveredState || selectedState)) {
            drawCloseButton(canvas)
        }
        if (canUnfullscreen && (hoveredState || selectedState)) {
            drawUnfullscreenButton(canvas)
        }

        // 5. Centered label underneath.
        val label = buildLabel(info)
        val ellipsized = TextUtils.ellipsize(label, labelPaint, width.toFloat(), TextUtils.TruncateAt.END)
        val baselineY = screenRect.bottom + labelGapPx - labelPaint.ascent()
        canvas.drawText(ellipsized, 0, ellipsized.length, width / 2f, baselineY, labelPaint)
    }

    private fun drawScreenBackground(canvas: Canvas, info: OverviewItemInfo) {
        val wp = wallpaperBitmap
        if (wp != null && !wp.isRecycled) {
            canvas.drawBitmap(wp, null, screenRect, bitmapPaint)
            return
        }
        val paletteIndex =
            if (info.isFullscreen) 3 else ((info.deskNumber - 1).coerceAtLeast(0) % GRADIENTS.size)
        if (cachedBgShader == null || cachedBgShaderIndex != paletteIndex) {
            val pair = GRADIENTS[paletteIndex]
            cachedBgShader =
                LinearGradient(
                    screenRect.left,
                    screenRect.top,
                    screenRect.right,
                    screenRect.bottom,
                    pair.first,
                    pair.second,
                    Shader.TileMode.CLAMP,
                )
            cachedBgShaderIndex = paletteIndex
        }
        screenBgPaint.shader = cachedBgShader
        canvas.drawRect(screenRect, screenBgPaint)
    }

    private fun drawDeskMiniWindows(canvas: Canvas, info: OverviewItemInfo) {
        val scaleX = screenRect.width() / displayWidth.toFloat()
        val scaleY = screenRect.height() / displayHeight.toFloat()
        // Include both expanded and minimized windows (expanded on top of minimized, back-to-front).
        val orderedWindows =
            info.windows.filter { !it.bounds.isEmpty }.sortedBy { if (it.isMinimized) 1 else 0 }
        for (i in orderedWindows.size - 1 downTo 0) {
            val win = orderedWindows[i]
            val l = screenRect.left + win.bounds.left * scaleX
            val t = screenRect.top + win.bounds.top * scaleY
            val r = screenRect.left + win.bounds.right * scaleX
            val b = screenRect.top + win.bounds.bottom * scaleY
            miniRect.set(l, t, r, b)
            if (!miniRect.intersect(screenRect)) continue
            if (miniRect.width() < 4f || miniRect.height() < 4f) continue

            val thumb = thumbnails[win.taskId] ?: win.thumbnail
            val rMini = 2.5f * density
            val alphaInt = if (win.isMinimized) 210 else 255
            bitmapPaint.alpha = alphaInt
            miniWinPaint.alpha = if (win.isMinimized) 195 else 235
            if (thumb != null && !thumb.isRecycled) {
                val sc = canvas.save()
                val p = Path().apply { addRoundRect(miniRect, rMini, rMini, Path.Direction.CW) }
                canvas.clipPath(p)
                canvas.drawBitmap(thumb, null, miniRect, bitmapPaint)
                canvas.restoreToCount(sc)
            } else {
                canvas.drawRoundRect(miniRect, rMini, rMini, miniWinPaint)
                val barH = min(5f * density, miniRect.height() * 0.25f)
                canvas.drawRect(miniRect.left, miniRect.top, miniRect.right, miniRect.top + barH, miniBarPaint)
            }
            canvas.drawRoundRect(miniRect, rMini, rMini, miniBorderPaint)
        }
        bitmapPaint.alpha = 255
        miniWinPaint.alpha = 235
    }

    private fun drawFullscreenMini(canvas: Canvas, info: OverviewItemInfo) {
        val thumb = thumbnails[info.itemId] ?: info.windows.firstOrNull()?.thumbnail
        if (thumb != null && !thumb.isRecycled) {
            canvas.drawBitmap(thumb, null, screenRect, bitmapPaint)
        } else {
            miniWinPaint.color = Color.argb(60, 255, 255, 255)
            canvas.drawRect(screenRect, miniWinPaint)
            miniWinPaint.color = Color.argb(235, 245, 246, 248)
        }
        // Subtle "全屏" pill badge at bottom-left.
        val badgeText = resources.getString(R.string.desk_card_fullscreen_badge)
        val padH = 5f * density
        val padV = 2.5f * density
        val textW = badgeTextPaint.measureText(badgeText)
        val fm = badgeTextPaint.fontMetrics
        val badgeH = (fm.descent - fm.ascent) + padV * 2f
        val left = screenRect.left + 6f * density
        val bottom = screenRect.bottom - 6f * density
        val rect = RectF(left, bottom - badgeH, left + textW + padH * 2f, bottom)
        canvas.drawRoundRect(rect, 4f * density, 4f * density, badgeBgPaint)
        canvas.drawText(badgeText, rect.left + padH, rect.top + padV - fm.ascent, badgeTextPaint)
    }

    private fun drawCloseButton(canvas: Canvas) {
        closeBgPaint.color =
            if (closeHoveredState) Color.rgb(235, 78, 72) else Color.argb(215, 42, 48, 58)
        canvas.drawCircle(closeCenterX, closeCenterY, closeRadiusPx, closeBgPaint)
        val d = 3.8f * density
        canvas.drawLine(closeCenterX - d, closeCenterY - d, closeCenterX + d, closeCenterY + d, closeCrossPaint)
        canvas.drawLine(closeCenterX + d, closeCenterY - d, closeCenterX - d, closeCenterY + d, closeCrossPaint)
    }

    private fun drawUnfullscreenButton(canvas: Canvas) {
        val cx = unfullscreenCenterX
        val cy = unfullscreenCenterY
        closeBgPaint.color =
            if (unfullscreenHoveredState) Color.rgb(66, 133, 244) else Color.argb(215, 42, 48, 58)
        canvas.drawCircle(cx, cy, closeRadiusPx, closeBgPaint)

        // Two inward-pointing diagonal arrows (↘ at top-left, ↖ at bottom-right) indicating
        // exit fullscreen / restore to freeform desktop window.
        val outer = 4.4f * density
        val tip = 1.1f * density
        val wing = 3.8f * density
        unfullscreenIconPath.reset()
        // Top-left inward arrow (↘)
        unfullscreenIconPath.moveTo(cx - outer, cy - outer)
        unfullscreenIconPath.lineTo(cx - tip, cy - tip)
        unfullscreenIconPath.moveTo(cx - tip, cy - wing)
        unfullscreenIconPath.lineTo(cx - tip, cy - tip)
        unfullscreenIconPath.lineTo(cx - wing, cy - tip)
        // Bottom-right inward arrow (↖)
        unfullscreenIconPath.moveTo(cx + outer, cy + outer)
        unfullscreenIconPath.lineTo(cx + tip, cy + tip)
        unfullscreenIconPath.moveTo(cx + tip, cy + wing)
        unfullscreenIconPath.lineTo(cx + tip, cy + tip)
        unfullscreenIconPath.lineTo(cx + wing, cy + tip)
        canvas.drawPath(unfullscreenIconPath, unfullscreenIconPaint)
    }

    private fun buildLabel(info: OverviewItemInfo): String {
        if (!info.isFullscreen) {
            return resources.getString(R.string.desk_card_title, info.deskNumber.coerceAtLeast(1))
        }
        return info.label.ifBlank { resources.getString(R.string.desk_card_fullscreen_badge) }
    }

    companion object {
        private val GRADIENTS = arrayOf(
            Color.rgb(232, 93, 117) to Color.rgb(139, 74, 208),
            Color.rgb(58, 123, 213) to Color.rgb(58, 200, 160),
            Color.rgb(240, 163, 94) to Color.rgb(217, 84, 79),
            Color.rgb(72, 201, 176) to Color.rgb(42, 93, 143),
        )
    }
}
