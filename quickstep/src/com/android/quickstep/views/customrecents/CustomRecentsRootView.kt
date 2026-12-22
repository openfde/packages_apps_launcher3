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
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.Keep
import com.android.launcher3.DeviceProfile
import com.android.launcher3.R
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.android.launcher3.util.Executors.UI_HELPER_EXECUTOR
import com.android.systemui.shared.system.ActivityManagerWrapper
import com.android.systemui.shared.system.TaskStackChangeListener
import com.android.systemui.shared.system.TaskStackChangeListeners
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/**
 * Self-contained single-screen Recents / Mission Control overlay hosted directly inside
 * QuickstepLauncher's DragLayer.
 *
 * Owns one single source of truth ([state] + [selectedItemKey]) supplied by WM Shell's
 * `DesktopTasksController` so that strip ordering, `Ctrl+Left/Right` ordering, source card
 * selection, live window surface transforms, and backdrop cutouts are always 100% consistent.
 */
class CustomRecentsRootView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    interface HostCallback {
        /** Return Launcher to its normal state after overview commits or closes. */
        fun onCustomRecentsClosed()

        /** Provide current DeviceProfile for accurate taskbar/insets stage geometry. */
        fun getHostDeviceProfile(): DeviceProfile?
    }

    var hostCallback: HostCallback? = null

    private val density = resources.displayMetrics.density

    private val backdropView = CustomRecentsBackdropView(context)
    private val stageView = CustomDeskStageView(context)
    private val stripView = CustomDeskStripView(context)
    private val dragGhostView = createDragGhostView(context)
    private val toastView = createToastView(context)

    private var state: OverviewStateData? = null
    private var selectedItemKey: Int = OverviewStateData.INVALID_KEY
    private var currentSlots: List<WindowPresentationSlot> = emptyList()
    private val thumbnails = HashMap<Int, Bitmap>()
    private val requestedThumbnails = HashSet<Int>()

    private var topInsetPx: Int = 0
    private var bottomInsetPx: Int = 0
    private var rootScreenX: Int = 0
    private var rootScreenY: Int = 0
    private var lastStripHeight: Int = 0
    private val rootScreenLoc = IntArray(2)
    /** Stage rect in display screen coordinates (sent to WM Shell). */
    private var stageScreenRect = Rect()
    /** Stage rect in CustomRecentsRootView-local coordinates (used for drawing/cutouts). */
    private var stageLocalRect = Rect()
    private var stripBottomScreenPx: Int = 0

    private var isOpen: Boolean = false
    private var isExiting: Boolean = false
    private var preBoundForCurrentEntry: Boolean = false
    private var pendingSwitchPresentRunnable: Runnable? = null
    private var draggingTaskId: Int = -1
    private var dragGhostBaseWidth: Int = 0
    private var dragGhostBaseHeight: Int = 0
    private var dragStartRawY: Float = 0f

    private val hideToastRunnable = Runnable {
        toastView.animate()
            .alpha(0f)
            .translationY(16f * density)
            .setDuration(200)
            .withEndAction { toastView.visibility = GONE }
            .start()
    }

    private var taskStackListenerRegistered: Boolean = false

    private val taskStackListener =
        object : TaskStackChangeListener {
            override fun onTaskRemoved(taskId: Int) {
                onExternalTasksChanged()
            }

            override fun onTaskStackChanged() {
                onExternalTasksChanged()
            }
        }

    private val deferredRefreshRunnable = Runnable {
        if (isOpen && !isExiting) {
            refreshStateFromShell(preserveSelection = true)
        }
    }

    val isOverviewOpen: Boolean
        get() = isOpen

    init {
        visibility = GONE
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        clipChildren = false
        clipToPadding = false

        addView(backdropView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        backdropView.onWallpaperLoaded = { bmp ->
            if (isOpen || preBoundForCurrentEntry) {
                stripView.updateWallpaper(bmp)
            }
        }
        addView(stageView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(
            stripView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP),
        )
        addView(
            dragGhostView,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START),
        )
        val toastLp = LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        ).apply {
            bottomMargin = (36f * density).roundToInt()
        }
        addView(toastView, toastLp)

        stripView.callback =
            object : CustomDeskStripView.Callback {
                override fun onCardSelected(item: OverviewItemInfo) {
                    if (!isOpen || isExiting) return
                    if (item.itemKey == selectedItemKey) {
                        commitAndExit()
                    } else {
                        switchToItemKey(item.itemKey, animate = true)
                    }
                }

                override fun onCardCloseRequested(item: OverviewItemInfo) {
                    if (!isOpen || isExiting) return
                    closeItem(item)
                }

                override fun onCardUnfullscreenRequested(item: OverviewItemInfo) {
                    if (!isOpen || isExiting) return
                    unfullscreenItem(item)
                }

                override fun onCreateDeskRequested() {
                    if (!isOpen || isExiting) return
                    createNewDesk()
                }
            }

        stageView.callback =
            object : CustomDeskStageView.Callback {
                override fun onStageCommitClicked() {
                    if (!isOpen || isExiting) return
                    commitAndExit()
                }

                override fun onMinimizedWindowClicked(taskId: Int) {
                    if (!isOpen || isExiting) return
                    commitAndExit(focusTaskId = taskId)
                }

                override fun onWindowCloseClicked(taskId: Int) {
                    if (!isOpen || isExiting) return
                    closeStageWindow(taskId)
                }

                override fun onWindowDragStarted(taskId: Int, startRect: Rect, thumbnail: Bitmap?) {
                    handleWindowDragStarted(taskId, startRect, thumbnail)
                }

                override fun onWindowDragMoved(rawX: Float, rawY: Float) {
                    handleWindowDragMoved(rawX, rawY)
                }

                override fun onWindowDragEnded(taskId: Int, rawX: Float, rawY: Float) {
                    handleWindowDragEnded(taskId, rawX, rawY)
                }

                override fun onSlideTransitionFinished() {
                    if (!isOpen || isExiting) return
                    applyLiveCutoutsForCurrentItem()
                }
            }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (isOpen) {
            // Prevent DragLayer touch controllers from stealing upward drags on windows.
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val bars = insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars())
        if (bars.top != topInsetPx || bars.bottom != bottomInsetPx) {
            topInsetPx = bars.top
            bottomInsetPx = bars.bottom
            recomputeGeometry()
            if (isOpen && !isExiting) {
                currentSlots = computeSlotsForItem(currentSelectedItem())
                if (!stageView.isSlideAnimating) {
                    stageView.bindImmediate(currentSelectedItem(), currentSlots)
                }
                presentCurrentItem(applyCutoutsImmediately = !stageView.isSlideAnimating)
            }
        }
        return super.onApplyWindowInsets(insets)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val prevX = rootScreenX
        val prevY = rootScreenY
        val curStripH = stripView.height
        updateRootScreenOffset()
        if (changed || prevX != rootScreenX || prevY != rootScreenY || lastStripHeight != curStripH) {
            lastStripHeight = curStripH
            recomputeGeometry()
            if (isOpen && !isExiting && width > 0 && height > 0) {
                currentSlots = computeSlotsForItem(currentSelectedItem())
                if (!stageView.isSlideAnimating) {
                    stageView.bindImmediate(currentSelectedItem(), currentSlots)
                }
                presentCurrentItem(applyCutoutsImmediately = !stageView.isSlideAnimating)
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateRootScreenOffset()
        recomputeGeometry()
        if (isOpen && !isExiting && w > 0 && h > 0) {
            currentSlots = computeSlotsForItem(currentSelectedItem())
            if (!stageView.isSlideAnimating) {
                stageView.bindImmediate(currentSelectedItem(), currentSlots)
            }
            presentCurrentItem(applyCutoutsImmediately = !stageView.isSlideAnimating)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        activeInstanceRef = WeakReference(this)
        // Pre-warm the mirrored wallpaper bitmap so even the very first Recents entry
        // already has the Gaussian-blurred backdrop ready on frame 0.
        post { backdropView.refreshWallpaper() }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (activeInstanceRef?.get() === this) {
            activeInstanceRef = null
        }
    }

    /**
     * Prepares the blurred backdrop AND pre-populates the top desk strip when a Recents entry
     * gesture/animation starts (while RecentsTransition still renders the moving windows on top of
     * Launcher). Subsequent [onHostTransitionProgressChanged] calls fade the backdrop and top
     * strip in together frame-by-frame in lockstep with the entering animation.
     */
    @JvmOverloads
    fun prepareEnterTransition(preferredSourceKey: Int = OverviewStateData.INVALID_KEY) {
        if (isOpen) return
        backdropView.refreshWallpaper()
        backdropView.clearLiveCutouts()
        recomputeGeometry()
        stageView.visibility = INVISIBLE
        dragGhostView.visibility = GONE

        if (!preBoundForCurrentEntry) {
            val preview = CustomRecentsProxy.getOverviewState(context, currentDisplayId())
            if (preview != null && preview.items.isNotEmpty()) {
                preBoundForCurrentEntry = true
                state = preview
                selectedItemKey =
                    when {
                        preferredSourceKey != OverviewStateData.INVALID_KEY &&
                            preview.items.any { it.itemKey == preferredSourceKey } -> preferredSourceKey
                        preview.items.any { it.itemKey == preview.sourceItemKey } -> preview.sourceItemKey
                        else -> preview.items.first().itemKey
                    }
                submitStrip()
                requestThumbnailsForState(preview, forceRefreshCurrent = false)
                stripView.animate().cancel()
                stripView.visibility = VISIBLE
                stripView.alpha = 1f
            } else {
                stripView.visibility = INVISIBLE
                stripView.alpha = 0f
            }
        } else if (
            preferredSourceKey != OverviewStateData.INVALID_KEY &&
                preferredSourceKey != selectedItemKey &&
                state?.items?.any { it.itemKey == preferredSourceKey } == true
        ) {
            selectedItemKey = preferredSourceKey
            submitStrip()
        }

        if (visibility != VISIBLE) {
            visibility = VISIBLE
            alpha = 0f
        }
    }

    /**
     * Tracks AOSP Recents entry progress (`contentAlpha * (1 - fullscreenProgress)`):
     * - From Desktop/App (`BACKGROUND_APP -> OVERVIEW`), `contentAlpha == 1` while
     *   `fullscreenProgress` animates smoothly `1 -> 0` inside `createBackgroundToOverviewAnim`,
     *   fading the Gaussian-blurred wallpaper and top strip in *behind* the exploding live windows.
     * - From Home (`NORMAL -> OVERVIEW`), `fullscreenProgress == 0` while `contentAlpha` animates
     *   `0 -> 1`.
     */
    fun onHostTransitionProgressChanged(contentAlpha: Float, fullscreenProgress: Float) {
        if (isOpen || isExiting) return
        val progress = (contentAlpha * (1f - fullscreenProgress)).coerceIn(0f, 1f)
        if (progress > 0.001f) {
            if (visibility != VISIBLE) {
                prepareEnterTransition()
            }
            animate().cancel()
            alpha = progress
        } else if (visibility == VISIBLE) {
            animate().cancel()
            alpha = 0f
            visibility = GONE
        }
    }

    /** Opens the custom Recents overview session for the current display. */
    fun openOverview(): Boolean {
        val displayId = currentDisplayId()
        if (!CustomRecentsProxy.isAvailable(context)) {
            Log.w(TAG, "openOverview: FDE_RECENTS binder not available")
            return false
        }
        removeCallbacks(deferredRefreshRunnable)
        cancelPendingSwitchPresent()
        isExiting = false
        draggingTaskId = -1
        dragGhostView.visibility = GONE
        stageView.resetDragState()
        stripView.clearDragTarget()

        val prevState = state
        val prevSelectedKey = selectedItemKey
        val wasPreBound = preBoundForCurrentEntry
        preBoundForCurrentEntry = false

        val snapshot = CustomRecentsProxy.enterOverviewSession(context, displayId)
        if (snapshot == null || snapshot.items.isEmpty()) {
            Log.w(TAG, "openOverview: empty snapshot from shell")
            CustomRecentsProxy.cancelOverviewSession(context, displayId)
            return false
        }

        state = snapshot
        // Always start on the exact desk or fullscreen app the user came from.
        selectedItemKey =
            if (snapshot.items.any { it.itemKey == snapshot.sourceItemKey }) {
                snapshot.sourceItemKey
            } else {
                snapshot.items.first().itemKey
            }
        isOpen = true
        // Close any open Dock context menu or hover preview popup when entering Recents.
        try {
            context.sendBroadcast(
                Intent(ACTION_DISMISS_DOCK_POPUPS).setPackage(context.packageName)
            )
        } catch (_: Throwable) {
            // Best effort only.
        }
        if (!taskStackListenerRegistered) {
            TaskStackChangeListeners.getInstance().registerTaskStackListener(taskStackListener)
            taskStackListenerRegistered = true
        }

        backdropView.refreshWallpaper()
        recomputeGeometry()

        val selected = currentSelectedItem()
        currentSlots = computeSlotsForItem(selected)
        stageView.bindImmediate(selected, currentSlots)
        val stripUnchanged =
            wasPreBound &&
                stripView.visibility == VISIBLE &&
                prevSelectedKey == selectedItemKey &&
                prevState?.items == snapshot.items &&
                prevState.canCreateDesk == snapshot.canCreateDesk
        if (!stripUnchanged) {
            submitStrip()
        }

        // Backdrop (and pre-bound strip) were already faded in smoothly during entry.
        val alreadyPreRevealed = (visibility == VISIBLE && alpha > 0.1f)
        val stripAlreadyVisible = alreadyPreRevealed && stripView.visibility == VISIBLE && stripView.alpha > 0.5f
        visibility = VISIBLE
        animate().cancel()
        if (alreadyPreRevealed) {
            alpha = 1f
        } else {
            alpha = 0f
            animate().alpha(1f).setDuration(OPEN_FADE_MS).start()
        }
        stageView.visibility = VISIBLE
        stripView.visibility = VISIBLE
        stripView.animate().cancel()
        if (stripAlreadyVisible) {
            stripView.alpha = 1f
        } else {
            stripView.alpha = 0f
            stripView.animate().alpha(1f).setDuration(STRIP_FADE_MS).start()
        }
        requestFocus()

        presentCurrentItem(applyCutoutsImmediately = true)
        requestThumbnailsForState(snapshot, forceRefreshCurrent = true)
        // Re-sync once layout settles in case initial width/height was 0 before first measure.
        post {
            if (isOpen && !isExiting) {
                recomputeGeometry()
                currentSlots = computeSlotsForItem(currentSelectedItem())
                stageView.bindImmediate(currentSelectedItem(), currentSlots)
                presentCurrentItem(applyCutoutsImmediately = true)
            }
        }

        Log.i(
            TAG,
            "openOverview display=$displayId items=${snapshot.items.size} " +
                "sourceKey=${snapshot.sourceItemKey} selectedKey=$selectedItemKey",
        )
        return true
    }

    /** Switches to the adjacent card (-1 left, +1 right), clamped at ends without wrap. */
    fun switchAdjacent(direction: Int): Boolean {
        if (!isOpen || isExiting) return false
        val items = state?.items ?: return false
        if (items.size <= 1) return false
        val currentIdx = items.indexOfFirst { it.itemKey == selectedItemKey }
        if (currentIdx < 0) return false
        val targetIdx = (currentIdx + direction).coerceIn(0, items.lastIndex)
        if (targetIdx == currentIdx) return false
        switchToItemKey(items[targetIdx].itemKey, animate = true)
        return true
    }

    /** Handles keyboard navigation while overview is open (`Ctrl+Left/Right`, `Esc`, `Enter`). */
    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (!isOpen || isExiting) return false
        val keyCode = event.keyCode
        if (
            (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) &&
                event.isCtrlPressed &&
                !event.isAltPressed &&
                !event.isMetaPressed &&
                !event.isShiftPressed
        ) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                switchAdjacent(if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
            }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_H && event.isCtrlPressed &&
            !event.isAltPressed && !event.isMetaPressed && !event.isShiftPressed
        ) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                commitAndExit()
            }
            return true
        }
        if (
            keyCode == KeyEvent.KEYCODE_ESCAPE ||
                keyCode == KeyEvent.KEYCODE_ENTER ||
                keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
                keyCode == KeyEvent.KEYCODE_SPACE
        ) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                commitAndExit()
            }
            return true
        }
        return false
    }

    /** Commits the currently selected desk or fullscreen app and exits overview. */
    @JvmOverloads
    fun commitAndExit(focusTaskId: Int = -1) {
        if (!isOpen || isExiting) return
        isExiting = true
        removeCallbacks(deferredRefreshRunnable)
        cancelPendingSwitchPresent()
        stageView.cancelSlideAnimation()
        stageView.resetDragState()
        dragGhostView.visibility = GONE
        stripView.clearDragTarget()
        draggingTaskId = -1

        val selected = currentSelectedItem()
        val displayId = currentDisplayId()
        backdropView.clearLiveCutouts()

        if (selected != null) {
            CustomRecentsProxy.commitAndExitOverview(
                context = context,
                displayId = displayId,
                isFullscreen = selected.isFullscreen,
                itemId = selected.itemId,
                focusTaskId = focusTaskId,
            )
            Log.i(
                TAG,
                "commitAndExit display=$displayId fs=${selected.isFullscreen} id=${selected.itemId} focusTask=$focusTaskId",
            )
        } else {
            CustomRecentsProxy.cancelOverviewSession(context, displayId)
        }

        finishHideInternal(notifyHost = true)
    }

    /**
     * Safety cleanup when Launcher leaves OVERVIEW state externally (e.g. Home key, screen off,
     * taskbar app launch). Restores all WM Shell surfaces and hides the overlay.
     */
    fun cancelAndHide() {
        preBoundForCurrentEntry = false
        if (!isOpen && visibility != VISIBLE) return
        isExiting = true
        removeCallbacks(deferredRefreshRunnable)
        cancelPendingSwitchPresent()
        stageView.cancelSlideAnimation()
        stageView.resetDragState()
        dragGhostView.visibility = GONE
        stripView.clearDragTarget()
        draggingTaskId = -1
        backdropView.clearLiveCutouts()

        CustomRecentsProxy.cancelOverviewSession(context, currentDisplayId())
        Log.i(TAG, "cancelAndHide cleaned up display=${currentDisplayId()}")
        finishHideInternal(notifyHost = false)
    }

    /** Called by host when RecentTasks change while overview is open (e.g. app closed externally). */
    fun onExternalTasksChanged() {
        if (!isOpen || isExiting || draggingTaskId >= 0) return
        removeCallbacks(deferredRefreshRunnable)
        postDelayed(deferredRefreshRunnable, 150L)
    }

    /** Re-applies live surface transforms after an entering RecentsTransition finishes. */
    fun reapplyCurrentPresentation() {
        if (!isOpen || isExiting) return
        recomputeGeometry()
        currentSlots = computeSlotsForItem(currentSelectedItem())
        if (!stageView.isSlideAnimating) {
            stageView.bindImmediate(currentSelectedItem(), currentSlots)
        }
        presentCurrentItem(applyCutoutsImmediately = !stageView.isSlideAnimating)
    }

    private fun finishHideInternal(notifyHost: Boolean) {
        if (taskStackListenerRegistered) {
            TaskStackChangeListeners.getInstance().unregisterTaskStackListener(taskStackListener)
            taskStackListenerRegistered = false
        }
        isOpen = false
        isExiting = false
        preBoundForCurrentEntry = false
        state = null
        selectedItemKey = OverviewStateData.INVALID_KEY
        currentSlots = emptyList()
        requestedThumbnails.clear()
        animate().cancel()
        visibility = GONE
        alpha = 0f
        if (notifyHost) {
            hostCallback?.onCustomRecentsClosed()
        }
    }

    private fun switchToItemKey(targetKey: Int, animate: Boolean) {
        val currentState = state ?: return
        val oldIdx = currentState.items.indexOfFirst { it.itemKey == selectedItemKey }
        val newIdx = currentState.items.indexOfFirst { it.itemKey == targetKey }
        if (newIdx < 0) return

        // Refresh snapshots of the item we are leaving so its strip miniature stays up to date.
        if (oldIdx >= 0) {
            refreshLiveThumbnailsAsync(currentState.items[oldIdx])
        }

        val direction = if (oldIdx < 0 || newIdx >= oldIdx) 1 else -1
        selectedItemKey = targetKey
        val nextItem = currentState.items[newIdx]
        currentSlots = computeSlotsForItem(nextItem)
        submitStrip()

        if (animate && oldIdx >= 0 && oldIdx != newIdx) {
            // Cover underlying live swap with solid blurred wallpaper during the 230ms slide.
            // Wait until Launcher's RenderThread submits the solid-blur cover frame (cutouts
            // sealed) BEFORE asking WM Shell to swap live desks, preventing any 1-frame leak
            // of the outgoing desk through the old cutout hole.
            cancelPendingSwitchPresent()
            backdropView.clearLiveCutouts()
            stageView.animateToItem(nextItem, currentSlots, direction)
            invalidate()
            val expectedKey = selectedItemKey
            var dispatched = false
            val dispatchPresent = Runnable {
                if (dispatched) return@Runnable
                dispatched = true
                pendingSwitchPresentRunnable = null
                if (isOpen && !isExiting && selectedItemKey == expectedKey) {
                    presentCurrentItem(applyCutoutsImmediately = !stageView.isSlideAnimating)
                }
            }
            pendingSwitchPresentRunnable = dispatchPresent
            val vto = viewTreeObserver
            if (vto != null && vto.isAlive) {
                vto.registerFrameCommitCallback(dispatchPresent)
                postDelayed(dispatchPresent, 50L)
            } else {
                dispatchPresent.run()
            }
        } else {
            cancelPendingSwitchPresent()
            stageView.bindImmediate(nextItem, currentSlots)
            presentCurrentItem(applyCutoutsImmediately = true)
        }
    }

    private fun cancelPendingSwitchPresent() {
        pendingSwitchPresentRunnable?.let { removeCallbacks(it) }
        pendingSwitchPresentRunnable = null
    }

    private fun createNewDesk() {
        val deskCount = state?.items?.count { !it.isFullscreen } ?: 0
        if (deskCount >= CustomDeskStripView.MAX_DESK_COUNT) {
            Log.i(TAG, "createNewDesk ignored: desk limit (${CustomDeskStripView.MAX_DESK_COUNT}) reached")
            return
        }
        val displayId = currentDisplayId()
        val ok = CustomRecentsProxy.createDeskInOverview(context, displayId)
        Log.i(TAG, "createNewDesk display=$displayId ok=$ok")
        if (ok) {
            // Requirement 3: new desk appears at the end of desks section without switching to it.
            postDelayed({ if (isOpen && !isExiting) refreshStateFromShell(preserveSelection = true) }, 180L)
            postDelayed({ if (isOpen && !isExiting) refreshStateFromShell(preserveSelection = true) }, 500L)
        }
    }

    private fun closeStageWindow(taskId: Int) {
        val selected = currentSelectedItem() ?: return
        if (selected.isFullscreen) {
            // Closing a fullscreen app from the stage follows the exact same neighbor-fallback
            // behavior as clicking its × button on the top strip.
            closeItem(selected)
            return
        }
        val removed = CustomRecentsProxy.closeFullscreenTaskInOverview(context, taskId)
        Log.i(TAG, "closeStageWindow desk=${selected.itemId} task=$taskId -> $removed")
        if (!removed) return

        // Optimistically remove the window from the current desk and re-organize remaining slots.
        val currentState = state
        if (currentState != null) {
            val updatedItems =
                currentState.items.map { item ->
                    if (!item.isFullscreen && item.itemId == selected.itemId) {
                        item.copy(windows = item.windows.filter { it.taskId != taskId })
                    } else {
                        item
                    }
                }
            state = currentState.copy(items = updatedItems)
            thumbnails.remove(taskId)
            requestedThumbnails.remove(taskId)
            val updatedSelected = currentSelectedItem()
            currentSlots = computeSlotsForItem(updatedSelected)
            stageView.bindImmediate(updatedSelected, currentSlots)
            submitStrip()
            presentCurrentItem(applyCutoutsImmediately = true)
        }
        removeCallbacks(deferredRefreshRunnable)
        postDelayed(deferredRefreshRunnable, 300L)
    }

    private fun closeItem(item: OverviewItemInfo) {
        val currentState = state ?: return
        val items = currentState.items
        val desks = items.filter { !it.isFullscreen }
        // Never close the last remaining desk.
        if (!item.isFullscreen && desks.size <= 1) {
            return
        }

        val removeIdx = items.indexOfFirst { it.itemKey == item.itemKey }
        if (removeIdx < 0) return

        // Mirror WM Shell's adjacent-desk migration target (left neighbor, or right neighbor for index 0).
        val targetDeskId =
            if (!item.isFullscreen) {
                val deskIdx = desks.indexOfFirst { it.itemId == item.itemId }
                when {
                    deskIdx > 0 -> desks[deskIdx - 1].itemId
                    deskIdx == 0 && desks.size > 1 -> desks[1].itemId
                    else -> -1
                }
            } else {
                -1
            }

        val closingCurrent = (item.itemKey == selectedItemKey)
        val ok =
            if (item.isFullscreen) {
                CustomRecentsProxy.closeFullscreenTaskInOverview(context, item.itemId)
            } else {
                CustomRecentsProxy.removeDeskInOverview(context, currentDisplayId(), item.itemId)
            }
        Log.i(TAG, "closeItem key=${item.itemKey} fs=${item.isFullscreen} targetDesk=$targetDeskId ok=$ok")
        if (!ok) return

        // Optimistically remove closed item, migrate its windows to the adjacent desk, and re-number desks.
        var nextDeskNum = 1
        val remaining =
            items.filter { it.itemKey != item.itemKey }.map { existing ->
                val merged =
                    if (!item.isFullscreen && !existing.isFullscreen && existing.itemId == targetDeskId && item.windows.isNotEmpty()) {
                        val existingIds = existing.windows.map { it.taskId }.toHashSet()
                        val incoming = item.windows.filter { it.taskId !in existingIds }
                        existing.copy(windows = incoming + existing.windows)
                    } else {
                        existing
                    }
                if (!merged.isFullscreen) merged.copy(deskNumber = nextDeskNum++) else merged
            }
        state = currentState.copy(items = remaining)

        if (remaining.isEmpty()) {
            commitAndExit()
            return
        }

        if (closingCurrent) {
            // Fall back to left neighbor, or right neighbor if index was 0.
            val fallbackIdx = (removeIdx - 1).coerceAtLeast(0).coerceAtMost(remaining.lastIndex)
            val fallbackItem = remaining[fallbackIdx]
            selectedItemKey = fallbackItem.itemKey
            currentSlots = computeSlotsForItem(fallbackItem)
            submitStrip()
            backdropView.clearLiveCutouts()
            stageView.animateToItem(fallbackItem, currentSlots, direction = if (removeIdx > 0) -1 else 1)
            presentCurrentItem(applyCutoutsImmediately = false)
        } else if (!item.isFullscreen && targetDeskId >= 0 && selectedItemKey == targetDeskId) {
            // User was viewing the adjacent desk that just absorbed the closed desk's windows.
            val updatedSelected = currentSelectedItem()
            currentSlots = computeSlotsForItem(updatedSelected)
            stageView.bindImmediate(updatedSelected, currentSlots)
            submitStrip()
            presentCurrentItem(applyCutoutsImmediately = true)
        } else {
            submitStrip()
        }

        removeCallbacks(deferredRefreshRunnable)
        postDelayed(deferredRefreshRunnable, 300L)
    }

    private fun unfullscreenItem(item: OverviewItemInfo) {
        if (!item.isFullscreen) return
        val currentState = state ?: return
        val selected = currentSelectedItem()
        val preferredDeskId = if (selected != null && !selected.isFullscreen) selected.itemId else -1
        val targetDeskId =
            CustomRecentsProxy.unfullscreenTaskInOverview(
                context = context,
                displayId = currentDisplayId(),
                taskId = item.itemId,
                preferredDeskId = preferredDeskId,
            )
        Log.i(TAG, "unfullscreenItem task=${item.itemId} preferred=$preferredDeskId -> targetDesk=$targetDeskId")
        if (targetDeskId < 0) return

        val wasSelected = (item.itemKey == selectedItemKey)
        val restoredWin =
            item.windows.firstOrNull()?.copy(isMinimized = false)
                ?: OverviewWindowInfo(
                    taskId = item.itemId,
                    bounds = Rect(0, 0, resolvedDisplayWidth(), resolvedDisplayHeight()),
                    isMinimized = false,
                    title = item.label,
                    packageName = "",
                )
        var targetDeskNumber = 0
        val updatedItems =
            currentState.items
                .filter { it.itemKey != item.itemKey }
                .map { existing ->
                    if (!existing.isFullscreen && existing.itemId == targetDeskId) {
                        targetDeskNumber = existing.deskNumber
                        val nextWins =
                            if (existing.windows.none { it.taskId == restoredWin.taskId }) {
                                listOf(restoredWin) + existing.windows
                            } else {
                                existing.windows
                            }
                        existing.copy(windows = nextWins)
                    } else {
                        existing
                    }
                }
        state = currentState.copy(items = updatedItems)

        val targetDesk = updatedItems.firstOrNull { !it.isFullscreen && it.itemId == targetDeskId }
        when {
            wasSelected && targetDesk != null -> {
                selectedItemKey = targetDesk.itemKey
                currentSlots = computeSlotsForItem(targetDesk)
                submitStrip()
                backdropView.clearLiveCutouts()
                stageView.animateToItem(targetDesk, currentSlots, direction = -1)
                presentCurrentItem(applyCutoutsImmediately = false)
            }
            selectedItemKey == targetDeskId && targetDesk != null -> {
                currentSlots = computeSlotsForItem(targetDesk)
                stageView.bindImmediate(targetDesk, currentSlots)
                submitStrip()
                presentCurrentItem(applyCutoutsImmediately = true)
            }
            else -> {
                submitStrip()
            }
        }
        if (targetDeskNumber > 0) {
            showToast(resources.getString(R.string.desk_task_moved_toast, targetDeskNumber))
        }

        // Refresh twice so once WM Core commits the new freeform bounds for the unfullscreened
        // window, the exploded stage layout re-tiles using its actual freeform aspect ratio.
        removeCallbacks(deferredRefreshRunnable)
        postDelayed(deferredRefreshRunnable, 220L)
        postDelayed({ if (isOpen && !isExiting) refreshStateFromShell(preserveSelection = true) }, 500L)
    }

    private fun handleWindowDragStarted(taskId: Int, startLocalRect: Rect, thumbnail: Bitmap?) {
        if (!isOpen || isExiting) return
        draggingTaskId = taskId
        dragGhostBaseWidth = startLocalRect.width().coerceAtLeast((140f * density).roundToInt())
        dragGhostBaseHeight = startLocalRect.height().coerceAtLeast((90f * density).roundToInt())
        dragStartRawY = startLocalRect.exactCenterY() + rootScreenY

        // Hide the live window surface & close its cutout hole immediately.
        presentCurrentItem(applyCutoutsImmediately = true)

        // Show screenshot ghost immediately.
        bindGhostBitmap(thumbnail)
        val lp = dragGhostView.layoutParams
        lp.width = dragGhostBaseWidth
        lp.height = dragGhostBaseHeight
        dragGhostView.layoutParams = lp
        dragGhostView.scaleX = DRAG_START_SCALE
        dragGhostView.scaleY = DRAG_START_SCALE
        dragGhostView.alpha = 0.94f
        dragGhostView.visibility = VISIBLE

        // Refresh the ghost snapshot asynchronously so it reflects the latest live frame.
        UI_HELPER_EXECUTOR.execute {
            val fresh =
                try {
                    ActivityManagerWrapper.getInstance().takeTaskThumbnail(taskId)?.thumbnail
                } catch (_: Throwable) {
                    null
                }
            if (fresh != null && !fresh.isRecycled) {
                MAIN_EXECUTOR.execute {
                    thumbnails[taskId] = fresh
                    if (draggingTaskId == taskId && dragGhostView.visibility == VISIBLE) {
                        bindGhostBitmap(fresh)
                    }
                    stripView.updateThumbnails(thumbnails)
                }
            }
        }
    }

    private fun handleWindowDragMoved(rawX: Float, rawY: Float) {
        if (draggingTaskId < 0) return
        val selected = currentSelectedItem() ?: return
        val scale = computeDragGhostScale(rawY)
        dragGhostView.scaleX = scale
        dragGhostView.scaleY = scale
        dragGhostView.translationX = (rawX - rootScreenX) - dragGhostBaseWidth / 2f
        dragGhostView.translationY = (rawY - rootScreenY) - dragGhostBaseHeight / 2f
        stripView.updateDragTarget(rawX, rawY, selected.itemId)
    }

    private fun handleWindowDragEnded(taskId: Int, rawX: Float, rawY: Float) {
        val selected = currentSelectedItem()
        val targetDeskId =
            if (selected != null && !selected.isFullscreen && rawX >= 0f && rawY >= 0f) {
                stripView.updateDragTarget(rawX, rawY, selected.itemId)
            } else {
                -1
            }

        dragGhostView.visibility = GONE
        stripView.clearDragTarget()
        draggingTaskId = -1

        if (selected != null && !selected.isFullscreen && targetDeskId >= 0 && targetDeskId != selected.itemId) {
            moveWindowToDesk(taskId, selected.itemId, targetDeskId)
        } else {
            // Drag cancelled or dropped outside a target desk: restore live window / minimized card immediately.
            stageView.invalidate()
            presentCurrentItem(applyCutoutsImmediately = true)
        }
    }

    private fun moveWindowToDesk(taskId: Int, sourceDeskId: Int, targetDeskId: Int) {
        val moved = CustomRecentsProxy.moveTaskToDeskWithoutActivation(context, taskId, targetDeskId)
        Log.i(TAG, "moveWindowToDesk task=$taskId from=$sourceDeskId to=$targetDeskId -> $moved")
        if (!moved) {
            presentCurrentItem(applyCutoutsImmediately = true)
            return
        }

        // Requirement 2: stay in overview AND stay on sourceDeskId (do NOT switch to targetDeskId).
        val currentState = state
        if (currentState != null) {
            val movedWindow =
                currentState.items
                    .firstOrNull { !it.isFullscreen && it.itemId == sourceDeskId }
                    ?.windows
                    ?.firstOrNull { it.taskId == taskId }
            var targetDeskNumber = 0
            val updatedItems =
                currentState.items.map { item ->
                    when {
                        !item.isFullscreen && item.itemId == sourceDeskId ->
                            item.copy(windows = item.windows.filter { it.taskId != taskId })
                        !item.isFullscreen && item.itemId == targetDeskId -> {
                            targetDeskNumber = item.deskNumber
                            val nextWins =
                                if (movedWindow != null && item.windows.none { it.taskId == taskId }) {
                                    listOf(movedWindow.copy(isMinimized = false)) + item.windows
                                } else {
                                    item.windows
                                }
                            item.copy(windows = nextWins)
                        }
                        else -> item
                    }
                }
            state = currentState.copy(items = updatedItems)
            val updatedSelected = currentSelectedItem()
            currentSlots = computeSlotsForItem(updatedSelected)
            stageView.bindImmediate(updatedSelected, currentSlots)
            submitStrip()
            presentCurrentItem(applyCutoutsImmediately = true)
            if (targetDeskNumber > 0) {
                showToast(resources.getString(R.string.desk_task_moved_toast, targetDeskNumber))
            }
        }

        // Confirm authoritative state from Shell after the reparent transition settles.
        removeCallbacks(deferredRefreshRunnable)
        postDelayed(deferredRefreshRunnable, 350L)
    }

    private fun refreshStateFromShell(preserveSelection: Boolean) {
        val snapshot = CustomRecentsProxy.getOverviewState(context, currentDisplayId()) ?: return
        if (snapshot.items.isEmpty()) {
            cancelAndHide()
            return
        }
        val oldState = state
        state = snapshot

        if (!preserveSelection || snapshot.items.none { it.itemKey == selectedItemKey }) {
            val oldIdx = oldState?.items?.indexOfFirst { it.itemKey == selectedItemKey } ?: 0
            val fallbackIdx = oldIdx.coerceIn(0, snapshot.items.lastIndex)
            selectedItemKey = snapshot.items[fallbackIdx].itemKey
        }

        val selected = currentSelectedItem()
        currentSlots = computeSlotsForItem(selected)
        if (!stageView.isSlideAnimating) {
            stageView.bindImmediate(selected, currentSlots)
        }
        submitStrip()
        presentCurrentItem(applyCutoutsImmediately = !stageView.isSlideAnimating)
        requestThumbnailsForState(snapshot, forceRefreshCurrent = false)
    }

    private fun presentCurrentItem(applyCutoutsImmediately: Boolean) {
        val selected = currentSelectedItem() ?: return
        if (stageScreenRect.isEmpty) return

        val targets = LinkedHashMap<Int, Rect>(currentSlots.size)
        for (slot in currentSlots) {
            // Minimized tasks live in MinimizedDesk and are rendered as snapshots by StageView.
            if (slot.window.isMinimized) continue
            targets[slot.window.taskId] = Rect(slot.screenRect)
        }
        val hiddenIds = if (draggingTaskId >= 0) setOf(draggingTaskId) else emptySet()
        val corner =
            if (selected.isFullscreen) {
                CustomRecentsConfig.getFullscreenCornerRadiusPx(context)
            } else {
                0f
            }

        CustomRecentsProxy.presentOverviewItem(
            context = context,
            displayId = currentDisplayId(),
            isFullscreen = selected.isFullscreen,
            itemId = selected.itemId,
            cornerRadiusPx = corner,
            taskTargets = targets,
            hiddenTaskIds = hiddenIds,
        )

        if (applyCutoutsImmediately) {
            applyLiveCutoutsForCurrentItem()
        }
    }

    private fun applyLiveCutoutsForCurrentItem() {
        val selected = currentSelectedItem()
        if (selected == null || currentSlots.isEmpty()) {
            backdropView.clearLiveCutouts()
            return
        }
        val cutoutCorner =
            if (selected.isFullscreen) {
                CustomRecentsConfig.getFullscreenCornerRadiusPx(context)
            } else {
                CustomRecentsConfig.getFreeformCornerRadiusPx(context)
            }
        val holes = ArrayList<RectF>(currentSlots.size)
        for (slot in currentSlots) {
            // Only punch transparent cutouts for expanded live windows; minimized windows paint
            // their snapshot card + "已最小化" badge directly on top of the blurred backdrop.
            if (slot.window.isMinimized || slot.window.taskId == draggingTaskId) continue
            holes.add(slot.localRectF)
        }
        backdropView.setLiveCutouts(holes, cutoutCorner)
    }

    private fun submitStrip() {
        val currentState = state ?: return
        val w = resolvedDisplayWidth()
        val h = resolvedDisplayHeight()
        stripView.submit(
            items = currentState.items,
            selectedItemKey = selectedItemKey,
            canCreateDesk = currentState.canCreateDesk,
            displayWidth = w,
            displayHeight = h,
            wallpaper = backdropView.getWallpaperBitmap(),
            thumbnails = thumbnails,
        )
    }

    private fun computeSlotsForItem(item: OverviewItemInfo?): List<WindowPresentationSlot> {
        if (item == null || stageScreenRect.isEmpty) return emptyList()
        val displayW = resolvedDisplayWidth()
        val displayH = resolvedDisplayHeight()
        if (item.isFullscreen) {
            val win = item.windows.firstOrNull() ?: return emptyList()
            val screenRect = CustomRecentsConfig.computeFullscreenWindowRect(context, stageScreenRect)
            if (screenRect.isEmpty) return emptyList()
            val localRect = Rect(screenRect).apply { offset(-rootScreenX, -rootScreenY) }
            return listOf(WindowPresentationSlot(win, screenRect, localRect))
        }
        // Include both expanded and minimized windows (expanded first, minimized after) so desks
        // containing minimized apps never appear empty in overview or the top strip.
        val allWindows =
            item.windows.filter { !it.bounds.isEmpty }.sortedBy { if (it.isMinimized) 1 else 0 }
        if (allWindows.isEmpty()) return emptyList()
        val organizedRects =
            CustomRecentsConfig.organizeDeskWindowsIntoStage(
                context = context,
                dp = hostCallback?.getHostDeviceProfile(),
                windows = allWindows,
                displayWidth = displayW,
                displayHeight = displayH,
                stageRect = stageScreenRect,
            )
        val slots = ArrayList<WindowPresentationSlot>(allWindows.size)
        for (win in allWindows) {
            val screenRect =
                organizedRects[win.taskId]
                    ?: CustomRecentsConfig.mapWindowToStageRect(
                        win.bounds,
                        displayW,
                        displayH,
                        stageScreenRect,
                    )
            if (!screenRect.isEmpty) {
                val localRect = Rect(screenRect).apply { offset(-rootScreenX, -rootScreenY) }
                slots.add(WindowPresentationSlot(win, screenRect, localRect))
            }
        }
        return slots
    }

    private fun updateRootScreenOffset() {
        if (isAttachedToWindow) {
            getLocationOnScreen(rootScreenLoc)
            rootScreenX = rootScreenLoc[0]
            rootScreenY = rootScreenLoc[1]
        } else {
            rootScreenX = left
            rootScreenY = top
        }
    }

    private fun recomputeGeometry() {
        updateRootScreenOffset()
        val w = resolvedDisplayWidth()
        val h = resolvedDisplayHeight()
        if (w <= 0 || h <= 0) return

        stripView.updateTopInset(topInsetPx, rootScreenY)
        val measuredStripBottomLocal =
            if (stripView.height > 0) stripView.bottom
            else (CustomRecentsConfig.computeStripBottomScreenPx(context, topInsetPx, rootScreenY) - rootScreenY)
                .coerceAtLeast(0)
        stripBottomScreenPx = rootScreenY + measuredStripBottomLocal
        backdropView.setStripBottomY(measuredStripBottomLocal.toFloat())

        val dp = hostCallback?.getHostDeviceProfile()
        val taskbarReserve =
            if (dp != null && dp.getDeviceProperties().isLargeScreen && !dp.taskbarProfile.isTransientTaskbar) {
                dp.taskbarProfile.height
            } else {
                0
            }
        val bottomReserved = maxOf(bottomInsetPx, taskbarReserve)
        stageScreenRect = CustomRecentsConfig.computeStageRect(context, w, h, stripBottomScreenPx, bottomReserved)
        stageLocalRect = Rect(stageScreenRect).apply { offset(-rootScreenX, -rootScreenY) }
        stageView.setStageGeometry(stageLocalRect, w, h)
    }

    private fun requestThumbnailsForState(snapshot: OverviewStateData, forceRefreshCurrent: Boolean) {
        val taskIdsToLoad = ArrayList<Int>()
        for (item in snapshot.items) {
            val isCurrent = item.itemKey == selectedItemKey
            for (win in item.windows) {
                if (forceRefreshCurrent && isCurrent && !win.isMinimized) {
                    taskIdsToLoad.add(win.taskId)
                } else if (requestedThumbnails.add(win.taskId)) {
                    taskIdsToLoad.add(win.taskId)
                }
            }
        }
        if (taskIdsToLoad.isEmpty()) return
        UI_HELPER_EXECUTOR.execute {
            val wrapper = ActivityManagerWrapper.getInstance()
            for (taskId in taskIdsToLoad) {
                val bmp =
                    try {
                        wrapper.getTaskThumbnail(taskId, /* isLowResolution= */ false)?.thumbnail
                            ?: wrapper.takeTaskThumbnail(taskId)?.thumbnail
                    } catch (_: Throwable) {
                        null
                    }
                if (bmp != null && !bmp.isRecycled) {
                    MAIN_EXECUTOR.execute {
                        thumbnails[taskId] = bmp
                        if (isOpen || preBoundForCurrentEntry) {
                            stripView.updateThumbnails(thumbnails)
                            if (isOpen) {
                                stageView.updateThumbnails(thumbnails)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun refreshLiveThumbnailsAsync(item: OverviewItemInfo) {
        val ids = item.windows.filter { !it.isMinimized }.map { it.taskId }
        if (ids.isEmpty()) return
        UI_HELPER_EXECUTOR.execute {
            val wrapper = ActivityManagerWrapper.getInstance()
            for (taskId in ids) {
                val bmp =
                    try {
                        wrapper.takeTaskThumbnail(taskId)?.thumbnail
                    } catch (_: Throwable) {
                        null
                    }
                if (bmp != null && !bmp.isRecycled) {
                    MAIN_EXECUTOR.execute {
                        thumbnails[taskId] = bmp
                        if (isOpen || preBoundForCurrentEntry) {
                            stripView.updateThumbnails(thumbnails)
                            if (isOpen) {
                                stageView.updateThumbnails(thumbnails)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun computeDragGhostScale(rawY: Float): Float {
        val minScale =
            if (dragGhostBaseWidth > 0) {
                (resources.getDimensionPixelSize(R.dimen.desk_strip_card_width) * 0.72f / dragGhostBaseWidth)
                    .coerceIn(0.24f, DRAG_START_SCALE)
            } else {
                0.35f
            }
        val topY = stripBottomScreenPx.toFloat()
        val startY = dragStartRawY.coerceAtLeast(topY + 1f)
        val t = ((rawY - topY) / (startY - topY)).coerceIn(0f, 1f)
        return minScale + (DRAG_START_SCALE - minScale) * t
    }

    private fun bindGhostBitmap(bitmap: Bitmap?) {
        if (bitmap != null && !bitmap.isRecycled) {
            dragGhostView.setImageBitmap(bitmap)
            dragGhostView.scaleType = ImageView.ScaleType.FIT_XY
        } else {
            dragGhostView.setImageDrawable(
                GradientDrawable().apply {
                    setColor(Color.argb(235, 245, 246, 248))
                    cornerRadius = 10f * density
                    setStroke((1.5f * density).roundToInt(), Color.argb(120, 255, 255, 255))
                }
            )
        }
    }

    private fun showToast(message: String) {
        removeCallbacks(hideToastRunnable)
        toastView.text = message
        toastView.visibility = VISIBLE
        toastView.alpha = 0f
        toastView.translationY = 16f * density
        toastView.animate().alpha(1f).translationY(0f).setDuration(180).start()
        postDelayed(hideToastRunnable, TOAST_DURATION_MS)
    }

    private fun currentSelectedItem(): OverviewItemInfo? =
        state?.items?.firstOrNull { it.itemKey == selectedItemKey }

    private fun currentDisplayId(): Int = display?.displayId ?: Display.DEFAULT_DISPLAY

    private fun resolvedDisplayWidth(): Int {
        // Always prefer true display width over view width so WM Shell display-space window bounds
        // project with exact 1:1 aspect ratio.
        val dp = hostCallback?.getHostDeviceProfile()
        if (dp != null && dp.getDeviceProperties().widthPx > 0) return dp.getDeviceProperties().widthPx
        if (resources.displayMetrics.widthPixels > 0) return resources.displayMetrics.widthPixels
        return width
    }

    private fun resolvedDisplayHeight(): Int {
        // DragLayer offsets CustomRecentsRootView below the status bar (height = 1050 on a 1080p
        // display), so using view.height would distort the Y projection vs display-space bounds.
        val dp = hostCallback?.getHostDeviceProfile()
        if (dp != null && dp.getDeviceProperties().heightPx > 0) return dp.getDeviceProperties().heightPx
        if (resources.displayMetrics.heightPixels > 0) return resources.displayMetrics.heightPixels
        return height
    }

    private fun createDragGhostView(context: Context): ImageView =
        ImageView(context).apply {
            visibility = GONE
            elevation = 16f * density
            clipToOutline = true
            outlineProvider =
                object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, 10f * density)
                    }
                }
        }

    private fun createToastView(context: Context): TextView =
        TextView(context).apply {
            visibility = GONE
            setTextColor(Color.WHITE)
            textSize = 13f
            val padH = (18f * density).roundToInt()
            val padV = (9f * density).roundToInt()
            setPadding(padH, padV, padH, padV)
            background =
                GradientDrawable().apply {
                    setColor(Color.argb(230, 20, 26, 34))
                    cornerRadius = 10f * density
                    setStroke((1f * density).roundToInt(), Color.argb(42, 255, 255, 255))
                }
            elevation = 12f * density
        }

    companion object {
        private const val TAG = "CustomRecentsRootView"
        private const val ACTION_DISMISS_DOCK_POPUPS = "com.fde.recents.ACTION_DISMISS_DOCK_POPUPS"
        private const val ENTER_BACKDROP_FADE_MS = 220L
        private const val STRIP_FADE_MS = 120L
        private const val OPEN_FADE_MS = 140L
        private const val DRAG_START_SCALE = 0.85f
        private const val TOAST_DURATION_MS = 1600L

        @Volatile
        private var activeInstanceRef: WeakReference<CustomRecentsRootView>? = null

        /** Called by the in-process Dock plugin (`taskplugin`) to query custom Recents state. */
        @Keep
        @JvmStatic
        fun isOverviewActive(): Boolean = activeInstanceRef?.get()?.isOverviewOpen == true

        /**
         * Called by the in-process Dock plugin before executing a Dock action that conflicts with
         * Recents overview: exits overview cleanly and returns true if overview was open.
         */
        @Keep
        @JvmStatic
        fun dismissOverviewForDockAction(): Boolean {
            val view = activeInstanceRef?.get() ?: return false
            if (!view.isOverviewOpen || view.isExiting) return false
            view.commitAndExit()
            return true
        }
    }
}
