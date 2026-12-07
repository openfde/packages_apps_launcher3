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
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.util.TypedValue
import com.android.launcher3.DeviceProfile
import com.android.launcher3.R
import com.android.quickstep.BaseContainerInterface
import com.android.quickstep.recents.domain.model.TaskLayoutConfig.DesktopLayoutConfig
import com.android.quickstep.recents.domain.model.TaskPosition
import com.android.quickstep.recents.domain.usecase.OrganizeDesktopTasksUseCase
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Configuration and layout geometry for the custom single-screen Recents (Mission Control style).
 *
 * All coordinates produced here are in display/window pixel space (same coordinate space as the
 * full-screen [CustomRecentsRootView] and WM Shell task surfaces), so the blurred backdrop cutouts,
 * stage hit-testing, and WM Shell surface transforms always agree to the exact pixel.
 */
object CustomRecentsConfig {

    /** Master switch: set to false to fall back completely to AOSP's built-in RecentsView. */
    @JvmField
    val ENABLED: Boolean = true

    private val organizeDesktopTasksUseCase = OrganizeDesktopTasksUseCase()

    /**
     * Shared stage rect computation used by both [CustomRecentsRootView] and AOSP's
     * `BaseContainerInterface.calculateTaskSize` so the entering Recents animation lands on the
     * exact pixel where CustomRecents takes over.
     */
    @JvmStatic
    fun computeStageRectForDeviceProfile(context: Context, dp: DeviceProfile, outRect: Rect) {
        val displayW = dp.getDeviceProperties().widthPx
        val displayH = dp.getDeviceProperties().heightPx
        val topInset = dp.insets.top
        val stripBottom = computeStripBottomScreenPx(context, topInset, topInset)
        val taskbarReserve =
            if (dp.getDeviceProperties().isLargeScreen && !dp.taskbarProfile.isTransientTaskbar) {
                dp.taskbarProfile.height
            } else {
                0
            }
        val bottomReserved = maxOf(dp.insets.bottom, taskbarReserve)
        outRect.set(computeStageRect(context, displayW, displayH, stripBottom, bottomReserved))
    }

    /** Computes the top strip bottom Y in display screen pixels. */
    fun computeStripBottomScreenPx(context: Context, topInsetPx: Int, rootScreenY: Int): Int {
        val res = context.resources
        val statusBarReserve =
            maxOf(topInsetPx, rootScreenY, res.getDimensionPixelSize(R.dimen.desk_overview_status_bar_height))
        val topMargin = res.getDimensionPixelSize(R.dimen.desk_strip_top_margin)
        val stripPad = res.getDimensionPixelSize(R.dimen.desk_strip_padding)
        val cardHeight = res.getDimensionPixelSize(R.dimen.desk_strip_card_height)
        val labelGap = (6f * res.displayMetrics.density).roundToInt()
        val labelHeight = (res.getDimensionPixelSize(R.dimen.desk_strip_label_size) * 1.45f).roundToInt()
        val ringInset = (4f * res.displayMetrics.density).roundToInt() * 2
        return statusBarReserve + topMargin + stripPad + cardHeight + ringInset + labelGap + labelHeight + stripPad
    }

    /**
     * Computes the stage rectangle below the strip that represents a scaled-down projection of the
     * full display (preserving the display's exact aspect ratio and centered horizontally/vertically).
     */
    fun computeStageRect(
        context: Context,
        displayWidth: Int,
        displayHeight: Int,
        stripBottomPx: Int,
        bottomReservedPx: Int,
    ): Rect {
        if (displayWidth <= 0 || displayHeight <= 0) return Rect()
        val res = context.resources
        val topGap = res.getDimensionPixelSize(R.dimen.desk_stage_top_gap)
        val sideMargin = res.getDimensionPixelSize(R.dimen.desk_stage_side_margin)
        val bottomMargin = res.getDimensionPixelSize(R.dimen.desk_stage_bottom_margin)

        val availLeft = sideMargin
        val availTop = stripBottomPx + topGap
        val availRight = (displayWidth - sideMargin).coerceAtLeast(availLeft + 1)
        val availBottom = (displayHeight - bottomReservedPx - bottomMargin).coerceAtLeast(availTop + 1)
        val availW = (availRight - availLeft).toFloat()
        val availH = (availBottom - availTop).toFloat()

        val scale = min(availW / displayWidth.toFloat(), availH / displayHeight.toFloat())
        val stageW = (displayWidth * scale).roundToInt()
        val stageH = (displayHeight * scale).roundToInt()
        val left = availLeft + ((availW - stageW) / 2f).roundToInt()
        val top = availTop + ((availH - stageH) / 2f).roundToInt()
        return Rect(left, top, left + stageW, top + stageH)
    }

