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
import android.graphics.Rect
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import com.android.quickstep.SystemUiProxy

/**
 * Client-side proxy for WM Shell's `RecentsOverviewBinder` (`FDE_RECENTS` external interface).
 *
 * Wire protocol matches `com.android.wm.shell.desktopmode.RecentsOverviewBinder` verbatim.
 */
object CustomRecentsProxy {

    const val BINDER_KEY = "FDE_RECENTS"
    private const val DESCRIPTOR = "com.fde.recents.IRecentsOverview"
    private const val TAG = "CustomRecentsProxy"

    private const val TX_MOVE_TO_DESK = 3
    private const val TX_ENTER_OVERVIEW = 10
    private const val TX_GET_OVERVIEW_STATE = 11
    private const val TX_PRESENT_ITEM = 12
    private const val TX_CREATE_DESK = 13
    private const val TX_REMOVE_DESK = 14
    private const val TX_CLOSE_FULLSCREEN = 15
    private const val TX_COMMIT_EXIT = 16
    private const val TX_CANCEL_OVERVIEW = 17
    private const val TX_UNFULLSCREEN_TASK = 18

    private val clientDeathToken: IBinder = Binder()

    private fun getBinder(context: Context): IBinder? =
        SystemUiProxy.INSTANCE.get(context).recentsOverviewBinder

    fun isAvailable(context: Context): Boolean = getBinder(context) != null

    fun enterOverviewSession(context: Context, displayId: Int): OverviewStateData? =
        transactSnapshot(context, TX_ENTER_OVERVIEW, "enterOverviewSession", displayId, clientDeathToken)

    fun getOverviewState(context: Context, displayId: Int): OverviewStateData? =
        transactSnapshot(context, TX_GET_OVERVIEW_STATE, "getOverviewState", displayId)

