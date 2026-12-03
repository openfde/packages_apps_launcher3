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
package com.android.launcher3.touch;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.View.OnClickListener;
import android.view.ViewConfiguration;

import androidx.annotation.Nullable;

import com.android.launcher3.Launcher;
import com.android.launcher3.UtilitiesKt;
import com.android.launcher3.WorkspaceSelectionManager;
import com.android.launcher3.WorkspaceSelectionManager.ItemSelectionType;

/**
 * Click handling for the icons, folders and app pairs placed on the home screen.
 *
 * <p>This handler only decides <em>when</em> a click selects versus launches; the actual selection
 * state is managed by the shared {@link WorkspaceSelectionManager} (the single source of truth for
 * the home screen selection, also used by the mouse box selection).
 *
 * <p>A single click selects the item, which draws a selection frame around it. The selection
 * follows the desktop (Windows) conventions:
 * <ul>
 *     <li>A plain click selects only the clicked item and deselects the previously selected ones.
 *     <li>Holding Ctrl while clicking toggles the item in and out of the selection
 *         (multi-select).
 *     <li>Holding Shift while clicking selects a contiguous range of items between the previous
 *         anchor item and the clicked one.
 * </ul>
 * Two clicks in quick succession run the regular click action (launching the app, opening the
 * folder, ...).
 *
 * <p>Because a plain click has to wait for a possible second one, the selection is applied once the
 * double tap timeout has passed. This keeps a double tap from flashing the selection frame before
 * the item is launched. Modified clicks (Ctrl/Shift) apply their selection immediately.
 *
 * <p>Items which are not on the home screen (All Apps, items inside a folder, taskbar, widgets,
 * ...) are always forwarded to the default handler.
 */
public class WorkspaceItemClickHandler implements OnClickListener {

    /**
     * When false, home screen items keep the regular behavior of running the click action on a
     * single tap.
     */
    private static final boolean ENABLE_TAP_TO_SELECT = true;

    private final OnClickListener mDefaultHandler;
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    /** The item of the last tap, which gets selected if no second tap follows in time. */
    @Nullable
    private View mPendingView;
    private long mLastTapTime;

    /**
     * Modifier keys (Ctrl/Shift) held down during the most recent touch event, forwarded to this
     * handler by the launcher while dispatching touch events.
     */
    private int mLastMetaState;

    /**
     * The current Ctrl/Shift key state, tracked from the key events the launcher receives. Used as
     * a fallback because some input setups do not report keyboard modifiers on mouse click events.
     */
    private int mModifierKeys;

    private final Runnable mSelectPendingView = this::selectPendingView;

    public WorkspaceItemClickHandler(OnClickListener defaultHandler) {
        mDefaultHandler = defaultHandler;
    }

    /**
     * Called while the launcher dispatches a touch event so that the modifier keys (Ctrl/Shift)
     * held down during a mouse click can be read when the matching click is generated.
     */
    public void onDispatchTouchEvent(MotionEvent ev) {
        mLastMetaState = ev.getMetaState();
    }

    /**
     * Called while the launcher dispatches a key event to keep track of the current Ctrl/Shift
     * state, used as a fallback for detecting modified clicks.
     */
    public void onKeyEvent(KeyEvent event) {
        int mask;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_CTRL_LEFT:
            case KeyEvent.KEYCODE_CTRL_RIGHT:
                mask = KeyEvent.META_CTRL_ON;
                break;
            case KeyEvent.KEYCODE_SHIFT_LEFT:
            case KeyEvent.KEYCODE_SHIFT_RIGHT:
                mask = KeyEvent.META_SHIFT_ON;
                break;
            default:
                // Any other key event may report the current modifier state, so keep in sync.
                mModifierKeys = (event.isCtrlPressed() ? KeyEvent.META_CTRL_ON : 0)
                        | (event.isShiftPressed() ? KeyEvent.META_SHIFT_ON : 0);
                return;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            mModifierKeys |= mask;
        } else if (event.getAction() == KeyEvent.ACTION_UP) {
            mModifierKeys &= ~mask;
        }
    }

    @Override
    public void onClick(View v) {
        if (!ENABLE_TAP_TO_SELECT || !isHomeScreenItem(v)) {
            cancelPendingSelection();
            mDefaultHandler.onClick(v);
            return;
        }

        int meta = consumeMetaState();
        if ((meta & (KeyEvent.META_CTRL_ON | KeyEvent.META_SHIFT_ON)) != 0) {
            // Ctrl/Shift clicks apply their selection immediately, without waiting for a possible
            // second tap.
            cancelPendingSelection();
            handleModifiedClick(v, meta);
            return;
        }

        long now = SystemClock.uptimeMillis();
        if (v == mPendingView && now - mLastTapTime <= ViewConfiguration.getDoubleTapTimeout()) {
            // Second tap of a double tap, run the regular click action instead of selecting.
            cancelPendingSelection();
            // Launching an item from a selection clears the selection (desktop behavior).
            selectionManager(v).clearSelection();
            // A double tap launches the item, so remove any lingering keyboard focus highlight.
            v.clearFocus();
            mDefaultHandler.onClick(v);
            return;
        }

        cancelPendingSelection();
        mPendingView = v;
        mLastTapTime = now;
        mHandler.postDelayed(mSelectPendingView, ViewConfiguration.getDoubleTapTimeout());
    }

    /**
     * Cancels a selection which is still waiting to be applied, so that a tap followed by another
     * tap (on something else, or on the empty space of the home screen) does not select the
     * first item.
     */
    public void cancelPendingSelection() {
        mPendingView = null;
        mHandler.removeCallbacks(mSelectPendingView);
    }

    /**
     * Clears the selection of all the items on the home screen. Kept for compatibility; the actual
     * clearing is done by the {@link WorkspaceSelectionManager}.
     */
    public void clearSelection() {
        cancelPendingSelection();
    }

    /** Reads and resets the captured modifier key state of this click. */
    private int consumeMetaState() {
        int meta = mLastMetaState | mModifierKeys;
        mLastMetaState = 0;
        return meta;
    }

    private void handleModifiedClick(View v, int meta) {
        if ((meta & KeyEvent.META_SHIFT_ON) != 0) {
            selectionManager(v).updateItemSelection(v, ItemSelectionType.RANGE);
        } else {
            selectionManager(v).updateItemSelection(v, ItemSelectionType.TOGGLE_SINGLE);
        }
    }

    private void selectPendingView() {
        View view = mPendingView;
        mPendingView = null;
        // Skip items which have been removed, or which are being dragged.
        if (view == null || !view.isAttachedToWindow() || view.getVisibility() != View.VISIBLE) {
            return;
        }
        selectionManager(view).updateItemSelection(view, ItemSelectionType.SELECT_SINGLE);
    }

    private static WorkspaceSelectionManager selectionManager(View view) {
        return Launcher.getLauncher(view.getContext())
                .getActivityComponent()
                .getWorkspaceSelectionManager();
    }

    /**
     * Returns true if the given view is an icon, folder or app pair placed on the home screen,
     * which a tap should select instead of launching.
     */
    private static boolean isHomeScreenItem(View v) {
        return UtilitiesKt.isHomeScreenItemView(v);
    }
}
