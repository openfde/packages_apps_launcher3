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

import android.graphics.Rect
import com.android.quickstep.util.DesktopTask
import com.android.quickstep.util.GroupTask
import com.android.quickstep.util.SingleTask
import com.android.systemui.shared.recents.model.Task

/**
 * Builds the model of the desk strip out of the task list of one display.
 *
 * The strip shows two kinds of cards: desks, and fullscreen windows that live outside any desk.
 * The order is stable so that a card never moves under the user's finger: desks come first ordered
 * by desk id (which grows with creation), the fullscreen windows follow ordered by task id.
 */
object DeskStripModel {

    /** A card plus the moment it was last used, used to sort the strip. */
    private class Entry(val info: DeskCardInfo, val recency: Long, val tasks: List<Task>)

    /**
     * @param taskGroups task groups of the display, in the system's own order
     * @param displayId display the strip belongs to
     * @return one card per desk and per fullscreen window, in a stable order (desks first)
     */
    @JvmStatic
    fun build(
        taskGroups: List<GroupTask>,
        displayId: Int,
        displayWidth: Int,
        displayHeight: Int,
    ): List<DeskCardInfo> {
        val entries = ArrayList<Entry>()

        // Desk ids grow with creation, while the task list reports desks newest first: sorting by
        // id ascending is what puts the oldest desk first and a newly created one at the end.
        val desks = taskGroups.filterIsInstance<DesktopTask>()
                .filter { it.displayId == displayId }
                .sortedBy { it.deskId }
        val primaryDeskId = desks.firstOrNull()?.deskId
        desks.forEachIndexed { index, desktopTask ->
            val tasks = desktopTask.tasks
            val windows = ArrayList<DeskWindow>(tasks.size)
            var recency = 0L
            for (task in tasks) {
                recency = maxOf(recency, task.key.lastActiveTime)
                val bounds = task.appBounds
                if (bounds == null || bounds.isEmpty) continue
                windows.add(DeskWindow(task.key.id, Rect(bounds), task.isMinimized))
            }
            entries.add(
                Entry(
                    DeskCardInfo(
                        deskId = desktopTask.deskId,
                        number = index + 1,
                        isPrimary = desktopTask.deskId == primaryDeskId,
                        windows = windows,
                        displayWidth = displayWidth,
                        displayHeight = displayHeight,
                    ),
                    recency = recency,
                    tasks = tasks,
                )
            )
        }

        // A group that is neither a desk nor a split pair is a single fullscreen window.
        val fullscreenBounds = Rect(0, 0, displayWidth, displayHeight)
        val fullscreenEntries = ArrayList<Entry>()
        taskGroups
            .filterIsInstance<SingleTask>()
            .forEach { singleTask ->
                val tasks = singleTask.tasks
                val task = tasks.firstOrNull() ?: return@forEach
                val taskId = task.key.id
                val window =
                    DeskWindow(
                        taskId = taskId,
                        bounds = Rect(task.appBounds ?: fullscreenBounds),
                        isMinimized = false,
                    )
                fullscreenEntries.add(
                    Entry(
                        DeskCardInfo(
                            deskId = DeskCardInfo.INVALID_TASK_ID,
                            number = 0,
                            isPrimary = false,
                            windows = listOf(window),
                            displayWidth = displayWidth,
                            displayHeight = displayHeight,
                            fullscreenTaskId = taskId,
                            label = task.title,
                        ),
                        recency = task.key.lastActiveTime,
                        tasks = tasks,
                    )
                )
            }

        // Desks keep their number order: a desk must not jump around when it is used. Fullscreen
        // windows come after them, oldest task first: ordering them by recency made the strip
        // reorder itself as soon as the user looked at another window, which moved the card the
        // user was just on.
        fullscreenEntries.sortWith(compareBy { it.tasks.first().key.id })
        entries.addAll(fullscreenEntries)
        return entries.map { it.info }
    }

    /** Tasks whose content snapshot the strip wants to draw, in strip order. */
    @JvmStatic
    fun tasksOf(cards: List<DeskCardInfo>, taskGroups: List<GroupTask>): List<Task> {
        val wanted = HashSet<Int>()
        cards.forEach { card -> card.windows.forEach { wanted.add(it.taskId) } }
        val result = ArrayList<Task>(wanted.size)
        taskGroups.forEach { group ->
            group.tasks.forEach { task -> if (wanted.contains(task.key.id)) result.add(task) }
        }
        return result
    }
}
