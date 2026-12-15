package com.android.launcher3.popup;

import static com.android.launcher3.AbstractFloatingView.TYPE_FOLDER;
import static com.android.launcher3.LauncherSettings.Favorites.CONTAINER_ALL_APPS;
import static com.android.launcher3.LauncherSettings.Favorites.CONTAINER_ALL_APPS_PREDICTION;
import static com.android.launcher3.LauncherSettings.Favorites.ITEM_TYPE_DIRECTORY;
import static com.android.launcher3.LauncherSettings.Favorites.ITEM_TYPE_DOCUMENT;
import static com.android.launcher3.LauncherSettings.Favorites.ITEM_TYPE_LINUX_APP;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_DISMISS_PREDICTION_UNDO;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_PRIVATE_SPACE_INSTALL_SYSTEM_SHORTCUT_TAP;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_PRIVATE_SPACE_UNINSTALL_SYSTEM_SHORTCUT_TAP;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_SYSTEM_SHORTCUT_APP_INFO_TAP;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_SYSTEM_SHORTCUT_DONT_SUGGEST_APP_TAP;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_SYSTEM_SHORTCUT_WIDGETS_TAP;
import static com.android.launcher3.testing.shared.ResourceUtils.INVALID_RESOURCE_HANDLE;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.graphics.Rect;
import android.os.Process;
import android.os.UserHandle;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.launcher3.AbstractFloatingView;
import com.android.launcher3.AbstractFloatingViewHelper;
import com.android.launcher3.DropTargetHandler;
import com.android.launcher3.Flags;
import com.android.launcher3.Launcher;
import com.android.launcher3.LauncherModel;
import com.android.launcher3.LauncherSettings;
import com.android.launcher3.R;
import com.android.launcher3.SecondaryDropTarget;
import com.android.launcher3.Utilities;
import com.android.launcher3.accessibility.LauncherAccessibilityDelegate;
import com.android.launcher3.allapps.PrivateProfileManager;
import com.android.launcher3.dagger.LauncherComponentProvider;
import com.android.launcher3.logging.StatsLogManager;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.data.ItemInfoWithIcon;
import com.android.launcher3.model.data.WorkspaceItemInfo;
import com.android.launcher3.pm.UserCache;
import com.android.launcher3.popup.SystemShortcut.AddToHomeScreen;
import com.android.launcher3.popup.SystemShortcut.BubbleShortcut;
import com.android.launcher3.popup.SystemShortcut.Install;
import com.android.launcher3.popup.SystemShortcut.InstallToPrivateProfile;
import com.android.launcher3.popup.SystemShortcut.Widgets;
import com.android.launcher3.testing.shared.ResourceUtils;
import com.android.launcher3.util.ActivityOptionsWrapper;
import com.android.launcher3.util.ApiWrapper;
import com.android.launcher3.util.ComponentKey;
import com.android.launcher3.util.InstantAppResolver;
import com.android.launcher3.util.PackageManagerHelper;
import com.android.launcher3.util.PackageUserKey;
import com.android.launcher3.views.ActivityContext;
import com.android.launcher3.views.Snackbar;
import com.android.launcher3.widget.picker.model.data.WidgetPickerData;
import com.android.wm.shell.shared.bubbles.logging.EntryPoint;
import com.android.launcher3.touch.ItemClickHandler;
import android.app.AlertDialog;
import android.content.DialogInterface;
import com.android.launcher3.util.FileUtils;
import android.view.Window;
import android.view.WindowManager;
import android.view.Display;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Represents a system shortcut for a given app. The shortcut should have a label and icon, and an
 * onClickListener that depends on the item that the shortcut services.
 *
 * Example system shortcuts, defined as inner classes, include Widgets and AppInfo.
 *
 * @param <T> extends {@link ActivityContext}
 */