    /**
     * Computes the centered large window rect for a standalone fullscreen app inside [stageRect].
     */
    fun computeFullscreenWindowRect(context: Context, stageRect: Rect): Rect {
        if (stageRect.isEmpty) return Rect()
        val outValue = TypedValue()
        context.resources.getValue(R.dimen.desk_fullscreen_task_scale, outValue, true)
        val fraction = outValue.float.coerceIn(0.55f, 0.96f)
        val w = (stageRect.width() * fraction).roundToInt()
        val h = (stageRect.height() * fraction).roundToInt()
        val left = stageRect.left + (stageRect.width() - w) / 2
        val top = stageRect.top + (stageRect.height() - h) / 2
        return Rect(left, top, left + w, top + h)
    }

    /**
     * Arranges all visible freeform windows of a desk into non-overlapping, balanced, centered
     * ("exploded" / 铺开) rectangles inside [stageRect], matching AOSP's `DesktopTaskView`
     * live-tile projection (`BaseContainerInterface.getTaskDimension` + `OrganizeDesktopTasksUseCase`
     * + uniform `widthScale` projection) to the exact pixel so there is zero size jump when
     * [CustomRecentsRootView] takes over at the end of the entering Recents transition.
     */
    fun organizeDeskWindowsIntoStage(
        context: Context,
        dp: DeviceProfile?,
        windows: List<OverviewWindowInfo>,
        displayWidth: Int,
        displayHeight: Int,
        stageRect: Rect,
    ): Map<Int, Rect> {
        if (windows.isEmpty() || displayWidth <= 0 || displayHeight <= 0 || stageRect.isEmpty) {
            return emptyMap()
        }
        val taskDim = PointF(displayWidth.toFloat(), displayHeight.toFloat())
        if (dp != null) {
            BaseContainerInterface.getTaskDimension(dp, taskDim)
        }
        val taskW = taskDim.x.toInt().coerceAtLeast(1)
        val taskH = taskDim.y.toInt().coerceAtLeast(1)
        val widthScale = stageRect.width().toFloat() / taskW.toFloat()
        val heightScale = stageRect.height().toFloat() / taskH.toFloat()
        if (widthScale <= 0f || heightScale <= 0f) return emptyMap()

        val res = context.resources
        val layoutConfig =
            DesktopLayoutConfig(
                desktopBounds = Rect(0, 0, taskW, taskH),
                topBottomMarginOneRow =
                    (res.getDimensionPixelSize(R.dimen.desktop_top_bottom_margin_one_row) /
                            heightScale)
                        .toInt(),
                topMarginMultiRows =
                    (res.getDimensionPixelSize(R.dimen.desktop_top_margin_multi_rows) / heightScale)
                        .toInt(),
                bottomMarginMultiRows =
                    (res.getDimensionPixelSize(R.dimen.desktop_bottom_margin_multi_rows) /
                            heightScale)
                        .toInt(),
                leftRightMarginOneRow =
                    (res.getDimensionPixelSize(R.dimen.desktop_left_right_margin_one_row) /
                            widthScale)
                        .toInt(),
                leftRightMarginMultiRows =
                    (res.getDimensionPixelSize(R.dimen.desktop_left_right_margin_multi_rows) /
                            widthScale)
                        .toInt(),
                horizontalPaddingBetweenTasks =
                    (res.getDimensionPixelSize(R.dimen.desktop_horizontal_padding_between_tasks) /
                            widthScale)
                        .toInt(),
                verticalPaddingBetweenTasks =
                    (res.getDimensionPixelSize(R.dimen.desktop_vertical_padding_between_tasks) /
                            heightScale)
                        .toInt(),
                minTaskWidth =
                    (res.getDimensionPixelSize(R.dimen.desktop_min_task_width) / widthScale)
                        .toInt(),
                maxRows = res.getInteger(R.integer.desktop_layout_max_rows),
            )

        val inputBounds =
            windows.mapNotNull { win ->
                if (win.isMinimized || win.bounds.isEmpty) null
                else TaskPosition.Rendered(taskId = win.taskId, bounds = Rect(win.bounds))
            }
        if (inputBounds.isEmpty()) return emptyMap()

        val organized = organizeDesktopTasksUseCase(inputBounds, layoutConfig)
        val result = LinkedHashMap<Int, Rect>(organized.size)
        // Match DesktopTaskView.positionTaskWindows(): scale both X and Y uniformly by widthScale
        // so live surfaces preserve exact desktop aspect ratio and match the entering live-tile rect.
        for (pos in organized) {
            if (pos is TaskPosition.Rendered && !pos.bounds.isEmpty) {
                val left = stageRect.left + (pos.bounds.left * widthScale).roundToInt()
                val top = stageRect.top + (pos.bounds.top * widthScale).roundToInt()
                val width = (pos.bounds.width() * widthScale).roundToInt().coerceAtLeast(1)
                val height = (pos.bounds.height() * widthScale).roundToInt().coerceAtLeast(1)
                result[pos.taskId] = Rect(left, top, left + width, top + height)
            }
        }
        return result
    }

