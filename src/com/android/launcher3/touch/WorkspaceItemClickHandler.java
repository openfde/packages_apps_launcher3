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
 * <p>A plain click applies its selection immediately, so the selection frame (and the deselection
 * of the previously selected item) follows the click without waiting for the double tap timeout.
 * The last click is still remembered so that a second click in quick succession is recognized as a
 * double tap: it clears the selection and runs the regular click action (launch) instead.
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

    /** The item of the last click; a second click on it within the double tap timeout launches it. */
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
        // Select immediately instead of waiting out the double tap timeout: the selection frame
        // (and the deselection of the previously selected item) must follow the click without
        // lagging behind. A double tap is still recognized above from the last-click bookkeeping,
        // and it clears the selection before launching the item.
        selectionManager(v).updateItemSelection(v, ItemSelectionType.SELECT_SINGLE);
    }

    /**
     * Resets the last-click bookkeeping, so that a subsequent click is never treated as the second
     * tap of a double tap.
     */
    public void cancelPendingSelection() {
        mPendingView = null;
        mLastTapTime = 0;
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
