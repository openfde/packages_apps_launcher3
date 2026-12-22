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

package com.android.launcher3

import android.graphics.Rect
import android.view.View
import com.android.launcher3.LauncherSettings.Favorites.CONTAINER_DESKTOP
import com.android.launcher3.LauncherSettings.Favorites.CONTAINER_HOTSEAT
import com.android.launcher3.LauncherSettings.Favorites.CONTAINER_HOTSEAT_PREDICTION
import com.android.launcher3.WorkspaceSelectionManager.ItemSelectionType
import com.android.launcher3.apppairs.AppPairIcon
import com.android.launcher3.dagger.ActivityContextSingleton
import com.android.launcher3.folder.Folder
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.util.LauncherBindableItemsContainer.ItemOperator
import com.android.launcher3.views.ActivityContext
import javax.inject.Inject

/**
 * Manages setting the selection state of items within the Workspace.
 *
 * This is the single source of truth for the current item selection on the home screen. It is
 * shared by every selection workflow so that they never fight over the selection state:
 * - Single selection (select one item, deselecting others).
 * - Toggle selection via Ctrl+click (adding/removing individual items from the selection).
 * - Range selection via Shift+click (selecting a group of items between an anchor and a new item).
 * - Box selection (selecting all items within a drawn rectangle, e.g. mouse drag).
 *
 * It also exposes the currently selected views to features that operate on the whole selection,
 * such as dragging a whole group of icons to a new position, or deleting every selected item.
 */
sealed interface WorkspaceSelectionManager {

    enum class ItemSelectionType {
        // Selects a single item, deselecting any other currently selected items.
        SELECT_SINGLE,
        // Toggles the selection state of a single item, leaving other selections unchanged.
        TOGGLE_SINGLE,
        // Selects a range of items between a previously selected anchor item and the current item.
        RANGE,
    }

    /**
     * Handles a selection event on a single item.
     *
     * @param view The view that was interacted with.
     * @param itemSelectionType The type of selection to perform.
     */
    fun updateItemSelection(view: View, itemSelectionType: ItemSelectionType)

    /**
     * Handles the start of a box selection drag.
     *
     * @param isAppending True if the selection should append to the current selection.
     */
    fun startBoxSelection(isAppending: Boolean)

    /**
     * Handles a box selection event.
     *
     * @param boxBounds The rectangle defining the selection area in window coordinates.
     */
    fun updateBoxSelection(boxBounds: Rect)

    /** Handles the end of a box selection drag. */
    fun endBoxSelection()

    /** Clears the current selection, deselecting every selected item. */
    fun clearSelection() {}

    /**
     * Selects every selectable item on the home screen, replacing the current selection.
     * Used by the "select all" (Ctrl+A) keyboard shortcut.
     */
    fun selectAll() {}

    /** Returns the views that are currently selected on the home screen. */
    fun getSelectedViews(): Set<View> = emptySet()
}

@ActivityContextSingleton
class WorkspaceSelectionManagerStub @Inject constructor() : WorkspaceSelectionManager {
    override fun updateItemSelection(view: View, itemSelectionType: ItemSelectionType) = Unit

    override fun startBoxSelection(isAppending: Boolean) = Unit

    override fun updateBoxSelection(boxBounds: Rect) = Unit

    override fun endBoxSelection() = Unit
}

