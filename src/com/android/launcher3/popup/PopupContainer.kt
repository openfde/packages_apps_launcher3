/*
 * Copyright (C) 2025 The Android Open Source Project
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

package com.android.launcher3.popup

import android.animation.AnimatorSet
import android.content.Context
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Trace
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.annotation.CallSuper
import androidx.annotation.Px
import androidx.compose.ui.platform.ComposeView
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.DragSource
import com.android.launcher3.DropTarget.DragObject
import com.android.launcher3.Flags
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.LauncherSettings.Favorites.ITEM_TYPE_CUSTOM_VIEW
import com.android.launcher3.R
import com.android.launcher3.accessibility.LauncherAccessibilityDelegate
import com.android.launcher3.dragndrop.DragController
import com.android.launcher3.dragndrop.DragOptions
import com.android.launcher3.folder.Folder
import com.android.launcher3.logging.StatsLogManager.LauncherEvent
import com.android.launcher3.logging.StatsLogManager.LauncherEvent.IGNORE
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.ItemInfoWithIcon
import com.android.launcher3.model.data.WorkspaceItemInfo
import com.android.launcher3.popup.ui.ComposePopup
import com.android.launcher3.popup.ui.DeepShortcutClickEvent
import com.android.launcher3.popup.ui.PopupItem
import com.android.launcher3.popup.ui.PopupViewModel
import com.android.launcher3.popup.ui.SystemShortcutClickEvent
import com.android.launcher3.shortcuts.DeepShortcutView
import com.android.launcher3.util.ShortcutUtil
import com.android.launcher3.views.ActivityContext
import com.android.launcher3.views.BaseDragLayer
import java.util.WeakHashMap

/**
 * Base popup container for shortcuts associated with the item {@code originalView}
 *
 * @param <T> The activity on which the popup shows </T>
 * @param context The context in which the popup is created.
 * @param originalView The view from which this popup was opened.
 */