public abstract class SystemShortcut<T extends ActivityContext> extends ItemInfo
        implements View.OnClickListener {
    private static final String TAG = "SystemShortcut";

    private final int mIconResId;
    protected final int mLabelResId;
    protected int mAccessibilityActionId;

    protected final T mTarget;
    protected final ItemInfo mItemInfo;
    protected final View mOriginalView;
    public final boolean mIsCollapsible;

    private static final int WINDOW_DELETE_WIDTH  = 320;
    private static final int WINDOW_DELETE_HEIGHT  = 180;

    private final AbstractFloatingViewHelper mAbstractFloatingViewHelper;

    public SystemShortcut(int iconResId, int labelResId, T target, ItemInfo itemInfo,
            View originalView) {
        this(iconResId, labelResId, target, itemInfo, originalView,
                AbstractFloatingViewHelper.INSTANCE, /* isCollapsible */ true);
    }

    public SystemShortcut(int iconResId, int labelResId, T target, ItemInfo itemInfo,
            View originalView, boolean isCollapsible) {
        this(iconResId, labelResId, target, itemInfo, originalView,
                AbstractFloatingViewHelper.INSTANCE, isCollapsible);
    }

    public SystemShortcut(int iconResId, int labelResId, T target, ItemInfo itemInfo,
            View originalView, AbstractFloatingViewHelper abstractFloatingViewHelper) {
        this(iconResId, labelResId, target, itemInfo, originalView, abstractFloatingViewHelper,
                /* isCollapsible */ true);
    }

    public SystemShortcut(int iconResId, int labelResId, T target, ItemInfo itemInfo,
            View originalView, AbstractFloatingViewHelper abstractFloatingViewHelper,
            boolean isCollapsible) {
        mIconResId = iconResId;
        mLabelResId = labelResId;
        mAccessibilityActionId = labelResId;
        mTarget = target;
        mItemInfo = itemInfo;
        mOriginalView = originalView;
        mAbstractFloatingViewHelper = abstractFloatingViewHelper;
        mIsCollapsible = isCollapsible;
    }

    /** @return the resource id of the icon **/
    public int getIconResId() {
        return mIconResId;
    }

    /** @return the resource id of the label **/
    public int getLabelResId() {
        return mLabelResId;
    }
    public void setIconAndLabelFor(View iconView, TextView labelView) {
        iconView.setBackgroundResource(mIconResId);
        labelView.setText(mLabelResId);
    }

    public void setIconAndContentDescriptionFor(ImageView view) {
        view.setImageResource(mIconResId);
        view.setContentDescription(view.getContext().getText(mLabelResId));
    }

    public AccessibilityNodeInfo.AccessibilityAction createAccessibilityAction(Context context) {
        return new AccessibilityNodeInfo.AccessibilityAction(
                mAccessibilityActionId, context.getText(mLabelResId));
    }

    public boolean hasHandlerForAction(int action) {
        return mAccessibilityActionId == action;
    }

    public interface Factory<T extends ActivityContext> {

        @Nullable
        SystemShortcut<T> getShortcut(T context, ItemInfo itemInfo, @NonNull View originalView);
    }

    public static final Factory<ActivityContext> WIDGETS = (context, itemInfo, originalView) -> {
        final PackageUserKey packageUserKey = PackageUserKey.fromItemInfo(itemInfo);
        if (packageUserKey == null) return null;

        final WidgetPickerData data = LauncherModel.useModelRepositoryBinding()
                ? LauncherComponentProvider.get(context.asContext())
                        .getHomeScreenRepository().getAllWidgets().getValue()
                : context.getWidgetPickerDataProvider().get();
        if (data.findAllWidgetsForPackageUser(packageUserKey).isEmpty()) {
            // hides widget picker shortcut if there are no widgets for the package.
            return null;
        }
        return new Widgets(context, itemInfo, originalView);
    };

    public static class Widgets<T extends ActivityContext> extends SystemShortcut<T> {

        public Widgets(T target, ItemInfo itemInfo, @NonNull View originalView) {
            super(getDrawableId(), R.string.widget_button_text, target, itemInfo, originalView,
                    false);
        }

        /**
         * @return drawable for Widget shortcut icon
         */
        public static int getDrawableId() {
            return R.drawable.widgets_24px;
        }

        @Override
        public void onClick(View view) {
            AbstractFloatingView.closeAllOpenViews(mTarget);
            Context context = view.getContext();
            Intent intent = new Intent(Intent.ACTION_PICK);
            intent.putExtra(Intent.EXTRA_PACKAGE_NAME,
                    mItemInfo.getTargetPackage());
            intent.putExtra(Intent.EXTRA_USER, mItemInfo.user);
            intent.setPackage(context.getPackageName());
            context.startActivity(intent);
            mTarget.getStatsLogManager().logger().withItemInfo(mItemInfo)
                    .log(LAUNCHER_SYSTEM_SHORTCUT_WIDGETS_TAP);
        }
    }

    public static final Factory<ActivityContext> APP_INFO = AppInfo::new;
    public static final Factory<ActivityContext> APP_OPEN = AppOpen::new;
    public static final Factory<ActivityContext> APP_OPEN_TYPE = AppOpenType::new;
    public static final Factory<ActivityContext> APP_COPY = AppCopy::new ;
    public static final Factory<ActivityContext> APP_CUT = AppCut::new ;
     public static final Factory<ActivityContext> APP_REMOVE = AppRemove::new;
    public static final Factory<ActivityContext> APP_RENAME = AppRename::new ;

    public static class AppInfo<T extends ActivityContext> extends SystemShortcut<T> {

        @Nullable
        private SplitAccessibilityInfo mSplitA11yInfo;

        public AppInfo(T target, ItemInfo itemInfo, @NonNull View originalView) {
            super(getDrawableId(), R.string.app_info_drop_target_label, target,
                    itemInfo, originalView);
        }

        /**
         * @return drawable for App Info shortcut icon
         */
        public static int getDrawableId() {
            return R.drawable.info_24px;
        }

        /**
         * Constructor used by overview for staged split to provide custom A11y information.
         *
         * Future improvements considerations:
         * Have the logic in {@link #createAccessibilityAction(Context)} be moved to super
         * call in {@link SystemShortcut#createAccessibilityAction(Context)} by having
         * SystemShortcut be aware of TaskContainers and staged split.
         * That way it could directly create the correct node info for any shortcut that supports
         * split, but then we'll need custom resIDs for each pair of shortcuts.
         */
        public AppInfo(T target, ItemInfo itemInfo, View originalView,
                SplitAccessibilityInfo accessibilityInfo) {
            this(target, itemInfo, originalView);
            mSplitA11yInfo = accessibilityInfo;
            mAccessibilityActionId = accessibilityInfo.nodeId;
        }

        @Override
        public AccessibilityNodeInfo.AccessibilityAction createAccessibilityAction(
                Context context) {
            if (mSplitA11yInfo != null && mSplitA11yInfo.containsMultipleTasks) {
                String accessibilityLabel = context.getString(R.string.split_app_info_accessibility,
                        mSplitA11yInfo.taskTitle);
                return new AccessibilityNodeInfo.AccessibilityAction(mAccessibilityActionId,
                        accessibilityLabel);
            } else {
                return super.createAccessibilityAction(context);
            }
        }

        @Override
        public void onClick(View view) {
            Rect sourceBounds = Utilities.getViewBounds(view);
            ActivityOptionsWrapper options = mTarget.getActivityLaunchOptions(view, mItemInfo);
            // Dismiss the taskMenu when the app launch animation is complete
            options.onEndCallback.add(this::dismissTaskMenuView);
            PackageManagerHelper.startDetailsActivityForInfo(view.getContext(), mItemInfo,
                    sourceBounds, options.toBundle());
            mTarget.getStatsLogManager().logger().withItemInfo(mItemInfo)
                    .log(LAUNCHER_SYSTEM_SHORTCUT_APP_INFO_TAP);
        }

        public static class SplitAccessibilityInfo {
            public final boolean containsMultipleTasks;
            public final CharSequence taskTitle;
            public final int nodeId;

            public SplitAccessibilityInfo(boolean containsMultipleTasks,
                    CharSequence taskTitle, int nodeId) {
                this.containsMultipleTasks = containsMultipleTasks;
                this.taskTitle = taskTitle;
                this.nodeId = nodeId;
            }
        }
    }


     public static class AppOpen<T extends ActivityContext> extends SystemShortcut {

        public AppOpen(T target, ItemInfo itemInfo, View bubbleTextView) {
            super(R.drawable.ic_open_app, R.string.app_open_drop_target_label, target,
                    itemInfo, bubbleTextView);
        }

        @Override
        public void onClick(View view) {
           dismissTaskMenuView();
           ItemClickHandler.startAppShortcutOrInfoActivity(view, mItemInfo, Launcher.getLauncher(view.getContext()));
        }
    }

    public static class AppOpenType<T extends ActivityContext> extends SystemShortcut {

        public AppOpenType(T target, ItemInfo itemInfo, View bubbleTextView) {
            super(R.drawable.ic_open_type, R.string.app_open_type, target,
                    itemInfo, bubbleTextView);
        }

        @Override
        public void onClick(View view) {
           dismissTaskMenuView();
           ItemClickHandler.appOpenLinuxType( Launcher.getLauncher(view.getContext()),mItemInfo);
        }
    }

    public static class AppCopy<T extends ActivityContext> extends SystemShortcut {

        public AppCopy(T target, ItemInfo itemInfo, View bubbleTextView) {
            super(R.drawable.ic_copy_no_shadow, R.string.copy_drop_target, target,
                    itemInfo, bubbleTextView);
        }

        @Override
        public void onClick(View view) {
           dismissTaskMenuView();
           ItemClickHandler.copyFiletoClipboard( Launcher.getLauncher(view.getContext()),mItemInfo);
        //    ItemClickHandler.startAppShortcutOrInfoActivity(view, mItemInfo, Launcher.getLauncher(view.getContext()), null);
        }
    }

    public static class AppCut<T extends ActivityContext> extends SystemShortcut {

        public AppCut(T target, ItemInfo itemInfo, View bubbleTextView) {
            super(R.drawable.ic_cut_no_shadow, R.string.cut_drop_target, target,
                    itemInfo, bubbleTextView);
        }

        @Override
        public void onClick(View view) {
           dismissTaskMenuView();
           ItemClickHandler.cutFiletoClipboard( Launcher.getLauncher(view.getContext()),mItemInfo);
        }
    }

    public static class AppRename<T extends ActivityContext> extends SystemShortcut {

        public AppRename(T target, ItemInfo itemInfo, View bubbleTextView) {
            super(R.drawable.ic_rename_no_shadow, R.string.rename_drop_target, target,
                    itemInfo, bubbleTextView);
        }

        @Override
        public void onClick(View view) {
            dismissTaskMenuView();
            ItemClickHandler.renameFiletoClipboard( Launcher.getLauncher(view.getContext()),mItemInfo);
            // Launcher launcher = Launcher.getLauncher(view.getContext());
           
        }
    }



    public static class AppRemove<T extends ActivityContext> extends SystemShortcut {

        public AppRemove(T target, ItemInfo itemInfo, View bubbleTextView) {
            super(R.drawable.ic_remove_no_shadow, R.string.delete_drop_target, target,
                    itemInfo, bubbleTextView);
        }

        @Override
        public void onClick(View view) {
            dismissTaskMenuView();
            Launcher launcher = Launcher.getLauncher(view.getContext());
            // If the clicked icon is part of a live multi-selection (e.g. mouse box selection),
            // delete the whole selected group instead of just the clicked file. Every selected
            // icon is treated as a file, and the confirmation dialog shows how many items are
            // about to be deleted.
            List<View> selectedViews = launcher.getWorkspace() != null
                    ? new ArrayList<>(launcher.getWorkspace().getSelectedWorkspaceViews())
                    : null;
            if (selectedViews != null && selectedViews.size() > 1
                    && containsItem(selectedViews, mItemInfo)) {
                new AppRemoveSelected(launcher, mItemInfo, mOriginalView, selectedViews)
                        .onClick(view);
                return;
            }
            showDeleteConfirmation(launcher, mOriginalView,
                    launcher.getString(R.string.desktop_delete_tips), () -> {
                        deleteSingleItemAndRebuild(launcher, mOriginalView, mItemInfo,
                                this::dismissTaskMenuView);
                    });
        }
    }

    /**
     * Returns true if the given item is among the selected home screen views.
     */
    private static boolean containsItem(List<View> views, ItemInfo target) {
        for (View itemView : views) {
            if (itemView.getTag() instanceof ItemInfo info && info.id == target.id) {
                return true;
            }
        }
        return false;
    }

    /**
     * System shortcut that deletes every selected home screen item (called when right-clicking a
     * selected icon while a multi-selection is active). Falls back to deleting just the clicked
     * item if the selection somehow disappeared by the time the menu entry is tapped.
     */
    public static class AppRemoveSelected<T extends ActivityContext> extends SystemShortcut {

        /**
         * The items that were selected when the context menu was built. Opening/dismissing the
         * menu collapses the live selection down to just the clicked icon (desktop-style focus),
         * so the actual box/multi-selection must be remembered here or only one item ends up
         * deleted.
         */
        private final List<View> mSelectedViews;

        /**
         * Number of box-selected items that will actually be deleted. Every selected desktop icon
         * is treated as a file and counted here, so the right-click menu label ("delete N items")
         * and the confirmation dialog ("delete these N selected items?") always agree on how many
         * items will be removed.
         */
        private final int mSelectedCount;

        public AppRemoveSelected(T target, ItemInfo itemInfo, @NonNull View originalView,
                @NonNull List<View> selectedViews) {
            super(R.drawable.ic_remove_no_shadow, R.string.desktop_delete_selected_menu, target,
                    itemInfo, originalView);
            mSelectedViews = new ArrayList<>(selectedViews);
            int count = 0;
            for (View selectedView : mSelectedViews) {
                if (selectedView.getTag() instanceof ItemInfo) {
                    count++;
                }
            }
            mSelectedCount = count;
        }

        /**
         * Renders the visible context-menu label with the number of box-selected items, e.g.
         * "delete 5 items", instead of the generic "delete selected".
         */
        @Override
        public void setIconAndLabelFor(View iconView, TextView labelView) {
            iconView.setBackgroundResource(getIconResId());
            labelView.setText(labelView.getContext().getString(
                    R.string.desktop_delete_selected_menu_count, mSelectedCount));
        }

        @Override
        public void setIconAndContentDescriptionFor(ImageView view) {
            view.setImageResource(getIconResId());
            view.setContentDescription(view.getContext().getString(
                    R.string.desktop_delete_selected_menu_count, mSelectedCount));
        }

        @Override
        public AccessibilityNodeInfo.AccessibilityAction createAccessibilityAction(Context context) {
            return new AccessibilityNodeInfo.AccessibilityAction(mAccessibilityActionId,
                    context.getString(
                            R.string.desktop_delete_selected_menu_count, mSelectedCount));
        }

        @Override
        public void onClick(View view) {
             dismissTaskMenuView();
            Launcher launcher = Launcher.getLauncher(view.getContext());
            List<View> selected = mSelectedViews;
            final int count = mSelectedCount;
            if (count < 2) {
                // No real multi-selection anymore; behave like a regular single delete.
                showDeleteConfirmation(launcher, mOriginalView,
                        launcher.getString(R.string.desktop_delete_tips), () -> {
                            deleteSingleItemAndRebuild(launcher, mOriginalView, mItemInfo,
                                    this::dismissTaskMenuView);
                        });
                return;
            }
            String message = launcher.getString(R.string.desktop_delete_selected_tips, count);
            showDeleteConfirmation(launcher, mOriginalView, message, () -> {
                // Snapshot the exact items to delete up front, so that a workspace rebind during
                // deletion can never change what ends up removed (nor let a stale view break the
                // loop and silently skip the remaining files).
                final List<ItemInfo> infos = new ArrayList<>();
                final List<View> views = new ArrayList<>();
                for (View selectedView : selected) {
                    if (selectedView.getTag() instanceof ItemInfo selectedInfo) {
                        infos.add(selectedInfo);
                        views.add(selectedView);
                    }
                }
                // Delete the files one at a time on a background thread, waiting for each one to
                // actually move to the trash before starting the next, and only afterwards remove
                // the workspace entries and rebuild. If every delete were dispatched as a
                // fire-and-forget IPC and the workspace force-reloaded immediately, the still
                // queued trash jobs could be dropped before they run.
                new Thread(() -> {
                    try {
                        for (int i = 0; i < infos.size(); i++) {
                            launcher.deleteDesktopFileSync(
                                    buildFilePathForDelete(infos.get(i), views.get(i)));
                        }
                    } finally {
                        launcher.runOnUiThread(() -> {
                            for (int i = 0; i < infos.size(); i++) {
                                try {
                                    launcher.removeItem(views.get(i), infos.get(i), true);
                                } catch (Exception e) {
                                    Log.e(TAG, "failed to remove workspace item after delete", e);
                                }
                            }
                            dismissTaskMenuView();
                            launcher.getWorkspace().clearItemSelection();
                            launcher.bindForceWorkspace();
                        });
                    }
                }, "delete-selected").start();
            });
        }
    }

    /**
     * Deletes the given home screen views (each treated as a file) after showing a confirmation
     * dialog. A single view shows the regular "delete this file" confirmation; multiple views show
     * the "delete N selected items" confirmation and are deleted one at a time (blocking per file)
     * so that every file really moves to the trash before the workspace is rebuilt. Used by both
     * the right-click "delete selected" menu shortcut and the Delete / Alt+Backspace keyboard
     * shortcuts so that the two flows stay identical.
     *
     * @param anchorView view used to anchor the confirmation dialog near the selection.
     * @param views      the workspace views (icons/folders) to delete; every view must be tagged
     *                   with an {@link ItemInfo}. Views without an {@link ItemInfo} are skipped.
     */
    public static void deleteSelectedItems(Launcher launcher, @NonNull View anchorView,
            @NonNull List<View> views) {
        final List<View> viewsToDelete = new ArrayList<>();
        for (View view : views) {
            if (view.getTag() instanceof ItemInfo) {
                viewsToDelete.add(view);
            }
        }
        if (viewsToDelete.isEmpty()) {
            return;
        }

        // Single selection falls back to the plain "delete this file" confirmation.
        if (viewsToDelete.size() == 1) {
            View view = viewsToDelete.get(0);
            ItemInfo info = (ItemInfo) view.getTag();
            showDeleteConfirmation(launcher, anchorView,
                    launcher.getString(R.string.desktop_delete_tips), () -> {
                        deleteItem(launcher, view, info);
                        launcher.bindForceWorkspace();
                    });
            return;
        }

        final int count = viewsToDelete.size();
        String message = launcher.getString(R.string.desktop_delete_selected_tips, count);
        showDeleteConfirmation(launcher, anchorView, message, () -> {
            // Snapshot the exact items to delete up front, so that a workspace rebind during
            // deletion can never change what ends up removed (nor let a stale view break the
            // loop and silently skip the remaining files).
            final List<ItemInfo> infos = new ArrayList<>();
            final List<View> snapshots = new ArrayList<>();
            for (View view : viewsToDelete) {
                if (view.getTag() instanceof ItemInfo info) {
                    infos.add(info);
                    snapshots.add(view);
                }
            }
            // Delete the files one at a time on a background thread, waiting for each one to
            // actually move to the trash before starting the next, and only afterwards remove
            // the workspace entries and rebuild. If every delete were dispatched as a
            // fire-and-forget IPC and the workspace force-reloaded immediately, the still
            // queued trash jobs could be dropped before they run.
            new Thread(() -> {
                try {
                    for (int i = 0; i < infos.size(); i++) {
                        launcher.deleteDesktopFileSync(
                                buildFilePathForDelete(infos.get(i), snapshots.get(i)));
                    }
                } finally {
                    launcher.runOnUiThread(() -> {
                        for (int i = 0; i < infos.size(); i++) {
                            try {
                                launcher.removeItem(snapshots.get(i), infos.get(i), true);
                            } catch (Exception e) {
                                Log.e(TAG, "failed to remove workspace item after delete", e);
                            }
                        }
                        launcher.getWorkspace().clearItemSelection();
                        launcher.bindForceWorkspace();
                    });
                }
            }, "delete-selected").start();
        });
    }

    /**
     * Shows the "delete" confirmation dialog anchored near the clicked view, and runs
     * [onConfirm] when the user confirms the deletion.
     */
    private static void showDeleteConfirmation(Launcher launcher, View anchorView,
            CharSequence message, Runnable onConfirm) {
        AlertDialog alertDialog = new AlertDialog.Builder(
                anchorView.getContext(), R.style.RoundedAlertDialog)
                .setTitle(R.string.desktop_tips)
                .setMessage(message)
                .setNegativeButton(R.string.desktop_cancel, null)
                .setPositiveButton(R.string.desktop_delete,
                        (dialog, which) -> {
                            dialog.dismiss();
                            onConfirm.run();
                        })
                .create();
        alertDialog.getWindow().setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);

        Window window = alertDialog.getWindow();
        WindowManager m = launcher.getWindowManager();
        float scale = FileUtils.getDpiScale(launcher);
        int dialogWidth = (int) (WINDOW_DELETE_WIDTH * scale);
        int dialogHeight = (int) (WINDOW_DELETE_HEIGHT * scale);
        Display d = m.getDefaultDisplay();
        if (window != null) {
            WindowManager.LayoutParams params = window.getAttributes();
            window.setLayout(dialogWidth, dialogHeight);
            // Anchor the dialog to where the user actually clicked. The popup menu is rendered
            // in an overlay window, so PopupContainerWithArrow.x/y (recorded only by the
            // drag-layer touch pipeline) are stale here; use the clicked view's on-screen
            // location instead.
            int[] location = new int[2];
            anchorView.getLocationOnScreen(location);
            int anchorX = location[0] + anchorView.getWidth() / 2;
            int anchorY = location[1] + anchorView.getHeight() / 2;
            // Use an explicit gravity so that x/y are unambiguous (dialogs otherwise center
            // themselves and the offsets would be interpreted relative to the screen center).
            params.gravity = Gravity.TOP | Gravity.LEFT;
            params.x = Math.max(0, Math.min(anchorX - dialogWidth / 2,
                    d.getWidth() - dialogWidth));
            params.y = Math.max(0, Math.min(anchorY - dialogHeight / 2,
                    d.getHeight() - dialogHeight));
            window.setAttributes(params);
        }
        alertDialog.show();
    }

    /**
     * Deletes a single home screen item by waiting for DocumentsUI to move the underlying file to
     * the trash before removing the DB/workspace entry and rebuilding. This matches the batch
     * delete flow and prevents a quick re-drag or sync refresh from racing with an in-flight
     * fire-and-forget file deletion.
     */
    private static void deleteSingleItemAndRebuild(Launcher launcher, View view, ItemInfo itemInfo,
            Runnable onDismissMenu) {
        final String filePath = buildFilePathForDelete(itemInfo, view);
        new Thread(() -> {
            try {
                launcher.deleteDesktopFileSync(filePath);
            } finally {
                launcher.runOnUiThread(() -> {
                    if (view != null) {
                        try {
                            launcher.removeItem(view, itemInfo, true);
                        } catch (Exception e) {
                            Log.e(TAG, "failed to remove workspace item after delete", e);
                        }
                    }
                    onDismissMenu.run();
                    launcher.bindForceWorkspace();
                });
            }
        }, "delete-single").start();
    }

    /**
     * Returns the actual on-disk path DocumentsUI should move to the trash for the given item,
     * so the single-delete and batch-delete flows always target the same file.
     */
    private static String buildFilePathForDelete(ItemInfo itemInfo, View view) {
        if (itemInfo.itemType == ITEM_TYPE_DIRECTORY
                || itemInfo.itemType == ITEM_TYPE_DOCUMENT
                || itemInfo.itemType == ITEM_TYPE_LINUX_APP) {
            return FileUtils.PATH_ID_DESKTOP + itemInfo.title;
        }
        String packageName = null;
        if (itemInfo.getTargetComponent() != null
                && itemInfo.getTargetComponent().getPackageName() != null) {
            packageName = itemInfo.getTargetComponent().getPackageName();
        } else if (view != null) {
            packageName = FileUtils.getPackageNameByAppName(
                    view.getContext(), itemInfo.title.toString());
        }
        String fileName = itemInfo.title.toString();
        if (packageName != null) {
            fileName = packageName + "_fde.desktop";
        }
        return FileUtils.isOpenAppFusion()
                ? FileUtils.PATH_ID_DESKTOP + fileName
                : FileUtils.PATH_ID_TEMP + fileName;
    }


    public static final Factory<ActivityContext> REMOVE = RemoveApp::new;

    public static class RemoveApp<T extends ActivityContext> extends SystemShortcut<T> {

        public RemoveApp(T target, ItemInfo itemInfo, @NonNull View originalView) {
            super(R.drawable.ic_remove_no_shadow, R.string.remove_system_shortcut_label, target,
                    itemInfo, originalView, false);
        }

        @Override
        public void onClick(View view) {
            AbstractFloatingView.closeAllOpenViewsExcept(mTarget, TYPE_FOLDER);
            DropTargetHandler dropTargetHandler =
                    ActivityContext.lookupContext(view.getContext()).getDropTargetHandler();
            dropTargetHandler.prepareToUndoDelete(mItemInfo);
            dropTargetHandler.onDeleteComplete(mItemInfo, mOriginalView);
        }
    }


    public static final Factory<ActivityContext> ADD_TO_HOME_SCREEN =
            (activity, itemInfo, originalView) -> {
                if (itemInfo.container != CONTAINER_ALL_APPS
                        && itemInfo.container != CONTAINER_ALL_APPS_PREDICTION) {
                    return null;
                }
                return new AddToHomeScreen<>(activity, itemInfo, originalView);
            };
    public static class AddToHomeScreen<T extends ActivityContext> extends SystemShortcut<T> {

        public AddToHomeScreen(T target, ItemInfo itemInfo, @NonNull View originalView) {
            super(R.drawable.ic_plus, R.string.action_add_to_workspace, target,
                    itemInfo, originalView, false);
        }

        @Override
        public void onClick(View view) {
            AbstractFloatingView.closeAllOpenViews(mTarget);
            LauncherAccessibilityDelegate launcherAccessibilityDelegate =
                    (LauncherAccessibilityDelegate) mTarget.getAccessibilityDelegate();
            launcherAccessibilityDelegate.addToWorkspace(mItemInfo,
                    /*accessibility=*/ false,
                    /*finishCallback=*/ (success) -> {
                        mTarget.getStatsLogManager().logger()
                                .withItemInfo(mItemInfo)
                                .log(StatsLogManager.LauncherEvent
                                        .LAUNCHER_TAP_TO_ADD_TO_HOME_SCREEN_FROM_ALL_APPS);
                    });
        }
    }

    public static final Factory<ActivityContext> PRIVATE_PROFILE_INSTALL =
            (context, itemInfo, originalView) -> {
                if (originalView == null) {
                    return null;
                }
                if (itemInfo.getTargetComponent() == null
                        || !(itemInfo instanceof com.android.launcher3.model.data.AppInfo)
                        || !itemInfo.getContainerInfo().hasAllAppsContainer()
                        || !Process.myUserHandle().equals(itemInfo.user)) {
                    return null;
                }

                PrivateProfileManager privateProfileManager =
                        context.getAppsView().getPrivateProfileManager();
                if (privateProfileManager == null || !privateProfileManager.isEnabled()) {
                    return null;
                }

                UserHandle privateProfileUser = privateProfileManager.getProfileUser();
                if (privateProfileUser == null) {
                    return null;
                }
                // Do not show shortcut if an app is already installed to the space
                ComponentName targetComponent = itemInfo.getTargetComponent();
                if (context.getAppsView().getAppsStore().getApp(
                        new ComponentKey(targetComponent, privateProfileUser)) != null) {
                    return null;
                }

                // Do not show shortcut for settings
                String[] packagesToSkip =
                        originalView.getContext().getResources()
                                .getStringArray(R.array.skip_private_profile_shortcut_packages);
                if (Arrays.asList(packagesToSkip).contains(targetComponent.getPackageName())) {
                    return null;
                }

                return new InstallToPrivateProfile<>(
                        context, itemInfo, originalView, privateProfileUser);
            };

    static class InstallToPrivateProfile<T extends ActivityContext> extends SystemShortcut<T> {
        UserHandle mSpaceUser;

        InstallToPrivateProfile(T target, ItemInfo itemInfo, @NonNull View originalView,
                UserHandle spaceUser) {
            // TODO(b/302666597): update icon once available
            super(
                    R.drawable.ic_install_to_private,
                    R.string.install_private_system_shortcut_label,
                    target,
                    itemInfo,
                    originalView);
            mSpaceUser = spaceUser;
        }

        @Override
        public void onClick(View view) {
            Intent intent =
                    ApiWrapper.INSTANCE.get(view.getContext()).getAppMarketActivityIntent(
                            mItemInfo.getTargetComponent().getPackageName(), mSpaceUser);
            mTarget.startActivitySafely(view, intent, mItemInfo);
            AbstractFloatingView.closeAllOpenViews(mTarget);
            mTarget.getStatsLogManager()
                    .logger()
                    .withItemInfo(mItemInfo)
                    .log(LAUNCHER_PRIVATE_SPACE_INSTALL_SYSTEM_SHORTCUT_TAP);
        }
    }

    public static final Factory<ActivityContext> INSTALL =
            (activity, itemInfo, originalView) -> {
                if (originalView == null) {
                    return null;
                }
                boolean supportsWebUI = (itemInfo instanceof WorkspaceItemInfo)
                        && ((WorkspaceItemInfo) itemInfo).hasStatusFlag(
                        WorkspaceItemInfo.FLAG_SUPPORTS_WEB_UI);
                boolean isInstantApp = false;
                if (itemInfo instanceof com.android.launcher3.model.data.AppInfo appInfo) {
                    isInstantApp = InstantAppResolver.newInstance(
                            originalView.getContext()).isInstantApp(appInfo);
                }
                boolean enabled = supportsWebUI || isInstantApp;
                if (!enabled) {
                    return null;
                }
                return new Install(activity, itemInfo, originalView);
            };

    public static class Install<T extends ActivityContext> extends SystemShortcut<T> {

        public Install(T target, ItemInfo itemInfo, @NonNull View originalView) {
            super(R.drawable.ic_install_no_shadow, R.string.install_drop_target_label,
                    target, itemInfo, originalView);
        }

        @Override
        public void onClick(View view) {
            Intent intent = ApiWrapper.INSTANCE.get(view.getContext()).getAppMarketActivityIntent(
                    mItemInfo.getTargetComponent().getPackageName(), Process.myUserHandle());
            mTarget.startActivitySafely(view, intent, mItemInfo);
            AbstractFloatingView.closeAllOpenViews(mTarget);
        }
    }

    public static final Factory<ActivityContext> DONT_SUGGEST_APP =
            (activity, itemInfo, originalView) -> {
                if (!itemInfo.isPredictedItem()) {
                    return null;
                }
                return new DontSuggestApp<>(activity, itemInfo, originalView);
            };

    private static class DontSuggestApp<T extends ActivityContext> extends SystemShortcut<T> {
        DontSuggestApp(T target, ItemInfo itemInfo, View originalView) {
            super(R.drawable.ic_block_no_shadow, R.string.dismiss_prediction_label, target,
                    itemInfo, originalView);
        }

        @Override
        public void onClick(View view) {
            dismissTaskMenuView();
            mTarget.getStatsLogManager().logger()
                    .withItemInfo(mItemInfo)
                    .log(LAUNCHER_SYSTEM_SHORTCUT_DONT_SUGGEST_APP_TAP);
            Snackbar.show(mTarget,
                    view.getContext().getString(R.string.item_removed),
                    R.string.undo,
                    () -> {},
                    () -> mTarget.getStatsLogManager().logger()
                            .withItemInfo(mItemInfo)
                            .log(LAUNCHER_DISMISS_PREDICTION_UNDO));
        }
    }

    public static final Factory<ActivityContext> UNINSTALL_APP =
            (activityContext, itemInfo, originalView) -> {
                if (originalView == null) {
                    return null;
                }
                if (!Flags.enablePrivateSpace()) {
                    return null;
                }
                if (!UserCache.INSTANCE.get(originalView.getContext()).getUserInfo(
                        itemInfo.user).isPrivate()) {
                    // If app is not Private Space app.
                    return null;
                }
                ComponentName cn = SecondaryDropTarget.getUninstallTarget(originalView.getContext(),
                        itemInfo);
                if (cn == null) {
                    // If component name is null, don't show uninstall shortcut.
                    // System apps will have component name as null.
                    return null;
                }
                return new UninstallApp(activityContext, itemInfo, originalView, cn);
            };

    private static class UninstallApp<T extends ActivityContext> extends SystemShortcut<T> {
        @NonNull
        ComponentName mComponentName;

        UninstallApp(T target, ItemInfo itemInfo, @NonNull View originalView,
                @NonNull ComponentName cn) {
            super(R.drawable.ic_uninstall_no_shadow,
                    R.string.uninstall_private_system_shortcut_label, target,
                    itemInfo, originalView);
            mComponentName = cn;

        }

        @Override
        public void onClick(View view) {
            dismissTaskMenuView();
            SecondaryDropTarget.performUninstall(view.getContext(), mComponentName, mItemInfo);
            mTarget.getStatsLogManager()
                    .logger()
                    .withItemInfo(mItemInfo)
                    .log(LAUNCHER_PRIVATE_SPACE_UNINSTALL_SYSTEM_SHORTCUT_TAP);
        }
    }

    protected void dismissTaskMenuView() {
        mAbstractFloatingViewHelper.closeOpenViews(mTarget, true,
                AbstractFloatingView.TYPE_ALL & ~AbstractFloatingView.TYPE_REBIND_SAFE);
    }

    public static final Factory<ActivityContext> BUBBLE_SHORTCUT =
            (activity, itemInfo, originalView) -> {
                if ((itemInfo.itemType != LauncherSettings.Favorites.ITEM_TYPE_DEEP_SHORTCUT)
                        && (itemInfo.itemType != LauncherSettings.Favorites.ITEM_TYPE_APPLICATION)
                        && !(itemInfo instanceof WorkspaceItemInfo)) {
                    return null;
                }
                if (itemInfo instanceof ItemInfoWithIcon itemInfoWithIcon) {
                    // Don't show bubble shortcut if the item is non-resizeable but not supported.
                    if (itemInfoWithIcon.isNonResizeable()) {
                        // TODO(b/411558731): isPhone just checks for smallest width < 600dp, so it
                        // basically is a check for small screens including Foldables when folded.
                        // However, the name is a bit misleading, so considering renaming.
                        final boolean isSmallScreen =
                                activity.getDeviceProfile().getDeviceProperties().isPhone();
                        final boolean supportsBubbleNonResizeable =
                                systemSupportsNonResizableMultiWindow(
                                        (Context) activity, isSmallScreen);
                        if (!supportsBubbleNonResizeable) {
                            return null;
                        }
                    }
                }
                return new BubbleShortcut<>(activity, itemInfo, originalView);
            };

    /**
     * Checks if the system framework policy supports multi-window for non-resizable activities
     * The support is defined by a device specific config and can be conditional on screen size.
     *
     * @param context The {@link Context} used to access resources.
     * @param isSmallScreen true if the current device display is considered a small screen.
     * @return true if non-resizable activities are allowed in multi-window, false otherwise.
     */
    private static boolean systemSupportsNonResizableMultiWindow(
            Context context, boolean isSmallScreen) {
        final int config = ResourceUtils.getIntegerByName("config_supportsNonResizableMultiWindow",
                context.getResources(), INVALID_RESOURCE_HANDLE);
        return switch (config) {
            case -1 -> false; // Never supports multi-window for non-resizable apps.
            case 0 -> !isSmallScreen; // Supports only on large screens.
            case 1 -> true; // Always supports multi-window for non-resizable apps.
            default -> false; // Should not occur with valid system configurations.
        };
    }

    public interface BubbleActivityStarter {
        /** Tell SysUI to show the provided shortcut in a bubble. */
        void showShortcutBubble(ShortcutInfo info, EntryPoint entryPoint);

        /** Tell SysUI to show the provided intent in a bubble. */
        void showAppBubble(Intent intent, UserHandle user, EntryPoint entryPoint);
    }

    /** Marker interface for identifying bubbles starting from taskbar. */
    public interface TaskbarBubbleActivityStarter extends BubbleActivityStarter {}

    public static class BubbleShortcut<T extends ActivityContext> extends SystemShortcut<T> {

        private BubbleActivityStarter mStarter;
        private final boolean mInTaskbar;

        public BubbleShortcut(T target, ItemInfo itemInfo, View originalView) {
            super(R.drawable.ic_bubble_button, R.string.bubble, target,
                    itemInfo, originalView);
            if (target instanceof BubbleActivityStarter) {
                mStarter = (BubbleActivityStarter) target;
            }
            mInTaskbar = target instanceof TaskbarBubbleActivityStarter;
        }

        private EntryPoint getEntryPoint() {
            if (mItemInfo.isInAllApps()) {
                return EntryPoint.ALL_APPS_ICON_MENU;
            }
            if (mItemInfo.isInHotseat()) {
                return mInTaskbar ? EntryPoint.TASKBAR_ICON_MENU : EntryPoint.HOTSEAT_ICON_MENU;
            }
            return EntryPoint.LAUNCHER_ICON_MENU;
        }

        @Override
        public void onClick(View view) {
            dismissTaskMenuView();
            if (mStarter == null) {
                Log.w(TAG, "starter null!");
                return;
            }
            // TODO: handle GroupTask (single) items so that recent items in taskbar work
            if (mItemInfo instanceof WorkspaceItemInfo) {
                WorkspaceItemInfo workspaceItemInfo = (WorkspaceItemInfo) mItemInfo;
                ShortcutInfo shortcutInfo = workspaceItemInfo.getDeepShortcutInfo();
                if (shortcutInfo != null) {
                    mStarter.showShortcutBubble(shortcutInfo, getEntryPoint());
                    return;
                }
            }
            // If we're here check for an intent
            if (mItemInfo.getIntent() != null) {
                final Intent intent = new Intent(mItemInfo.getIntent());
                if (intent.getPackage() == null) {
                    intent.setPackage(mItemInfo.getTargetPackage());
                }
                mStarter.showAppBubble(intent, mItemInfo.user, getEntryPoint());
            } else {
                Log.w(TAG, "unable to bubble, no intent: " + mItemInfo);
            }
        }
    }

    public static final Factory<ActivityContext> APP_LOCK =
            (activity, itemInfo, originalView) -> {
                if (!android.security.Flags.appLockApis()) {
                    return null;
                }
                if (itemInfo instanceof ItemInfoWithIcon itemInfoWithIcon) {
                    if (itemInfoWithIcon.isAppLockSupported()) {
                        return AppLockShortcut.newInstance(activity, itemInfo, originalView,
                                itemInfoWithIcon.isAppLockEnabled());
                    }
                }
                // Don't show the shortcut for items without an icon or that don't support App Lock.
                return null;
            };
}