    /**
     * Projects a freeform desktop window's display-space [windowBounds] into [stageRect] using a
     * uniform scale factor (`scaleX == scaleY`) so the window keeps its exact desktop aspect ratio
     * and relative position without vertical/horizontal squishing.
     */
    fun mapWindowToStageRect(
        windowBounds: Rect,
        displayWidth: Int,
        displayHeight: Int,
        stageRect: Rect,
    ): Rect {
        if (windowBounds.isEmpty || displayWidth <= 0 || displayHeight <= 0 || stageRect.isEmpty) {
            return Rect()
        }
        val scale = min(
            stageRect.width().toFloat() / displayWidth.toFloat(),
            stageRect.height().toFloat() / displayHeight.toFloat(),
        )
        val left = stageRect.left + (windowBounds.left * scale).roundToInt()
        val top = stageRect.top + (windowBounds.top * scale).roundToInt()
        val width = (windowBounds.width() * scale).roundToInt().coerceAtLeast(1)
        val height = (windowBounds.height() * scale).roundToInt().coerceAtLeast(1)
        return Rect(left, top, left + width, top + height)
    }

    fun getFullscreenCornerRadiusPx(context: Context): Float =
        12f * context.resources.displayMetrics.density

    fun getFreeformCornerRadiusPx(context: Context): Float =
        10f * context.resources.displayMetrics.density
}

/** A single window belonging to a desk or a standalone fullscreen task. */
data class OverviewWindowInfo(
    val taskId: Int,
    /** Full window bounds in display pixels (matching WM Shell's windowConfiguration.bounds). */
    val bounds: Rect,
    val isMinimized: Boolean,
    val title: String,
    val packageName: String,
    val thumbnail: Bitmap? = null,
)

/** One card in the top strip: either a virtual desktop or a standalone fullscreen app. */
data class OverviewItemInfo(
    val isFullscreen: Boolean,
    /** Desk id when [isFullscreen] is false; fullscreen task id when [isFullscreen] is true. */
    val itemId: Int,
    /** 1-based desktop index for desks; 0 for fullscreen apps. */
    val deskNumber: Int,
    val label: String,
    /** Windows ordered front-to-back (topmost window first). */
    val windows: List<OverviewWindowInfo>,
) {
    /** Stable unique key across refreshes (positive for desks, negative for fullscreen tasks). */
    val itemKey: Int
        get() = if (isFullscreen) -itemId else itemId
}

/** Complete ordered overview snapshot returned by WM Shell. */
data class OverviewStateData(
    val displayId: Int,
    val sourceIsFullscreen: Boolean,
    val sourceItemId: Int,
    val canCreateDesk: Boolean,
    val items: List<OverviewItemInfo>,
) {
    val sourceItemKey: Int
        get() = if (sourceItemId < 0) INVALID_KEY else if (sourceIsFullscreen) -sourceItemId else sourceItemId

    companion object {
        const val INVALID_KEY = 0
    }
}

/**
 * Resolved placement of one live window inside the stage.
 *
 * - [screenRect]: display screen coordinates (sent directly to WM Shell `presentOverviewItem`).
 * - [localRect] / [localRectF]: coordinates relative to [CustomRecentsRootView] (used for
 *   backdrop cutouts, stage drawing, and touch hit-testing — accounts for DragLayer's top offset).
 */
data class WindowPresentationSlot(
    val window: OverviewWindowInfo,
    val screenRect: Rect,
    val localRect: Rect,
    val localRectF: RectF = RectF(localRect),
)
