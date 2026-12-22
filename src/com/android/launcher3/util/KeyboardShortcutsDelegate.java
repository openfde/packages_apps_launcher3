/*
 * Copyright (C) 2023 The Android Open Source Project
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
package com.android.launcher3.util;

import static com.android.launcher3.LauncherState.ALL_APPS;
import static com.android.launcher3.LauncherState.NORMAL;
import static com.android.launcher3.LauncherState.OVERVIEW;
import static com.android.launcher3.accessibility.LauncherAccessibilityDelegate.getSupportedActions;

import android.util.Log;
import android.view.KeyEvent;
import android.view.KeyboardShortcutGroup;
import android.view.KeyboardShortcutInfo;
import android.view.Menu;
import android.view.View;

import androidx.annotation.Nullable;

import com.android.launcher3.AbstractFloatingView;
import com.android.launcher3.Launcher;
import com.android.launcher3.LauncherSettings;
import com.android.launcher3.LauncherState;
import com.android.launcher3.R;
import com.android.launcher3.Utilities;
import com.android.launcher3.UtilitiesKt;
import com.android.launcher3.accessibility.BaseAccessibilityDelegate;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.popup.SystemShortcut;
import com.android.launcher3.popup.WorkspaceLongPressOptions;
import com.android.launcher3.testing.shared.TestProtocol;
import com.android.launcher3.touch.ItemClickHandler;

import java.util.ArrayList;
import java.util.List;

/**
 * Delegate to define the keyboard shortcuts.
 */
public class KeyboardShortcutsDelegate {

    Launcher mLauncher;

    public KeyboardShortcutsDelegate(Launcher launcher) {
        mLauncher = launcher;
    }

    /**
     * Populates the list of shortcuts.
     */
    public void onProvideKeyboardShortcuts(
            List<KeyboardShortcutGroup> data, Menu menu, int deviceId) {
        // ArrayList<KeyboardShortcutInfo> shortcutInfos = new ArrayList<>();
        // if (mLauncher.isInState(NORMAL)) {
        //     shortcutInfos.add(
        //             new KeyboardShortcutInfo(mLauncher.getString(R.string.all_apps_button_label),
        //                     KeyEvent.KEYCODE_A, KeyEvent.META_CTRL_ON));
        //     shortcutInfos.add(
        //             new KeyboardShortcutInfo(mLauncher.getString(R.string.widget_button_text),
        //                     KeyEvent.KEYCODE_W, KeyEvent.META_CTRL_ON));
        // }
        // getSupportedActions(mLauncher, mLauncher.getCurrentFocus()).forEach(la ->
        //         shortcutInfos.add(new KeyboardShortcutInfo(
        //                 la.accessibilityAction.getLabel(), la.keyCode, KeyEvent.META_CTRL_ON)));
        // if (!shortcutInfos.isEmpty()) {
        //     data.add(new KeyboardShortcutGroup(mLauncher.getString(R.string.home_screen),
        //             shortcutInfos));
        // }
    }

