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

import android.graphics.Bitmap
import android.graphics.Rect

/** A single window on a desk, used to draw the miniature preview of the desk. */
class DeskWindow @JvmOverloads constructor(
    @JvmField val taskId: Int,
    /** Window bounds in display coordinates, as reported by the shell. */
    @JvmField val bounds: Rect,
    @JvmField val isMinimized: Boolean,
    /** Latest content snapshot of the window, `null` until it has been loaded. */
    @JvmField val thumbnail: Bitmap? = null,
) {
    /** Returns a copy of this window with [bitmap] as its snapshot. */
    fun withThumbnail(bitmap: Bitmap?): DeskWindow =
        if (bitmap === thumbnail) this else DeskWindow(taskId, bounds, isMinimized, bitmap)

    override fun toString() =
        "DeskWindow(taskId=$taskId, bounds=$bounds, min=$isMinimized, thumb=${thumbnail != null})"
}

/**
 * Immutable snapshot of one card of the desk strip: either a desk, or a single fullscreen window
 * that lives outside any desk.
 *
 * The strip never talks to the shell: [DeskStripView.submit] replaces the whole list, and the
 * launcher guarantees the list is consistent with the last applied task list.
 */
class DeskCardInfo @JvmOverloads constructor(
    @JvmField val deskId: Int,
    /** 1 based position of the desk, used for the label and for accessibility. */
    @JvmField val number: Int,
    /** The desk that always exists (the one with the lowest id). */
    @JvmField val isPrimary: Boolean,
    @JvmField val windows: List<DeskWindow>,
    @JvmField val displayWidth: Int,
    @JvmField val displayHeight: Int,
    /**
     * Task of the fullscreen window this card stands for, or [INVALID_TASK_ID] when the card is a
     * desk. A fullscreen window is not part of any desk: it cannot receive or give windows.
     */
    @JvmField val fullscreenTaskId: Int = INVALID_TASK_ID,
    /** Title shown on a fullscreen window card. */
    @JvmField val label: String? = null,
) {
    /** True when this card represents a fullscreen window instead of a desk. */
    val isFullscreenWindow: Boolean
        get() = fullscreenTaskId != INVALID_TASK_ID

    /** Stable identity of this card in the strip. */
    val itemKey: Int
        get() = if (isFullscreenWindow) -fullscreenTaskId else deskId

    /** Returns a copy of this card with [windows] replaced, keeping the identity of the card. */
    fun withWindows(windows: List<DeskWindow>) =
        DeskCardInfo(
            deskId,
            number,
            isPrimary,
            windows,
            displayWidth,
            displayHeight,
            fullscreenTaskId,
            label,
        )

    /**
     * Returns a copy of this card where the window with [taskId] uses [bitmap] as its snapshot.
     * Returns `this` when nothing changed, so callers can skip a redraw.
     */
    fun withWindowThumbnail(taskId: Int, bitmap: Bitmap): DeskCardInfo {
        var changed = false
        val updated =
            windows.map { window ->
                val next = if (window.taskId == taskId) window.withThumbnail(bitmap) else window
                if (next !== window) changed = true
                next
            }
        return if (changed) withWindows(updated) else this
    }

    override fun toString() =
        "DeskCardInfo(desk=${deskId}, number=$number, fullscreenTask=$fullscreenTaskId, " +
            "label=$label, windows=${windows.size})"

    companion object {
        /** Marker for "no fullscreen window" / "no task". */
        const val INVALID_TASK_ID = -1
    }
}