    fun presentOverviewItem(
        context: Context,
        displayId: Int,
        isFullscreen: Boolean,
        itemId: Int,
        cornerRadiusPx: Float,
        taskTargets: Map<Int, Rect>,
        hiddenTaskIds: Set<Int> = emptySet(),
    ): Boolean {
        val binder = getBinder(context) ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeInt(displayId)
            data.writeInt(if (isFullscreen) 1 else 0)
            data.writeInt(itemId)
            data.writeFloat(cornerRadiusPx)
            data.writeInt(taskTargets.size)
            for ((taskId, rect) in taskTargets) {
                data.writeInt(taskId)
                data.writeInt(rect.left)
                data.writeInt(rect.top)
                data.writeInt(rect.right)
                data.writeInt(rect.bottom)
            }
            data.writeInt(hiddenTaskIds.size)
            for (hiddenId in hiddenTaskIds) {
                data.writeInt(hiddenId)
            }
            if (!binder.transact(TX_PRESENT_ITEM, data, reply, 0)) {
                Log.w(TAG, "presentOverviewItem: transaction rejected")
                false
            } else {
                reply.readException()
                reply.readInt() != 0
            }
        } catch (t: Throwable) {
            Log.w(TAG, "presentOverviewItem failed", t)
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun moveTaskToDeskWithoutActivation(context: Context, taskId: Int, deskId: Int): Boolean {
        val binder = getBinder(context) ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeInt(taskId)
            data.writeInt(deskId)
            if (!binder.transact(TX_MOVE_TO_DESK, data, reply, 0)) {
                Log.w(TAG, "moveTaskToDeskWithoutActivation: transaction rejected")
                false
            } else {
                reply.readException()
                reply.readInt() != 0
            }
        } catch (t: Throwable) {
            Log.w(TAG, "moveTaskToDeskWithoutActivation failed", t)
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun createDeskInOverview(context: Context, displayId: Int): Boolean {
        val binder = getBinder(context) ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeInt(displayId)
            if (!binder.transact(TX_CREATE_DESK, data, reply, 0)) {
                false
            } else {
                reply.readException()
                reply.readInt() != 0
            }
        } catch (t: Throwable) {
            Log.w(TAG, "createDeskInOverview failed", t)
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun removeDeskInOverview(context: Context, displayId: Int, deskId: Int): Boolean {
        val binder = getBinder(context) ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeInt(displayId)
            data.writeInt(deskId)
            if (!binder.transact(TX_REMOVE_DESK, data, reply, 0)) {
                false
            } else {
                reply.readException()
                reply.readInt() != 0
            }
        } catch (t: Throwable) {
            Log.w(TAG, "removeDeskInOverview failed", t)
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun closeFullscreenTaskInOverview(context: Context, taskId: Int): Boolean {
        val binder = getBinder(context) ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeInt(taskId)
            if (!binder.transact(TX_CLOSE_FULLSCREEN, data, reply, 0)) {
                false
            } else {
                reply.readException()
                reply.readInt() != 0
            }
        } catch (t: Throwable) {
            Log.w(TAG, "closeFullscreenTaskInOverview failed", t)
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun commitAndExitOverview(
        context: Context,
        displayId: Int,
        isFullscreen: Boolean,
        itemId: Int,
        focusTaskId: Int = -1,
    ): Boolean {
        val binder = getBinder(context) ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeInt(displayId)
            data.writeInt(if (isFullscreen) 1 else 0)
            data.writeInt(itemId)
            data.writeInt(focusTaskId)
            if (!binder.transact(TX_COMMIT_EXIT, data, reply, 0)) {
                false
            } else {
                reply.readException()
                reply.readInt() != 0
            }
        } catch (t: Throwable) {
            Log.w(TAG, "commitAndExitOverview failed", t)
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun cancelOverviewSession(context: Context, displayId: Int) {
        val binder = getBinder(context) ?: return
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeInt(displayId)
            binder.transact(TX_CANCEL_OVERVIEW, data, reply, 0)
            reply.readException()
        } catch (t: Throwable) {
            Log.w(TAG, "cancelOverviewSession failed", t)
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    /**
     * Restores a standalone fullscreen task back into a freeform window on [preferredDeskId]
     * (or an adjacent/active desk if [preferredDeskId] < 0) while staying in overview.
     *
     * @return target desk id on success, or -1 on failure.
     */
    fun unfullscreenTaskInOverview(
        context: Context,
        displayId: Int,
        taskId: Int,
        preferredDeskId: Int = -1,
    ): Int {
        val binder = getBinder(context) ?: return -1
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeInt(displayId)
            data.writeInt(taskId)
            data.writeInt(preferredDeskId)
            if (!binder.transact(TX_UNFULLSCREEN_TASK, data, reply, 0)) {
                Log.w(TAG, "unfullscreenTaskInOverview: transaction rejected")
                -1
            } else {
                reply.readException()
                reply.readInt()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "unfullscreenTaskInOverview failed", t)
            -1
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun transactSnapshot(
        context: Context,
        code: Int,
        name: String,
        displayId: Int,
        clientToken: IBinder? = null,
    ): OverviewStateData? {
        val binder = getBinder(context) ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeInt(displayId)
            if (clientToken != null) {
                data.writeStrongBinder(clientToken)
            }
            if (!binder.transact(code, data, reply, 0)) {
                Log.w(TAG, "$name: transaction rejected")
                null
            } else {
                reply.readException()
                readSnapshot(reply)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "$name failed", t)
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun readSnapshot(reply: Parcel): OverviewStateData? {
        if (reply.readInt() == 0) return null
        val displayId = reply.readInt()
        val sourceIsFullscreen = reply.readInt() != 0
        val sourceItemId = reply.readInt()
        val canCreateDesk = reply.readInt() != 0
        val itemCount = reply.readInt().coerceAtLeast(0)
        val items = ArrayList<OverviewItemInfo>(itemCount)
        for (i in 0 until itemCount) {
            val isFullscreen = reply.readInt() != 0
            val itemId = reply.readInt()
            val deskNumber = reply.readInt()
            val label = reply.readString() ?: ""
            val winCount = reply.readInt().coerceAtLeast(0)
            val windows = ArrayList<OverviewWindowInfo>(winCount)
            for (j in 0 until winCount) {
                val taskId = reply.readInt()
                val bounds = Rect(
                    reply.readInt(),
                    reply.readInt(),
                    reply.readInt(),
                    reply.readInt(),
                )
                val isMinimized = reply.readInt() != 0
                val title = reply.readString() ?: ""
                val packageName = reply.readString() ?: ""
                windows.add(
                    OverviewWindowInfo(
                        taskId = taskId,
                        bounds = bounds,
                        isMinimized = isMinimized,
                        title = title,
                        packageName = packageName,
                    )
                )
            }
            items.add(
                OverviewItemInfo(
                    isFullscreen = isFullscreen,
                    itemId = itemId,
                    deskNumber = deskNumber,
                    label = label,
                    windows = windows,
                )
            )
        }
        return OverviewStateData(
            displayId = displayId,
            sourceIsFullscreen = sourceIsFullscreen,
            sourceItemId = sourceItemId,
            canCreateDesk = canCreateDesk,
            items = items,
        )
    }
}
