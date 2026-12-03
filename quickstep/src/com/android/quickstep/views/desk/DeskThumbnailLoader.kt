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
import com.android.quickstep.RecentsModel
import com.android.systemui.shared.recents.model.Task

/**
 * Loads the last content snapshot of the windows shown by the desk strip.
 *
 * The strip draws one miniature per window, and those miniatures use the last snapshot the system
 * captured for the task, so a desk reads like the real thing instead of a set of empty plates. The
 * snapshots come from the same cache the full size task views use, so nothing is captured twice and
 * no extra IPC is involved.
 */
object DeskThumbnailLoader {

    /** Receives a window snapshot; always called on the main thread. */
    fun interface OnThumbnailLoaded {
        fun onThumbnailLoaded(taskId: Int, thumbnail: Bitmap)
    }

    /**
     * Requests the snapshot of every task in [tasks] that has not been requested yet.
     *
     * @param requested ids already requested in this overview session, updated in place so that a
     *   repeated refresh of the same desk list does not ask the cache again.
     */
    @JvmStatic
    fun request(
        recentsModel: RecentsModel,
        tasks: List<Task>,
        requested: MutableSet<Int>,
        onLoaded: OnThumbnailLoaded,
    ) {
        tasks.forEach { task ->
            val taskId = task.key.id
            if (!requested.add(taskId)) return@forEach
            recentsModel.thumbnailCache.getThumbnailInBackground(task) { data ->
                val bitmap = data?.thumbnail
                if (bitmap != null && !bitmap.isRecycled) {
                    onLoaded.onThumbnailLoaded(taskId, bitmap)
                }
            }
        }
    }
}
