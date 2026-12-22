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
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.android.launcher3.R
import kotlin.math.roundToInt

/**
 * Top desktop & fullscreen switcher strip (matching virt4 `#strip`).
 *
 * Renders cards in the exact unified order supplied by WM Shell:
 *   `[Desk 1, Desk 2, ..., Fullscreen 1, Fullscreen 2, ...]`
 * plus the dashed `+` button to create a new desk.
 */
class CustomDeskStripView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    interface Callback {
        fun onCardSelected(item: OverviewItemInfo)
        fun onCardCloseRequested(item: OverviewItemInfo)
        fun onCardUnfullscreenRequested(item: OverviewItemInfo)
        fun onCreateDeskRequested()
    }

    var callback: Callback? = null

    private val density = resources.displayMetrics.density
    private val cardGapPx = resources.getDimensionPixelSize(R.dimen.desk_strip_card_gap)
    private val stripPadPx = resources.getDimensionPixelSize(R.dimen.desk_strip_padding)
    private val topMarginPx = resources.getDimensionPixelSize(R.dimen.desk_strip_top_margin)

    private val scrollView = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        // Fill viewport when content is narrower than the screen so `row`'s CENTER_HORIZONTAL
        // gravity centers few cards cleanly, while overflowing content still starts at x=0
        // (never shifted to negative x where HorizontalScrollView cannot scroll).
        isFillViewport = true
        clipToPadding = false
        clipChildren = false
        overScrollMode = OVER_SCROLL_NEVER
    }

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
        clipChildren = false
        clipToPadding = false
    }

    private val addButton = AddDeskCardView(context).apply {
        setOnClickListener { callback?.onCreateDeskRequested() }
    }

    private val cardViews = ArrayList<CustomDeskCardView>()
    private var currentDragTargetDeskId: Int = -1
    private val tempLoc = IntArray(2)

    private val cardListener =
        object : CustomDeskCardView.Listener {
            override fun onCardClicked(item: OverviewItemInfo) {
                callback?.onCardSelected(item)
            }

            override fun onCardCloseClicked(item: OverviewItemInfo) {
                callback?.onCardCloseRequested(item)
            }

            override fun onCardUnfullscreenClicked(item: OverviewItemInfo) {
                callback?.onCardUnfullscreenRequested(item)
            }
        }

    init {
        clipChildren = false
        clipToPadding = false
        val rowParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.START or Gravity.TOP
        }
        scrollView.addView(row, rowParams)
        addView(scrollView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        updateTopInset(0, 0)
    }

    fun updateTopInset(topInsetPx: Int, rootScreenY: Int = 0) {
        val statusBarReserve =
            maxOf(topInsetPx, resources.getDimensionPixelSize(R.dimen.desk_overview_status_bar_height))
        // If DragLayer already shifted CustomRecentsRootView below the status bar (rootScreenY > 0),
        // avoid reserving the status bar height a second time.
        val extraTopClearance = (statusBarReserve - rootScreenY).coerceAtLeast(0)
        val desiredTop = extraTopClearance + topMarginPx + stripPadPx
        if (paddingTop != desiredTop || paddingLeft != stripPadPx || paddingRight != stripPadPx || paddingBottom != stripPadPx) {
            setPadding(stripPadPx, desiredTop, stripPadPx, stripPadPx)
        }
    }

    /** Rebuilds/updates the strip to reflect [items], keeping [selectedItemKey] highlighted. */
    fun submit(
        items: List<OverviewItemInfo>,
        selectedItemKey: Int,
        canCreateDesk: Boolean,
        displayWidth: Int,
        displayHeight: Int,
        wallpaper: Bitmap?,
        thumbnails: Map<Int, Bitmap>,
    ) {
        val deskCount = items.count { !it.isFullscreen }
        row.removeAllViews()
        cardViews.clear()

        var selectedView: View? = null
        items.forEachIndexed { index, info ->
            val card = CustomDeskCardView(context).apply {
                listener = cardListener
                // Desks: show top-right close button unless it's the last remaining desk.
                // Fullscreen apps: no close button on the strip; show top-left restore-to-freeform button.
                val closable = !info.isFullscreen && deskCount > 1
                val unfullscreenable = info.isFullscreen && deskCount > 0
                bind(
                    info = info,
                    displayW = displayWidth,
                    displayH = displayHeight,
                    isSelected = info.itemKey == selectedItemKey,
                    canCloseCard = closable,
                    canUnfullscreenCard = unfullscreenable,
                    wallpaper = wallpaper,
                    thumbMap = thumbnails,
                )
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (index > 0) marginStart = cardGapPx
            }
            row.addView(card, lp)
            cardViews.add(card)
            if (info.itemKey == selectedItemKey) {
                selectedView = card
            }
        }

        if (canCreateDesk && deskCount < MAX_DESK_COUNT) {
            val addLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (items.isNotEmpty()) marginStart = cardGapPx
            }
            row.addView(addButton, addLp)
        }

        selectedView?.let { target ->
            post { scrollCardIntoView(target) }
        }
    }

    fun updateThumbnails(thumbnails: Map<Int, Bitmap>) {
        for (card in cardViews) {
            card.updateThumbnails(thumbnails)
        }
    }

    fun updateWallpaper(wallpaper: Bitmap?) {
        for (card in cardViews) {
            card.updateWallpaper(wallpaper)
        }
    }

    /**
     * Hit-tests pointer coordinates [screenX], [screenY] against desk cards during a window drag.
     *
     * Fullscreen cards and the source desk itself are never valid drop targets.
     *
     * @return the target deskId under the pointer, or -1 if none.
     */
    fun updateDragTarget(screenX: Float, screenY: Float, sourceDeskId: Int): Int {
        scrollView.getLocationOnScreen(tempLoc)
        val svLeft = tempLoc[0].toFloat()
        val svTop = tempLoc[1].toFloat()
        val svRight = svLeft + scrollView.width
        val svBottom = svTop + scrollView.height

        // Gently auto-scroll the strip when dragging a window near its left/right edges so
        // off-screen desks can be reached easily.
        if (screenY in svTop..svBottom && scrollView.width > 0) {
            val edgeZone = 72f * density
            val step = (14f * density).roundToInt()
            when {
                screenX in svLeft..(svLeft + edgeZone) -> scrollView.scrollBy(-step, 0)
                screenX in (svRight - edgeZone)..svRight -> scrollView.scrollBy(step, 0)
            }
        }

        var hitDeskId = -1
        for (card in cardViews) {
            val info = card.getItem() ?: continue
            if (info.isFullscreen || info.itemId == sourceDeskId) {
                card.setDragOver(false)
                continue
            }
            card.getLocationOnScreen(tempLoc)
            val l = maxOf(tempLoc[0].toFloat(), svLeft)
            val t = tempLoc[1].toFloat()
            val r = minOf(tempLoc[0].toFloat() + card.width, svRight)
            val b = t + card.height
            val inside = l < r && screenX in l..r && screenY in t..b
            card.setDragOver(inside)
            if (inside) {
                hitDeskId = info.itemId
            }
        }
        currentDragTargetDeskId = hitDeskId
        return hitDeskId
    }

    fun clearDragTarget() {
        currentDragTargetDeskId = -1
        for (card in cardViews) {
            card.setDragOver(false)
        }
    }

    private fun scrollCardIntoView(card: View) {
        val scrollX = scrollView.scrollX
        val viewW = scrollView.width
        if (viewW <= 0) return
        val cardLeft = card.left
        val cardRight = card.right
        val margin = (24f * density).roundToInt()
        when {
            cardLeft - margin < scrollX -> scrollView.smoothScrollTo((cardLeft - margin).coerceAtLeast(0), 0)
            cardRight + margin > scrollX + viewW -> scrollView.smoothScrollTo(cardRight + margin - viewW, 0)
        }
    }

    /** Dashed `+` card matching virt4 `#add-desk`. */
    private class AddDeskCardView(context: Context) : View(context) {

        private val density = resources.displayMetrics.density
        private val cardWidthPx = resources.getDimensionPixelSize(R.dimen.desk_strip_card_width)
        private val cardHeightPx = resources.getDimensionPixelSize(R.dimen.desk_strip_card_height)
        private val ringInsetPx = 4f * density
        private val cornerRadiusPx = 8f * density
        private val rect = RectF()
        private var hovered = false

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * density
            pathEffect = DashPathEffect(floatArrayOf(8f * density, 6f * density), 0f)
        }
        private val plusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = 2.4f * density
            strokeCap = Paint.Cap.ROUND
        }

        init {
            isClickable = true
            isFocusable = true
            contentDescription = resources.getString(R.string.desk_card_add_content_description)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = cardWidthPx + (ringInsetPx * 2f).roundToInt()
            val h = cardHeightPx + (ringInsetPx * 2f).roundToInt()
            setMeasuredDimension(w, h)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            rect.set(ringInsetPx, ringInsetPx, ringInsetPx + cardWidthPx, ringInsetPx + cardHeightPx)
        }

        override fun onHoverEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER -> {
                    hovered = true
                    invalidate()
                }
                MotionEvent.ACTION_HOVER_EXIT -> {
                    hovered = false
                    invalidate()
                }
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            bgPaint.color = if (hovered) Color.argb(42, 255, 255, 255) else Color.argb(22, 255, 255, 255)
            borderPaint.color = if (hovered) Color.WHITE else Color.argb(115, 255, 255, 255)
            plusPaint.color = if (hovered) Color.WHITE else Color.argb(200, 255, 255, 255)
            canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, bgPaint)
            canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, borderPaint)
            val cx = rect.centerX()
            val cy = rect.centerY()
            val arm = 12f * density
            canvas.drawLine(cx - arm, cy, cx + arm, cy, plusPaint)
            canvas.drawLine(cx, cy - arm, cx, cy + arm, plusPaint)
        }
    }

    companion object {
        const val MAX_DESK_COUNT = 17
    }
}