@ActivityContextSingleton
class WorkspaceSelectionManagerImpl @Inject constructor(val activityContext: ActivityContext) :
    WorkspaceSelectionManager {

    private fun getSelectableViews(): List<View> {
        val items = ArrayList<View>()
        val op = ItemOperator { info: ItemInfo?, view: View ->
            items.add(view)
            false // Return false to continue iterating through all the items.
        }

        val openFolder = Folder.getOpen(activityContext)
        if (openFolder != null) {
            openFolder.mapOverVisibleItems(op)
        } else {
            activityContext.content.mapOverVisibleItems(op)
        }
        return items
    }

    /**
     * The view that serves as the fixed point for range selections. When a range selection (e.g.,
     * shift-click) occurs, the selection will include all items between this [anchorView] and the
     * newly selected item, based on their row-major order in the grid.
     */
    private var anchorView: View? = null

    /** The views that are currently selected on the home screen. */
    private val selectedViews = LinkedHashSet<View>()

    private data class BoxSelectionState(
        val preservedSelection: Set<View>,
        val isAppending: Boolean,
    )

    private var boxSelectionState: BoxSelectionState? = null

    override fun startBoxSelection(isAppending: Boolean) {
        check(boxSelectionState == null) { "Box selection is already active" }

        val preserved =
            if (isAppending) {
                selectedViews.toSet()
            } else {
                emptySet()
            }
        boxSelectionState = BoxSelectionState(preserved, isAppending)
    }

    override fun updateItemSelection(view: View, itemSelectionType: ItemSelectionType) {
        when (itemSelectionType) {
            ItemSelectionType.SELECT_SINGLE -> selectSingle(view)
            ItemSelectionType.TOGGLE_SINGLE -> toggleSelected(view)
            ItemSelectionType.RANGE -> selectRange(view)
        }
        anchorView = view
    }

    override fun updateBoxSelection(boxBounds: Rect) {
        val currentState = boxSelectionState
        if (currentState !is BoxSelectionState) return

        val itemsInBox = findIntersectingViews(boxBounds)
        val newSelection: Set<View> =
            if (currentState.isAppending) {
                itemsInBox + currentState.preservedSelection
            } else {
                itemsInBox
            }

        // Apply the selection to every selectable view so that views which are no longer inside
        // the box (or were never part of an appended selection) get deselected as well.
        for (view in getSelectableViews()) {
            setViewSelected(view, view in newSelection && isViewSelectable(view))
        }
        selectedViews.clear()
        selectedViews.addAll(newSelection.filter { isViewSelectable(it) })
    }

    override fun endBoxSelection() {
        boxSelectionState = null
    }

    override fun clearSelection() {
        boxSelectionState = null
        for (view in selectedViews) {
            setViewSelected(view, false)
        }
        selectedViews.clear()
        anchorView = null
    }

    override fun getSelectedViews(): Set<View> = selectedViews.toSet()

    /** Selects every selectable item on the home screen, replacing the current selection. */
    override fun selectAll() {
        performSelection(getSelectableViews(), SelectionAction.NEW_SELECTION)
    }

    /** Selects only the given view, deselecting every other selectable view. */
    private fun selectSingle(view: View) {
        performSelection(listOf(view), SelectionAction.NEW_SELECTION)
    }

    /** Toggles the given view in or out of the current selection. */
    private fun toggleSelected(view: View) {
        if (!isViewSelectable(view)) return
        toggleViewSelected(view)
        moveFocusTo(view)
    }

    /** Selects every item between [anchorView] and the target view, in row-major order. */
    private fun selectRange(target: View) {
        val anchor = anchorView
        if (anchor == null || !anchor.isAttachedToWindow()) {
            // Without a valid anchor a Shift click behaves like a plain selection.
            selectSingle(target)
            return
        }

        val anchorPos = getItemPosition(anchor)
        val targetPos = getItemPosition(target)
        val minPos = minOf(anchorPos, targetPos)
        val maxPos = maxOf(anchorPos, targetPos)

        for (view in getSelectableViews()) {
            val pos = getItemPosition(view)
            val inRange = view == anchor || view == target || (pos >= minPos && pos <= maxPos)
            setViewSelected(view, inRange)
        }
        selectedViews.clear()
        selectedViews.addAll(getSelectableViews().filter { it.isSelected })
        moveFocusTo(target)
    }

    private fun findIntersectingViews(boxBounds: Rect): Set<View> {
        return getSelectableViews()
            .filter { view ->
                val viewLocation = IntArray(2)
                view.getLocationInWindow(viewLocation)
                val viewBounds =
                    Rect(
                        viewLocation[0],
                        viewLocation[1],
                        viewLocation[0] + view.width,
                        viewLocation[1] + view.height,
                    )
                Rect.intersects(boxBounds, viewBounds)
            }
            .toSet()
    }

    private enum class SelectionAction {
        // Creates a new selection, deselecting any previously selected items.
        NEW_SELECTION,
        // Adds items to the current selection.
        APPEND_SELECTION,
        // Toggles the selection state of the target items.
        TOGGLE_SELECTION,
    }

    /**
     * Performs the selection action on the given list of views.
     *
     * @param targetViews The list of views to perform the selection action on. This is a subset of
     *   the views provided by [getSelectableViews].
     * @param action The selection action to perform.
     */
    private fun performSelection(targetViews: List<View>, action: SelectionAction) {
        // Filter out items which cannot be selected (e.g. widgets while a box selection is active).
        val targets = targetViews.filter { isViewSelectable(it) }
        when (action) {
            SelectionAction.NEW_SELECTION -> {
                // Reset all selectable views to no longer be selected.
                for (view in getSelectableViews()) {
                    setViewSelected(view, false)
                }
                selectedViews.clear()
                // Set only the targetViews as selected for the new selection.
                for (view in targets) {
                    setViewSelected(view, true)
                    selectedViews.add(view)
                }
            }
            SelectionAction.APPEND_SELECTION -> {
                for (view in targets) {
                    setViewSelected(view, true)
                    selectedViews.add(view)
                }
            }
            SelectionAction.TOGGLE_SELECTION -> {
                for (view in targets) {
                    toggleViewSelected(view)
                }
            }
        }
    }

    private fun toggleViewSelected(view: View) {
        if (isViewSelectable(view)) {
            if (view.isSelected) {
                setViewSelected(view, false)
                selectedViews.remove(view)
            } else {
                setViewSelected(view, true)
                selectedViews.add(view)
            }
        }
    }

    private fun setViewSelected(view: View, isSelected: Boolean) {
        if (isViewSelectable(view)) {
            view.isSelected = isSelected
            view.invalidate()
        }
    }

    private fun isViewSelectable(view: View): Boolean {
        return (view is BubbleTextView || view is FolderIcon || view is AppPairIcon)
    }

    /**
     * Moves keyboard focus to the given view so that the selection highlight and the Tab-key focus
     * highlight stay in sync.
     */
    private fun moveFocusTo(view: View) {
        if (!view.isFocused()) {
            view.requestFocus()
        }
    }

    /**
     * Returns a comparable position (page, row, column) of a home screen item, used to compute
     * the range of a Shift selection in a row-major order, similar to a Windows desktop.
     */
    private fun getItemPosition(view: View): Long {
        val tag = view.tag
        if (tag is ItemInfo &&
            (tag.container == CONTAINER_DESKTOP ||
                tag.container == CONTAINER_HOTSEAT ||
                tag.container == CONTAINER_HOTSEAT_PREDICTION)
        ) {
            val page = maxOf(0, tag.screenId)
            val row = maxOf(0, tag.cellY)
            val col = maxOf(0, tag.cellX)
            return page * 1_000_000_000L + row * 1_000_000L + col
        }
        return 0
    }
}
