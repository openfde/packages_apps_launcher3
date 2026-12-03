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
import android.graphics.Rect
import com.android.launcher3.R

/**
 * Process wide switch that tells the overview state machines whether the running Launcher shows
 * virtual desktops ("desks").
 *
 * Overview used to render every desk side by side: on large screens tasks are laid out as a grid
 * (one large tile plus two rows of smaller tiles) and desks are regular carousel pages. The
 * redesigned desk overview shows a single desk at a time, centred, and moves desk switching to
 * [DeskStripView] at the top of the screen.
 *
 * Two changes are needed for that, and both have to be consistent between the *view layout* and the
 * *gesture animations*, otherwise the swipe-up animation ends in a different place than the settled
 * layout:
 *
 *  1. `LauncherState#displayOverviewTasksAsGrid` must return `false`, so overview is not laid out as
 *     a grid and the gesture does not animate the running task into a grid slot.
 *  2. `Launcher#getNormalOverviewScaleAndOffset` must return `{1f, 1f}`, which is how Android phone
 *     gesture navigation already expresses "one page at a time": neighbouring pages are pushed
 *     exactly to the screen edges instead of peeking.
 *
 * The flag is set by [com.android.quickstep.views.RecentsView] once it knows whether the display it
 * belongs to supports desktop mode, i.e. before the first overview transition can run.
 */
object DeskOverview {

    /**
     * Master switch for the single desk overview. Set to `false` to fall back to the AOSP carousel
     * and grid behaviour without touching anything else.
     */
    const val ENABLED = true

    /**
     * Whether overview asks the shell to present a fullscreen window at the stage rect.
     *
     * On: [com.android.quickstep.views.RecentsView] asks the shell
     * ([com.android.quickstep.SystemUiProxy#showTaskInOverview]) to move the real task surface to
     * the card rect, so the card shows the live window instead of a one frame snapshot, and the
     * window stops sitting behind the launcher where the transparent desk cards would show it as a
     * ghost. The shell blocks input on the presented surface while it is on screen; leaving
     * overview (or swiping to another page) asks it to put the task back to fullscreen.
     */
    const val FULLSCREEN_OVERVIEW_PRESENTATION = false

    /**
     * Whether the transform that places a fullscreen window inside its overview card is expressed
     * in the page's own coordinate space. [com.android.quickstep.views.RecentsView] applies the
     * transform through the task view simulator, which works relative to the page it belongs to, so
     * the target rect (computed in screen coordinates) is moved to the page origin first.
     *
     * Flip this to false if the window ends up offset by the card's top left corner.
     */
    const val FULLSCREEN_PRESENTATION_PAGE_LOCAL = true

    /**
     * Whether a fullscreen window page fills the whole screen instead of being limited to the desk
     * stage. When this is on, [com.android.quickstep.views.RecentsView] keeps no stage padding and
     * sizes those pages to the display, so the window is shown full bleed.
     */
    const val FULL_BLEED_FULLSCREEN = false

    /**
     * Whether the real fullscreen window is moved into its overview card.
     *
     * Off: the launcher window is transparent and sits above that window, so moving it into the
     * card makes it visible through every transparent part of the launcher - the fullscreen page
     * paints an opaque snapshot over it (one frame), and the transparent desk cards show it as a
     * ghost. With this off, the window stays where the shell put it and the card shows its snapshot.
     */
    const val PRESENT_FULLSCREEN_WINDOW_IN_CARD = true

    @Volatile private var deskModeSupported = false

    /** Called by [com.android.quickstep.views.RecentsView] when it attaches to a display. */
    @JvmStatic
    fun setDeskModeSupported(supported: Boolean) {
        deskModeSupported = supported
    }

    /**
     * Whether overview should render a single desk at a time. This is a device level property and
     * is intentionally cheap: it is read from the state and animation code which runs on every
     * layout.
     */
    @JvmStatic
    fun isEnabled(): Boolean = ENABLED && deskModeSupported

    /** Whether the grid overview layout should be used for the given state. */
    @JvmStatic
    fun shouldUseGridOverview(stateWantsGrid: Boolean): Boolean = stateWantsGrid && !isEnabled()

    /**
     * Vertical space the status bar takes away from the top of overview.
     *
     * In desktop mode the status bar is drawn over the launcher window and is not reported as a
     * window inset, so overview reserves
     * [com.android.launcher3.R.dimen.desk_overview_status_bar_height] at the top by itself. When
     * the platform *does* report the inset the extra reservation becomes zero, so the status bar is
     * never accounted for twice.
     */
    @JvmStatic
    fun getStatusBarOffset(context: Context, insetsTop: Int): Int {
        val statusBar = context.resources.getDimensionPixelSize(
            R.dimen.desk_overview_status_bar_height
        )
        return maxOf(statusBar, insetsTop) - insetsTop
    }

    /** Top of the desk strip: below the status bar plus the configured breathing room. */
    @JvmStatic
    fun getStripTop(context: Context, insetsTop: Int): Int {
        if (!isEnabled()) {
            return 0
        }
        val res = context.resources
        return insetsTop +
            getStatusBarOffset(context, insetsTop) +
            res.getDimensionPixelSize(R.dimen.desk_overview_extra_top_offset) +
            res.getDimensionPixelSize(R.dimen.desk_strip_top_margin)
    }

    /** Height of the strip content (one row of desk thumbnails), separator excluded. */
    @JvmStatic
    fun getStripContentHeight(context: Context): Int {
        val padding = context.resources.getDimensionPixelSize(R.dimen.desk_strip_padding)
        return context.resources.getDimensionPixelSize(R.dimen.desk_strip_card_height) +
            padding * 2
    }

    /**
     * Top of the overview stage: everything below the strip, which is the area the desk fills.
     *
     * The strip sits above the stage and the stage gets the rest of the screen; the desk preview is
     * then fitted into the stage instead of being a floating card with a fixed maximum scale, so
     * the screen is used edge to edge like the reference design.
     */
    @JvmStatic
    fun getStageTop(context: Context, insetsTop: Int): Int {
        if (!isEnabled()) {
            return 0
        }
        val gap = context.resources.getDimensionPixelSize(R.dimen.desk_stage_top_gap)
        return getStripTop(context, insetsTop) + getStripContentHeight(context) + gap
    }

    /**
     * Rect a fullscreen window is shown in when it is the page on screen in overview: a share of the
     * stage, centred, so it does not fill the screen and the desk strip stays part of the picture.
     */
    @JvmStatic
    fun getFullscreenTaskSize(context: Context, stageRect: Rect, outRect: Rect) {
        outRect.set(stageRect)
        if (stageRect.isEmpty) {
            return
        }
        val scale = context.resources.getFloat(R.dimen.desk_fullscreen_task_scale)
        val width = (stageRect.width() * scale).toInt()
        val height = (stageRect.height() * scale).toInt()
        outRect.inset((stageRect.width() - width) / 2, (stageRect.height() - height) / 2)
    }
}