open class PopupContainer<T : ActivityContext>(
    context: Context?,
    val originalView: View,
    val itemInfo: ItemInfo,
    val updateIconUi: Boolean,
) : ArrowPopup<T>(context), DragSource, DragController.DragListener, Popup {
    /**
     * Show the popup in an overlay (TYPE_APPLICATION_OVERLAY) window when it comes from the home
     * screen launcher, so that it is displayed above all apps — in particular above freeform
     * windows covering the desktop, which would otherwise hide the menu.
     */
    override fun shouldUseOverlayWindow(): Boolean = mActivityContext is Launcher

    var deepShortcutDragHandler: DeepShortcutDragHandler? = null
    /** Here we hold the system shortcuts that we show for the Popup. */
    // TODO b/441320297
    var systemShortcutContainer: ViewGroup? = null

    /** If the distance the user drags surpasses this number, then we should start drag. */
    val startDragThreshold =
        originalView.context.resources.getDimensionPixelSize(
            R.dimen.deep_shortcuts_start_drag_threshold
        )

    private val iconViewController: IconViewController? = originalView as? IconViewController

    val viewModel = PopupViewModel()

    private val animationProxyView by lazy { View(context).apply { visibility = INVISIBLE } }

    private var fixedDragLayerPos: Rect? = null

    /** Handles a deep shortcut click event. */
    private fun onDeepShortcutClick(item: WorkspaceItemInfo, iconBounds: Rect) {
        if (animationProxyView.parent == null) {
            popupContainer.addView(animationProxyView)
        }

        val dlPos = IntArray(2).also { popupContainer.getLocationInWindow(it) }
        animationProxyView.apply {
            tag = item
            layoutParams =
                (layoutParams as? BaseDragLayer.LayoutParams ?: BaseDragLayer.LayoutParams(0, 0))
                    .apply {
                        width = iconBounds.width()
                        height = iconBounds.height()
                        x = iconBounds.left - dlPos[0]
                        y = iconBounds.top - dlPos[1]
                        customPosition = true
                        ignoreInsets = true
                    }
        }
        mActivityContext.itemOnClickListener.onClick(animationProxyView)
    }

    private fun canAddShortcut(): Boolean {
        val isPinnable =
            (originalView.tag as? ItemInfoWithIcon)?.let {
                (it.runtimeStatusFlags and ItemInfoWithIcon.FLAG_NOT_PINNABLE) == 0
            } == true
        return mActivityContext is Launcher && isPinnable
    }

    fun showForSystemShortcuts(
        systemShortcuts: List<PopupData>,
        activityContext: ActivityContext,
        itemView: View,
    ) {
        if (Flags.expandableLongPressMenu()) {
            showComposePopup(
                systemShortcuts =
                    systemShortcuts.map { popupData ->
                        PopupItem(
                            iconResId = popupData.iconResId,
                            labelResId = popupData.labelResId,
                            popupAction = {
                                popupData.popupAction.invoke(activityContext, itemInfo, itemView)
                            },
                            category = popupData.category,
                        )
                    }
            )
        } else {
            systemShortcutContainer = inflateAndAdd(R.layout.system_shortcut_rows_container, this)
            systemShortcuts.forEach { systemShortcut ->
                val view: DeepShortcutView =
                    inflateAndAdd(R.layout.system_shortcut, systemShortcutContainer)

                view.iconView.setBackgroundResource(systemShortcut.iconResId)
                view.bubbleText.setText(systemShortcut.labelResId)

                view.tag = systemShortcut
                view.setOnClickListener {
                    if (systemShortcut.eventId != IGNORE) {
                        activityContext.statsLogManager
                            .logger()
                            .withItemInfo(itemInfo)
                            .log(systemShortcut.eventId)
                    }
                    systemShortcut.popupAction.invoke(activityContext, itemInfo, itemView)
                }
                setUpMenuRowHover(view)
            }
            show()
        }
    }

    /** Resting backgrounds captured while a row is hovered, so the hover exit can restore them. */
    private val hoverOriginalBackgrounds = WeakHashMap<View, Drawable>()

    /**
     * Returns the 8dp corner radii (in [GradientDrawable] order: top-left, top-right, bottom-right,
     * bottom-left, x then y for each) for a row based on its position among its sibling shortcut
     * rows: the topmost row keeps only its top corners rounded, the bottommost row keeps only its
     * bottom corners rounded, and middle rows stay square. Rows outside a shortcut container (e.g.
     * icon-only rows) are fully rounded.
     */
    private fun getRowCornerRadii(rowView: View, radius: Float): FloatArray {
        val container = rowView.parent as? ViewGroup ?: return FloatArray(8) { radius }
        val rows =
            (0 until container.childCount)
                .map { container.getChildAt(it) }
                .filter { it.visibility == View.VISIBLE && it is DeepShortcutView }
        val index = rows.indexOfFirst { it === rowView }
        if (index < 0) {
            return FloatArray(8) { radius }
        }
        return when {
            rows.size == 1 -> FloatArray(8) { radius }
            index == 0 -> floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
            index == rows.size - 1 -> floatArrayOf(0f, 0f, 0f, 0f, radius, radius, radius, radius)
            else -> FloatArray(8) { 0f }
        }
    }

    /**
     * Applies a rounded, state driven background (@color/text_hover_selector) to a popup menu row
     * and adds the mouse hover highlight. The background answers to hovered/pressed/focused states
     * with the same hover color as the other desktop menus, and both that resting/selected
     * background and the hover background respect the popup's 8dp corners: the topmost row keeps
     * its top corners rounded, the bottommost row keeps its bottom corners rounded, and middle
     * rows stay square.
     */
    protected fun setUpMenuRowHover(rowView: View) {
        val radius =
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                8f,
                resources.displayMetrics,
            )
        val radiusArray = getRowCornerRadii(rowView, radius)
        // Resting/selected background: state driven so pressed/focused highlight is rounded too.
        rowView.context.getColorStateList(R.color.text_hover_selector)?.let { stateList ->
            GradientDrawable().apply {
                setColor(stateList)
                setCornerRadii(radiusArray)
                rowView.background = this
            }
        }
        val hoverColor =
            rowView.context
                .getColorStateList(R.color.text_hover_selector)
                ?.getColorForState(intArrayOf(android.R.attr.state_hovered), 0)
                ?: 0
        rowView.setOnHoverListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                    if (!hoverOriginalBackgrounds.containsKey(rowView)) {
                        hoverOriginalBackgrounds[rowView] = rowView.background
                    }
                    rowView.background = GradientDrawable().apply {
                        setColor(hoverColor)
                        setCornerRadii(radiusArray)
                    }
                }
                MotionEvent.ACTION_HOVER_EXIT -> {
                    hoverOriginalBackgrounds.remove(rowView)?.let { rowView.background = it }
                }
                else -> {}
            }
            false
        }
    }

    /**
     * Applies the 8dp corner treatment to this popup (and its subclass PopupContainerWithArrow): the
     * shortcut container backgrounds (@drawable/popup_background) are fully rounded on all four
     * corners, while each menu row within them is rounded only at the popup extremes — the topmost
     * row on its top corners and the bottommost row on its bottom corners — so the resting, hover
     * and selected backgrounds all follow the same 8dp corners. It only affects this popup without
     * touching the shared drawables/dimens used by OptionsPopupView (folder popup).
     */
    protected fun applyPopupCornerRadius() {
        val radius =
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                8f,
                resources.displayMetrics,
            )
        val rootBackground = background
        if (rootBackground is GradientDrawable) {
            (rootBackground.mutate() as GradientDrawable).setCornerRadius(radius)
        }
        roundPopupViews(this, radius)
        // Keep the arrow the same color as the popup body so it blends with the rounded corners
        // (e.g. at the bottom-left corner where the arrow meets the popup), consistent with the
        // desktop right-click menu (@drawable/bg_desktop_menu) used by popup_layout.
        mArrowColor = context.getColor(R.color.popup_container_background)
        updateArrowColor()
    }

    private fun roundPopupViews(view: View, radius: Float) {
        if (view !is ViewGroup) return
        if (view.tag == context.getString(R.string.popup_container_iterate_children)) {
            // Shortcut container: match the desktop popup menu body color (@drawable/bg_desktop_menu,
            // used by popup_layout) and round its whole surface, then position the rows inside it.
            (view.background as? GradientDrawable)?.let {
                (it.mutate() as GradientDrawable).apply {
                    setColor(context.getColor(R.color.popup_container_background))
                    setCornerRadius(radius)
                }
            }
            for (i in 0 until view.childCount) {
                val child = view.getChildAt(i)
                if (child.visibility != View.VISIBLE) continue
                if (child is DeepShortcutView) {
                    setUpMenuRowHover(child)
                } else if (child is ImageView) {
                    // Icon-only shortcut: fully rounded resting/hover background.
                    child.context.getColorStateList(R.color.text_hover_selector)?.let { stateList ->
                        child.background = GradientDrawable().apply {
                            setColor(stateList)
                            setCornerRadius(radius)
                        }
                    }
                }
            }
            return
        }
        for (i in 0 until view.childCount) {
            roundPopupViews(view.getChildAt(i), radius)
        }
    }

    open fun showComposePopup(systemShortcuts: List<PopupItem>, deepShortcutCount: Int = 0) {
        mElevation = 0f
        mIsOpen = true
        // The popup is hosted either in the drag layer or in the overlay window (see
        // getPopupParent()), so that it is rendered above other applications when needed.
        popupParent.addView(this)
        visibility = GONE
        val lp = layoutParams
        lp.width = LayoutParams.WRAP_CONTENT
        lp.height = LayoutParams.WRAP_CONTENT
        layoutParams = lp

        val deviceProfile = mActivityContext.deviceProfile
        val availableHeightDp =
            deviceProfile.pxToDp(deviceProfile.deviceProperties.availableHeightPx.toFloat())
        viewModel.init(
            systemShortcuts,
            deepShortcutCount,
            availableHeightDp,
            LauncherPrefs.get(context),
        )

        val composePopup =
            ComposeView(context).apply {
                setContent {
                    ComposePopup(
                        viewModel = viewModel,
                        onClickListener = { clickedItem ->
                            when (clickedItem) {
                                is SystemShortcutClickEvent -> {
                                    clickedItem.item.popupAction()
                                }
                                is DeepShortcutClickEvent -> {
                                    (clickedItem.item as? WorkspaceItemInfo)?.let {
                                        onDeepShortcutClick(it, clickedItem.iconBounds)
                                    }
                                }
                            }
                            close(true)
                        },
                        onAddIconClick =
                            if (canAddShortcut())
                                { clickedItem ->
                                    val accessibilityDelegate =
                                        mActivityContext?.accessibilityDelegate
                                    if (accessibilityDelegate is LauncherAccessibilityDelegate) {
                                        accessibilityDelegate.addToWorkspace(
                                            /* itemInfo */ clickedItem,
                                            /* accessibility= */ false,
                                        )
                                        /*finishCallback=*/ {
                                            mActivityContext.statsLogManager
                                                .logger()
                                                .withItemInfo(clickedItem)
                                                .log(
                                                    LauncherEvent.LAUNCHER_TAP_TO_ADD_DEEP_SHORTCUT
                                                )
                                        }
                                        Unit
                                    }

                                    // If we have an open folder, don't animate the popup closing.
                                    val folder = getOpenView<Folder>(mActivityContext, TYPE_FOLDER)
                                    close(folder == null)
                                    folder?.close(true)
                                }
                            else null,
                        onDeepShortcutLongPress = { itemInfoWithIcon, offset ->
                            val touchPoint = PointF(offset.x, offset.y)
                            deepShortcutDragHandler?.onDeepShortcutLongPress(
                                itemInfoWithIcon,
                                touchPoint,
                            )
                        },
                        onMaxHeightMeasured = { maxHeightPx -> positionAndShow(maxHeightPx) },
                    )
                }
            }

        addView(composePopup)
    }

    private fun positionAndShow(@Px maxHeightPx: Int) {
        orientAboutObject(maxHeightPx)
        assignMarginsAndBackgrounds(this)
        applyPopupCornerRadius()
        if (shouldAddArrow()) {
            addArrow()
        }
        animateOpen()
    }

    @CallSuper
    override fun show() {
        super.show()
        applyPopupCornerRadius()
    }

    @CallSuper
    override fun handleClose(animate: Boolean) {
        Trace.beginAsyncSection("dismissPopupMenu", hashCode())
        super.handleClose(animate)
    }

    @CallSuper
    override fun closeComplete() {
        super.closeComplete()
        popupContainer.removeView(animationProxyView)
        mActivityContext?.dragController?.removeDragListener(this)
        val openPopup = getOpen(mActivityContext)
        if (openPopup == null || openPopup.originalView !== iconViewController) {
            iconViewController?.getFloatingViewTextAlpha()?.value = 1f
            iconViewController?.setForceHideDot(false)
        }
        logEvent(mActivityContext.statsLogManager, itemInfo.itemType, PopupEvent.CLOSE)
        Trace.endAsyncSection("dismissPopupMenu", hashCode())
    }

    @CallSuper
    override fun onCreateCloseAnimation(anim: AnimatorSet) {
        // Animate original icon's text back in.
        anim.play(iconViewController?.getFloatingViewTextAlpha()?.animateToValue(1f))
        iconViewController?.setForceHideDot(false)
    }

    override fun getAccessibilityInitialFocusView(): View {
        return systemShortcutContainer?.getChildAt(0) ?: super.getAccessibilityInitialFocusView()
    }

    @CallSuper
    override fun onControllerInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.action == MotionEvent.ACTION_DOWN) {
            val dl = popupContainer
            if (!dl.isEventOverView(this, ev)) {
                // TODO: add WW log if want to log if tap closed deep shortcut container.
                close(true)

                // We let touches on the original view go through so that users can launch
                // the item with one tap.
                return !dl.isEventOverView(originalView, ev)
            }
        }
        return false
    }

    @CallSuper
    override fun getTargetObjectLocation(outPos: Rect) {
        fixedDragLayerPos?.let {
            outPos.set(it)
            return
        }
        popupContainer.getDescendantRectRelativeToSelf(originalView, outPos)
        outPos.top += originalView.paddingTop
        outPos.left += originalView.paddingLeft
        outPos.right -= originalView.paddingRight
        val iconHeight = iconViewController?.getIconHeight()
        outPos.bottom =
            outPos.top +
                if (iconHeight != null && iconHeight > 0) iconHeight else originalView.height
    }

    override fun isOfType(type: Int): Boolean {
        return (type and AbstractFloatingView.TYPE_ACTION_POPUP) != 0
    }

    @CallSuper
    override fun onDragStart(dragObject: DragObject, options: DragOptions) {
        // Either the original item or one of the shortcuts was dragged.
        // Hide the container, but don't remove it yet because that interferes with touch events.
        mDeferContainerRemoval = true
        handleClose(/* animate */ true)
    }

    override fun onDropCompleted(target: View, d: DragObject, success: Boolean) {}

    @CallSuper
    override fun onDragEnd() {
        if (!isOpen) {
            if (mOpenCloseAnimator != null) {
                // Close animation is running.
                mDeferContainerRemoval = false
            } else {
                // Close animation is not running.
                if (mDeferContainerRemoval) {
                    closeComplete()
                }
            }
        }
    }

    /**
     * Determines when the deferred drag should be started.
     *
     * Current behavior:
     * - Start the drag if the touch passes a certain distance from the original touch down.
     */
    override fun createPreDragCondition(): DragOptions.PreDragCondition {
        return object : DragOptions.PreDragCondition {
            override fun shouldStartDrag(distanceDragged: Double): Boolean {
                return distanceDragged > startDragThreshold
            }

            override fun onPreDragStart(dragObject: DragObject) {
                if (iconViewController == null || !updateIconUi) return
                iconViewController.setForceHideDot(true)
                if (mIsAboveIcon) {
                    // Hide only the icon, keep the text visible.
                    iconViewController.setIconVisible(false)
                    originalView.visibility = VISIBLE
                } else {
                    // Hide both the icon and text.
                    originalView.visibility = INVISIBLE
                }
            }

            override fun onPreDragEnd(dragObject: DragObject, dragStarted: Boolean) {
                if (iconViewController == null || !updateIconUi) return
                iconViewController.setIconVisible(true)
                if (dragStarted) {
                    // Make sure we keep the original icon hidden while it is being dragged.
                    originalView.visibility = INVISIBLE
                } else {
                    if (!mIsAboveIcon) {
                        // Show the icon but keep the text hidden.
                        originalView.visibility = VISIBLE
                        iconViewController.getFloatingViewTextAlpha()?.value = 0f
                    }
                }
            }
        }
    }

    companion object {
        /** Returns a PopupContainer which is already open or null */
        @JvmStatic
        fun getOpen(context: ActivityContext): PopupContainer<*>? =
            getOpenView(context, TYPE_ACTION_POPUP)

        /** Dismisses the popup if it is no longer valid */
        @JvmStatic
        fun dismissInvalidPopup(activity: ActivityContext) {
            val popup = getOpen(activity)
            val view = popup?.originalView ?: return
            if (!view.isAttachedToWindow || !ShortcutUtil.supportsShortcuts(popup.itemInfo)) {
                popup.handleClose(/* animate */ true)
            }
        }

        /**
         * Creates a new instance of [PopupContainer].
         *
         * @param context The context in which the popup will be created.
         * @param originalView The view that the popup is associated with.
         * @param updateIconUi Whether to update the icon UI during drag and drop.
         * @return A new instance of [PopupContainer].
         */
        fun <T : ActivityContext> create(
            context: Context,
            originalView: View,
            itemInfo: ItemInfo,
            updateIconUi: Boolean = true,
        ): PopupContainer<T> {
            val container = PopupContainer<T>(context, originalView, itemInfo, updateIconUi)
            container.id = R.id.popup_container
            container.clipChildren = false
            container.clipToPadding = false
            container.orientation = VERTICAL
            container.layoutParams =
                LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            return container
        }

        /**
         * Shows a menu for the [view] with the provided [items]
         *
         * @param popupPos Position of the event relative to dragLayer, where the popup should be
         *   anchored
         */
        @JvmOverloads
        fun showForMenuItems(
            activity: ActivityContext,
            view: View,
            items: List<PopupData>,
            popupPos: Rect? = null,
        ): PopupContainer<ActivityContext>? {
            if (items.isEmpty()) return null
            return create<ActivityContext>(
                    activity.asContext(),
                    view,
                    view.tag as? ItemInfo ?: ItemInfo().apply { itemType = ITEM_TYPE_CUSTOM_VIEW },
                )
                .apply {
                    fixedDragLayerPos = popupPos
                    showForSystemShortcuts(items, activity, view)
                }
        }
    }
}