    /**
     * Handles combinations of keys like ctrl+s or ctrl+c and runs before onKeyDown.
     * @param keyCode code of the key being pressed.
     * @see android.view.KeyEvent
     * @return weather the event is already handled and if it should be passed to other components.
     */
    public Boolean onKeyShortcut(int keyCode, KeyEvent event) {
        if (event.hasModifiers(KeyEvent.META_CTRL_ON)) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_A:
                    // Select all home screen items (desktop style, like DocumentsUI select-all).
                    if (mLauncher.isInState(NORMAL)) {
                        selectAllWorkspaceItems();
                        return true;
                    }
                    break;
                case KeyEvent.KEYCODE_C:
                    // Copy the selected/focused file to the clipboard.
                    if (mLauncher.isInState(NORMAL)) {
                        copySelected();
                        return true;
                    }
                    break;
                case KeyEvent.KEYCODE_X:
                    // Cut the selected/focused file to the clipboard.
                    if (mLauncher.isInState(NORMAL)) {
                        cutSelected();
                        return true;
                    }
                    break;
                case KeyEvent.KEYCODE_V:
                    // Paste the clipboard content into the desktop.
                    return pasteToDesktop();
                case KeyEvent.KEYCODE_ENTER:
                    // Ctrl+Enter renames the selected/focused file, like DocumentsUI.
                    if (mLauncher.isInState(NORMAL)) {
                        renameSelected();
                        return true;
                    }
                    break;
                case KeyEvent.KEYCODE_R:
                    // Refresh the desktop file list, like DocumentsUI ctrl+r.
                    return refreshDesktop();
                case KeyEvent.KEYCODE_W:
                    if (mLauncher.isInState(NORMAL)) {
                        WorkspaceLongPressOptions.openWidgetPicker(mLauncher.asContext());
                        return true;
                    }
                    break;
                default:
                    for (BaseAccessibilityDelegate.LauncherAction la : getSupportedActions(
                            mLauncher, mLauncher.getCurrentFocus())) {
                        if (la.keyCode == keyCode) {
                            return la.invokeFromKeyboard(mLauncher.getCurrentFocus());
                        }
                    }
            }
        }
        return null;
    }

    /**
     * Handle key down event.
     * @param keyCode code of the key being pressed.
     * @see android.view.KeyEvent
     */
    public Boolean onKeyDown(int keyCode, KeyEvent event) {
        // Ignore escape if pressed in conjunction with any modifier keys.
        if (keyCode == KeyEvent.KEYCODE_ESCAPE && event.hasNoModifiers()) {
            AbstractFloatingView topView = AbstractFloatingView.getTopOpenView(mLauncher);
            if (topView != null) {
                // Close each floating view one at a time for each key press.
                topView.close(/* animate= */ true);
                return true;
            } else if (mLauncher.getAppsView().isInAllApps()) {
                // Close all apps if there are no open floating views.
                mLauncher.getStateManager().goToState(NORMAL, true);
                return true;
            } else if (mLauncher.isInState(LauncherState.OVERVIEW)
                    || mLauncher.isInState(LauncherState.OVERVIEW_SPLIT_SELECT)) {
                // Close Overview and return to home.
                mLauncher.getStateManager().goToState(NORMAL, true);
                return true;
            } else if (mLauncher.isInState(LauncherState.OVERVIEW_MODAL_TASK)) {
                // Return to the previous state (Overview) when the modal task is open.
                mLauncher.getStateManager().goToState(OVERVIEW, true);
                return true;
            }
        }

        // Desktop-style file shortcuts, kept consistent with DocumentsUI (FilesActivity and its
        // ActivityInputHandler).
        if (keyCode == KeyEvent.KEYCODE_F2 && event.hasNoModifiers()) {
            // F2 on a focused/selected item opens the rename dialog, like DocumentsUI.
            if (mLauncher.isInState(NORMAL)) {
                renameSelected();
                return true;
            }
        } else if (keyCode == KeyEvent.KEYCODE_FORWARD_DEL) {
            // The physical Delete key deletes the selection.
            return deleteSelected();
        } else if (keyCode == KeyEvent.KEYCODE_DEL) {
            // Backspace only deletes with Alt held (as DocumentsUI does), so that typing inside
            // a text field is never intercepted. Return null so the event can fall through to the
            // focused view (e.g. an EditText) when Alt is not pressed.
            if (event.hasModifiers(KeyEvent.META_ALT_ON)) {
                return deleteSelected();
            }
            return null;
        }
        return null;
    }

    /* ======================= Desktop (FDE) file shortcuts ======================= */

    /**
     * Returns the home screen view that single-item shortcuts (copy/cut/rename) should operate
     * on: the first view of the current selection, or the currently focused home screen item.
     */
    @Nullable
    private View getPrimaryItemView() {
        if (mLauncher.getWorkspace() != null) {
            for (View view : mLauncher.getWorkspace().getSelectedWorkspaceViews()) {
                if (isHomeScreenItem(view)) {
                    return view;
                }
            }
        }
        View focused = mLauncher.getCurrentFocus();
        return isHomeScreenItem(focused) ? focused : null;
    }

    /**
     * Returns every home screen view the keyboard shortcuts should operate on: the current
     * selection, or just the focused home screen item when nothing is selected. Used by the
     * Delete shortcut so a box/multi-selection deletes every selected file.
     */
    private List<View> getTargetViews() {
        List<View> views = new ArrayList<>();
        if (mLauncher.getWorkspace() != null) {
            for (View view : mLauncher.getWorkspace().getSelectedWorkspaceViews()) {
                if (isHomeScreenItem(view)) {
                    views.add(view);
                }
            }
        }
        if (views.isEmpty()) {
            View focused = mLauncher.getCurrentFocus();
            if (isHomeScreenItem(focused)) {
                views.add(focused);
            }
        }
        return views;
    }

    private static boolean isHomeScreenItem(@Nullable View view) {
        return view != null && UtilitiesKt.isHomeScreenItemView(view);
    }

    /**
     * Returns true for items that are actual files/folders on the desktop (same set the right-click
     * menu offers copy/cut/rename for), so shortcuts never run file operations on app icons.
     */
    private static boolean isFileItem(ItemInfo info) {
        return info.itemType == LauncherSettings.Favorites.ITEM_TYPE_DIRECTORY
                || info.itemType == LauncherSettings.Favorites.ITEM_TYPE_DOCUMENT;
    }

    private void selectAllWorkspaceItems() {
        if (mLauncher.getWorkspace() != null) {
            mLauncher.getActivityComponent().getWorkspaceSelectionManager().selectAll();
        }
    }

    private void copySelected() {
        View view = getPrimaryItemView();
        if (view != null && view.getTag() instanceof ItemInfo info && isFileItem(info)) {
            ItemClickHandler.copyFiletoClipboard(mLauncher, info);
        }
    }

    private void cutSelected() {
        View view = getPrimaryItemView();
        if (view != null && view.getTag() instanceof ItemInfo info && isFileItem(info)) {
            ItemClickHandler.cutFiletoClipboard(mLauncher, info);
        }
    }

    private void renameSelected() {
        View view = getPrimaryItemView();
        if (view != null && view.getTag() instanceof ItemInfo info && isFileItem(info)) {
            ItemClickHandler.renameFiletoClipboard(mLauncher, info);
        }
    }

    private Boolean pasteToDesktop() {
        if (mLauncher.isInState(NORMAL)) {
            mLauncher.pasteFromClipboard();
            return true;
        }
        return null;
    }

    private Boolean refreshDesktop() {
        if (mLauncher.isInState(NORMAL)) {
            mLauncher.refreshDesktopFiles(mLauncher);
            return true;
        }
        return null;
    }

    /**
     * Deletes every selected home screen file (or the focused one), reusing the same
     * confirmation + batch deletion flow as the right-click "delete selected" menu entry.
     *
     * @return true when the delete flow was triggered (the key event is consumed), null otherwise.
     */
    private Boolean deleteSelected() {
        if (!mLauncher.isInState(NORMAL) || mLauncher.getWorkspace() == null) {
            return null;
        }
        List<View> views = getTargetViews();
        if (views.isEmpty()) {
            // Nothing selected/focused to delete; consume the key so it does not bubble to other
            // components (e.g. the recent-apps handler).
            return true;
        }
        SystemShortcut.deleteSelectedItems(mLauncher, views.get(0), views);
        return true;
    }

    /**
     * Handle key up event.
     * @param keyCode code of the key being pressed.
     * @see android.view.KeyEvent
     */
    public Boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            // KEYCODE_MENU is sent by some tests, for example
            // LauncherJankTests#testWidgetsContainerFling. Don't just remove its handling.
            if (!mLauncher.getDragController().isDragging()
                    && !mLauncher.getWorkspace().isSwitchingState()
                    && mLauncher.isInState(NORMAL)) {
                // Close any open floating views.
                mLauncher.closeOpenViews();

                // Setting the touch point to (-1, -1) will show the options popup in the center of
                // the screen.
                if (Utilities.isRunningInTestHarness()) {
                    Log.d(TestProtocol.PERMANENT_DIAG_TAG, "Opening options popup on key up");
                }
                mLauncher.showDefaultOptions(-1, -1);
            }
            return true;
        }
        return null;
    }
}
