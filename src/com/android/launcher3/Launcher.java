/*
 * Copyright (C) 2008 The Android Open Source Project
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

package com.android.launcher3;

import static android.content.pm.ActivityInfo.CONFIG_UI_MODE;
import static android.view.WindowInsetsAnimation.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE;
import static android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;

import static com.android.app.animation.Interpolators.EMPHASIZED;
import static com.android.launcher3.AbstractFloatingView.TYPE_FOLDER;
import static com.android.launcher3.AbstractFloatingView.TYPE_ICON_SURFACE;
import static com.android.launcher3.AbstractFloatingView.TYPE_REBIND_SAFE;
import static com.android.launcher3.AbstractFloatingView.getTopOpenViewWithType;
import static com.android.launcher3.LauncherAnimUtils.HOTSEAT_SCALE_PROPERTY_FACTORY;
import static com.android.launcher3.LauncherAnimUtils.SCALE_INDEX_WIDGET_TRANSITION;
import static com.android.launcher3.LauncherAnimUtils.SPRING_LOADED_EXIT_DELAY;
import static com.android.launcher3.LauncherAnimUtils.WORKSPACE_SCALE_PROPERTY_FACTORY;
import static com.android.launcher3.LauncherConstants.ActivityCodes.REQUEST_BIND_APPWIDGET;
import static com.android.launcher3.LauncherConstants.ActivityCodes.REQUEST_BIND_PENDING_APPWIDGET;
import static com.android.launcher3.LauncherConstants.ActivityCodes.REQUEST_CREATE_APPWIDGET;
import static com.android.launcher3.LauncherConstants.ActivityCodes.REQUEST_CREATE_SHORTCUT;
import static com.android.launcher3.LauncherConstants.ActivityCodes.REQUEST_HOME_ROLE;
import static com.android.launcher3.LauncherConstants.ActivityCodes.REQUEST_PICK_APPWIDGET;
import static com.android.launcher3.LauncherConstants.ActivityCodes.REQUEST_RECONFIGURE_APPWIDGET;
import static com.android.launcher3.LauncherConstants.SavedInstanceKeys.RUNTIME_STATE;
import static com.android.launcher3.LauncherConstants.SavedInstanceKeys.RUNTIME_STATE_CURRENT_SCREEN_IDS;
import static com.android.launcher3.LauncherConstants.SavedInstanceKeys.RUNTIME_STATE_PENDING_ACTIVITY_RESULT;
import static com.android.launcher3.LauncherConstants.SavedInstanceKeys.RUNTIME_STATE_PENDING_REQUEST_ARGS;
import static com.android.launcher3.LauncherConstants.SavedInstanceKeys.RUNTIME_STATE_PENDING_REQUEST_CODE;
import static com.android.launcher3.LauncherConstants.SavedInstanceKeys.RUNTIME_STATE_RECREATE_TO_UPDATE_THEME;
import static com.android.launcher3.LauncherConstants.TraceEvents.DISPLAY_ALL_APPS_TRACE_METHOD_NAME;
import static com.android.launcher3.LauncherConstants.TraceEvents.DISPLAY_WORKSPACE_TRACE_METHOD_NAME;
import static com.android.launcher3.LauncherConstants.TraceEvents.ON_CREATE_EVT;
import static com.android.launcher3.LauncherConstants.TraceEvents.ON_NEW_INTENT_EVT;
import static com.android.launcher3.LauncherConstants.TraceEvents.ON_RESUME_EVT;
import static com.android.launcher3.LauncherConstants.TraceEvents.ON_START_EVT;
import static com.android.launcher3.LauncherConstants.TraceEvents.SINGLE_TRACE_COOKIE;
import static com.android.launcher3.LauncherModel.useModelRepositoryBinding;
import static com.android.launcher3.LauncherPrefs.FIXED_LANDSCAPE_MODE;
import static com.android.launcher3.LauncherSettings.Favorites.CONTAINER_ALL_APPS;
import static com.android.launcher3.LauncherSettings.Favorites.CONTAINER_ALL_APPS_PREDICTION;
import static com.android.launcher3.LauncherSettings.Favorites.CONTAINER_DESKTOP;
import static com.android.launcher3.LauncherSettings.Favorites.CONTAINER_HOTSEAT;
import static com.android.launcher3.LauncherSettings.Favorites.ITEM_TYPE_APPLICATION;
import static com.android.launcher3.LauncherState.ALL_APPS;
import static com.android.launcher3.LauncherState.BACKGROUND_APP;
import static com.android.launcher3.LauncherState.EDIT_MODE;
import static com.android.launcher3.LauncherState.FLAG_MULTI_PAGE;
import static com.android.launcher3.LauncherState.FLAG_WORKSPACE_ICONS_BEING_DRAGGED;
import static com.android.launcher3.LauncherState.NORMAL;
import static com.android.launcher3.LauncherState.NO_OFFSET;
import static com.android.launcher3.LauncherState.NO_SCALE;
import static com.android.launcher3.Utilities.shouldEnableMouseInteractionChanges;
import static com.android.launcher3.Workspace.mapOverCellLayouts;
import static com.android.launcher3.anim.AnimatorListeners.forEndCallback;
import static com.android.launcher3.config.FeatureFlags.FOLDABLE_SINGLE_PAGE;
import static com.android.launcher3.config.FeatureFlags.MULTI_SELECT_EDIT_MODE;
import static com.android.launcher3.keyboard.KeyboardStateManager.KeyboardState.HIDE;
import static com.android.launcher3.keyboard.KeyboardStateManager.KeyboardState.SHOW;
import static com.android.launcher3.logging.StatsLogManager.EventEnum;
import static com.android.launcher3.logging.StatsLogManager.LAUNCHER_STATE_BACKGROUND;
import static com.android.launcher3.logging.StatsLogManager.LAUNCHER_STATE_HOME;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_ALLAPPS_ENTRY_WITH_DEVICE_SEARCH;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_ALLAPPS_EXIT;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_ONRESUME;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_ONSTOP;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_SPLIT_SELECTION_EXIT_HOME;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_SWIPELEFT;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_SWIPERIGHT;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_WIDGET_RECONFIGURED;
import static com.android.launcher3.logging.StatsLogManager.LauncherLatencyEvent.LAUNCHER_LATENCY_STARTUP_ACTIVITY_ON_CREATE;
import static com.android.launcher3.logging.StatsLogManager.LauncherLatencyEvent.LAUNCHER_LATENCY_STARTUP_VIEW_INFLATION;
import static com.android.launcher3.model.ItemInstallQueue.FLAG_ACTIVITY_PAUSED;
import static com.android.launcher3.model.ItemInstallQueue.FLAG_DRAG_AND_DROP;
import static com.android.launcher3.model.data.ItemInfoWithIcon.FLAG_NOT_PINNABLE;
import static com.android.launcher3.popup.SystemShortcut.ADD_TO_HOME_SCREEN;
import static com.android.launcher3.popup.SystemShortcut.APP_INFO;
import static com.android.launcher3.popup.SystemShortcut.APP_OPEN;
import static com.android.launcher3.popup.SystemShortcut.APP_OPEN_TYPE;
import static com.android.launcher3.popup.SystemShortcut.APP_COPY;
import static com.android.launcher3.popup.SystemShortcut.APP_CUT;
import static com.android.launcher3.popup.SystemShortcut.APP_REMOVE;
import static com.android.launcher3.popup.SystemShortcut.APP_RENAME;
import static com.android.launcher3.popup.SystemShortcut.INSTALL;
import static com.android.launcher3.popup.SystemShortcut.REMOVE;
import static com.android.launcher3.popup.SystemShortcut.WIDGETS;
import static com.android.launcher3.states.RotationHelper.REQUEST_LOCK;
import static com.android.launcher3.states.RotationHelper.REQUEST_NONE;
import static com.android.launcher3.testing.shared.TestProtocol.LAUNCHER_ACTIVITY_LOST_WINDOW_FOCUS_MESSAGE;
import static com.android.launcher3.testing.shared.TestProtocol.LAUNCHER_ACTIVITY_STOPPED_MESSAGE;
import static com.android.launcher3.util.Executors.MAIN_EXECUTOR;
import static com.android.launcher3.util.ItemInfoMatcher.forFolderMatch;
import static com.android.launcher3.util.SettingsCache.TOUCHPAD_NATURAL_SCROLLING;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.os.PersistableBundle;

import android.os.Handler;
import android.animation.Animator;
import android.animation.AnimatorSet;
import android.animation.ValueAnimator;
import android.annotation.TargetApi;
import android.app.AlertDialog;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentCallbacks2;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.Trace;
import android.os.UserHandle;
import android.text.TextUtils;
import android.text.method.TextKeyListener;
import android.util.FloatProperty;
import android.util.Log;
import android.util.Pair;
import android.util.SparseArray;
import android.view.Display;
import android.view.KeyEvent;
import android.view.KeyboardShortcutGroup;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MotionEvent;
import android.view.View;
import android.view.View.OnClickListener;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.view.WindowManager.LayoutParams;
import android.view.accessibility.AccessibilityEvent;
import android.view.animation.OvershootInterpolator;
import android.widget.Toast;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;

import androidx.annotation.CallSuper;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.annotation.VisibleForTesting;
import androidx.core.os.BuildCompat;
import androidx.window.embedding.RuleController;

import com.android.launcher3.DropTarget.DragObject;
import com.android.launcher3.accessibility.LauncherAccessibilityDelegate;
import com.android.launcher3.allapps.ActivityAllAppsContainerView;
import com.android.launcher3.allapps.AllAppsTransitionController;
import com.android.launcher3.allapps.DiscoveryBounce;
import com.android.launcher3.anim.AnimationSuccessListener;
import com.android.launcher3.anim.PropertyListBuilder;
import com.android.launcher3.apppairs.AppPairIcon;
import com.android.launcher3.celllayout.CellPosMapper;
import com.android.launcher3.celllayout.CellPosMapper.CellPos;
import com.android.launcher3.celllayout.CellPosMapper.TwoPanelCellPosMapper;
import com.android.launcher3.compat.AccessibilityManagerCompat;
import com.android.launcher3.config.FeatureFlags;
import com.android.launcher3.dagger.LauncherComponentProvider;
import com.android.launcher3.dragndrop.DragLayer;
import com.android.launcher3.dragndrop.DragView;
import com.android.launcher3.dragndrop.LauncherDragController;
import com.android.launcher3.folder.Folder;
import com.android.launcher3.folder.FolderIcon;
import com.android.launcher3.keyboard.ViewGroupFocusHelper;
import com.android.launcher3.logger.LauncherAtom;
import com.android.launcher3.logger.LauncherAtom.ContainerInfo;
import com.android.launcher3.logger.LauncherAtom.WorkspaceContainer;
import com.android.launcher3.logging.FileLog;
import com.android.launcher3.logging.InstanceId;
import com.android.launcher3.logging.InstanceIdSequence;
import com.android.launcher3.logging.StartupLatencyLogger;
import com.android.launcher3.logging.StatsLogManager;
import com.android.launcher3.model.IModelWriter;
import com.android.launcher3.model.ItemInstallQueue;
import com.android.launcher3.model.StringCache;
import com.android.launcher3.model.data.CollectionInfo;
import com.android.launcher3.model.data.FolderInfo;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.data.ItemInfoWithIcon;
import com.android.launcher3.model.data.LauncherAppWidgetInfo;
import com.android.launcher3.model.data.PredictedContainerInfo;
import com.android.launcher3.model.data.WorkspaceItemInfo;
import com.android.launcher3.pm.PinRequestHelper;
import com.android.launcher3.popup.PopupContainer;
import com.android.launcher3.popup.PopupController;
import com.android.launcher3.popup.SystemShortcut;
import com.android.launcher3.popup.WorkspaceLongPressOptions;
import com.android.launcher3.statemanager.StateManager;
import com.android.launcher3.statemanager.StateManager.StateHandler;
import com.android.launcher3.statemanager.StatefulActivity;
import com.android.launcher3.states.RotationHelper;
import com.android.launcher3.testing.TestLogging;
import com.android.launcher3.testing.shared.TestProtocol;
import com.android.launcher3.touch.AllAppsItemCustomActionsListener;
import com.android.launcher3.touch.AllAppsSwipeController;
import com.android.launcher3.touch.CustomActionsListener;
import com.android.launcher3.touch.ItemClickHandler;
import com.android.launcher3.touch.ItemLongClickListener;
import com.android.launcher3.touch.WorkspaceItemClickHandler;
import com.android.launcher3.util.ActivityResultInfo;
import com.android.launcher3.util.BackPressHandler;
import com.android.launcher3.util.CannedAnimationCoordinator;
import com.android.launcher3.util.ContextTracker;
import com.android.launcher3.util.IntSet;
import com.android.launcher3.util.ItemInflater;
import com.android.launcher3.util.KeyboardShortcutsDelegate;
import com.android.launcher3.util.LauncherBindableItemsContainer;
import com.android.launcher3.util.PackageUserKey;
import com.android.launcher3.util.PendingRequestArgs;
import com.android.launcher3.util.RunnableList;
import com.android.launcher3.util.SafeCloseable;
import com.android.launcher3.util.ScreenOnTracker;
import com.android.launcher3.util.ScreenOnTracker.ScreenOnListener;
import com.android.launcher3.util.SettingsCache;
import com.android.launcher3.util.StableViewInfo;
import com.android.launcher3.util.SystemUiController;
import com.android.launcher3.util.Themes;
import com.android.launcher3.util.Thunk;
import com.android.launcher3.util.TouchController;
import com.android.launcher3.util.TraceHelper;
import com.android.launcher3.util.ViewEx;
import com.android.launcher3.util.WallpaperThemeManager;
import com.android.launcher3.views.ActivityContext;
import com.android.launcher3.views.FloatingIconView;
import com.android.launcher3.views.FloatingSurfaceView;
import com.android.launcher3.views.OptionsPopupView;
import com.android.launcher3.views.NewOptionsPopupWindow;
import com.android.launcher3.views.ListenerView;
import com.android.launcher3.views.ScrimView;
import com.android.launcher3.views.UpdateDeferrableView;
import com.android.launcher3.widget.LauncherAppWidgetHostView;
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo;
import com.android.launcher3.widget.LauncherWidgetHolder;
import com.android.launcher3.widget.PendingAddShortcutInfo;
import com.android.launcher3.widget.PendingAddWidgetInfo;
import com.android.launcher3.widget.PendingAppWidgetHostView;
import com.android.launcher3.widget.WidgetAddFlowHandler;
import com.android.launcher3.widget.WidgetManagerHelper;
import com.android.launcher3.widget.WidgetVisibilityTracker;
import com.android.launcher3.widget.custom.CustomWidgetManager;
import com.android.launcher3.widget.picker.model.WidgetPickerDataProvider;
import com.android.launcher3.widget.util.WidgetSizeHandler;
import com.android.systemui.plugins.shared.LauncherOverlayManager;
import com.android.systemui.plugins.shared.LauncherOverlayManager.LauncherOverlayTouchProxy;

import java.io.FileDescriptor;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Stream;


import com.android.documentsui.IDocAidlInterface;
import com.android.documentsui.IDataChangedCallback;
import android.content.ServiceConnection;
import android.os.IBinder;
import com.android.launcher3.util.FileUtils;
import com.android.launcher3.util.DbUtils;
import com.android.launcher3.util.NetUtils;
import com.android.launcher3.util.StringUtils;
import com.android.launcher3.util.SPUtils;
import java.util.LinkedHashSet;
import java.util.Set;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import android.graphics.Point;
import android.app.Instrumentation;
import android.view.WindowManager;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import com.android.launcher3.model.data.MessageEvent;
import android.content.ContentValues;
import android.os.Looper;
import android.net.Uri;
import android.view.DragAndDropPermissions;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import androidx.core.content.ContextCompat;
import androidx.core.app.ActivityCompat;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.provider.DocumentsContract;
import android.os.Environment;
import androidx.core.content.FileProvider;
import com.android.quickstep.util.ImageActionUtils;
import android.widget.PopupWindow;
import android.view.Gravity;
import android.widget.Toast;
import android.graphics.Point;
import android.app.ActivityManager;
import java.nio.file.Paths;
import java.util.stream.Collectors;
import android.view.ViewTreeObserver;
import android.content.pm.ApplicationInfo;
import android.graphics.drawable.Drawable;
import android.database.ContentObserver;
import android.database.Cursor;
import android.provider.OpenableColumns;
/**
 * Default launcher application.
 */
public class Launcher extends StatefulActivity<LauncherState>
        implements InvariantDeviceProfile.OnIDPChangeListener {
    public static final String TAG = "Launcher";

    private static final String EXTRA_WALLPAPER_OFFSET = "com.android.launcher3.WALLPAPER_OFFSET";
    private static final String EXTRA_WALLPAPER_FLAVOR = "com.android.launcher3.WALLPAPER_FLAVOR";
    private static final String EXTRA_WALLPAPER_LAUNCH_SOURCE =
            "com.android.wallpaper.LAUNCH_SOURCE";

    public static final ContextTracker.ActivityTracker<Launcher> ACTIVITY_TRACKER =
            new ContextTracker.ActivityTracker<>();

    static final boolean LOGD = false;

    private static final float BOUNCE_ANIMATION_TENSION = 1.3f;

    /**
     * IntentStarter uses request codes starting with this. This must be greater than all activity
     * request codes used internally.
     */
    protected static final int REQUEST_LAST = 100;

    public static final String INTENT_ACTION_ALL_APPS_TOGGLE =
            "launcher.intent_action_all_apps_toggle";

    private static final String EXCLUDE_CLOSE_WIDGET_PICKER =
            "launcher.extra.EXCLUDE_CLOSE_WIDGET_PICKER";

    private StateManager<LauncherState, Launcher> mStateManager;

    private NewOptionsPopupWindow newOptionsPopupWindow;

    private static final int ON_ACTIVITY_RESULT_ANIMATION_DELAY = 500;

    // How long to wait before the new-shortcut animation automatically pans the workspace
    @VisibleForTesting public static final int NEW_APPS_PAGE_MOVE_DELAY = 500;
    private static final int NEW_APPS_ANIMATION_INACTIVE_TIMEOUT_SECONDS = 5;
    @Thunk @VisibleForTesting public static final int NEW_APPS_ANIMATION_DELAY = 500;

    private static final FloatProperty<Workspace<?>> WORKSPACE_WIDGET_SCALE =
            WORKSPACE_SCALE_PROPERTY_FACTORY.get(SCALE_INDEX_WIDGET_TRANSITION);
    private static final FloatProperty<Hotseat> HOTSEAT_WIDGET_SCALE =
            HOTSEAT_SCALE_PROPERTY_FACTORY.get(SCALE_INDEX_WIDGET_TRANSITION);

    public final ModelCallbacks modelCallbacks = new ModelCallbacks(this);

    protected final LauncherUiState mLauncherUiState = new LauncherUiState();

    private final KeyboardShortcutsDelegate mKeyboardShortcutsDelegate =
            new KeyboardShortcutsDelegate(this);

    IDocAidlInterface idocAidl;
        
    @Thunk
    Workspace<?> mWorkspace;

    @Thunk
    DragLayer mDragLayer;

    private WidgetManagerHelper mAppWidgetManager;
    private LauncherWidgetHolder mAppWidgetHolder;
    private WidgetVisibilityTracker mWidgetVisibilityTracker;
    private ItemInflater<Launcher> mItemInflater;

    private final WorkspaceItemClickHandler mWorkspaceItemClickHandler =
            new WorkspaceItemClickHandler(ItemClickHandler.INSTANCE);

    private final int[] mTmpAddItemCellCoordinates = new int[2];

    @Thunk
    Hotseat mHotseat;

    private DropTargetBar mDropTargetBar;

    // Main container view for the all apps screen.
    @Thunk
    ActivityAllAppsContainerView<Launcher> mAppsView;
    AllAppsTransitionController mAllAppsController;
    // Views that should be blurred when All Apps is open or depth is otherwise applied.
    private List<View> mDepthBlurTargets;

    // Scrim view for the all apps and overview state.
    @Thunk
    ScrimView mScrimView;

    // UI and state for the overview panel
    private View mOverviewPanel;

    // Used to notify when an activity launch has been deferred because launcher is not yet resumed
    // TODO: See if we can remove this later
    private Runnable mOnDeferredActivityLaunchCallback;

    private LauncherModel mModel;
    private IModelWriter mModelWriter;
    private LauncherAccessibilityDelegate mAccessibilityDelegate;

    private PopupController<Launcher> mPopupControllerForHomeScreenItems;
    private PopupController<Launcher> mPopupControllerForAppIcons;

    private WidgetPickerDataProvider mWidgetPickerDataProvider;

    private List<WorkspaceItemInfo> mNewShortcutItems = new ArrayList<>();
    private final Object mFdeInitLock = new Object();
    // FDE fork: names claimed by an in-flight addDesktopFiles() pass. ModelWriter commits the
    // inserted rows asynchronously, so when several refresh passes run back-to-back (the
    // explicit refresh after a drop plus one IPC UPDATE_DESKTOP callback per file created
    // while a folder is copied), a later pass can query the DB before an earlier pass's row
    // is committed and insert the same entry a second time, showing two identical icons.
    // Claiming the name synchronously closes that window; claims are released as soon as a
    // pass sees the row in the DB again (or the file vanished from the desktop).
    private final Set<String> mClaimedDesktopFiles = Collections.synchronizedSet(new HashSet<>());
    public static List<Map<String,Object>> listDeskTopLinux ;
    public static List<Map<String,Object>> listDeskTopAndroid;
    int countLinuxApp = 0;

    private static final ConcurrentHashMap<String, Integer> sPendingDesktopAppCreates =
            new ConcurrentHashMap<>();
    private final ExecutorService mDesktopSyncExecutor = Executors.newSingleThreadExecutor();
    private final Handler mDesktopSyncHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRefreshLinuxAppsRunnable = () -> refreshLinuxApps(Launcher.this);

    public static void markPendingDesktopAppCreate(String fileName) {
        if (TextUtils.isEmpty(fileName)) {
            return;
        }
        sPendingDesktopAppCreates.merge(fileName, 1, Integer::sum);
    }

    public static void unmarkPendingDesktopAppCreate(String fileName) {
        if (TextUtils.isEmpty(fileName)) {
            return;
        }
        sPendingDesktopAppCreates.compute(fileName, (k, v) -> (v == null || v <= 1) ? null : v - 1);
    }

    public static boolean isPendingDesktopAppCreate(String fileName) {
        return !TextUtils.isEmpty(fileName) && sPendingDesktopAppCreates.containsKey(fileName);
    }

    private void flushModelExecutor() {
        try {
            com.android.launcher3.util.Executors.MODEL_EXECUTOR
                    .submit(() -> null)
                    .get(2, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.w(TAG, "flushModelExecutor interrupted or timed out", e);
        }
    }

    public void scheduleRefreshLinuxApps(long delayMs) {
        mDesktopSyncHandler.removeCallbacks(mRefreshLinuxAppsRunnable);
        mDesktopSyncHandler.postDelayed(mRefreshLinuxAppsRunnable, delayMs);
    }

    // We only want to get the SharedPreferences once since it does an FS stat each time we get
    // it from the context.
    private SharedPreferences mSharedPrefs;

    // Activity result which needs to be processed after workspace has loaded.
    private ActivityResultInfo mPendingActivityResult;
    /**
     * Holds extra information required to handle a result from an external call, like
     * {@link #startActivityForResult(Intent, int)} or {@link #requestPermissions(String[], int)}
     */
    private PendingRequestArgs mPendingRequestArgs;
    // Request id for any pending activity result
    protected int mPendingActivityRequestCode = -1;

    private ViewGroupFocusHelper mFocusHandler;

    private RotationHelper mRotationHelper;

    protected LauncherOverlayManager mOverlayManager;
    protected LauncherDragController mDragController;

    protected long mLastTouchUpTime = -1;
    private boolean mTouchInProgress;

    // New InstanceId is assigned to mAllAppsSessionLogId for each AllApps sessions.
    // When Launcher is not in AllApps state mAllAppsSessionLogId will be null.
    // User actions within AllApps state are logged with this InstanceId, to recreate AllApps
    // session on the server side.
    protected InstanceId mAllAppsSessionLogId;
    protected LauncherState mPrevLauncherState;
    private CellPosMapper mCellPosMapper = CellPosMapper.DEFAULT;

    private final CannedAnimationCoordinator mAnimationCoordinator =
            new CannedAnimationCoordinator(this);

    private final List<BackPressHandler> mBackPressedHandlers = new ArrayList<>();

    private boolean mIsNaturalScrollingEnabled;

    private @Nullable SafeCloseable mNaturalScrollingChangedSafeCloseable;

    private StartupLatencyLogger mStartupLatencyLogger;

    protected WallpaperThemeManager mWallpaperThemeManager;

    public static Launcher getLauncher(Context context) {
        return fromContext(context);
    }

    @Override
    @TargetApi(Build.VERSION_CODES.S)
    protected void onCreate(Bundle savedInstanceState) {
        FileUtils.setSystemProperty("launcher_time",System.currentTimeMillis()+"");
        EventBus.getDefault().register(this);


        FileUtils.createDesktopDir(FileUtils.PATH_ID_DESKTOP);
        FileUtils.createDesktopDir( FileUtils.getHideHomePath());
        FileUtils.createDesktopDir( FileUtils.getHideHomePicPath());
        FileUtils.createDesktopDir( FileUtils.PATH_ID_TEMP);
        FileUtils.createDesktopDir(FileUtils.getIconPath());

        bindService();

        TraceHelper.INSTANCE.beginSection(ON_CREATE_EVT);
        Trace.beginAsyncSection(DISPLAY_WORKSPACE_TRACE_METHOD_NAME, SINGLE_TRACE_COOKIE);
        Trace.beginAsyncSection(DISPLAY_ALL_APPS_TRACE_METHOD_NAME, SINGLE_TRACE_COOKIE);
        mStartupLatencyLogger = StartupLatencyLogger.getLogger(this);
        mStartupLatencyLogger.logStart(LAUNCHER_LATENCY_STARTUP_ACTIVITY_ON_CREATE);

        super.onCreate(savedInstanceState);
        mWallpaperThemeManager = new WallpaperThemeManager(this);

        LauncherAppState app = LauncherAppState.getInstance(this);
        mModel = app.getModel();

        mRotationHelper = new RotationHelper(this);
        InvariantDeviceProfile idp = app.getInvariantDeviceProfile();
        initDeviceProfile(idp);
        idp.addOnChangeListener(this);
        mSharedPrefs = LauncherPrefs.getPrefs(this);
        mAccessibilityDelegate = createAccessibilityDelegate();

        initDragController();
        mAllAppsController = new AllAppsTransitionController(this);
        mStateManager = new StateManager<>(this, NORMAL);
        mStateManager.setLauncherUiState(mLauncherUiState);

        mAppWidgetManager = new WidgetManagerHelper(this);
        mAppWidgetHolder = LauncherWidgetHolder.newInstance(this);
        mAppWidgetHolder.setAppWidgetRemovedCallback(
                appWidgetId -> getWorkspace().removeWidget(appWidgetId));

        DbUtils.deleteAllAndroidAppFromDatabase(getModel().getModelDbController());
        setupViews();
        updateDisallowBack();

        mAppWidgetHolder.startListening();
        mAppWidgetHolder.addProviderChangeListener(() -> refreshAndBindWidgetsForPackageUser(null));
        mWidgetVisibilityTracker = new WidgetVisibilityTracker(this, mAppWidgetHolder, mWorkspace,
            mStateManager);

        mPopupControllerForHomeScreenItems =
                PopupController.PopupControllerFactory.createPopupController(
                        LauncherComponentProvider.get(this).getPopupDataRepository(),
                        getDragController());
        mPopupControllerForAppIcons = PopupController.PopupControllerFactory
                .createPopupController();
        mWidgetPickerDataProvider = new WidgetPickerDataProvider();
        PillColorProvider.getInstance(mWorkspace.getContext()).registerObserver();

        ItemInstallQueue.INSTANCE.get(this).setIconUISurface(this);

        boolean internalStateHandled = ACTIVITY_TRACKER.handleCreate(this);
        if (internalStateHandled) {
            if (savedInstanceState != null) {
                // InternalStateHandler has already set the appropriate state.
                // We dont need to do anything.
                savedInstanceState.remove(RUNTIME_STATE);
            }
        }
        restoreState(savedInstanceState);
        mStateManager.reapplyState();

        if (savedInstanceState != null) {
            int[] pageIds = savedInstanceState.getIntArray(RUNTIME_STATE_CURRENT_SCREEN_IDS);
            if (pageIds != null) {
                modelCallbacks.setPagesToBindSynchronously(IntSet.wrap(pageIds));
            }
        }

        mStartupLatencyLogger.logWorkspaceLoadStartTime();
        if (useModelRepositoryBinding()) {
            mModel.activate();
        } else {
            mModel.addCallbacksAndLoad(modelCallbacks);
        }
        modelCallbacks.bindWorkspaceDataModel();

        // For handling default keys
        setDefaultKeyMode(DEFAULT_KEYS_SEARCH_LOCAL);

        setContentView(getRootView());
        getRootView().dispatchInsets();

        final SettingsCache settingsCache = SettingsCache.INSTANCE.get(this);
        mNaturalScrollingChangedSafeCloseable = settingsCache.getListenableRef(
                TOUCHPAD_NATURAL_SCROLLING).forEach(
                        MAIN_EXECUTOR, (enabled) -> {
                            mIsNaturalScrollingEnabled = enabled;
                            return null;
                        });

        // Listen for screen turning off
        ScreenOnTracker.INSTANCE.get(this).addListener(mScreenOnListener);
        getSystemUiController().updateUiState(SystemUiController.UI_STATE_BASE_WINDOW,
                Themes.getAttrBoolean(this, R.attr.isWorkspaceDarkText));

        mOverlayManager = getDefaultOverlay();

        mRotationHelper.initialize();
        TraceHelper.INSTANCE.endSection();

        getWindow().setSoftInputMode(LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        setTitle(R.string.home_screen);

        if (BuildCompat.isAtLeastV()
                && com.android.launcher3.Flags.enableTwoPaneLauncherSettings()) {
            RuleController.getInstance(this).setRules(
                    RuleController.parseRules(this, R.xml.split_configuration));
        }
        mStartupLatencyLogger.logEnd(LAUNCHER_LATENCY_STARTUP_ACTIVITY_ON_CREATE);

        View popupView = LayoutInflater.from(this).inflate(R.layout.popup_layout, null);
        newOptionsPopupWindow = new NewOptionsPopupWindow(popupView, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,this);
        newOptionsPopupWindow.setWindowLayoutType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);


        getContentResolver().registerContentObserver(Settings.System.getUriFor("dock_scale"), false, mDockObserver);
    }

    private ContentObserver mDockObserver = new ContentObserver(
            new Handler(Looper.getMainLooper())) {
        @Override
        public void onChange(boolean selfChange) {
            refresh();
        }
    };

    @NonNull View getAccessibilityActionView() {
        return findViewById(R.id.accessibility_action_view);
    }

    /**
     * Provide {@link OnBackAnimationCallback} in below order:
     * <ol>
     *  <li> auto cancel action mode handler
     *  <li> drag handler
     *  <li> view handler
     *  <li> registered {@link BackPressHandler}
     *  <li> state handler
     * </ol>
     *
     * A back gesture (a single click on back button, or a swipe back gesture that contains a series
     * of swipe events) should be handled by the same handler from above list. For a new back
     * gesture, a new handler should be regenerated.
     *
     * Note that state handler will always be handling the back press event if the previous 3 don't.
     */
    @NonNull
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    protected OnBackAnimationCallback getOnBackAnimationCallback() {
        // #1 auto cancel action mode handler
        if (isInAutoCancelActionMode()) {
            return this::finishAutoCancelActionMode;
        }

        // #2 drag handler
        if (mDragController.isDragging()) {
            return mDragController::cancelDrag;
        }

        // #3 view handler
        AbstractFloatingView topView =
                AbstractFloatingView.getTopOpenView(Launcher.this);
        if (topView != null && topView.canHandleBack()) {
            return topView;
        }

        // #4 Custom back handlers
        for (BackPressHandler handler : mBackPressedHandlers) {
            if (handler.canHandleBack()) {
                return handler;
            }
        }

        // #5 state handler
        return new OnBackAnimationCallback() {
            @Override
            public void onBackStarted(BackEvent backEvent) {
                Launcher.this.onBackStarted();
            }

            @Override
            public void onBackInvoked() {
                onStateBack();
            }

            @Override
            public void onBackProgressed(@NonNull BackEvent backEvent) {
                mStateManager.getState().onBackProgressed(
                        Launcher.this, backEvent.getProgress());
            }

            @Override
            public void onBackCancelled() {
                Launcher.this.onBackCancelled();
            }
        };
    }

    protected LauncherOverlayManager getDefaultOverlay() {
        return new LauncherOverlayManager() { };
    }

    /** Recreates the active overlay */
    public void recreateOverlay() {
        setLauncherOverlay(null);
        if (mOverlayManager != null) {
            mOverlayManager.onActivityDestroyed();
        }
        mOverlayManager = getDefaultOverlay();
    }

    /**
     * Call this after onCreate to set or clear overlay.
     */
    public void setLauncherOverlay(LauncherOverlayTouchProxy overlay) {
        mWorkspace.setLauncherOverlay(overlay);
    }

    @Override
    public void onEnterAnimationComplete() {
        super.onEnterAnimationComplete();
        mRotationHelper.setCurrentTransitionRequest(REQUEST_NONE);
    }

    /**
     * Initializes the drag controller.
     */
    protected void initDragController() {
        mDragController = new LauncherDragController(this);
    }

    @Override
    public void onIdpChanged(boolean modelPropertiesChanged) {
        onHandleConfigurationChanged();
    }

    @Override
    protected void onHandleConfigurationChanged() {
        Trace.beginSection("Launcher#onHandleconfigurationChanged");
        try {
            if (!initDeviceProfile(mDeviceProfile.inv)) {
                return;
            }
            dispatchDeviceProfileChanged();
            reapplyUi();
            mDragLayer.recreateControllers();

            // Calling onSaveInstanceState ensures that static cache used by listWidgets is
            // initialized properly.
            // onSaveInstanceState(new Bundle());
            if (useModelRepositoryBinding()) {
                modelCallbacks.rebindOnConfigChange();
            } else {
                mModel.rebindCallbacks("rebinding-due-to-config-change");
            }
            updateDisallowBack();
        } finally {
            Trace.endSection();
        }
    }

    private void updateFixedLandscape() {
        if (getDeviceProfile().getDeviceProperties().isLargeScreen()) {
            // Tablet do not use fixed landscape mode, make sure it can't be activated by mistake
            LauncherPrefs.get(this).put(FIXED_LANDSCAPE_MODE, false);
        }
        getRotationHelper().setFixedLandscape(
                Objects.requireNonNull(mDeviceProfile.inv).isFixedLandscape
        );
    }

    public void onAssistantVisibilityChanged(float visibility) {
        mHotseat.setQsbAlpha(1f - visibility, Hotseat.ALPHA_CHANNEL_ASSISTANT_VISIBILITY);
    }

    /**
     * Returns {@code true} if a new DeviceProfile is initialized, and {@code false} otherwise.
     */
    protected boolean initDeviceProfile(InvariantDeviceProfile idp) {
        // Load configuration-specific DeviceProfile. Secondary displays must not reuse the
        // default display's pixel-sized workspace profile.
        DeviceProfile deviceProfile = getDisplayId() == Display.DEFAULT_DISPLAY
                ? idp.getDeviceProfile(this)
                : idp.createDeviceProfileForSecondaryDisplay(this);
        if (mDeviceProfile == deviceProfile) {
            return false;
        }

        mDeviceProfile = deviceProfile;
        mLauncherUiState.setDeviceProfile(deviceProfile);

        if (FOLDABLE_SINGLE_PAGE.get() && mDeviceProfile.getDeviceProperties().isTwoPanels()) {
            mCellPosMapper = new TwoPanelCellPosMapper(mDeviceProfile.inv.numColumns);
        } else {
            mCellPosMapper = new CellPosMapper(mDeviceProfile.isVerticalBarLayout(),
                    mDeviceProfile.getHotseatProfile().getNumShownIcons());
        }
        mModelWriter = mModel.getWriter(true, this, modelCallbacks);
        updateFixedLandscape();
        return true;
    }

    /**
     * Returns whether we should delay spring loaded mode -- for shortcuts and widgets that have
     * a configuration step, this allows the proper animations to run after other transitions.
     */
    private int completeAdd(
            int requestCode, Intent intent, int appWidgetId, PendingRequestArgs info) {
        CellPos cellPos = getCellPosMapper().mapModelToPresenter(info);
        int screenId = cellPos.screenId;
        if (info.container == CONTAINER_DESKTOP) {
            // When the screen id represents an actual screen (as opposed to a rank) we make sure
            // that the drop page actually exists.
            screenId = ensurePendingDropLayoutExists(cellPos.screenId);
        }

        switch (requestCode) {
            case REQUEST_CREATE_SHORTCUT:
                completeAddShortcut(intent, info.container, screenId,
                        cellPos.cellX, cellPos.cellY, info);
                break;
            case REQUEST_CREATE_APPWIDGET:
                completeAddAppWidget(appWidgetId, info, null, null, false, true, null);
                break;
            case REQUEST_RECONFIGURE_APPWIDGET:
                getStatsLogManager().logger().withItemInfo(info).log(LAUNCHER_WIDGET_RECONFIGURED);
                completeRestoreAppWidget(appWidgetId, LauncherAppWidgetInfo.RESTORE_COMPLETED);
                break;
            case REQUEST_BIND_PENDING_APPWIDGET: {
                int widgetId = appWidgetId;
                LauncherAppWidgetInfo widgetInfo =
                        completeRestoreAppWidget(widgetId, LauncherAppWidgetInfo.FLAG_UI_NOT_READY);
                if (widgetInfo != null) {
                    // Since the view was just bound, also launch the configure activity if needed
                    LauncherAppWidgetProviderInfo provider = mAppWidgetManager
                            .getLauncherAppWidgetInfo(widgetId, info.getTargetComponent());
                    if (provider != null) {
                        new WidgetAddFlowHandler(provider)
                                .startConfigActivity(this, widgetInfo,
                                        REQUEST_RECONFIGURE_APPWIDGET);
                    }
                }
                break;
            }
        }
        return screenId;
    }

    /**
     * Process any pending activity result if it was put on hold for any reason like item binding.
     */
    public void processActivityResult() {
        if (mPendingActivityResult != null) {
            handleActivityResult(mPendingActivityResult.requestCode,
                    mPendingActivityResult.resultCode, mPendingActivityResult.data);
            mPendingActivityResult = null;
        }
    }

    private void handleActivityResult(
            final int requestCode, final int resultCode, final Intent data) {
        if (isWorkspaceLoading()) {
            // process the result once the workspace has loaded.
            mPendingActivityResult = new ActivityResultInfo(requestCode, resultCode, data);
            return;
        }
        mPendingActivityResult = null;

        if (requestCode == REQUEST_HOME_ROLE) {
            if (resultCode != RESULT_OK) {
                Toast.makeText(
                        this,
                        this.getString(R.string.set_default_home_app,
                                this.getString(R.string.derived_app_name)),
                        Toast.LENGTH_LONG).show();
            }
            return;
        }

        // Reset the startActivity waiting flag
        final PendingRequestArgs requestArgs = mPendingRequestArgs;
        setWaitingForResult(null);
        if (requestArgs == null) {
            return;
        }

        final int pendingAddWidgetId = requestArgs.getWidgetId();

        Runnable exitSpringLoaded = MULTI_SELECT_EDIT_MODE.get() ? null
                : () -> mStateManager.goToState(NORMAL, SPRING_LOADED_EXIT_DELAY);

        if (requestCode == REQUEST_BIND_APPWIDGET) {
            // This is called only if the user did not previously have permissions to bind widgets
            final int appWidgetId = data != null ?
                    data.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1) : -1;
            if (resultCode == RESULT_CANCELED) {
                completeTwoStageWidgetDrop(RESULT_CANCELED, appWidgetId, requestArgs);
                mWorkspace.removeExtraEmptyScreenDelayed(
                        ON_ACTIVITY_RESULT_ANIMATION_DELAY, false, exitSpringLoaded);
            } else if (resultCode == RESULT_OK) {
                addAppWidgetImpl(
                        appWidgetId, requestArgs, null,
                        requestArgs.getWidgetHandler(),
                        ON_ACTIVITY_RESULT_ANIMATION_DELAY);
            }
            return;
        }

        boolean isWidgetDrop = (requestCode == REQUEST_PICK_APPWIDGET ||
                requestCode == REQUEST_CREATE_APPWIDGET);

        // We have special handling for widgets
        if (isWidgetDrop) {
            final int appWidgetId;
            int widgetId = data != null ? data.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1)
                    : -1;
            if (widgetId < 0) {
                appWidgetId = pendingAddWidgetId;
            } else {
                appWidgetId = widgetId;
            }

            final int result;
            if (appWidgetId < 0 || resultCode == RESULT_CANCELED) {
                Log.e(TAG, "Error: appWidgetId (EXTRA_APPWIDGET_ID) was not " +
                        "returned from the widget configuration activity.");
                result = RESULT_CANCELED;
                completeTwoStageWidgetDrop(result, appWidgetId, requestArgs);
                mWorkspace.removeExtraEmptyScreenDelayed(
                        ON_ACTIVITY_RESULT_ANIMATION_DELAY, false,
                        () -> getStateManager().goToState(NORMAL));
            } else {
                CellPos presenterPos = getCellPosMapper().mapModelToPresenter(requestArgs);
                if (requestArgs.container == CONTAINER_DESKTOP) {
                    // When the screen id represents an actual screen (as opposed to a rank)
                    // we make sure that the drop page actually exists.
                    int newScreenId = ensurePendingDropLayoutExists(presenterPos.screenId);
                    requestArgs.screenId = getCellPosMapper().mapPresenterToModel(
                            presenterPos.cellX, presenterPos.cellY, newScreenId, CONTAINER_DESKTOP)
                                    .screenId;
                }
                final CellLayout dropLayout =
                        mWorkspace.getScreenWithId(presenterPos.screenId);

                dropLayout.setDropPending(true);
                final Runnable onComplete = new Runnable() {
                    @Override
                    public void run() {
                        completeTwoStageWidgetDrop(resultCode, appWidgetId, requestArgs);
                        dropLayout.setDropPending(false);
                    }
                };
                mWorkspace.removeExtraEmptyScreenDelayed(
                        ON_ACTIVITY_RESULT_ANIMATION_DELAY, false, onComplete);
            }
            return;
        }

        if (requestCode == REQUEST_RECONFIGURE_APPWIDGET
                || requestCode == REQUEST_BIND_PENDING_APPWIDGET) {
            if (resultCode == RESULT_OK) {
                // Update the widget view.
                completeAdd(requestCode, data, pendingAddWidgetId, requestArgs);
            }
            // Leave the widget in the pending state if the user canceled the configure.
            return;
        }

        if (requestCode == REQUEST_CREATE_SHORTCUT) {
            // Handle custom shortcuts created using ACTION_CREATE_SHORTCUT.
            if (resultCode == RESULT_OK && requestArgs.container != ItemInfo.NO_ID) {
                completeAdd(requestCode, data, -1, requestArgs);
                mWorkspace.removeExtraEmptyScreenDelayed(
                        ON_ACTIVITY_RESULT_ANIMATION_DELAY, false, exitSpringLoaded);

            } else if (resultCode == RESULT_CANCELED) {
                mWorkspace.removeExtraEmptyScreenDelayed(
                        ON_ACTIVITY_RESULT_ANIMATION_DELAY, false, exitSpringLoaded);
            }
        }

        mDragLayer.clearAnimatedView();
    }

    @Override
    public void onActivityResult(
            final int requestCode, final int resultCode, final Intent data) {
        mPendingActivityRequestCode = -1;
        handleActivityResult(requestCode, resultCode, data);
    }

    /**
     * Check to see if a given screen id exists. If not, create it at the end, return the new id.
     *
     * @param screenId the screen id to check
     * @return the new screen, or screenId if it exists
     */
    private int ensurePendingDropLayoutExists(int screenId) {
        CellLayout dropLayout = mWorkspace.getScreenWithId(screenId);
        if (dropLayout == null) {
            // it's possible that the add screen was removed because it was
            // empty and a re-bind occurred
            mWorkspace.addExtraEmptyScreens();
            IntSet emptyPagesAdded = mWorkspace.commitExtraEmptyScreens();
            return emptyPagesAdded.isEmpty() ? -1 : emptyPagesAdded.getArray().get(0);
        }
        return screenId;
    }

    @Thunk
    void completeTwoStageWidgetDrop(
            final int resultCode, final int appWidgetId, final PendingRequestArgs requestArgs) {
        CellLayout cellLayout = mWorkspace.getScreenWithId(
                getCellPosMapper().mapModelToPresenter(requestArgs).screenId);
        Runnable onCompleteRunnable = null;
        int animationType = 0;

        AppWidgetHostView boundWidget = null;
        if (resultCode == RESULT_OK) {
            animationType = Workspace.COMPLETE_TWO_STAGE_WIDGET_DROP_ANIMATION;

            // Now that we are exiting the config activity with RESULT_OK.
            // We retrieve the PendingAppWidgetHostView from LauncherWidgetHolder (it was added to
            // LauncherWidgetHolder when starting the config activity).
            final AppWidgetHostView layout = getWorkspace().getWidgetForAppWidgetId(appWidgetId);
            boundWidget = layout;
            onCompleteRunnable = () -> {
                completeAddAppWidget(appWidgetId, requestArgs, layout, null, false, true, null);
                if (!isInState(EDIT_MODE)) {
                    mStateManager.goToState(NORMAL, SPRING_LOADED_EXIT_DELAY);
                }
            };
        } else if (resultCode == RESULT_CANCELED) {
            mAppWidgetHolder.deleteAppWidgetId(appWidgetId);
            animationType = Workspace.CANCEL_TWO_STAGE_WIDGET_DROP_ANIMATION;
        }
        if (mDragLayer.getAnimatedView() != null) {
            mWorkspace.animateWidgetDrop(requestArgs, cellLayout,
                    (DragView) mDragLayer.getAnimatedView(), onCompleteRunnable,
                    animationType, boundWidget, true);
        } else if (onCompleteRunnable != null) {
            // The animated view may be null in the case of a rotation during widget configuration
            onCompleteRunnable.run();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        hideKeyboard();
        logStopAndResume(false /* isResume */);
        mAppWidgetHolder.setActivityStarted(false);
        FloatingIconView.resetIconLoadResult();
        AccessibilityManagerCompat.sendTestProtocolEventToTest(
                this, LAUNCHER_ACTIVITY_STOPPED_MESSAGE);
    }

    @Override
    protected void onStart() {
        TraceHelper.INSTANCE.beginSection(ON_START_EVT);
        super.onStart();
        mAppWidgetHolder.setActivityStarted(true);
        TraceHelper.INSTANCE.endSection();
    }

    @Override
    @CallSuper
    protected void onDeferredResumed() {
        logStopAndResume(true /* isResume */);

        // Process any items that were added while Launcher was away.
        ItemInstallQueue.INSTANCE.get(this)
                .resumeModelPush(FLAG_ACTIVITY_PAUSED);

        // Refresh shortcuts if the permission changed.
        mModel.validateModelDataOnResume();

        DiscoveryBounce.showForHomeIfNeeded(this);
        mAppWidgetHolder.setActivityResumed(true);

        // Listen for IME changes to keep state up to date.
        getRootView().setWindowInsetsAnimationCallback(
                new WindowInsetsAnimation.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                    @Override
                    public WindowInsets onProgress(WindowInsets windowInsets,
                            List<WindowInsetsAnimation> windowInsetsAnimations) {
                        return windowInsets;
                    }

                    @Override
                    public void onEnd(WindowInsetsAnimation animation) {
                        WindowInsets insets = getRootView().getRootWindowInsets();
                        boolean isImeVisible =
                                insets != null && insets.isVisible(WindowInsets.Type.ime());
                        getActivityComponent().getKeyboardStateManager().setKeyboardState(
                                isImeVisible ? SHOW : HIDE);
                    }
                });
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            AccessibilityManagerCompat.sendTestProtocolEventToTest(
                    this, LAUNCHER_ACTIVITY_LOST_WINDOW_FOCUS_MESSAGE);
        }
    }

    private void logStopAndResume(boolean isResume) {
        if (modelCallbacks.getPendingExecutor() != null) return;
        int pageIndex = mWorkspace.isOverlayShown() ? -1 : mWorkspace.getCurrentPage();
        int statsLogOrdinal = mStateManager.getState().statsLogOrdinal;

        StatsLogManager.EventEnum event;
        StatsLogManager.StatsLogger logger = getStatsLogManager().logger();
        if (isResume) {
            logger.withSrcState(LAUNCHER_STATE_BACKGROUND)
                .withDstState(mStateManager.getState().statsLogOrdinal);
            event = LAUNCHER_ONRESUME;
        } else { /* command == Action.Command.STOP */
            logger.withSrcState(mStateManager.getState().statsLogOrdinal)
                    .withDstState(LAUNCHER_STATE_BACKGROUND);
            event = LAUNCHER_ONSTOP;
        }

        if (statsLogOrdinal == LAUNCHER_STATE_HOME && mWorkspace != null) {
            logger.withContainerInfo(LauncherAtom.ContainerInfo.newBuilder()
                    .setWorkspace(
                            LauncherAtom.WorkspaceContainer.newBuilder()
                                    .setPageIndex(pageIndex)).build());
        }
        logger.log(event);
    }

    @Override
    public void onStateSetStart(LauncherState state) {
        super.onStateSetStart(state);
        addActivityFlags(ACTIVITY_STATE_TRANSITION_ACTIVE);

        if (state.hasFlag(FLAG_WORKSPACE_ICONS_BEING_DRAGGED)) {
            // Prevent any Un/InstallShortcutReceivers from updating the db while we are
            // not on homescreen
            ItemInstallQueue.INSTANCE.get(this).pauseModelPush(FLAG_DRAG_AND_DROP);
            getRotationHelper().setCurrentStateRequest(REQUEST_LOCK);

            mWorkspace.showPageIndicatorAtCurrentScroll();
            mWorkspace.setClipChildren(false);
        }
        // When multiple pages are visible or desktop devices, show persistent page indicator
        mWorkspace.getPageIndicator().setShouldAutoHide(!state.hasFlag(FLAG_MULTI_PAGE)
                && !shouldEnableMouseInteractionChanges(mWorkspace.getContext()));

        mPrevLauncherState = mStateManager.getCurrentStableState();
        if (mPrevLauncherState != state && ALL_APPS.equals(state)
                // Making sure mAllAppsSessionLogId is null to avoid double logging.
                && mAllAppsSessionLogId == null) {
            // creates new instance ID since new all apps session is started.
            mAllAppsSessionLogId = new InstanceIdSequence().newInstanceId();
            if (getAllAppsEntryEvent().isPresent()) {
                getStatsLogManager().logger()
                        .withContainerInfo(ContainerInfo.newBuilder()
                                .setWorkspace(WorkspaceContainer.newBuilder()
                                        .setPageIndex(getWorkspace().getCurrentPage())).build())
                        .log(getAllAppsEntryEvent().get());
            }
        }
        updateDisallowBack();
    }

    /**
     * Returns {@link EventEnum} that should be logged when Launcher enters into AllApps state.
     */
    protected Optional<EventEnum> getAllAppsEntryEvent() {
        return Optional.of(LAUNCHER_ALLAPPS_ENTRY_WITH_DEVICE_SEARCH);
    }

    @Override
    public void onStateSetEnd(LauncherState state) {
        super.onStateSetEnd(state);
        getAppWidgetHolder().setStateIsNormal(state == LauncherState.NORMAL);
        getWorkspace().setClipChildren(!state.hasFlag(FLAG_MULTI_PAGE));

        finishAutoCancelActionMode();
        removeActivityFlags(ACTIVITY_STATE_TRANSITION_ACTIVE);

        // dispatch window state changed
        getWindow().getDecorView().sendAccessibilityEvent(TYPE_WINDOW_STATE_CHANGED);
        AccessibilityManagerCompat.sendStateEventToTest(this, state.ordinal);

        if (state == NORMAL) {
            // Re-enable any Un/InstallShortcutReceiver and now process any queued items
            ItemInstallQueue.INSTANCE.get(this)
                    .resumeModelPush(FLAG_DRAG_AND_DROP);

            // Clear any rotation locks when going to normal state
            getRotationHelper().setCurrentStateRequest(REQUEST_NONE);
        }

        if (ALL_APPS.equals(mPrevLauncherState) && !ALL_APPS.equals(state)
                // Making sure mAllAppsSessionLogId is not null to avoid double logging.
                && mAllAppsSessionLogId != null) {
            getAppsView().reset(false /* animate */, true /* clearScrim */);
            getAllAppsExitEvent().ifPresent(getStatsLogManager().logger()::log);
            mAllAppsSessionLogId = null;
        }
        setTitle(state);
    }

    protected void setTitle(@NonNull LauncherState state) {
        // Set screen title for Talkback
        setTitle(state.getTitle());
    }

    /**
     * Returns {@link EventEnum} that should be logged when Launcher exists from AllApps state.
     */
    protected Optional<EventEnum> getAllAppsExitEvent() {
        return Optional.of(LAUNCHER_ALLAPPS_EXIT);
    }

    @Override
    protected void onResume() {
        TraceHelper.INSTANCE.beginSection(ON_RESUME_EVT);
        super.onResume();
        mLauncherUiState.setIsResumedActivity(true);
        DragView.removeAllViews(this);
        TraceHelper.INSTANCE.endSection();
    }

    @Override
    protected void onPause() {
        // Ensure that items added to Launcher are queued until Launcher returns
        ItemInstallQueue.INSTANCE.get(this).pauseModelPush(FLAG_ACTIVITY_PAUSED);

        super.onPause();
        mLauncherUiState.setIsResumedActivity(false);
        mDragController.cancelDrag();
        mLastTouchUpTime = -1;
        mDropTargetBar.animateToVisibility(false);

        mAppWidgetHolder.setActivityResumed(false);
    }

    /**
     * Restores the previous state, if it exists.
     *
     * @param savedState The previous state.
     */
    private void restoreState(Bundle savedState) {
        if (savedState == null) {
            return;
        }

        int stateOrdinal = savedState.getInt(RUNTIME_STATE, NORMAL.ordinal);
        LauncherState[] stateValues = LauncherState.values();
        LauncherState state = stateValues[stateOrdinal];

        NonConfigInstance lastInstance = (NonConfigInstance) getLastNonConfigurationInstance();
        boolean isUiModeChange = lastInstance != null
                && ((lastInstance.config.diff(mOldConfig) & CONFIG_UI_MODE) != 0
                || savedState.getBoolean(RUNTIME_STATE_RECREATE_TO_UPDATE_THEME));
        if (!state.shouldDisableRestore(isUiModeChange)) {
            mStateManager.goToState(state, false /* animated */);
        }

        PendingRequestArgs requestArgs = savedState.getParcelable(
                RUNTIME_STATE_PENDING_REQUEST_ARGS);
        if (requestArgs != null) {
            setWaitingForResult(requestArgs);
        }
        mPendingActivityRequestCode = savedState.getInt(
                RUNTIME_STATE_PENDING_REQUEST_CODE, mPendingActivityRequestCode);

        mPendingActivityResult = savedState.getParcelable(RUNTIME_STATE_PENDING_ACTIVITY_RESULT);
    }

    /**
     * Finds all the views we need and configure them properly.
     */
    protected void setupViews() {
        getTheme().applyStyle(R.style.AllAppsBlurStyle, true);
        mStartupLatencyLogger.logStart(LAUNCHER_LATENCY_STARTUP_VIEW_INFLATION);
        inflateRootView(R.layout.launcher);
        mStartupLatencyLogger.logEnd(LAUNCHER_LATENCY_STARTUP_VIEW_INFLATION);

        mDragLayer = findViewById(R.id.drag_layer);
        mFocusHandler = mDragLayer.getFocusIndicatorHelper();
        mWorkspace = mDragLayer.findViewById(R.id.workspace);
        mWorkspace.initParentViews(mDragLayer);
        mOverviewPanel = findViewById(R.id.overview_panel);
        mHotseat = findViewById(R.id.hotseat);
        mHotseat.setWorkspace(mWorkspace);
        mHotseat.setVisibility(View.GONE);

        // Setup the drag layer
        mDragLayer.setup(mDragController, mWorkspace);

        mWorkspace.setup(mDragController);
        // Until the workspace is bound, ensure that we keep the wallpaper offset locked to the
        // default state, otherwise we will update to the wrong offsets in RTL
        mWorkspace.lockWallpaperToDefaultPage();
        mWorkspace.bindAndInitFirstWorkspaceScreen();
        mDragController.addDragListener(mWorkspace);

        // Get the search/delete/uninstall bar
        mDropTargetBar = mDragLayer.findViewById(R.id.drop_target_bar);

        // Setup Apps
        mAppsView = findViewById(R.id.apps_view);
        mAppsView.setAllAppsTransitionController(mAllAppsController);

        // Setup Scrim
        mScrimView = findViewById(R.id.scrim_view);

        // Setup the drag controller (drop targets have to be added in reverse order in priority)
        mDropTargetBar.setup(mDragController);
        mDropTargetBar.setVisibility(View.GONE);
        mAllAppsController.setupViews(mScrimView, mAppsView);

        mWorkspace.getPageIndicator().setShouldAutoHide(
                !shouldEnableMouseInteractionChanges(mWorkspace.getContext()));
        mWorkspace.getPageIndicator().setPaintColor(Themes.getAttrBoolean(
                this, R.attr.isWorkspaceDarkText) ? Color.BLACK : Color.WHITE);

        mDepthBlurTargets = List.of(mWorkspace, mHotseat);

        mItemInflater = new ItemInflater<>(this, mAppWidgetHolder, getItemOnClickListener(),
                mFocusHandler, new CellLayout(mWorkspace.getContext(), mWorkspace));
    }

    /**
     * Add a shortcut to the workspace or to a Folder.
     *
     * @param data The intent describing the shortcut.
     */
    protected void completeAddShortcut(Intent data, int container, int screenId, int cellX,
            int cellY, PendingRequestArgs args) {
        if (args.getRequestCode() != REQUEST_CREATE_SHORTCUT) {
            return;
        }

        int[] cellXY = mTmpAddItemCellCoordinates;
        CellLayout layout = getCellLayout(container, screenId);

        WorkspaceItemInfo info = PinRequestHelper.createWorkspaceItemFromPinItemRequest(
                    this, PinRequestHelper.getPinItemRequest(data), 0);
        if (info == null) {
            Log.e(TAG, "Unable to parse a valid shortcut result");
            return;
        }

        if (container < 0) {
            // Adding a shortcut to the Workspace.
            final View view = mItemInflater.inflateItem(info);
            boolean foundCellSpan = false;
            // First we check if we already know the exact location where we want to add this item.
            if (cellX >= 0 && cellY >= 0) {
                cellXY[0] = cellX;
                cellXY[1] = cellY;
                foundCellSpan = true;

                DragObject dragObject = new DragObject(getApplicationContext());
                dragObject.dragInfo = info;
                // If appropriate, either create a folder or add to an existing folder
                if (mWorkspace.createUserFolderIfNecessary(view, container, layout, cellXY, 0,
                        true, dragObject)) {
                    return;
                }
                if (mWorkspace.addToExistingFolderIfNecessary(view, layout, cellXY, 0, dragObject,
                        true)) {
                    return;
                }
            } else {
                foundCellSpan = layout.findCellForSpan(cellXY, 1, 1);
            }

            if (!foundCellSpan) {
                mWorkspace.onNoCellFound(layout, info, /* logInstanceId= */ null);
                return;
            }

            getModelWriter().addItemToDatabase(info, container, screenId, cellXY[0], cellXY[1]);
            AnimatorSet anim = new AnimatorSet();
            anim.addListener(forEndCallback(() ->
                    view.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)));
            bindInflatedItems(Collections.singletonList(Pair.create(info, view)), anim);
        } else {
            // Adding a shortcut to a Folder.
            FolderIcon folderIcon = findFolderIcon(container);
            if (folderIcon != null) {
                folderIcon.getFolder().addFolderContent(info, args.rank, false);
            } else {
                Log.e(TAG, "Could not find folder with id " + container + " to add shortcut.");
            }
        }
    }

    @Override
    public @Nullable FolderIcon findFolderIcon(final int folderIconId) {
        return (FolderIcon) mWorkspace.getViewByItemId(folderIconId);
    }

    /**
     * Add a widget to the workspace.
     *
     * @param appWidgetId The app widget id
     */
    @Thunk
    void completeAddAppWidget(int appWidgetId, ItemInfo itemInfo,
            @Nullable AppWidgetHostView hostView, LauncherAppWidgetProviderInfo appWidgetInfo,
            boolean showPendingWidget, boolean updateWidgetSize,
            @Nullable Drawable widgetPreviewDrawable) {

        if (appWidgetInfo == null) {
            appWidgetInfo = mAppWidgetManager.getLauncherAppWidgetInfo(appWidgetId,
                    itemInfo.getTargetComponent());
        }

        if (hostView == null && !showPendingWidget) {
            // Perform actual inflation because we're live
            hostView = mAppWidgetHolder.createView(appWidgetId, appWidgetInfo);
        }

        LauncherAppWidgetInfo launcherInfo;
        launcherInfo =
                new LauncherAppWidgetInfo(appWidgetId, appWidgetInfo);
        launcherInfo.spanX = itemInfo.spanX;
        launcherInfo.spanY = itemInfo.spanY;
        launcherInfo.minSpanX = itemInfo.minSpanX;
        launcherInfo.minSpanY = itemInfo.minSpanY;
        launcherInfo.user = appWidgetInfo.getProfile();
        CellPos presenterPos = getCellPosMapper().mapModelToPresenter(itemInfo);
        if (showPendingWidget) {
            launcherInfo.restoreStatus = LauncherAppWidgetInfo.FLAG_UI_NOT_READY;
            PendingAppWidgetHostView pendingAppWidgetHostView = new PendingAppWidgetHostView(
                    this, mAppWidgetHolder, launcherInfo, appWidgetInfo, widgetPreviewDrawable);
            hostView = pendingAppWidgetHostView;
        } else if (hostView instanceof PendingAppWidgetHostView) {
            ((PendingAppWidgetHostView) hostView).setPreviewDrawableAndUpdateBackground(null);
            // User has selected a widget config and exited the config activity, we can trigger
            // re-inflation of PendingAppWidgetHostView to replace it with
            // LauncherAppWidgetHostView in workspace.
            completeRestoreAppWidget(appWidgetId, LauncherAppWidgetInfo.RESTORE_COMPLETED);

            // Show resize frame on the newly inflated LauncherAppWidgetHostView.
            LauncherAppWidgetHostView reInflatedHostView =
                    getWorkspace().getWidgetForAppWidgetId(appWidgetId);
            showWidgetResizeFrame(
                    reInflatedHostView,
                    (LauncherAppWidgetInfo) reInflatedHostView.getTag(),
                    presenterPos);
            // We always update widget size after re-inflating PendingAppWidgetHostView
            WidgetSizeHandler.updateSizeRanges(reInflatedHostView, itemInfo.spanX, itemInfo.spanY);
            return;
        }
        if (updateWidgetSize) {
            WidgetSizeHandler.updateSizeRanges(hostView, itemInfo.spanX, itemInfo.spanY);
        }
        if (itemInfo instanceof PendingAddWidgetInfo) {
            launcherInfo.sourceContainer = ((PendingAddWidgetInfo) itemInfo).sourceContainer;
        } else if (itemInfo instanceof PendingRequestArgs) {
            launcherInfo.sourceContainer =
                    ((PendingRequestArgs) itemInfo).getWidgetSourceContainer();
        }
        getModelWriter().addItemToDatabase(launcherInfo,
                itemInfo.container, presenterPos.screenId, presenterPos.cellX, presenterPos.cellY);

        hostView.setVisibility(View.VISIBLE);
        mItemInflater.prepareAppWidget(hostView, launcherInfo);
        if (hostView.getParent() == null) {
            mWorkspace.addInScreen(hostView, launcherInfo);
        }

        // Show the widget resize frame.
        if (hostView instanceof LauncherAppWidgetHostView) {
            final LauncherAppWidgetHostView launcherHostView = (LauncherAppWidgetHostView) hostView;
            showWidgetResizeFrame(launcherHostView, launcherInfo, presenterPos);
        }
        if (mWidgetVisibilityTracker != null) {
            mWidgetVisibilityTracker.onWidgetAdded();
        }
    }

    /** Show widget resize frame. */
    private void showWidgetResizeFrame(
            LauncherAppWidgetHostView launcherHostView,
            LauncherAppWidgetInfo launcherInfo,
            CellPos presenterPos) {
        CellLayout cellLayout = getCellLayout(launcherInfo.container, presenterPos.screenId);
        // We should wait until launcher is not animating to show resize frame so that
        // {@link View#hasIdentityMatrix()} returns true (no scale effect) from CellLayout and
        // Workspace (they are widget's parent view). Otherwise widget's
        // {@link View#getLocationInWindow(int[])} will set skewed location, causing resize
        // frame not showing at skewed location in
        // {@link AppWidgetResizeFrame#snapToWidget(boolean)}.
        if (mStateManager.getState() == NORMAL && !mStateManager.isInTransition()) {
            AppWidgetResizeFrame.showForWidget(launcherHostView, cellLayout);
        } else {
            mStateManager.addStateListener(new StateManager.StateListener<LauncherState>() {
                @Override
                public void onStateTransitionComplete(LauncherState finalState) {
                    if (mPrevLauncherState.hasFlag(FLAG_WORKSPACE_ICONS_BEING_DRAGGED)
                            && finalState == NORMAL) {
                        AppWidgetResizeFrame.showForWidget(launcherHostView, cellLayout);
                        mStateManager.removeStateListener(this);
                    }
                }
            });
        }
    }

    private final ScreenOnListener mScreenOnListener = this::onScreenOnChanged;

    @Override
    public void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        closeContextMenu();
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        NonConfigInstance instance = new NonConfigInstance();
        instance.config = new Configuration(mOldConfig);
        return instance;
    }

    @Override
    protected void onNewIntent(Intent intent) {
         Log.d(TAG, "Launcher.onNewIntent: " + intent);
        if (Utilities.isRunningInTestHarness()) {
            Log.d(TestProtocol.PERMANENT_DIAG_TAG, "Launcher.onNewIntent: " + intent);
        }
        TraceHelper.INSTANCE.beginSection(ON_NEW_INTENT_EVT);
        super.onNewIntent(intent);

        boolean alreadyOnHome = hasWindowFocus() && ((intent.getFlags() &
                Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT)
                != Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT);

        // Check this condition before handling isActionMain, as this will get reset.
        boolean shouldMoveToDefaultScreen = alreadyOnHome && isInState(NORMAL)
                && AbstractFloatingView.getTopOpenView(this) == null;
        boolean isActionMain = Intent.ACTION_MAIN.equals(intent.getAction());
        boolean internalStateHandled = ACTIVITY_TRACKER.handleNewIntent(this);

        logOnNewIntent(alreadyOnHome, shouldMoveToDefaultScreen, intent.getAction(),
                internalStateHandled);

        if (isActionMain) {
            if (!internalStateHandled) {
                // In all these cases, only animate if we're already on home
                int excludedViews = AbstractFloatingView.TYPE_LISTENER;
                AbstractFloatingView.closeAllOpenViewsExcept(this, isStarted(), excludedViews);


                if (!isInState(NORMAL)) {
                    // Only change state, if not already the same. This prevents cancelling any
                    // animations running as part of resume
                    mStateManager.goToState(NORMAL, mStateManager.shouldAnimateStateChange());
                }

                // Reset the apps view
                if (!alreadyOnHome) {
                    mAppsView.reset(mStateManager.shouldAnimateStateChange() /* animate */,
                            false /* clearScrim */);
                }

                if (shouldMoveToDefaultScreen && !mWorkspace.isHandlingTouch()) {
                    mWorkspace.post(mWorkspace::moveToDefaultScreen);
                }
            }

            handleSplitAnimationGoingToHome(LAUNCHER_SPLIT_SELECTION_EXIT_HOME);
            mOverlayManager.hideOverlay(isStarted());
            handleGestureContract(intent);
        } else if (Intent.ACTION_ALL_APPS.equals(intent.getAction())) {
            showAllAppsFromIntent(alreadyOnHome);
        } else if (INTENT_ACTION_ALL_APPS_TOGGLE.equals(intent.getAction())) {
            toggleAllApps(alreadyOnHome, true);
        } else if (Intent.ACTION_SHOW_WORK_APPS.equals(intent.getAction())) {
            showAllAppsWithSelectedTabFromIntent(alreadyOnHome,
                    ActivityAllAppsContainerView.AdapterHolder.WORK);
        }

        TraceHelper.INSTANCE.endSection();
    }

    protected void logOnNewIntent(boolean alreadyOnHome, boolean shouldMoveToDefaultScreen,
            String action, boolean internalStateHandled) { }

    /** Handle animating away split placeholder view when user taps on home button */
    protected void handleSplitAnimationGoingToHome(EventEnum splitDismissReason) {
        // Overridden
    }

    /**
     * Toggles Launcher All Apps.
     * @param focusSearch Indicates whether to make All Apps keyboard ready for search.
     */
    public void toggleAllApps(boolean focusSearch) {
        toggleAllApps(/* alreadyOnHome= */ true, focusSearch);
    }

    private void toggleAllApps(boolean alreadyOnHome, boolean focusSearch) {
        // if (getStateManager().isInStableState(ALL_APPS)) {
        //     getStateManager().goToState(NORMAL, alreadyOnHome);
        // } else {
        //     if (mWorkspace.isOverlayShown()) {
        //         mOverlayManager.hideOverlay(/* animate */true);
        //     }
        //     AbstractFloatingView.closeAllOpenViews(this);
        //     getStateManager().goToState(ALL_APPS, true /* animated */,
        //             new AnimationSuccessListener() {
        //                 @Override
        //                 public void onAnimationSuccess(Animator animator) {
        //                     if (focusSearch
        //                             && mAppsView.getSearchUiManager().getEditText() != null) {
        //                         mAppsView.getSearchUiManager().getEditText()
        //                             .requestFocusExplicitly();
        //                     }
        //                 }
        //             });
        // }
    }

    protected void showAllAppsFromIntent(boolean alreadyOnHome) {
        showAllAppsWithSelectedTabFromIntent(alreadyOnHome,
                ActivityAllAppsContainerView.AdapterHolder.MAIN);
    }

    private void showAllAppsWithSelectedTabFromIntent(boolean alreadyOnHome, int tab) {
        AbstractFloatingView.closeAllOpenViews(this);
        getStateManager().goToState(ALL_APPS, alreadyOnHome);
        if (mAppsView.isSearching()) {
            mAppsView.getSearchUiManager().resetSearch();
        }
        if (mAppsView.getCurrentPage() != tab) {
            mAppsView.switchToTab(tab);
        }
    }

    /**
     * Handles gesture nav contract
     */
    protected void handleGestureContract(Intent intent) {
        GestureNavContract gnc = GestureNavContract.fromIntent(intent);
        if (gnc != null) {
            AbstractFloatingView.closeOpenViews(this, false, TYPE_ICON_SURFACE);
            FloatingSurfaceView.show(this, gnc);
        }
    }

    @Override
    public void onRestoreInstanceState(Bundle state) {
        super.onRestoreInstanceState(state);
        IntSet synchronouslyBoundPages = modelCallbacks.getSynchronouslyBoundPages();
        if (synchronouslyBoundPages != null) {
            synchronouslyBoundPages.forEach(screenId -> {
                int pageIndex = mWorkspace.getPageIndexForScreenId(screenId);
                if (pageIndex != PagedView.INVALID_PAGE) {
                    mWorkspace.restoreInstanceStateForChild(pageIndex);
                }
            });
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putIntArray(RUNTIME_STATE_CURRENT_SCREEN_IDS,
                mWorkspace.getCurrentPageScreenIds().getArray().toArray());
        outState.putInt(RUNTIME_STATE, mStateManager.getState().ordinal);

        // We close any open folders and shortcut containers that are not safe for rebind,
        // and we need to make sure this state is reflected.
        AbstractFloatingView.closeAllOpenViewsExcept(
                this, isStarted() && !isForceInvisible(), TYPE_REBIND_SAFE);
        finishAutoCancelActionMode();

        if (mPendingRequestArgs != null) {
            outState.putParcelable(RUNTIME_STATE_PENDING_REQUEST_ARGS, mPendingRequestArgs);
        }
        outState.putInt(RUNTIME_STATE_PENDING_REQUEST_CODE, mPendingActivityRequestCode);

        if (mPendingActivityResult != null) {
            outState.putParcelable(RUNTIME_STATE_PENDING_ACTIVITY_RESULT, mPendingActivityResult);
        }

        super.onSaveInstanceState(outState);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        ACTIVITY_TRACKER.onContextDestroyed(this);
        EventBus.getDefault().unregister(this);
        unbindService(serviceConnection);
        if (mNaturalScrollingChangedSafeCloseable != null) {
            mNaturalScrollingChangedSafeCloseable.close();
            mNaturalScrollingChangedSafeCloseable = null;
        }
        ScreenOnTracker.INSTANCE.get(this).removeListener(mScreenOnListener);

        mModel.removeCallbacks(modelCallbacks);
        mRotationHelper.destroy();

        mAppWidgetHolder.stopListening();
        mAppWidgetHolder.destroy();
        mWidgetVisibilityTracker.destroy();
        mWidgetPickerDataProvider.destroy();

        TextKeyListener.getInstance().release();
        modelCallbacks.clearPendingBinds();
        LauncherAppState.getIDP(this).removeOnChangeListener(this);
        mOverlayManager.onActivityDestroyed();
        PillColorProvider.getInstance(mWorkspace.getContext()).unregisterObserver();
        mDesktopSyncHandler.removeCallbacks(mRefreshLinuxAppsRunnable);
        mDesktopSyncExecutor.shutdownNow();
    }

    public LauncherAccessibilityDelegate getAccessibilityDelegate() {
        return mAccessibilityDelegate;
    }

    public LauncherDragController getDragController() {
        return mDragController;
    }

    @Override
    public DropTargetHandler getDropTargetHandler() {
        return new DropTargetHandler(this,
                getUndoDeleteController(),
                LauncherComponentProvider.get(this).getHomeScreenFilesProvider(),
                this.getMainExecutor());
    }

    @Override
    public void startActivityForResult(Intent intent, int requestCode, Bundle options) {
        if (requestCode != -1) {
            mPendingActivityRequestCode = requestCode;
        }
        super.startActivityForResult(intent, requestCode, options);
    }

    @Override
    public void startIntentSenderForResult(IntentSender intent, int requestCode,
            Intent fillInIntent, int flagsMask, int flagsValues, int extraFlags, Bundle options) {
        if (requestCode != -1) {
            mPendingActivityRequestCode = requestCode;
        }
        try {
            super.startIntentSenderForResult(intent, requestCode,
                    fillInIntent, flagsMask, flagsValues, extraFlags, options);
        } catch (Exception e) {
            throw new ActivityNotFoundException();
        }
    }

    void addAppWidgetFromDropImpl(int appWidgetId, ItemInfo info, AppWidgetHostView boundWidget,
            WidgetAddFlowHandler addFlowHandler) {
        if (LOGD) {
            Log.d(TAG, "Adding widget from drop");
        }
        addAppWidgetImpl(appWidgetId, info, boundWidget, addFlowHandler, 0);
    }

    /**
     * If FLAG_ENABLE_ADD_APP_WIDGET_VIA_CONFIG_ACTIVITY_V2 is enabled, we always add widget
     * host view to workspace, otherwise we only add widget to host view if config activity is
     * not started.
     */
    void addAppWidgetImpl(int appWidgetId, ItemInfo info,
            AppWidgetHostView boundWidget, WidgetAddFlowHandler addFlowHandler, int delay) {
        final boolean isActivityStarted = addFlowHandler.startConfigActivity(
                this, appWidgetId, info, REQUEST_CREATE_APPWIDGET);

        // If FLAG_ENABLE_ADD_APP_WIDGET_VIA_CONFIG_ACTIVITY_V2 is enabled and config activity is
        // started, we should remove the dropped AppWidgetHostView from drag layer and extract the
        // Bitmap that shows the preview. Then pass the Bitmap to completeAddAppWidget() to create
        // a PendingWidgetHostView.
        Drawable widgetPreviewDrawable = null;
        if (isActivityStarted) {
            View dropView = getDragLayer().getAnimatedView();
            if (dropView instanceof DragView dv && dv.containsAppWidgetHostView()) {
                // Extracting Bitmap from dropView instead of its content view produces the correct
                // bitmap.
                widgetPreviewDrawable = ViewEx.captureSnapshotAsDrawable(
                        dropView, /*debugString=*/ "NewWidgetWithConfigDrop",
                        dropView.getWidth(), dropView.getHeight());
            }

            getDragLayer().clearAnimatedView();
        }

        // Exit spring loaded mode if necessary after adding the widget; unless config activity was
        // started.
        Runnable onComplete = MULTI_SELECT_EDIT_MODE.get() ? null : () -> mStateManager.goToState(
                NORMAL, SPRING_LOADED_EXIT_DELAY);
        completeAddAppWidget(appWidgetId, info, boundWidget,
                addFlowHandler.getProviderInfo(this), addFlowHandler.needsConfigure(),
                false, widgetPreviewDrawable);
        // Remove extra screen if widget drop concluded. If a config activity was started, extra
        // screen will be removed when we get back its result.
        if (!isActivityStarted) {
            mWorkspace.removeExtraEmptyScreenDelayed(delay, false, onComplete);
        }
    }

    public void addPendingItem(PendingAddItemInfo info, int container, int screenId,
            int[] cell, int spanX, int spanY) {
        if (cell == null) {
            CellPos modelPos = getCellPosMapper().mapPresenterToModel(0, 0, screenId, container);
            info.screenId = modelPos.screenId;
        } else {
            CellPos modelPos = getCellPosMapper().mapPresenterToModel(
                    cell[0],  cell[1], screenId, container);
            info.screenId = modelPos.screenId;
            info.cellX = modelPos.cellX;
            info.cellY = modelPos.cellY;
        }
        info.container = container;
        info.spanX = spanX;
        info.spanY = spanY;

        if (info instanceof PendingAddWidgetInfo) {
            addAppWidgetFromDrop((PendingAddWidgetInfo) info);
        } else { // info can only be PendingAddShortcutInfo
            processShortcutFromDrop((PendingAddShortcutInfo) info);
        }
    }

    /**
     * Process a shortcut drop.
     */
    private void processShortcutFromDrop(PendingAddShortcutInfo info) {
        Intent intent = new Intent(Intent.ACTION_CREATE_SHORTCUT).setComponent(info.componentName);
        setWaitingForResult(PendingRequestArgs.forIntent(REQUEST_CREATE_SHORTCUT, intent, info));
        TestLogging.recordEvent(TestProtocol.SEQUENCE_MAIN, "start: processShortcutFromDrop");
        if (!info.getActivityInfo(this).startConfigActivity(this, REQUEST_CREATE_SHORTCUT)) {
            handleActivityResult(REQUEST_CREATE_SHORTCUT, RESULT_CANCELED, null);
        }
    }

    /**
     * Process a widget drop.
     */
    private void addAppWidgetFromDrop(PendingAddWidgetInfo info) {
        AppWidgetHostView hostView = info.boundWidget;
        final int appWidgetId;
        WidgetAddFlowHandler addFlowHandler = info.getHandler();
        if (hostView != null) {
            // In the case where we've prebound the widget, we remove it from the DragLayer
            if (LOGD) {
                Log.d(TAG, "Removing widget view from drag layer and setting boundWidget to null");
            }
            getDragLayer().removeView(hostView);

            appWidgetId = hostView.getAppWidgetId();
            addAppWidgetFromDropImpl(appWidgetId, info, hostView, addFlowHandler);

            // Clear the boundWidget so that it doesn't get destroyed.
            info.boundWidget = null;
        } else {
            // In this case, we either need to start an activity to get permission to bind
            // the widget, or we need to start an activity to configure the widget, or both.
            if (info.itemType == LauncherSettings.Favorites.ITEM_TYPE_CUSTOM_APPWIDGET) {
                appWidgetId = CustomWidgetManager.INSTANCE.get(this)
                        .allocateCustomAppWidgetId(info.componentName);
            } else {
                appWidgetId = getAppWidgetHolder().allocateAppWidgetId();
            }
            Bundle options = info.bindOptions;

            boolean success = mAppWidgetManager.bindAppWidgetIdIfAllowed(
                    appWidgetId, info.info, options);
            if (success) {
                addAppWidgetFromDropImpl(appWidgetId, info, null, addFlowHandler);
            } else {
                addFlowHandler.startBindFlow(this, appWidgetId, info, REQUEST_BIND_APPWIDGET);
            }
        }
    }

    /**
     * Creates and adds new folder to CellLayout
     */
    public FolderIcon addFolder(CellLayout layout, int container, final int screenId, int cellX,
            int cellY) {
        final FolderInfo folderInfo = new FolderInfo();

        // Update the model
        getModelWriter().addItemToDatabase(folderInfo, container, screenId, cellX, cellY);

        // Create the view
        FolderIcon newFolder = (FolderIcon) mItemInflater.inflateItem(folderInfo, layout);
        mWorkspace.addInScreen(newFolder, folderInfo);
        // Force measure the new folder icon
        CellLayout parent = mWorkspace.getParentCellLayoutForView(newFolder);
        parent.getShortcutsAndWidgets().measureChild(newFolder);
        return newFolder;
    }

    @Override
    public Rect getFolderBoundingBox() {
        // We need to bound the folder to the currently visible workspace area
        return getWorkspace().getPageAreaRelativeToDragLayer();
    }

    @Override
    public void updateOpenFolderPosition(int[] inOutPosition, Rect bounds, int width, int height) {
        int left = inOutPosition[0];
        int top = inOutPosition[1];
        DeviceProfile deviceProfile = getDeviceProfile();
        int distFromEdgeOfScreen = getWorkspace().getPaddingLeft();
        final int availableWidth = deviceProfile.getDeviceProperties().getAvailableWidthPx();
        if (deviceProfile.getDeviceProperties().isPhone()
                && (availableWidth - width) < 4 * distFromEdgeOfScreen) {
            // Center the folder if it is very close to being centered anyway, by virtue of
            // filling the majority of the viewport. ie. remove it from the uncanny valley
            // of centeredness.
            left = (availableWidth - width) / 2;
        } else if (width >= bounds.width()) {
            // If the folder doesn't fit within the bounds, center it about the desired bounds
            left = bounds.left + (bounds.width() - width) / 2;
        }
        if (height >= bounds.height()) {
            // Folder height is greater than page height, center on page
            top = bounds.top + (bounds.height() - height) / 2;
        } else {
            // Folder height is less than page height, so bound it to the absolute open folder
            // bounds if necessary
            Rect folderBounds = deviceProfile.getAbsoluteOpenFolderBounds();
            left = Math.max(folderBounds.left, Math.min(left, folderBounds.right - width));
            top = Math.max(folderBounds.top, Math.min(top, folderBounds.bottom - height));
        }
        inOutPosition[0] = left;
        inOutPosition[1] = top;
    }

    /**
     * Unbinds the view for the specified item, and removes the item and all its children.
     *
     * @param v the view being removed.
     * @param itemInfo the {@link ItemInfo} for this view.
     * @param deleteFromDb whether or not to delete this item from the db.
     */
    public boolean removeItem(View v, final ItemInfo itemInfo, boolean deleteFromDb) {
        return removeItem(v, itemInfo, deleteFromDb, null);
    }

    /**
     * Unbinds the view for the specified item, and removes the item and all its children.
     *
     * @param v the view being removed.
     * @param itemInfo the {@link ItemInfo} for this view.
     * @param deleteFromDb whether or not to delete this item from the db.
     * @param reason the resaon for removal.
     */
    public boolean removeItem(View v, final ItemInfo itemInfo, boolean deleteFromDb,
            @Nullable final String reason) {
        if (itemInfo instanceof WorkspaceItemInfo) {
            if (!removeItemFromCollectionIfNecessary(itemInfo, deleteFromDb)) {
                mWorkspace.removeWorkspaceItem(v);
            }
            if (deleteFromDb) {
                getModelWriter().deleteItemFromDatabase(itemInfo, reason);
            }
        } else if (itemInfo instanceof CollectionInfo ci) {
            if (!removeItemFromCollectionIfNecessary(itemInfo, deleteFromDb)) {
                mWorkspace.removeWorkspaceItem(v);
            }
            if (deleteFromDb) {
                getModelWriter().deleteCollectionAndContentsFromDatabase(ci);
            }
        } else if (itemInfo instanceof LauncherAppWidgetInfo) {
            final LauncherAppWidgetInfo widgetInfo = (LauncherAppWidgetInfo) itemInfo;
            mWorkspace.removeWorkspaceItem(v);
            if (deleteFromDb) {
                getModelWriter().deleteWidgetInfo(widgetInfo, getAppWidgetHolder(), reason);
            }
        } else {
            return false;
        }
        return true;
    }

    /**
     * Removes an item from a collection if the item is in a collection. In the case of collection
     * being folder, we simply remove the item from the folder. In the case of collection being an
     * app pair, we remove the app pair entirely as one of the apps in the pair was removed.
     *
     * @param itemInfo the {@link ItemInfo} for the view we're looking to remove from a collection
     * @param deleteFromDb whether or not to delete this item from the db.
     *
     * @return true if we removed an item from a collection, false otherwise.
     */
    private boolean removeItemFromCollectionIfNecessary(ItemInfo itemInfo, boolean deleteFromDb) {
        View collectionIcon = mWorkspace.getViewByItemId(itemInfo.container);
        if (collectionIcon instanceof FolderIcon folderIcon) {
            // Remove the shortcut from the folder before removing it from launcher
            Folder folder = folderIcon.getFolder();
            folder.removeFolderContent(true, itemInfo);
            return true;
        } else if (collectionIcon instanceof AppPairIcon appPairIcon) {
            removeItem(appPairIcon, appPairIcon.getInfo(), deleteFromDb,
                    "removing app pair because one of its member apps was removed");
            return true;
        }
        return false;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int keyCode = event.getKeyCode();
        Log.d("KeyTest", "dispatchKeyEvent：" + keyCode);
        TestLogging.recordKeyEvent(TestProtocol.SEQUENCE_MAIN, "Key event", event);
        // Track the current Ctrl/Shift state for desktop-style selection of home screen items.
        mWorkspaceItemClickHandler.onKeyEvent(event);
        return (event.getKeyCode() == KeyEvent.KEYCODE_HOME) || tryHandleEscapeKey(event)
                    || super.dispatchKeyEvent(event);
    }

    /**
     * Intercepts a down ESCAPE key press for All Apps.
     */
    private boolean tryHandleEscapeKey(KeyEvent event) {
        if (!isInState(ALL_APPS) || event.getAction() != KeyEvent.ACTION_DOWN
                || event.getKeyCode() != KeyEvent.KEYCODE_ESCAPE || !event.hasNoModifiers()) {
            return false;
        }

        // Close All Apps if there is no search query.
        if (mAppsView.getSearchUiManager().isSearchQueryEmpty()) {
            return onKeyDown(event.getKeyCode(), event);
        }
        // Otherwise, reset the search and go back to the All Apps grid.
        mAppsView.getSearchUiManager().resetSearch();
        return true;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        switch (ev.getAction()) {
            case MotionEvent.ACTION_DOWN:
                mTouchInProgress = true;
                break;
            case MotionEvent.ACTION_UP:
                mLastTouchUpTime = SystemClock.uptimeMillis();
                // Follow through
            case MotionEvent.ACTION_CANCEL:
                mTouchInProgress = false;
                break;
        }
        TestLogging.recordMotionEvent(TestProtocol.SEQUENCE_MAIN, "Touch event", ev);
        // Forward the modifier keys (Ctrl/Shift) held during a mouse click so the home screen
        // click handler can apply desktop-style selection behavior.
        mWorkspaceItemClickHandler.onDispatchTouchEvent(ev);
        return super.dispatchTouchEvent(ev);
    }

    @Override
    @TargetApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    public void onBackPressed() {
        getOnBackAnimationCallback().onBackInvoked();
    }

    protected void onBackStarted() {
        mStateManager.getState().onBackStarted(this);
    }

    protected void onStateBack() {
        mStateManager.getState().onBackInvoked(this);
    }

    protected void onBackCancelled() {
        mStateManager.getState().onBackCancelled(this);
    }

    protected void onScreenOnChanged(boolean isOn) {
        // Reset AllApps to its initial state only if we are not in the middle of
        // processing a multi-step drop
        if (!isOn && mPendingRequestArgs == null) {
            if (!isInState(NORMAL)) {
                onUiChangedWhileSleeping();
            }
            mStateManager.goToState(NORMAL);
        }
    }

    @Override
    public RunnableList startActivitySafely(View v, Intent intent, ItemInfo item) {
        if (!hasBeenResumed()) {
            RunnableList result = new RunnableList();
            // Workaround an issue where the WM launch animation is clobbered when finishing the
            // recents animation into launcher. Defer launching the activity until Launcher is
            // next resumed.
            addEventCallback(EVENT_RESUMED, () -> {
                RunnableList actualResult = startActivitySafely(v, intent, item);
                if (actualResult != null) {
                    actualResult.add(result::executeAllAndDestroy);
                } else {
                    result.executeAllAndDestroy();
                }
            });
            if (mOnDeferredActivityLaunchCallback != null) {
                mOnDeferredActivityLaunchCallback.run();
                mOnDeferredActivityLaunchCallback = null;
            }
            return result;
        }

        RunnableList result = super.startActivitySafely(v, intent, item);
        if (shouldShowHomeBehindDesktop()) {
            Runnable endAction = () -> {
                closeOpenViews();
            };
            if (result != null) {
                result.add(endAction);
            } else {
                // |result| can be null in desktop mode (freeform multi window mode) when
                // startActivity is cancelled, but an existing window is moved to the top
                endAction.run();
            }
        }

        if (result != null && v instanceof BubbleTextView) {
            // This is set to the view that launched the activity that navigated the user away
            // from launcher. Since there is no callback for when the activity has finished
            // launching, enable the press state and keep this reference to reset the press
            // state when we return to launcher.
            BubbleTextView btv = (BubbleTextView) v;
            btv.setStayPressed(true);
            result.add(() -> btv.setStayPressed(false));
        }
        return result;
    }

    boolean isHotseatLayout(View layout) {
        // TODO: Remove this method
        return mHotseat != null && (layout == mHotseat);
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            // The widget preview db can result in holding onto over
            // 3MB of memory for caching which isn't necessary.
            SQLiteDatabase.releaseMemory();

            // This clears all widget bitmaps from the widget tray
            // TODO(hyunyoungs)
        }
    }

    @Override
    public boolean dispatchPopulateAccessibilityEvent(AccessibilityEvent event) {
        final boolean result = super.dispatchPopulateAccessibilityEvent(event);
        final List<CharSequence> text = event.getText();
        text.clear();
        // Populate event with a fake title based on the current state.
        // TODO: When can workspace be null?
        text.add(mWorkspace == null
                ? getString(R.string.home_screen)
                : mStateManager.getState().getDescription(this));
        return result;
    }

    /** Inflates the binds the provided item using animation */
    public void inflateAndBindItemWithAnimation(ItemInfo info) {
        bindInflatedItems(
                Collections.singletonList(Pair.create(info, getItemInflater().inflateItem(info))),
                new AnimatorSet());
    }

    /**
     * Bind all the items in the map, ignoring any null views
     *
     * @param boundAnim if non-null, uses it to create and play the bounce animation for added views
     */
    public void bindInflatedItems(
            List<Pair<ItemInfo, View>> shortcuts, @Nullable AnimatorSet boundAnim) {
        // Get the list of added items and intersect them with the set of items here
        Workspace<?> workspace = mWorkspace;
        int newItemsScreenId = -1;
        int index = 0;
        View lastAddedView = null;
        for (Pair<ItemInfo, View> e : shortcuts) {
            final ItemInfo item = e.first;

            // Remove colliding items.
            CellPos presenterPos = getCellPosMapper().mapModelToPresenter(item);
            if (item.container == CONTAINER_DESKTOP) {
                CellLayout cl = mWorkspace.getScreenWithId(presenterPos.screenId);
                if (cl != null && cl.isOccupied(presenterPos.cellX, presenterPos.cellY)) {
                    View occupiedView = cl.getChildAt(presenterPos.cellX, presenterPos.cellY);
                    Object tag = occupiedView == null ? null : occupiedView.getTag();
                    String desc = "Collision while binding workspace item: " + item
                            + ". Collides with " + tag;
                    if (FeatureFlags.IS_STUDIO_BUILD) {
                        throw (new RuntimeException(desc));
                    } else {
                        // b/417021465 - Avoid mutating the model in the UI layer.
                        Log.e(TAG, desc, new Exception());
                        continue;
                    }
                }
            }

            View view = e.second;
            if (view == null) {
                continue;
            }
            if (view instanceof LauncherAppWidgetHostView lv) {
                view = getAppWidgetHolder().attachViewToHostAndGetAttachedView(lv);
            }
            workspace.addInScreenFromBind(view, item);
            lastAddedView = view;
            if (boundAnim != null) {
                // Animate all the applications up now
                view.setAlpha(0f);
                view.setScaleX(0f);
                view.setScaleY(0f);
                boundAnim.play(createNewAppBounceAnimation(view, index++));
                newItemsScreenId = presenterPos.screenId;
            }
        }

        // Animate to the correct page.
        if (boundAnim != null && newItemsScreenId > -1) {
            int currentScreenId = mWorkspace.getScreenIdForPageIndex(mWorkspace.getNextPage());
            final int newScreenIndex = mWorkspace.getPageIndexForScreenId(newItemsScreenId);
            final Runnable startBounceAnimRunnable = boundAnim::start;

            // Schedule accessibility action.
            final View a11yTarget = lastAddedView;
            boundAnim.addListener(forEndCallback((success) -> {
                if (success
                        && isInState(NORMAL)
                        && mLauncherUiState.isTopResumedActivityRef().getValue()
                        && a11yTarget.isAttachedToWindow()
                        && a11yTarget.getVisibility() == View.VISIBLE) {
                    ViewEx.performAccessibilityActionOnViewTree(a11yTarget);
                }
            }));

            if (canAnimatePageChange() && newItemsScreenId != currentScreenId) {
                // We post the animation slightly delayed to prevent slowdowns
                // when we are loading right after we return to launcher.
                mWorkspace.postDelayed(() -> {
                    closeOpenViews(false);
                    mWorkspace.snapToPage(newScreenIndex);
                    mWorkspace.postDelayed(startBounceAnimRunnable, NEW_APPS_ANIMATION_DELAY);
                }, NEW_APPS_PAGE_MOVE_DELAY);
            } else {
                mWorkspace.postDelayed(startBounceAnimRunnable, NEW_APPS_ANIMATION_DELAY);
            }
        }
        workspace.requestLayout();
    }

    /**
     * Add the views for a widget to the workspace.
     */
    public void bindAppWidget(LauncherAppWidgetInfo item) {
        View view = mItemInflater.inflateItem(item);
        if (view != null) {
            mWorkspace.addInScreen(view, item);
            mWorkspace.requestLayout();
        }
    }

    /**
     * Restores a pending widget.
     *
     * @param appWidgetId The app widget id
     */
    private LauncherAppWidgetInfo completeRestoreAppWidget(int appWidgetId, int finalRestoreFlag) {
        LauncherAppWidgetHostView view = mWorkspace.getWidgetForAppWidgetId(appWidgetId);
        if (!(view instanceof PendingAppWidgetHostView)) {
            Log.e(TAG, "Widget update called, when the widget no longer exists.");
            return null;
        }

        LauncherAppWidgetInfo info = (LauncherAppWidgetInfo) view.getTag();
        info.restoreStatus = finalRestoreFlag;
        if (info.restoreStatus == LauncherAppWidgetInfo.RESTORE_COMPLETED) {
            info.pendingItemInfo = null;
        }

        PendingAppWidgetHostView pv = (PendingAppWidgetHostView) view;
        if (pv.isReinflateIfNeeded()) {
            pv.reInflate();
        }

        getModelWriter().updateItemInDatabase(info);
        return info;
    }

    /** Called when a new LauncherModel data binding is starting */
    public void startBinding() { }

    /**
     * Call back when ModelCallbacks finish binding the Launcher data.
     */
    @TargetApi(Build.VERSION_CODES.S)
    public void bindComplete(int workspaceItemCount, boolean isBindSync) {
        mStartupLatencyLogger = mStartupLatencyLogger.finishLogs(workspaceItemCount, isBindSync);
    }

    /**
     * Callback saying that there aren't any more items to bind.
     * <p>
     * Implementation of the method from LauncherModel.Callbacks.
     */
    public void finishBindingItems(IntSet pagesBoundFirst) {}

    private boolean canAnimatePageChange() {
        if (mDragController.isDragging()) {
            return false;
        } else {
            return (SystemClock.uptimeMillis() - mLastTouchUpTime)
                    > (NEW_APPS_ANIMATION_INACTIVE_TIMEOUT_SECONDS * 1000);
        }
    }

    /**
     * Finds the first view on homescreen matching the provided parameters, optimized to finding a
     * suitable view for the app close animation.
     *
     * @param svi The StableViewInfo of the preferred item to match to if it exists or null
     * @param packageName The package name of the app to match.
     * @param user The user of the app to match.
     */
    public @Nullable View getFirstHomeElementForAppClose(
            @Nullable StableViewInfo svi, String packageName, UserHandle user) {
        final Predicate<ItemInfo> preferredItem = svi == null ? i -> false : svi::matches;
        final Predicate<ItemInfo> packageAndUserAndApp = info -> info != null
                && info.itemType == ITEM_TYPE_APPLICATION
                && info.user.equals(user)
                && TextUtils.equals(info.getTargetPackage(), packageName);

        // Look for the item inside the folder at the current page
        Folder folder = Folder.getOpen(this);
        if (folder != null) {
            View v = folder.getFirstMatch(preferredItem, packageAndUserAndApp);
            if (v == null) {
                folder.close(isStarted() && !isForceInvisible());
            } else {
                return v;
            }
        }

        List<CellLayout> containers = new ArrayList<>(mWorkspace.getPanelCount() + 1);
        containers.add(mWorkspace.getHotseat());
        mWorkspace.forEachVisiblePage(page -> containers.add((CellLayout) page));
        CellLayout[] containerArray = containers.toArray(new CellLayout[0]);
        LauncherBindableItemsContainer visibleContainer =
                op -> mapOverCellLayouts(containerArray, op);

        // Order: Preferred item by itself or in folder, then by matching package/user
        return visibleContainer.getFirstMatch(
                preferredItem, forFolderMatch(preferredItem),
                packageAndUserAndApp, forFolderMatch(packageAndUserAndApp));
    }

    private ValueAnimator createNewAppBounceAnimation(View v, int i) {
        ValueAnimator bounceAnim = new PropertyListBuilder().alpha(1).scale(1).build(v)
                .setDuration(ItemInstallQueue.NEW_SHORTCUT_BOUNCE_DURATION);
        bounceAnim.setStartDelay(i * ItemInstallQueue.NEW_SHORTCUT_STAGGER_DELAY);
        bounceAnim.setInterpolator(new OvershootInterpolator(BOUNCE_ANIMATION_TENSION));
        return bounceAnim;
    }

    /**
     * Informs us that the overlay (-1 screen, typically), has either become visible or invisible.
     */
    public void onOverlayVisibilityChanged(boolean visible) {
        getStatsLogManager().logger()
                .withSrcState(LAUNCHER_STATE_HOME)
                .withDstState(LAUNCHER_STATE_HOME)
                .withContainerInfo(LauncherAtom.ContainerInfo.newBuilder()
                        .setWorkspace(WorkspaceContainer.newBuilder()
                                .setPageIndex(visible ? 0 : -1))
                        .build())
                .log(visible ? LAUNCHER_SWIPELEFT : LAUNCHER_SWIPERIGHT);
    }

    /**
     * Informs us that the page transition has ended, so that we can react to the newly selected
     * page if we want to.
     */
    public void onPageEndTransition() {}

    /** Called to updated any prediction info by the {@link #modelCallbacks} */
    public void bindPredictedContainerInfo(PredictedContainerInfo info) { }

    /** Called after an item is pinned using the context menu. */
    public void onItemPinnedFromContextMenu() {}

    /**
     * @param packageUser if null, refreshes all widgets and shortcuts, otherwise only
     *                    refreshes the widgets and shortcuts associated with the given package/user
     */
    public void refreshAndBindWidgetsForPackageUser(@Nullable PackageUserKey packageUser) {
        mModel.refreshAndBindWidgetsAndShortcuts(packageUser);
    }

    /**
     * $ adb shell dumpsys activity com.android.launcher3.Launcher [--all]
     */
    @Override
    public void dump(String prefix, FileDescriptor fd, PrintWriter writer, String[] args) {
        super.dump(prefix, fd, writer, args);

        if (args.length > 0 && TextUtils.equals(args[0], "--all")) {
            writer.println(prefix + "Workspace Items");
            for (int i = 0; i < mWorkspace.getPageCount(); i++) {
                writer.println(prefix + "  Homescreen " + i);

                ViewGroup layout = ((CellLayout) mWorkspace.getPageAt(i)).getShortcutsAndWidgets();
                for (int j = 0; j < layout.getChildCount(); j++) {
                    Object tag = layout.getChildAt(j).getTag();
                    if (tag != null) {
                        writer.println(prefix + "    " + tag);
                    }
                }
            }

            writer.println(prefix + "  Hotseat");
            mHotseat.dump(prefix, writer);
            ViewGroup layout = mHotseat.getShortcutsAndWidgets();
            for (int j = 0; j < layout.getChildCount(); j++) {
                Object tag = layout.getChildAt(j).getTag();
                if (tag != null) {
                    writer.println(prefix + "    " + tag);
                }
            }
        }

        writer.println(prefix + "Misc:");
        dumpMisc(prefix + "\t", writer);
        writer.println(prefix + "\tmWorkspaceLoading=" + modelCallbacks.getWorkspaceLoading());
        writer.println(prefix + "\tmPendingRequestArgs=" + mPendingRequestArgs
                + " mPendingActivityResult=" + mPendingActivityResult);
        writer.println(prefix + "\tmRotationHelper: " + mRotationHelper);
        writer.println(prefix + "\tmAppWidgetHolder.isListening: "
                + mAppWidgetHolder.isListening());

        // b/349929393
        // The only way to reproduce this bug is to ensure that onLayout never gets called. This
        // theoretically is impossible, so these logs are being added to test if that actually is
        // what is happening.
        writer.println(prefix + "\tmWorkspace.mHasOnLayoutBeenCalled="
                + mWorkspace.mHasOnLayoutBeenCalled);
        for (int i = 0; i < mWorkspace.getPageCount(); i++) {
            CellLayout cellLayout = (CellLayout) mWorkspace.getPageAt(i);
            writer.println(prefix + "\tcellLayout." + i + ".mHasOnLayoutBeenCalled="
                    + cellLayout.mHasOnLayoutBeenCalled);
            writer.println(prefix + "\tshortcutAndWidgetContainer." + i + ".mHasOnLayoutBeenCalled="
                    + cellLayout.getShortcutsAndWidgets().mHasOnLayoutBeenCalled);
        }

        // Extra logging for general debugging
        mDragLayer.dump(prefix, writer);
        mStateManager.dump(prefix, writer);
        mWidgetPickerDataProvider.dump(prefix, writer);
        mDeviceProfile.dump(this, prefix, writer);
        mAppsView.getAppsStore().dump(prefix, writer);
        mAppsView.getPersonalAppList().dump(prefix, writer);
        if (mAppsView.shouldShowTabs()) {
            mAppsView.getWorkAppList().dump(prefix, writer);
        }

        try {
            FileLog.flushAll(writer);
        } catch (Exception e) {
            // Ignore
        }

        mOverlayManager.dump(prefix, writer);
        ACTIVITY_TRACKER.dump(prefix, writer);
        LauncherComponentProvider.get(this).getDumpManager().dump(prefix, writer, args);

        // Dump the SystemUIController
        getSystemUiController().dump(writer);
    }

    /**
     * Populates the list of shortcuts. Logic delegated to {@Link KeyboardShortcutsDelegate}.
     *
     * @param data The data list to populate with shortcuts.
     * @param menu The current menu, which may be null.
     * @param deviceId The id for the connected device the shortcuts should be provided for.
     */
    @Override
    public void onProvideKeyboardShortcuts(
            List<KeyboardShortcutGroup> data, Menu menu, int deviceId) {
        mKeyboardShortcutsDelegate.onProvideKeyboardShortcuts(data, menu, deviceId);
        super.onProvideKeyboardShortcuts(data, menu, deviceId);
    }

    /**
     * Logic delegated to {@Link KeyboardShortcutsDelegate}.
     * @param keyCode The value in event.getKeyCode().
     * @param event Description of the key event.
     */
    @Override
    public boolean onKeyShortcut(int keyCode, KeyEvent event) {
        Boolean result = mKeyboardShortcutsDelegate.onKeyShortcut(keyCode, event);
        return result != null ? result : super.onKeyShortcut(keyCode, event);
    }

    /**
     * Logic delegated to {@Link KeyboardShortcutsDelegate}.
     * @param keyCode The value in event.getKeyCode().
     * @param event Description of the key event.
     */
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        Log.d("KeyTest", "onKeyDown：" + keyCode);
        Boolean result = mKeyboardShortcutsDelegate.onKeyDown(keyCode, event);
        return result != null ? result : super.onKeyDown(keyCode, event);
    }

    /**
     * Logic delegated to {@Link KeyboardShortcutsDelegate}.
     * @param keyCode The value in event.getKeyCode().
     * @param event Description of the key event.
     */
    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        Boolean result = mKeyboardShortcutsDelegate.onKeyUp(keyCode, event);
        return result != null ? result : super.onKeyUp(keyCode, event);
    }

    /**
     * Shows the default options popup
     */
    public void showDefaultOptions(float x, float y) {
        Rect pos = new Rect();
        pos.offsetTo((int) x, (int) y);
        // pos.inset(-20, -20);
        PopupContainer.Companion.showForMenuItems(
                this,
                getRootView(),
                WorkspaceLongPressOptions.getAll(this),
                pos
        );
    }


    public void showPopWindowList(float x, float y){
        if(newOptionsPopupWindow.isShowing()){
            newOptionsPopupWindow.dismiss();
        }   
        newOptionsPopupWindow.setElevation(6f); 
        newOptionsPopupWindow.showAtLocation(mScrimView, Gravity.NO_GRAVITY, (int)x, (int)y );
    }

    public void hidePopWindowList(){
        if(newOptionsPopupWindow !=null){
            newOptionsPopupWindow.dismiss();
        }  
    }

    @Override
    public boolean canUseMultipleShadesForPopup() {
        return getTopOpenViewWithType(this, TYPE_FOLDER) == null
                && getStateManager().getState() != LauncherState.ALL_APPS;
    }

    @Override
     public void collectStateHandlers(List<StateHandler<LauncherState>> out) {
        out.add(getAllAppsController());
        out.add(getWorkspace());
    }

    public TouchController[] createTouchControllers() {
        return new TouchController[] {getDragController(), new AllAppsSwipeController(this)};
    }

    public void onDragLayerHierarchyChanged() {
        updateDisallowBack();
        if (mWidgetVisibilityTracker != null) {
            mWidgetVisibilityTracker.onDragLayerHierarchyChanged();
        }
    }

    protected void addBackAnimationCallback(BackPressHandler callback) {
        mBackPressedHandlers.add(callback);
    }

    protected void removeBackAnimationCallback(BackPressHandler callback) {
        mBackPressedHandlers.remove(callback);
    }

    protected boolean shouldDisableBackGesture() {
        boolean isSplitSelectionEnabled = isSplitSelectionActive();
        View topOpenFloatingView = AbstractFloatingView.getTopOpenView(this);

        return getStateManager().getState() == NORMAL
                && (topOpenFloatingView == null || topOpenFloatingView instanceof ListenerView)
                && !isSplitSelectionEnabled;
    }

    public void updateDisallowBack() {
        LauncherRootView rv = getRootView();
        if (rv == null) {
            return;
        }
        rv.setDisallowBackGesture(shouldDisableBackGesture());
    }

    /** To be overridden by subclasses */
    public boolean isSplitSelectionActive() {
        // Overridden
        return false;
    }

    /** Call to dismiss the intermediary split selection state. */
    public void dismissSplitSelection(StatsLogManager.LauncherEvent splitDismissEvent) {
        // Overridden; move this into ActivityContext if necessary for Taskbar
    }

    /**
     * Callback for when launcher state transition completes after user swipes to home.
     * @param finalState The final state of the transition.
     */
    public void onStateTransitionCompletedAfterSwipeToHome(LauncherState finalState) {
        // Overridden
    }

    public void closeOpenViews() {
        closeOpenViews(true);
    }

    protected void closeOpenViews(boolean animate) {
        AbstractFloatingView.closeAllOpenViews(this, animate);
    }

    protected LauncherAccessibilityDelegate createAccessibilityDelegate() {
        return new LauncherAccessibilityDelegate(this);
    }

    /** Enables/disabled the hotseat prediction icon long press edu for testing. */
    @VisibleForTesting
    public void enableHotseatEdu(boolean enable) {}

    public boolean supportsAdaptiveIconAnimation(View clickedView) {
        return false;
    }

    /**
     * Animates Launcher elements during a transition to the All Apps page.
     *
     * @param progress Transition progress from 0 to 1; where 0 => home and 1 => all apps.
     */
    public void onAllAppsTransition(float progress) {
        // No-Op
    }

    /** @return list of View targets to be blurred based on changes to depth. */
    @NonNull
    public List<View> getDepthBlurTargets() {
        return mDepthBlurTargets == null ? Collections.emptyList() : mDepthBlurTargets;
    }

    /**
     * Animates Launcher elements during a transition to the Widgets pages.
     *
     * @param progress Transition progress from 0 to 1; where 0 => home and 1 => widgets.
     */
    public void onWidgetsTransition(float progress) {
        float scale = Utilities.mapToRange(progress, 0f, 1f, 1f,
                mDeviceProfile.getBottomSheetProfile().getBottomSheetWorkspaceScale(), EMPHASIZED);
        WORKSPACE_WIDGET_SCALE.set(getWorkspace(), scale);
        HOTSEAT_WIDGET_SCALE.set(getHotseat(), scale);
    }

    public LauncherUiState getLauncherUiState() {
        return mLauncherUiState;
    }

    private static class NonConfigInstance {
        public Configuration config;
    }

    /** Pauses view updates that should not be run during the app launch animation. */
    public void pauseExpensiveViewUpdates() {
        // Pause page indicator animations as they lead to layer trashing.
        getWorkspace().getPageIndicator().pauseAnimations();

        getWorkspace().mapOverItems((info, view) -> {
            if (view instanceof UpdateDeferrableView udv) {
                udv.setUpdatesDeferred(true);
            }
            return false; // Return false to continue iterating through all the items.
        });
    }

    /** Resumes view updates at the end of the app launch animation. */
    public void resumeExpensiveViewUpdates() {
        getWorkspace().getPageIndicator().skipAnimationsToEnd();

        getWorkspace().mapOverItems((info, view) -> {
            if (view instanceof UpdateDeferrableView udv) {
                udv.setUpdatesDeferred(false);
            }
            return false; // Return false to continue iterating through all the items.
        });
    }

    /**
     * Returns {@code true} if there are visible tasks with windowing mode set to
     * {@link android.app.WindowConfiguration#WINDOWING_MODE_FREEFORM}
     */
    public boolean areDesktopTasksVisible() {
        return false; // Base launcher does not track desktop tasks
    }

    /**
     * @return true when home screen should be shown behind desktop mode.
     */
    public boolean shouldShowHomeBehindDesktop() {
        return false; // Base launcher does not show behind desktop mode.
    }

    /**
     * Returns a sparse array of all the pinned items in the hotseat.
     * The key of the sparse array is the index of the item, which is saved as the screenId.
     */
    public SparseArray<ItemInfo> getPinnedItems() {
        SparseArray<ItemInfo> items = new SparseArray<>();
        mapOverCellLayouts(new CellLayout[]{getHotseat()}, (info, view) -> {
            // Always return false to make sure all items in the hotseat are checked.
            if (info == null) return false;
            if (info.isPredictedItem()) return false;
            items.put(info.screenId, info);
            return false;
        });
        return items;
    }

    // Getters and Setters

    public boolean isWorkspaceLocked() {
        return isWorkspaceLoading() || mPendingRequestArgs != null;
    }

    public boolean isWorkspaceLoading() {
        return modelCallbacks.getWorkspaceLoading();
    }

    /**
     * Returns true if a touch interaction is in progress
     */
    public boolean isTouchInProgress() {
        return mTouchInProgress;
    }

    public boolean isDraggingEnabled() {
        // We prevent dragging when we are loading the workspace as it is possible to pick up a view
        // that is subsequently removed from the workspace in startBinding().
        return !isWorkspaceLoading();
    }

    public boolean isNaturalScrollingEnabled() {
        return mIsNaturalScrollingEnabled;
    }

    public void setWaitingForResult(PendingRequestArgs args) {
        mPendingRequestArgs = args;
    }

    /**
     * Persistent callback which notifies when an activity launch is deferred because the activity
     * was not yet resumed.
     */
    public void setOnDeferredActivityLaunchCallback(Runnable callback) {
        mOnDeferredActivityLaunchCallback = callback;
    }

    /**
     * Sets the next pages to bind synchronously on next bind.
     * @param pages should not be null.
     */
    public void setPagesToBindSynchronously(@NonNull IntSet pages) {
        modelCallbacks.setPagesToBindSynchronously(pages);
    }

    @Override
    public CellPosMapper getCellPosMapper() {
        return mCellPosMapper;
    }

    public RotationHelper getRotationHelper() {
        return mRotationHelper;
    }

    public ViewGroupFocusHelper getFocusHandler() {
        return mFocusHandler;
    }

    @Override
    public StateManager<LauncherState, Launcher> getStateManager() {
        return mStateManager;
    }

    public PopupController<Launcher> getPopupControllerForHomeScreenItems() {
        return mPopupControllerForHomeScreenItems;
    }

    public PopupController<Launcher> getPopupControllerForAppIcons() {
        return mPopupControllerForAppIcons;
    }

    @NonNull
    @Override
    public WidgetPickerDataProvider getWidgetPickerDataProvider() {
        return mWidgetPickerDataProvider;
    }

    @NonNull
    public LauncherOverlayManager getOverlayManager() {
        return mOverlayManager;
    }

    public AllAppsTransitionController getAllAppsController() {
        return mAllAppsController;
    }

    @Override
    public DragLayer getDragLayer() {
        return mDragLayer;
    }

    @NonNull
    @Override
    public LauncherBindableItemsContainer getContent() {
        return mWorkspace;
    }

    @Override
    public ActivityAllAppsContainerView<Launcher> getAppsView() {
        return mAppsView;
    }

    public Workspace<?> getWorkspace() {
        return mWorkspace;
    }

    public Hotseat getHotseat() {
        return mHotseat;
    }

    public <T extends View> T getOverviewPanel() {
        return (T) mOverviewPanel;
    }

    public DropTargetBar getDropTargetBar() {
        return mDropTargetBar;
    }

    @Override
    public ScrimView getScrimView() {
        return mScrimView;
    }

    @Override
    public LauncherState getBackgroundAppState() {
        return BACKGROUND_APP;
    }

    @Nullable
    public LauncherWidgetHolder getAppWidgetHolder() {
        return mAppWidgetHolder;
    }

    public LauncherModel getModel() {
        return mModel;
    }

    @Override
    public IModelWriter getModelWriter() {
        return mModelWriter;
    }

    public SharedPreferences getSharedPrefs() {
        return mSharedPrefs;
    }

    public int getOrientation() {
        return mOldConfig.orientation;
    }

    /**
     * Returns the CellLayout of the specified container at the specified screen.
     *
     * @param screenId must be presenterPos and not modelPos.
     */
    public CellLayout getCellLayout(int container, int screenId) {
        return (container == LauncherSettings.Favorites.CONTAINER_HOTSEAT)
                ? mHotseat : mWorkspace.getScreenWithId(screenId);
    }

    @Override
    public StringCache getStringCache() {
        if (useModelRepositoryBinding()) return super.getStringCache();
        return modelCallbacks.getStringCache();
    }

    /**
     * Returns target rectangle for anchoring a popup menu.
     */
    protected RectF getPopupTarget(float x, float y) {
        float halfSize = getResources().getDimension(R.dimen.options_menu_thumb_size) / 2;
        if (x < 0 || y < 0) {
            x = mDragLayer.getWidth() / 2;
            y = mDragLayer.getHeight() / 2;
        }
        return new RectF(x - halfSize, y - halfSize, x + halfSize, y + halfSize);
    }

    /**
     * Gets the system shortcuts that are supported by launcher in a given container.
     *
     * @param container is the container of the item as derived from ItemInfo.
     * @return a stream of supported system shortcuts.
     */
    public Stream<SystemShortcut.Factory> getSupportedShortcuts(ItemInfo itemInfo) {
        // int container = itemInfo.container;
        // if (container == CONTAINER_DESKTOP || container == CONTAINER_HOTSEAT) {
        //     return Stream.of(APP_INFO, WIDGETS, INSTALL, REMOVE);
        // } else if (container == CONTAINER_ALL_APPS || container == CONTAINER_ALL_APPS_PREDICTION) {
        //     // TODO(b/444744861): Update private space apps to have its own container.
        //     boolean isPinnable = itemInfo instanceof ItemInfoWithIcon info
        //             && (info.runtimeStatusFlags & FLAG_NOT_PINNABLE) == 0;
        //     if (isPinnable) {
        //         return Stream.of(APP_INFO, WIDGETS, INSTALL, ADD_TO_HOME_SCREEN);
        //     } else {
        //         return Stream.of(APP_INFO, WIDGETS, INSTALL);
        //     }
        // }
        // return Stream.of(APP_INFO, WIDGETS, INSTALL);
        
        Stream<SystemShortcut.Factory> shortcuts;
        if( itemInfo.itemType == LauncherSettings.Favorites.ITEM_TYPE_DOCUMENT){
            shortcuts = Stream.of(APP_OPEN, APP_OPEN_TYPE,APP_COPY,APP_CUT,APP_RENAME,APP_REMOVE);
        }else if(itemInfo.itemType == LauncherSettings.Favorites.ITEM_TYPE_DIRECTORY ){
             shortcuts = Stream.of(APP_OPEN,APP_COPY,APP_CUT,APP_RENAME,APP_REMOVE);
        }else if(itemInfo.itemType == LauncherSettings.Favorites.ITEM_TYPE_ANDROID_APP ){
             shortcuts = Stream.of(APP_OPEN,APP_REMOVE);
        }else if(itemInfo.itemType == LauncherSettings.Favorites.ITEM_TYPE_LINUX_APP  ){
            shortcuts = Stream.of(APP_OPEN,APP_OPEN_TYPE,APP_REMOVE);
        }else{
            shortcuts = Stream.of(APP_OPEN, APP_REMOVE, INSTALL);
        }

        // Desktop (FDE) launcher: when the right-clicked item belongs to a multi-selection, offer
        // deleting the whole selected group at once.
        if (isInMultiSelection(itemInfo)) {
            // Snapshot the full multi-selection while the menu is being built. If the user now
            // right-clicks an already selected icon, opening/dismissing the context menu collapses
            // the live selection down to just that icon; the delete-selected action must remember
            // the whole set that was actually selected or only the clicked file gets deleted.
            final List<View> selectedAtMenuBuild =
                    new ArrayList<>(getWorkspace().getSelectedWorkspaceViews());
            // Replace the single-item "delete" entry with a count-aware "delete N items" entry so a
            // box-selected group only ever offers deleting every selected icon (all treated as
            // files) at once, instead of a plain "delete" that would silently remove just one file.
            shortcuts = shortcuts.map(shortcutToReplace -> {
                if (shortcutToReplace == APP_REMOVE) {
                    return (SystemShortcut.Factory<ActivityContext>) (activity, i, originalView) ->
                            new SystemShortcut.AppRemoveSelected(
                                    activity, i, originalView, selectedAtMenuBuild);
                }
                return shortcutToReplace;
            });
        }
        return shortcuts;
    }

    /**
     * Returns true if the given item is part of a multi-item home screen selection (i.e. more than
     * the clicked item is selected). Used to surface the "delete selected" shortcut when the user
     * right-clicks an already selected icon.
     */
    private boolean isInMultiSelection(ItemInfo itemInfo) {
        if (getWorkspace() == null) return false;
        int selectedCount = 0;
        boolean containsItem = false;
        for (View view : getWorkspace().getSelectedWorkspaceViews()) {
            selectedCount++;
            if (view.getTag() instanceof ItemInfo info && info.id == itemInfo.id) {
                containsItem = true;
            }
        }
        return containsItem && selectedCount > 1;
    }

    /**
     * @see LauncherState#getOverviewScaleAndOffset(Launcher)
     */
    public float[] getNormalOverviewScaleAndOffset() {
        return new float[] {NO_SCALE, NO_OFFSET};
    }

    /**
     * Handles an app pair launch; overridden in
     * {@link com.android.launcher3.uioverrides.QuickstepLauncher}
     */
    public void launchAppPair(AppPairIcon appPairIcon) {
        // Overridden
    }

    /**
     * Returns the animation coordinator for playing one-off animations
     */
    public CannedAnimationCoordinator getAnimationCoordinator() {
        return mAnimationCoordinator;
    }

    @Override
    public View.OnLongClickListener getAllAppsItemLongClickListener() {
        return ItemLongClickListener.INSTANCE_ALL_APPS;
    }

    @Override
    public CustomActionsListener getAllAppsItemCustomActionsListener() {
        return AllAppsItemCustomActionsListener.INSTANCE;
    }

    @Override
    public StatsLogManager getStatsLogManager() {
        return super.getStatsLogManager().withDefaultInstanceId(mAllAppsSessionLogId);
    }

    @NonNull
    public ItemInflater<Launcher> getItemInflater() {
        return mItemInflater;
    }

    /**
     * Returns the current popup for testing, if any.
     */
    @VisibleForTesting
    @Nullable
    public AbstractFloatingView getOptionsPopup() {
        // Try legacy ArrowPopup (which extends AbstractFloatingView)
        View popup = findViewById(R.id.popup_container);
        if (popup instanceof AbstractFloatingView) {
            return (AbstractFloatingView) popup;
        }

        // Try to find the new Compose-based Dialog View
        return AbstractFloatingView.getTopOpenView(this);
    }

    @Override
    public OnClickListener getItemOnClickListener() {
        return mWorkspaceItemClickHandler;
    }

    /**
     * Returns the click handler used for the items placed on the home screen.
     */
    public WorkspaceItemClickHandler getWorkspaceItemClickHandler() {
        return mWorkspaceItemClickHandler;
    }

    @Override
    public void onTopResumedActivityChanged(boolean isTopResumed) {
        super.onTopResumedActivityChanged(isTopResumed);
        mLauncherUiState.setIsTopResumedActivity(isTopResumed);

        // If Launcher is in a mode where it can show behind desktop windows, dismiss AllApps when
        // another window becomes top-most to keep the background clear. In other cases,
        // AllApps is kept in the back stack so users can return to it via back navigation.
        if (shouldShowHomeBehindDesktop() && !isTopResumed && isInState(ALL_APPS)) {
            getStateManager().goToState(NORMAL);
        }
    }

    /**
     * Resets the cached timestamp for the last [MotionEvent.ACTION_UP] event.
     * <p>
     * Note that as an intentional side-effect, this method causes the inactivity requirement for
     * auto-scrolling to newly bound/inflated items to be satisfied until the next
     * [MotionEvent.ACTION_UP] event.
     *
     * @see #bindInflatedItems(List, AnimatorSet)
     * @see #canAnimatePageChange()
     */
    public void resetLastTouchUpTime() {
        mLastTouchUpTime = -1;
    }

    public void bindForceWorkspace(){
         getModel().forceReload("REQUEST_CLEAR_DATA");
    }

    public void forceReloadByTitle(String title){
        getModel().forceReloadByTitle(title);
    }

    public void removeView(int x, int y){
        try{
            mWorkspace.removeWorkspaceItem(mWorkspace.getScreenWithId(0).getChildAt(x, y));
        }catch(Exception e){
            e.printStackTrace();
        }
    }

    public static String getTopActivity(Context context) {
    ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
    if (am != null) {
        List<ActivityManager.RunningTaskInfo> tasks = am.getRunningTasks(1);
        if (!tasks.isEmpty()) {
            ComponentName topActivity = tasks.get(0).topActivity;
            return topActivity.getClassName();
        }
    }
    return null;
}



  public  boolean startWallpaperPicker(View v) {
        if (!Utilities.isWallpaperAllowed(this)) {
            String message = getStringCache() != null
                    ? getStringCache().disabledByAdminMessage
                    : getString(R.string.msg_disabled_by_admin);
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            return false;
        }
        Intent intent = new Intent(Intent.ACTION_SET_WALLPAPER)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra(EXTRA_WALLPAPER_OFFSET,
                 getWorkspace().getWallpaperOffsetForCenterPage())
                .putExtra(EXTRA_WALLPAPER_LAUNCH_SOURCE, "app_launched_launcher")
                .putExtra(EXTRA_WALLPAPER_FLAVOR, "focus_wallpaper");
        String pickerPackage = this.getString(R.string.wallpaper_picker_package);
        if (!TextUtils.isEmpty(pickerPackage)) {
            intent.setPackage(pickerPackage);
        }
        return this.startActivitySafely(v, intent, placeholderInfo(intent)) != null;
    }

    static WorkspaceItemInfo placeholderInfo(Intent intent) {
        WorkspaceItemInfo placeholderInfo = new WorkspaceItemInfo();
        placeholderInfo.intent = intent;
        placeholderInfo.container = LauncherSettings.Favorites.CONTAINER_SETTINGS;
        return placeholderInfo;
    }


    private void bindService(){
        Log.d(TAG," onServiceConnected start bindService !");
        Intent mIntent = new Intent();
        mIntent.setComponent(new ComponentName("com.android.documentsui", "com.android.documentsui.IpcService"));
        boolean bindFlag = bindService(mIntent, serviceConnection, Context.BIND_AUTO_CREATE);
    }

    private ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            // ipcAidl = IMyAidlInterface.Stub.asInterface(service);
            Log.d(TAG," onServiceConnected success !");
            idocAidl = IDocAidlInterface.Stub.asInterface(service);
            // gotoDocApp(FileUtils.OP_CREATE_ANDROID_ICON,"");

            // gotoDocApp(FileUtils.OP_CREATE_LINUX_ICON,"");
            initFde();
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        refreshLinuxApps(Launcher.this);
                    }
                }, 10 * 5);
                   
            try{
                idocAidl.register(new IDataChangedCallback.Stub(){
                    @Override
                    public void onCallback(String params)  {
                        Log.i(TAG," onCallback params: "+params);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if("PASTE".equals(params) ){
                                    refreshDesktopFiles(Launcher.this);
                                    // bindWorkspace();
                                }         
                            }
                        });           
                    }

                    @Override
                    public void onCallbackString(String method,String params)  {
                        Log.i(TAG," onCallbackString method: "+method + ", params "+params);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if("NEW_FILE".equals(method) || "NEW_DIR".equals(method) ){

                                }else if("RENAME".equals(method)){

                                }else if("UPDATE_DESKTOP".equals(method) || "DELETE_FILE".equals(method)){
                                    if(params == null || "".equals(params) ){
                                       //not refresh
                                    }else if(params.endsWith(".desktop")){
                                        String deletedFileName = null;
                                        try{
                                            String[] arrFileName = params.split("###");
                                            if(("delete".equalsIgnoreCase(arrFileName[0])
                                                    || "DEL".equalsIgnoreCase(arrFileName[0]))
                                                    && arrFileName.length > 1){
                                                deletedFileName = Paths.get(arrFileName[1]).getFileName().toString();
                                                Log.d(TAG, "delete c: arrFileName[1]: "+arrFileName[1] + ",fileName "+deletedFileName);
                                            }
                                        }catch(Exception e){
                                            e.printStackTrace();
                                        }
                                        if (deletedFileName != null && !mDesktopSyncExecutor.isShutdown()) {
                                            final String fileNameToDelete = deletedFileName;
                                            mDesktopSyncExecutor.execute(() -> {
                                                if (fileNameToDelete.endsWith("_fde.desktop")) {
                                                    if (FileUtils.isOpenAppFusion()) {
                                                        if (!isPendingDesktopAppCreate(fileNameToDelete)
                                                                && !new File(FileUtils.getAllDesktopPath(), fileNameToDelete).exists()) {
                                                            DbUtils.deleteByFileNameFromDatabaseSync(
                                                                    getModel().getModelDbController(), fileNameToDelete);
                                                        }
                                                    } else {
                                                        try {
                                                            String packageName = fileNameToDelete.replaceAll("_fde.desktop", "");
                                                            boolean isAppInstalled = FileUtils.isAppInstalled(Launcher.this, packageName);
                                                            if (!isAppInstalled) {
                                                                DbUtils.deleteByFileNameFromDatabaseSync(
                                                                        getModel().getModelDbController(), fileNameToDelete);
                                                            }
                                                        } catch (Exception e) {
                                                            e.printStackTrace();
                                                        }
                                                    }
                                                } else {
                                                    if (!new File(FileUtils.getAllDesktopPath(), fileNameToDelete).exists()) {
                                                        DbUtils.deleteTitleFromDatabaseSync(
                                                                getModel().getModelDbController(), fileNameToDelete);
                                                    }
                                                }
                                                // FDE fork: single-item refresh of this app's icon instead
                                                // of rebuilding every linux/android app icon (full refresh).
                                                getModel().forceReloadByTitle(fileNameToDelete);
                                            });
                                        } else {
                                            // A .desktop file was added/renamed (no DEL prefix):
                                            // refresh just this one item instead of re-scanning every
                                            // linux/android app icon.
                                            String addFileName = null;
                                            try{
                                                String[] arrAdd = params.split("###");
                                                if(arrAdd.length > 1 && arrAdd[1] != null){
                                                    addFileName = Paths.get(arrAdd[1]).getFileName().toString();
                                                }
                                            }catch(Exception e){
                                                e.printStackTrace();
                                            }
                                            if(addFileName != null && !"".equals(addFileName)
                                                    && addFileName.endsWith("_fde.desktop")){
                                                // Android app shortcut: single insert + single refresh.
                                                String pkg = addFileName.substring(
                                                        0, addFileName.length() - "_fde.desktop".length());
                                                addShortCutInternal(pkg, false);
                                            } else {
                                                // Other (linux) .desktop: keep the full app re-scan.
                                                scheduleRefreshLinuxApps(120);
                                            }
                                        }
                                    }else{
                                        // FDE fork: single-file update from DocumentsUI, e.g.
                                        // "UPDATE_DESKTOP ADD###/Desktop/403.jpg" (added) or
                                        // "UPDATE_DESKTOP DEL###/Desktop/403.jpg" (deleted).
                                        // Refresh just this one file instead of a full desktop scan.
                                        updateAppFile(params);
                                    }
                                    // getModel().refreshDeskFileList(Launcher.this);
                                } 
                            }
                        });
                       
                    }
                });
            }catch(Exception e){
                e.printStackTrace();
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            // ipcAidl = null;
            idocAidl = null;
        }
    };

    private void updateAppFile(String params){
        String singleFileName = null;
        try{
            String[] arrFileName = params.split("###");
            if(arrFileName.length > 1 && arrFileName[1] != null){
                singleFileName = Paths.get(arrFileName[1]).getFileName().toString();
            }
        }catch(Exception e){
            e.printStackTrace();
        }
        if(singleFileName != null && !"".equals(singleFileName)){
            refreshDesktopFile(singleFileName);
        }else{
            refreshDesktopFiles(Launcher.this);
        }
    }

    /**
     * 剪贴板中操作类型的 key，与 DocumentsUI(RuntimeDocumentClipper) 一致：
     * clipper:opType  -> OPERATION_COPY=1 / OPERATION_MOVE=4
     */
    private static final String PASTE_OP_TYPE_KEY = "clipper:opType";
    private static final String PASTE_SRC_PARENT_KEY = "clipper:srcParent";
    /** 对应 FileOperationService.OPERATION_COPY / OPERATION_MOVE */
    private static final int PASTE_OP_COPY = 1;
    private static final int PASTE_OP_MOVE = 4;
    /** ExternalStorageProvider 主卷(document id 前缀)及文档权限校验用的 provider */
    private static final String EXTERNAL_DOC_ROOT_ID = "primary:";
    private static final String EXTERNAL_DOC_AUTHORITY = "com.android.externalstorage.documents";

    /**
     * 实现桌面"粘贴"，逻辑参考 DocumentsUI IpcService#pasteFromClipboard()。
     *
     * DocumentsUI 在拷贝/剪切时会把文件列表以标准剪贴板形式写入系统剪贴板：
     *   - 每条 ClipData.Item 的 uri 为 content://com.android.externalstorage.documents/document/primary:<相对路径>
     *   - ClipDescription 的 extras 中记录了操作类型 clipper:opType（1=拷贝 / 4=剪切）
     *    与剪切时的源父目录 clipper:srcParent。
     * 本方法读取剪贴板后，把这些内容解析成真实本地文件，同步复制/移动到当前桌面目录：
     *   - 拷贝(COPY)：复制到桌面，保留源文件；
     *   - 剪切(MOVE) ：移动到桌面，源与目标在同一目录时视为无操作，移动成功并清空剪贴板；
     *   - 重名时自动追加 _1/_2… 后缀，目录递归复制。
     * 全部完成后通知桌面刷新，保证粘贴结果立即可见。
     */
    public void pasteFromClipboard(){
        try {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = null;

            if (clipboard == null){
                Log.d(TAG,"pasteFromClipboard clipboard is null");
                return;
            }

            if (clipboard.hasPrimaryClip()) {
                clip = clipboard.getPrimaryClip();
            }
            if (clip == null){
                Log.d(TAG,"pasteFromClipboard clip is null");
                return;
            }

            ClipDescription description = clip.getDescription();
            CharSequence label = description == null ? null : description.getLabel();
            PersistableBundle extras = description == null ? null : description.getExtras();
            // 操作类型默认拷贝（1），剪切为 4
            int opType = PASTE_OP_COPY;
            String srcParent = null;
            if (extras != null) {
                opType = extras.getInt(PASTE_OP_TYPE_KEY, PASTE_OP_COPY);
                srcParent = extras.getString(PASTE_SRC_PARENT_KEY);
            }
            Log.d(TAG,"pasteFromClipboard clip is clip.getItemCount() "+clip.getItemCount()
                    + ",label "+label + ",opType "+opType + ",srcParent "+srcParent);

            // 解析剪贴板中所有条目为真实本地文件（支持多文件），任一解析失败则跳过该项
            List<File> srcs = new ArrayList<>();
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                File src = resolveClipboardFile(uri);
                if (src == null) {
                    Log.w(TAG,"pasteFromClipboard: cannot resolve clipboard uri " + uri);
                    continue;
                }
                srcs.add(src);
            }
            if (srcs.isEmpty()) {
                Log.w(TAG,"pasteFromClipboard: no local file found in clipboard, ignore.");
                return;
            }

            final int pasteOpType = opType;
            final List<File> pasteSrcs = srcs;
            // 复制/移动可能耗时，放到后台线程执行，完成后在 UI 线程刷新桌面
            new Thread(() -> {
                try {
                    pasteFilesToDesktop(pasteSrcs, pasteOpType);
                    if (pasteOpType == PASTE_OP_MOVE) {
                        // 剪切粘贴完成后清空剪贴板，避免重复粘贴已移动的文件
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.clearPrimaryClip();
                        }
                    }
                } catch (Exception e) {
                    Log.e(TAG,"pasteFromClipboard: local copy/move failed.", e);
                } finally {
                    Log.d(TAG,"pasteFromClipboard: done, refresh desktop.");
//                    runOnUiThread(() -> refreshDesktopFiles(Launcher.this));
                }
            }, "desktop-paste").start();
        } catch (Exception e) {
            Log.e(TAG,"pasteFromClipboard failed", e);
        }
    }

    /**
     * 把 external-storage 的 document Uri 解析为真实文件。
     * 例如 content://com.android.externalstorage.documents/document/primary:Desktop/a.txt
     *      -> &lt;external storage&gt;/Desktop/a.txt
     *
     * “primary:” 是 ExternalStorageProvider 主卷的 document id 前缀，可据此把 URI
     * 映射为 Environment.getExternalStorageDirectory() 下的真实路径。
     *
     * @return 无法解析或文件不存在时返回 null。
     */
    private File resolveClipboardFile(Uri uri) {
        if (uri == null || !EXTERNAL_DOC_AUTHORITY.equals(uri.getAuthority())) {
            return null;
        }
        final String docId;
        try {
            docId = DocumentsContract.getDocumentId(uri);
        } catch (Exception e) {
            Log.w(TAG,"resolveClipboardFile: cannot parse document id " + uri, e);
            return null;
        }
        if (docId == null || !docId.startsWith(EXTERNAL_DOC_ROOT_ID)) {
            return null;
        }
        String rel = docId.substring(EXTERNAL_DOC_ROOT_ID.length());
        while (rel.startsWith("/")) {
            rel = rel.substring(1);
        }
        if (rel.isEmpty()) {
            return null;
        }
        File src = new File(Environment.getExternalStorageDirectory(), rel);
        return src.exists() ? src : null;
    }

    /**
     * 同步对一组本地文件执行复制/移动：源来自剪贴板，目标统一为当前桌面目录。
     * 目录递归复制；同名冲突自动追加 _1/_2… 后缀。
     */
    private void pasteFilesToDesktop(List<File> srcs, int opType) throws IOException {
        File desktopDir = new File(FileUtils.getAllDesktopPath());
        if (!desktopDir.exists() && !desktopDir.mkdirs()) {
            Log.e(TAG,"pasteFilesToDesktop: cannot create desktop dir " + desktopDir);
            return;
        }

        File desktopCanonical = desktopDir.getCanonicalFile();
        for (File src : srcs) {
            if (!src.exists()) {
                Log.w(TAG,"pasteFilesToDesktop: source not exists, skip " + src);
                continue;
            }
            if (opType == PASTE_OP_MOVE) {
                File srcParentFile = src.getCanonicalFile().getParentFile();
                if (srcParentFile != null && srcParentFile.equals(desktopCanonical)) {
                    // 同一目录内剪切+粘贴：视为无操作
                    Log.d(TAG,"pasteFilesToDesktop: cut & paste in same folder, ignore " + src);
                    continue;
                }
            }
            File dst = pasteDestinationFor(desktopDir, src);
            if (opType == PASTE_OP_MOVE) {
                if (!src.renameTo(dst)) {
                    // 跨文件系统 rename 失败时回退为复制后删除
                    copyFileOrDir(src, dst);
                    deleteRecursively(src);
                }
            } else {
                copyFileOrDir(src, dst);
            }
            Log.d(TAG,"pasteFilesToDesktop " + src + " -> " + dst);
        }
    }

    /**
     * 在桌面目录下为源文件生成不冲突的目标路径（重名追加 _1/_2… 后缀）。
     */
    private File pasteDestinationFor(File desktopDir, File src) {
        File dst = new File(desktopDir, src.getName());
        if (!dst.exists()) {
            return dst;
        }
        int dot = src.isDirectory() ? -1 : src.getName().lastIndexOf('.');
        String base = dot > 0 ? src.getName().substring(0, dot) : src.getName();
        String ext = dot > 0 ? src.getName().substring(dot) : "";
        int i = 1;
        do {
            dst = new File(desktopDir, base + "_" + (i++) + ext);
        } while (dst.exists());
        return dst;
    }

    /**
     * 复制文件或递归复制目录到目标路径。
     */
    private void copyFileOrDir(File src, File dst) throws IOException {
        if (src.isDirectory()) {
            copyRecursive(src, dst);
        } else {
            File parent = dst.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new IOException("Cannot create parent dir " + parent);
            }
            try (FileInputStream in = new FileInputStream(src);
                 FileOutputStream out = new FileOutputStream(dst)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
            }
        }
    }

    private void copyRecursive(File src, File dst) throws IOException {
        copyRecursive(src, dst, 0);
    }

    /**
     * FDE fork: same as {@link #copyRecursive(File, File)} but with a depth guard so a
     * symlink loop in the source tree cannot recurse forever.
     */
    private void copyRecursive(File src, File dst, int depth) throws IOException {
        if (depth > MAX_COPY_DEPTH) {
            Log.w(TAG, "copyRecursive: depth limit reached, skipping " + src);
            return;
        }
        if (src.isDirectory()) {
            if (!dst.exists() && !dst.mkdirs()) {
                throw new IOException("Cannot create dir " + dst);
            }
            File[] children = src.listFiles();
            if (children != null) {
                for (File child : children) {
                    copyRecursive(child, new File(dst, child.getName()), depth + 1);
                }
            }
        } else {
            copyFileOrDir(src, dst);
        }
    }

    /**
     * 递归删除文件或目录（用于跨文件系统移动失败后的回退）。
     */
    private void deleteRecursively(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        file.delete();
    }

    /**
     * FDE fork: copies the files and folders referenced by the given content URIs (e.g. files
     * dragged from DocumentsUI via a system-level drag & drop) into the desktop folder. This is
     * a pure COPY: the source files/folders are never deleted. After the copies complete, the
     * desktop is refreshed so the copied entries appear as ITEM_TYPE_DOCUMENT /
     * ITEM_TYPE_DIRECTORY icons.
     *
     * <p>Works off the main thread; {@code permissions} (obtained from the drag event) are kept
     * valid for the duration of the copy and released when done.
     *
     * @param uris list of content URIs whose bytes should be copied to the desktop.
     * @param permissions drag-and-drop permissions covering {@code uris}, or null.
     */
    public void copyUrisToDesktop(List<Uri> uris, @Nullable DragAndDropPermissions permissions) {
        copyUrisToDesktop(uris, permissions, null);
    }

    public void copyUrisToDesktop(
            List<Uri> uris,
            @Nullable DragAndDropPermissions permissions,
            @Nullable int[] dropCell) {
        if (uris == null || uris.isEmpty()) {
            if (permissions != null) {
                try { permissions.release(); } catch (Exception ignored) { }
            }
            return;
        }
        final List<Uri> copySrcs = new ArrayList<>(uris);
        final int[] requestedDropCell = (dropCell == null) ? null : dropCell.clone();
        new Thread(() -> {
            try {
                File desktopDir = new File(FileUtils.getAllDesktopPath());
                if (!desktopDir.exists() && !desktopDir.mkdirs()) {
                    Log.e(TAG, "copyUrisToDesktop: cannot create desktop dir " + desktopDir);
                    return;
                }
                int copied = 0;
                for (Uri uri : copySrcs) {
                    try {
                        String name = resolveStreamDisplayName(uri);
                        if (name == null || name.isEmpty()) {
                            Log.w(TAG, "copyUrisToDesktop: cannot resolve name for " + uri);
                            continue;
                        }
                        File dst = pasteDestinationFor(desktopDir, new File(name));
                        if (isUriDirectory(uri)) {
                            // FDE fork: folders are copied recursively (see copyUriDirectory);
                            // the source folder is left intact, just like plain files.
                            copyUriDirectory(uri, dst);
                        } else {
                            copyUriStreamToFile(uri, dst);
                        }
                        Log.d(TAG, "copyUrisToDesktop " + uri + " -> " + dst);
                        copied++;
                    } catch (Exception e) {
                        Log.e(TAG, "copyUrisToDesktop: failed for " + uri, e);
                    }
                }
                Log.d(TAG, "copyUrisToDesktop: copied " + copied + "/" + copySrcs.size());
                if (copied > 0) {
//                    runOnUiThread(() -> refreshDesktopFiles(Launcher.this, requestedDropCell));
                }
            } finally {
                if (permissions != null) {
                    try { permissions.release(); } catch (Exception ignored) { }
                }
            }
        }, "desktop-drag-copy").start();
    }

    /**
     * Resolves a display name for a content URI, preferring the provider's
     * {@link android.provider.OpenableColumns#DISPLAY_NAME} and falling back to the last path
     * segment of the URI (stripping any document-id prefix such as {@code primary:}).
     */
    private String resolveStreamDisplayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(
                uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String name = cursor.getString(idx);
                    if (name != null && !name.isEmpty()) {
                        return name;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        String last = uri.getLastPathSegment();
        if (last != null) {
            int slash = last.lastIndexOf('/');
            if (slash >= 0) {
                last = last.substring(slash + 1);
            }
            int colon = last.indexOf(':');
            if (colon >= 0 && colon < last.length() - 1) {
                last = last.substring(colon + 1);
            }
            return last;
        }
        return "file_" + System.currentTimeMillis();
    }

    /**
     * Streams the bytes of a content URI into the given file, using the drag-and-drop granted URI
     * read permission (still valid within {@link #copyUrisToDesktop}).
     */
    private void copyUriStreamToFile(Uri uri, File dst) throws IOException {
        try (InputStream in = getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(dst)) {
            if (in == null) {
                throw new IOException("null input stream for " + uri);
            }
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        }
    }

    /** FDE fork: guard against symlink loops when copying folder trees. */
    private static final int MAX_COPY_DEPTH = 256;

    /**
     * FDE fork: whether the document referenced by {@code uri} is a directory. Prefers the
     * provider's MIME type and falls back to probing the filesystem for providers that use
     * plain file paths as document ids (e.g. the Linux volume provider).
     */
    private boolean isUriDirectory(Uri uri) {
        if (DocumentsContract.isDocumentUri(this, uri)) {
            try (Cursor cursor = getContentResolver().query(
                    uri, new String[]{DocumentsContract.Document.COLUMN_MIME_TYPE},
                    null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int idx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE);
                    if (idx >= 0) {
                        String mime = cursor.getString(idx);
                        if (mime != null) {
                            return DocumentsContract.Document.MIME_TYPE_DIR.equals(mime);
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        File file = resolveDocumentPath(uri);
        return file != null && file.isDirectory();
    }

    /**
     * FDE fork: maps a content document uri to a real filesystem path when the provider uses
     * plain paths (Linux volume) or "volume:path" ids (external storage); null otherwise.
     */
    @Nullable
    private File resolveDocumentPath(Uri uri) {
        try {
            if (!DocumentsContract.isDocumentUri(this, uri)) {
                return null;
            }
            String docId = DocumentsContract.getDocumentId(uri);
            if (docId.startsWith("/")) {
                return new File(docId);
            }
            int colon = docId.indexOf(':');
            if (colon > 0 && "primary".equals(docId.substring(0, colon))) {
                File base = Environment.getExternalStorageDirectory();
                if (base != null) {
                    return new File(base, docId.substring(colon + 1));
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * FDE fork: copies the folder tree behind a document uri into {@code dst} (a pure copy,
     * the source folder is left intact). Prefers a direct filesystem copy when the provider
     * maps document ids to real paths; falls back to walking the tree via DocumentsContract.
     */
    private void copyUriDirectory(Uri dirUri, File dst) throws IOException {
        File src = resolveDocumentPath(dirUri);
        if (copiesIntoItself(src, dst)) {
            Log.w(TAG, "copyUriDirectory: skipping " + dirUri
                    + " (would copy a folder into itself)");
            return;
        }
        if (src != null && src.isDirectory()) {
            copyRecursive(src, dst);
            return;
        }
        copyDocumentTree(dirUri, dst, 0);
    }

    /**
     * FDE fork: true if copying {@code src} into {@code dst} would make the source folder a
     * parent of its own copy (dropping a folder onto the desktop that contains it).
     */
    private boolean copiesIntoItself(@Nullable File src, File dst) {
        if (src == null) {
            return false;
        }
        try {
            File s = src.getCanonicalFile();
            File d = dst.getCanonicalFile();
            return d.equals(s) || d.getPath().startsWith(s.getPath() + File.separator);
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * FDE fork: DocumentsContract-based recursive folder copy for providers whose document
     * ids are not real filesystem paths.
     */
    private void copyDocumentTree(Uri dirUri, File dstDir, int depth) throws IOException {
        if (depth > MAX_COPY_DEPTH) {
            Log.w(TAG, "copyDocumentTree: depth limit reached, skipping " + dirUri);
            return;
        }
        if (!dstDir.exists() && !dstDir.mkdirs()) {
            throw new IOException("Cannot create dir " + dstDir);
        }
        String authority = dirUri.getAuthority();
        String parentDocId = DocumentsContract.getDocumentId(dirUri);
        try (Cursor cursor = getContentResolver().query(
                DocumentsContract.buildChildDocumentsUri(authority, parentDocId),
                new String[]{
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                },
                null, null, null)) {
            if (cursor == null) {
                throw new IOException("Cannot query children of " + dirUri);
            }
            while (cursor.moveToNext()) {
                String childDocId = cursor.getString(0);
                String childName = cursor.getString(1);
                String childMime = cursor.getString(2);
                if (childDocId == null || childName == null || childName.isEmpty()) {
                    continue;
                }
                Uri childUri = DocumentsContract.buildDocumentUri(authority, childDocId);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(childMime)) {
                    copyDocumentTree(childUri, new File(dstDir, childName), depth + 1);
                } else {
                    copyUriStreamToFile(childUri, new File(dstDir, childName));
                }
            }
        }
    }

    public void gotoDocApp(String method,String title){
        new Thread(new Runnable() {
            @Override
            public void run() {
                try{
                    if(FileUtils.PASTE_FILE.equals(method)){
                      pasteFromClipboard();
                        
                         return ;
                    }
                    // boolean isActivityRunning = FileUtils.isActivityRunning(Launcher.this,"com.android.documentsui","com.android.documentsui.ui.OpenLinuxAppActivity");
                    // Log.i(TAG, "bellaLauncher gotoDocApp  method: " + method + ", title "+title + ",isActivityRunning "+isActivityRunning);
                    idocAidl.basicIpcMethon(method,title);
                }catch(Exception e){
                    e.printStackTrace();
                }
            }
        }).start();  
    }

    /**
     * Deletes (moves to trash) a single desktop file synchronously.
     *
     * <p>Unlike {@link #gotoDocApp(String, String)} — which fires the IPC and returns immediately
     * — this blocks until DocumentsUI has actually moved the file to the trash before returning.
     * Batch deletion of multiple selected items uses this so that every file is really deleted:
     * with the fire-and-forget variant, several simultaneous operations plus the immediate
     * workspace rebuild only reliably let the very first file through, i.e. "multi-select delete
     * removed just one file".
     */
    public void deleteDesktopFileSync(String path) {
        try {
            if (idocAidl != null) {
                idocAidl.basicIpcMethon(FileUtils.DELETE_FILE, path);
            }
        } catch (Exception e) {
            Log.e(TAG, "deleteDesktopFileSync failed: " + path, e);
        }
    }

    public void openAppListPage(){
        // Intent intent = new Intent(Launcher.this,AppListActivity.class);
        // intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        // startActivity(intent);
    }

    public void openLinuxApp(String params){
        String[] arrParams = params.split("###");
        String name = arrParams[0].trim().replaceAll("%[FfUu]", "");
        String exec = arrParams[1].trim().replaceAll("%[FfUu]", "");
        String type = arrParams[2];
        String fileName =  name+".desktop";
        if(arrParams.length > 3){
            fileName = arrParams[3];
        }
        String path = FileUtils.PATH_ID_DESKTOP+fileName;
        File file = new File(path);
        Uri uri = FileProvider.getUriForFile(Launcher.this,ImageActionUtils.AUTHORITY,file);
        Intent shareIntent = new Intent(Intent.ACTION_VIEW);
        shareIntent.setDataAndType(uri, "application/vnd.desktop");
        shareIntent.putExtra("fromOther", "Launcher");
        shareIntent.putExtra("vnc_activity_name", name);
        shareIntent.putExtra("App", name);
        shareIntent.putExtra("openParams", params);
        shareIntent.putExtra("docTitle", fileName);
        shareIntent.putExtra(Intent.EXTRA_STREAM, uri);
        int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_SINGLE_TOP;
        flags |= Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        flags |= Intent.FLAG_ACTIVITY_NEW_TASK;
        shareIntent.setFlags(flags);
        startActivity(shareIntent);
    }

    public void renameFile(String params){
        Intent intent = new Intent();
        ComponentName componentName = new ComponentName("com.android.documentsui", "com.android.documentsui.ui.RenameDialogActivity");
        intent.setComponent(componentName);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra("oldFileName",params);
        startActivity(intent);
    }

    public void openFileDir(String params){
        Intent intent = new Intent();
        ComponentName componentName = new ComponentName("com.android.documentsui", "com.android.documentsui.files.FilesActivity");
        intent.setComponent(componentName);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra("childPath",params);
        startActivity(intent);
    }

    public void openFile(String params){
        if (!Environment.isExternalStorageManager()) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            intent.setData(Uri.parse("package:$packageName"));
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        }else{
            Intent intent = new Intent(Intent.ACTION_VIEW);
            // String path = "content://com.android.externalstorage.documents/document/primary:Desktop%2f"+params;
            // Uri uri = Uri.parse(path);
            String path = FileUtils.PATH_ID_DESKTOP+params;
            File file = new File(path);
            Uri uri = FileProvider.getUriForFile(Launcher.this,ImageActionUtils.AUTHORITY,file);
            String mimeType = FileUtils.getMimeType(file);
            Log.d(TAG,"basicIpcMethon.....path "+path + ",mimeType "+mimeType + ",uri "+uri);
            if (mimeType == null) {
                if (params.contains(".txt") || params.contains(".json")  || params.contains(".md")) {
                    intent.setDataAndType(uri, "text/plain");
                } else {
                    intent.setDataAndType(uri, "application/*");
                }
            }else if (mimeType.contains("image")) {
                intent.setDataAndType(uri, "image/*");
            }else if(mimeType.contains("text") || mimeType.contains("plain") || mimeType.contains("json")){
                intent.setDataAndType(uri, "text/plain");
            }else{
                intent.setDataAndType(uri, mimeType);
            }
            intent.putExtra("docTitle",params);
            int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_SINGLE_TOP;
            flags |= Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
            flags |= Intent.FLAG_ACTIVITY_NEW_TASK;
            intent.setFlags(flags);
            startActivity(intent);
        }
    }

    public void selectOpenType(ItemInfo item){
        String fileName = item.title != null ? item.title.toString() : null;
        if (fileName == null || fileName.isEmpty()) {
            return;
        }

        // 从 .desktop 文件解析出 name/exec(与 ITEM_TYPE_LINUX_APP 分支的做法一致)
        String name = fileName;
        String exec = "";
        try {
            Map<String,Object> map = FileUtils.getLinuxDesktopFileContent(fileName);
            if (map != null) {
                if (map.get("name") != null) {
                    name = map.get("name").toString();
                }
                if (map.get("exec") != null) {
                    exec = map.get("exec").toString();
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "selectOpenType: failed to parse " + fileName, e);
        }

        String path = FileUtils.PATH_ID_DESKTOP + fileName;
        File file = new File(path);
        Uri uri = FileProvider.getUriForFile(Launcher.this, ImageActionUtils.AUTHORITY, file);

        // 根据文件扩展名动态获取 MIME 类型, 不写死;.desktop 没有标准注册类型时回退到 vnd.desktop
        String mimeType = FileUtils.getMimeType(file);
        if (mimeType == null || mimeType.isEmpty()) {
            mimeType = "application/vnd.desktop";
        }
        Log.d(TAG, "selectOpenType: " + fileName + " -> mimeType " + mimeType);

        Intent shareIntent = new Intent(Intent.ACTION_VIEW);
        shareIntent.setDataAndType(uri, mimeType);
        shareIntent.putExtra("fromOther", "Launcher");
        shareIntent.putExtra("vnc_activity_name", name);
        shareIntent.putExtra("App", name);
        shareIntent.putExtra("openParams", name+"###"+exec+"###type###"+fileName);
        shareIntent.putExtra("docTitle", fileName);
        shareIntent.putExtra(Intent.EXTRA_STREAM, uri);

        int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_SINGLE_TOP;
        flags |= Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        flags |= Intent.FLAG_ACTIVITY_NEW_TASK;
        shareIntent.setFlags(flags);

        // 参考 DocumentsUI 的 openDocument 逻辑:
        // 1. 先检查是否有应用能处理该 Intent, 没有则提示"未找到可打开的应用"
        if (shareIntent.resolveActivity(getPackageManager()) == null) {
            showNoApplicationFoundDialog();
            return;
        }
        // 2. 强制走系统自带的 OpenWith 选择器(ResolverDialogHostActivity)
        shareIntent.setComponent(
                new ComponentName("android", "com.android.internal.app.ResolverDialogHostActivity"));
        // 3. 使用新版 OpenWith 时, 即使只有一个可匹配的应用也弹出选择框
        shareIntent.putExtra(Intent.EXTRA_AUTO_LAUNCH_SINGLE_CHOICE, false);
        shareIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(shareIntent);
        } catch (ActivityNotFoundException e) {
            Log.e(TAG, "selectOpenType: no activity found for " + fileName, e);
            showNoApplicationFoundDialog();
        }
    }

    private void showNoApplicationFoundDialog() {
        AlertDialog alertDialog = new AlertDialog.Builder(this, R.style.RoundedAlertDialog)
                .setTitle(R.string.no_application_found_title)
                .setMessage(R.string.no_application_found_message)
                .setNegativeButton(R.string.desktop_cancel, null)
                .setPositiveButton(R.string.desktop_ok, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialogInterface, int i) {
                        dialogInterface.dismiss();
                    }
                }).create();
        alertDialog.show();
    }


   public void refreshDesktopFiles(Context context){
        refreshDesktopFiles(context, null);
   }

   /**
    * FDE fork: like {@link #refreshDesktopFiles(Context)}, but places the icon(s) for the
    * most recently copied desktop file(s) at the given grid cell (where the file was dropped)
    * instead of the first auto-computed free cell. {@code dropCell} is a workspace grid cell
    * {x, y}; when null the default auto-placement is used.
    */
   public void refreshDesktopFiles(Context context, @Nullable int[] dropCell){
        if (mDesktopSyncExecutor.isShutdown()) {
            return;
        }
        final Point dropPoint =
                (dropCell == null || dropCell.length < 2)
                        ? null
                        : new Point(dropCell[0], dropCell[1]);
        CompletableFuture<Integer> future = CompletableFuture.supplyAsync(() -> {
            if (dropPoint == null) {
                return addDesktopFiles(0, null);
            }
            // addDesktopFiles() walks desktop files oldest->newest and, for each newly added file,
            // consumes the next Point from `listIdle` in order (starting at index 0). Prepending
            // the drop cell therefore guarantees the first newly materialized file — the file the
            // user just dragged onto the desktop — lands exactly where they let go of it; any
            // extra dropped files then fill the following free cells.
            List<Point> points = new ArrayList<>();
            points.add(dropPoint);
            List<Point> idle = FileUtils.getAllIdlePoints(context, getModel().getModelDbController());
            if (idle != null) {
                for (Point p : idle) {
                    if (!p.equals(dropPoint)) {
                        points.add(p);
                    }
                }
            }
            return addDesktopFiles(0, points);
        }, mDesktopSyncExecutor);

        future.thenAccept(result -> {
            Log.d(TAG, "refreshDesktopFiles-result  "+result );
            if(1 == result){
                // bindForceWorkspace();
            }
        });
    }

    /**
     * FDE fork: refresh a single desktop file that was added or removed, instead of walking the
     * whole desktop via {@link #refreshDesktopFiles(Context)}. Used for the DocumentsUI
     * "UPDATE_DESKTOP" callback whose params identify one file, e.g.
     * "ADD###/Desktop/403.jpg" (added) or "DEL###/Desktop/403.jpg" (removed).
     *
     * {@code fileName} may be a bare file name or an absolute path; only the bare name is used.
     * Add vs delete is inferred from whether the file still exists on disk.
     */
    public void refreshDesktopFile(String fileName){
        if (fileName == null || "".equals(fileName) || mDesktopSyncExecutor.isShutdown()) {
            return;
        }
        CompletableFuture.supplyAsync(() -> syncSingleDesktopFile(fileName), mDesktopSyncExecutor)
            .thenAccept(result -> {
                Log.d(TAG, "refreshDesktopFile " + fileName + " result: " + result);
                // Reload and rebind only this single desktop item from the DB instead of
                // refreshing the whole workspace.
                getModel().forceReloadByTitle(new File(fileName).getName());
            });
    }

    /**
     * Runs on {@link #mDesktopSyncExecutor}. Adds the icon for {@code fileName} if the file
     * still exists, otherwise removes the matching row from the DB. Mirrors the per-file logic
     * of {@link #addDesktopFiles(int, List)}.
     */
    private int syncSingleDesktopFile(String fileName){
        try{
            String bareName = new File(fileName).getName();
            if("".equals(bareName)){
                return 0;
            }
            File f = new File(FileUtils.getAllDesktopPath(), bareName);
            if(f.exists()){
                // ---- ADD ----
                // .desktop entries (Linux / Android app shortcuts) are owned by refreshLinuxApps().
                if(f.getName().toLowerCase().contains(".desktop")){
                    return 0;
                }
                boolean found = false;
                List<Map<String,Object>> listTexts =
                        DbUtils.queryDesktopTextFilesFromDatabase(getModel().getModelDbController());
                if(listTexts != null){
                    found = listTexts.stream().anyMatch(item ->
                            f.getName().equals(item.get("title").toString()));
                }
                // FDE fork: claim synchronously so a concurrent full refresh can't double-insert.
                if(found || !mClaimedDesktopFiles.add(f.getName())){
                    return 1; // already present, or claimed by another in-flight pass
                }
                List<Point> listIdle =
                        FileUtils.getAllIdlePoints(Launcher.this, getModel().getModelDbController());
                if(listIdle == null || listIdle.isEmpty()){
                    mClaimedDesktopFiles.remove(f.getName());
                    Log.w(TAG, "refreshDesktopFile: no idle cell left for " + f.getName());
                    return 0;
                }
                Point point = listIdle.get(0);
                WorkspaceItemInfo info = new WorkspaceItemInfo();
                info.mComponentName = new ComponentName(
                        "com.android.documentsui", "com.android.documentsui.LauncherActivity");
                info.title = f.getName();
                info.container = -100;
                info.screenId = 0;
                Intent intent = new Intent();
                intent.setPackage("com.android.launcher3");
                info.intent = intent;
                info.cellY = point.y;
                info.cellX = point.x;
                info.itemType = f.isDirectory()
                        ? LauncherSettings.Favorites.ITEM_TYPE_DIRECTORY
                        : LauncherSettings.Favorites.ITEM_TYPE_DOCUMENT;
                try{
                    insertOrUpdateFavorites(info);
                }catch(RuntimeException e){
                    // FDE fork: release the claim so a later pass can retry.
                    mClaimedDesktopFiles.remove(f.getName());
                    throw e;
                }
                return 1;
            }else{
                // ---- DEL ----
                mClaimedDesktopFiles.remove(bareName);
                DbUtils.deleteTitleFromDatabaseSync(getModel().getModelDbController(), bareName);
                return 1;
            }
        }catch(Exception e){
            e.printStackTrace();
            return 0;
        }
    }

    public synchronized int addDesktopFiles(int pos,List<Point> listIdle){
        try{
            if (pos == 0) {
                flushModelExecutor();
            }
            String documentId =  FileUtils.getAllDesktopPath();
            List<Map<String,Object>>  listTexts = DbUtils.queryDesktopTextFilesFromDatabase(getModel().getModelDbController());
            boolean deletedAnyText = false;
            if(listTexts !=null){
                // Log.d(TAG, "refreshDesktopFiles  size  "+listTexts.size() + ",listTexts: "+listTexts + ",pos : "+pos);
                for(Map<String,Object> mp : listTexts){
                    String fName = mp.get("title").toString();
                    // FDE fork: row is in the DB now, an earlier pass's insert committed —
                    // release the claim taken for it (see mClaimedDesktopFiles).
                    mClaimedDesktopFiles.remove(fName);
                    File f = new File(documentId + fName);
                    if(!f.exists()){
                        // Log.d(TAG, "refreshDesktopFiles file not exists fName  "+fName );
                        // mBgDataModel.removeItem(mContext, item);
                         DbUtils.deleteTitleFromDatabaseSync(getModel().getModelDbController(),fName);
                         deletedAnyText = true;
                    }
                }
            }
            if (deletedAnyText) {
                listTexts = DbUtils.queryDesktopTextFilesFromDatabase(getModel().getModelDbController());
                if (pos == 0) {
                    Point preferred = (listIdle != null && !listIdle.isEmpty()) ? listIdle.get(0) : null;
                    List<Point> refreshedIdle = FileUtils.getAllIdlePoints(Launcher.this, getModel().getModelDbController());
                    if (preferred != null && refreshedIdle != null) {
                        List<Point> merged = new ArrayList<>();
                        merged.add(preferred);
                        for (Point p : refreshedIdle) {
                            if (!p.equals(preferred)) {
                                merged.add(p);
                            }
                        }
                        listIdle = merged;
                    } else {
                        listIdle = refreshedIdle;
                    }
                }
            }
            if(listIdle == null){
                listIdle = FileUtils.getAllIdlePoints(Launcher.this,getModel().getModelDbController());
            }

            if(pos == 0){
                mNewShortcutItems.clear();
            }
            int index = pos;
            File[] files = FileUtils.getAllDesktopFiles();
            if(files !=null){
                Arrays.sort(files, (f1, f2) -> Long.compare(f1.lastModified(), f2.lastModified()));
                for(File f : files){
                    String fTitle = f.getName().toLowerCase() ;
                    //如果被android应用被卸载了则删除desktop文件,但新版本去掉此逻辑
                    if(fTitle.contains(".desktop")) {
                        // Log.d(TAG, "refreshDesktopFiles: not show this file  ,fname: "+f.getName() );
                    //     if(fTitle.contains("_fde.desktop")){
                    //         //如果是android应用
                    //       try{
                    //         Map<String,Object> mapFiles =  FileUtils.getLinuxContentString(f.getName());
                    //         Log.d(TAG, "refreshDesktopFiles: mapFiles: "+mapFiles );
                    //         String packageName = mapFiles.get("PackageName").toString();
                    //         if(packageName != null){
                    //             boolean isAppInstalled  = FileUtils.isAppInstalled(Launcher.this,packageName);
                    //             if(!isAppInstalled){
                    //                 gotoDocApp(FileUtils.DELETE_FILE, FileUtils.PATH_ID_DESKTOP+""+packageName+"_fde.desktop");
                    //             }
                    //         }
                    //       }catch(Exception e){
                    //         e.printStackTrace();
                    //       }
                    //     }else{
                    //         //则不管   
                    //     }
                         try{
                            if(fTitle.contains("_fde.desktop")){
                                Map<String,Object> mapFiles =  FileUtils.getLinuxContentString(f.getName());
                                String packageName = fTitle.replaceAll("_fde.desktop", "");
                                boolean isAppInstalled  = FileUtils.isAppInstalled(Launcher.this,packageName);
                                if(!FileUtils.isOpenAppFusion()){
                                    if(!isAppInstalled){
                                        DbUtils.deleteTitleFromDatabase(getModel().getModelDbController(),f.getName());
                                    }
                                    //if close app_fusion move android desktop to hide dir
                                    if(f.exists()){
                                        if(!isAppInstalled){
                                            f.delete();
                                        }else{
                                            File fi2 = new File(FileUtils.getHideHomeTempPath() +f.getName());
                                            boolean isSuccess = f.renameTo(fi2);
                                        }
                                    }
                                }
                            }
                         } catch(Exception e){
                            Log.e(TAG,"move_name   ,e: "+e.toString());
                            e.printStackTrace();
                         }
                         continue;
                    }
                    //默认未添加该问题到DB，如果查询到则不执行插入操作
                    boolean found = false ;
                    if(listTexts != null){
                        found = listTexts.stream().anyMatch(item -> f.getName().equals(item.get("title").toString()));
                    }

                    // FDE fork: `mClaimedDesktopFiles.add()` doubles as dedup for entries
                    // claimed by a concurrent pass whose DB row is not committed yet — a plain
                    // `found` check would miss them and insert the same icon a second time.
                    if(!found && mClaimedDesktopFiles.add(f.getName())){
                        if (listIdle == null || index >= listIdle.size()) {
                            mClaimedDesktopFiles.remove(f.getName());
                            Log.w(TAG, "addDesktopFiles: no idle cell left for " + f.getName());
                            continue;
                        }
                        // Log.d(TAG, "refreshDesktopFiles: listIcons is null "+files.length  +" ,fname: "+f.getName());
                        WorkspaceItemInfo info = new WorkspaceItemInfo();
                      //  Point point = FileUtils.findNextFreePoint(this);
                        info.mComponentName = new ComponentName("com.android.documentsui","com.android.documentsui.LauncherActivity");;
                        info.title = f.getName();
                        info.container = -100;
                        info.screenId = 0;
                        Intent intent = new Intent();
                        intent.setPackage("com.android.launcher3");
                        info.intent = intent;

                        info.cellY = listIdle.get(index).y;
                        info.cellX = listIdle.get(index).x;
                        // Log.w(TAG, "refreshDesktopFiles: files info.cellX  "+info.cellX + " ,info.cellY: "+info.cellY + " ,info.title: "+info.title + ",f.getName() "+f.getName() + ",info.id "+info.id);
                        if(f.isDirectory()){
                            info.itemType = LauncherSettings.Favorites.ITEM_TYPE_DIRECTORY;
                        }else{
                            info.itemType = LauncherSettings.Favorites.ITEM_TYPE_DOCUMENT;
                        }
                        index++;
                        mNewShortcutItems.add(info);
                    }else{
                        // Log.d(TAG, "refreshDesktopFiles: listIcons is exists  "+files.length  + ",fname "+f.getName());
                    }     
                }
                batchInsert();
                return 1;
            }else{
                Log.d(TAG, "bindItems: files is null  " );
                batchInsert();
                return 0;
            }
        }catch(Exception e){
            e.printStackTrace();
        }
        batchInsert();
        return 0;
    }

    private void batchInsert(){
        synchronized (mFdeInitLock) {
            int size = mNewShortcutItems.size();
            if(size == 0){
                bindForceWorkspace();
            }else{
                List<WorkspaceItemInfo> uniqueList = mNewShortcutItems.stream()
                    .collect(Collectors.toMap(WorkspaceItemInfo::getTitle, p -> p, (p1, p2) -> p1))
                    .values().stream().collect(Collectors.toList());

                for(WorkspaceItemInfo shortcut : uniqueList){
                    try {
                        insertOrUpdateFavorites(shortcut);
                    } catch (RuntimeException e) {
                        // FDE fork: release the claim so a later refresh pass can retry.
                        mClaimedDesktopFiles.remove(shortcut.getTitle());
                        throw e;
                    }
                }

                new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                bindForceWorkspace();
                            }
                        });
                    }
                }, ON_ACTIVITY_RESULT_ANIMATION_DELAY);
            }
        }
    }

    public void refreshLinuxApps(Context context){
        if (mDesktopSyncExecutor.isShutdown()) {
            return;
        }
        CompletableFuture<Integer> future = CompletableFuture.supplyAsync(() -> {
            if(FileUtils.isOpenAppFusion()){
                 try{
                    File[] files = FileUtils.getAllIconDesktopFiles();
                    if(files !=null){
                         for(File f : files){
                            String name = f.getName();
                            File fi2 = new File(FileUtils.PATH_ID_DESKTOP +f.getName());
                            if(f.exists()){
                                boolean isSuccess = f.renameTo(fi2);
                            }else{
                                Log.e(TAG,"move_name f is not exists");
                            }
                         }
                    }
                } catch(Exception e){
                    Log.e(TAG,"move_name e "+e.toString());
                    e.printStackTrace();
                }
                return addLinuxApps();
            }else{
                 DbUtils.deleteAllLinuxAppFromDatabase(getModel().getModelDbController());
                 listDeskTopAndroid  = FileUtils.getInstalledAppsList(Launcher.this);
                 addDesktopFiles(0,null);
            }
            return 0 ;
        }, mDesktopSyncExecutor);

        future.thenAccept(result -> {
            Log.d(TAG, "refreshLinuxApps result  "+result );
            if(1 == result){
                // bindForceWorkspace();
            }
        });
    }

    public synchronized int addLinuxApps(){
        try{
            // Ensure pending ModelWriter DB writes (e.g. a freshly dropped icon or a previous
            // batchInsert / removeItem) commit before we query SQLite and compute idle cells.
            flushModelExecutor();

            mNewShortcutItems = new ArrayList<>();
            List<Map<String,Object>> fetchedDesktopLinux = NetUtils.getLinuxDesktopApp();
            if (fetchedDesktopLinux == null) {
                Log.w(TAG, "addLinuxApps: failed to fetch desktop apps; skipping app sync");
                addDesktopFiles(0, null);
                return 0;
            }
            listDeskTopLinux = fetchedDesktopLinux;

            //所有桌面Linux应用,android应用
            String desktopDir = FileUtils.getAllDesktopPath();
            List<Map<String,Object>> listApps = DbUtils.queryLinuxAndAndroidAppInDatabase(getModel().getModelDbController());
            boolean deletedAny = false;
            if(listApps !=null){
                //if db exists but linux not  exists . delete db data.
                for(Map<String,Object> mp : listApps){
                    String fName = mp.get("title").toString();
                    boolean isExists = listDeskTopLinux.stream().anyMatch(item -> fName.equals(item.get("FileName").toString()));
                    if(!isExists){
                        // Do not delete an item whose .desktop file is currently being created by
                        // drag-and-drop or already exists on disk (e.g. raced with fde_ctrl scan).
                        if (isPendingDesktopAppCreate(fName) || new File(desktopDir, fName).exists()) {
                            Log.d(TAG, "addLinuxApps: preserving pending/existing desktop app " + fName);
                            continue;
                        }
                        DbUtils.deleteTitleFromDatabaseSync(getModel().getModelDbController(), fName);
                        deletedAny = true;
                    }
                }
            }
            if (deletedAny) {
                listApps = DbUtils.queryLinuxAndAndroidAppInDatabase(getModel().getModelDbController());
            }

            // Compute idle cells strictly AFTER all synchronous stale-row deletions finish so
            // freed cells are immediately reusable and never skipped due to an async delete race.
            List<Point> listIdle = FileUtils.getAllIdlePoints(Launcher.this, getModel().getModelDbController());

            // int index = 1;//DbUtils.queryMaxIdFromDatabase(Launcher.this);
            countLinuxApp = 0 ;
            if(listDeskTopLinux !=null ){
                int numRows  =  FileUtils.getScreenRows(Launcher.this);
                if(listApps != null && listDeskTopLinux !=null){
                    Log.d(TAG, "refreshDesktopFiles-addLinuxApps: listApps "+listApps.toString() + ",listDeskTopLinux "+listDeskTopLinux.size());
                }

                for(Map<String,Object> mp : listDeskTopLinux){
                    boolean IsAndroidApp = Boolean.valueOf(mp.get("IsAndroidApp").toString());
                    boolean found = false ;
                    String execPath = mp.get("Path").toString();
                    String fileName = mp.get("FileName").toString();//Paths.get(mp.get("FileName").toString()).getFileName().toString();

                    String IconPath = FileUtils.getLinuxPrefixPath() + mp.get("IconPath").toString();
                    String desc = execPath + "###"+IconPath ;
                    String packageName = getPackageName();
                    String filePath = "";
                    
                    if(IsAndroidApp){
                        packageName = execPath.replaceAll("fde_launch ","");
                        if(listApps != null){
                            //1、Linux端拷贝的应用 title是带.desktop的
                            found = listApps.stream().anyMatch(item -> fileName.equals(StringUtils.ToString(item.get("title"))));

                            filePath =  FileUtils.getIconPath() + packageName+"_fde.png";
                            File file = new File(filePath);
                            if(!file.exists()){
                                boolean isAppInstalled  = FileUtils.isAppInstalled(Launcher.this,packageName);
                                if(isAppInstalled){
                                    PackageManager packageManager = getPackageManager();
                                    ApplicationInfo applicationInfo = packageManager.getApplicationInfo(packageName, 0);
                                    Drawable icon  = applicationInfo.loadIcon(packageManager);
                                    FileUtils.drawableToPng(this,packageName,icon);
                                }
                            }
                        } 
                    }else{
                        if(listApps != null){
                            found = listApps.stream().anyMatch(item -> fileName.equals(item.get("title").toString()));
                            Log.d(TAG, "refreshDesktopFiles-addLinuxApps: fileName: "+fileName + ",found "+found  + ",IsAndroidApp： "+IsAndroidApp);
                        } 
                    }

                    if(!found){
                        if (listIdle == null || countLinuxApp >= listIdle.size()) {
                            Log.w(TAG, "addLinuxApps: no idle cell left for " + fileName);
                            continue;
                        }
                        WorkspaceItemInfo info = new WorkspaceItemInfo();
                        //Point point = FileUtils.findNextFreePoint(this);

                        info.title = fileName;
                        info.container = -100;
                        info.screenId = 0;
                        Intent intent = new Intent();
                        intent.putExtra("App", fileName);
                        intent.putExtra("Path", execPath);
                        intent.putExtra("packageName", packageName);
                        intent.setPackage(getPackageName());
                        info.intent = intent;
                        // int newY = y + index ;
                        // int sY = newY%numRows ;
                        // int sX = newY/numRows + point.x ;
                        if(IsAndroidApp){
                            info.mComponentName = new ComponentName(packageName,packageName+".MainActivity");
                            info.appWidgetProvider = packageName;
                            info.itemType = LauncherSettings.Favorites.ITEM_TYPE_ANDROID_APP;
                        }else{
                            info.mComponentName = new ComponentName("com.termux.x11","com.termux.x11.AppListActivity");
                            info.appWidgetProvider = "";
                            info.itemType = LauncherSettings.Favorites.ITEM_TYPE_LINUX_APP;
                        }
                        
                        info.cellY = listIdle.get(countLinuxApp).y;
                        info.cellX = listIdle.get(countLinuxApp).x;
                        Log.d(TAG, "refreshDesktopFiles: addLinuxApps files info.cellX  "+info.cellX + " ,info.cellY: "+info.cellY + " ,info.title: "+info.title  + ",info.id "+info.id + ",IsAndroidApp: "+IsAndroidApp + ",countLinuxApp "+countLinuxApp);

                        // index++;
                        countLinuxApp++;
                        mNewShortcutItems.add(info);
                    }
                }
                addDesktopFiles(countLinuxApp, listIdle); //
                return 1;
            }else{
                addDesktopFiles(0,null);
            }
        }catch(Exception e){
            Log.e(TAG,"e :"+e.toString());
            e.printStackTrace();
        }
        return 0;
    }

    public static Map<String,Object> getDesktopMap(String name ){
        Map<String,Object> mp = null ;
        if(FileUtils.isOpenAppFusion()){
            if (listDeskTopLinux != null) {
                Optional<Map<String, Object>> result = listDeskTopLinux.stream()
                        .filter(item -> name.equals(item.get("FileName")))
                        .findFirst();

                if (result.isPresent()) {
                    mp = result.get();
                }
        }
        }else{
            if(listDeskTopAndroid !=null){
                String packageName = name.replaceAll("_fde.desktop", "");
                Optional<Map<String, Object>> result = listDeskTopAndroid.stream()
                        .filter(item -> packageName.equals(item.get("packageName").toString()))
                        .findFirst();

                if (result.isPresent()) {
                    mp = result.get();
                }
            }
        }
        return mp ;
    }

    /**
     * Ensures {@link #getDesktopMap(String)} can immediately resolve the display label of a
     * newly created Android desktop shortcut before the next async desktop scan finishes.
     */
    public static void ensureDesktopAppEntry(String packageName, String appName) {
        if (TextUtils.isEmpty(packageName)) {
            return;
        }
        String label = TextUtils.isEmpty(appName) ? packageName : appName;
        if (FileUtils.isOpenAppFusion()) {
            String fileName = packageName + "_fde.desktop";
            List<Map<String, Object>> current = listDeskTopLinux;
            boolean exists = current != null && current.stream()
                    .anyMatch(item -> fileName.equals(item.get("FileName")));
            if (!exists) {
                List<Map<String, Object>> updated = current != null
                        ? new ArrayList<>(current) : new ArrayList<>();
                Map<String, Object> entry = new HashMap<>();
                entry.put("Type", "Application");
                entry.put("Path", "fde_launch " + packageName);
                entry.put("IconPath", FileUtils.getLinuxHomeDir()
                        + "/.local/share/icons/" + packageName + ".png");
                entry.put("Name", label);
                entry.put("ZhName", label);
                entry.put("IsAndroidApp", "true");
                entry.put("FileName", fileName);
                updated.add(entry);
                listDeskTopLinux = updated;
            }
        } else {
            List<Map<String, Object>> current = listDeskTopAndroid;
            boolean exists = current != null && current.stream()
                    .anyMatch(item -> packageName.equals(String.valueOf(item.get("packageName"))));
            if (!exists) {
                List<Map<String, Object>> updated = current != null
                        ? new ArrayList<>(current) : new ArrayList<>();
                Map<String, Object> entry = new HashMap<>();
                entry.put("Name", label);
                entry.put("packageName", packageName);
                updated.add(entry);
                listDeskTopAndroid = updated;
            }
        }
    }



    private synchronized void insertOrUpdateFavorites(ItemInfo info){
        getModelWriter().addOrMoveItemInDatabase(info,LauncherSettings.Favorites.CONTAINER_DESKTOP,0,info.cellX,info.cellY);
    }
    

    public void deleteFavorites(ItemInfo info){
        getModelWriter().deleteItemFromDatabase(info,"");
    }


    public void bindWorkspace(){
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                getModel().startLoader("");
            }
        }, 100 * 1);
    }

    /**
     * Refreshes linux desktop app icons with the latest data from
     * {@link NetUtils#getLinuxDesktopApp()} (the service updates the IconPath image files on
     * disk when refresh=true), then re-renders just the linux apps so they show the newest icons.
     * No full desktop rescan/addDesktopFiles is performed.
     */
    public void refresh(){
        Log.d(TAG," refresh .........");
        ExecutorService executorService = Executors.newFixedThreadPool(1);
        CompletableFuture<List<Map<String,Object>>> future = CompletableFuture.supplyAsync(() -> {
            // refresh=true tells the backend to re-generate the latest icons on disk,
            // and returns the up-to-date desktop app list (incl. IconPath).
            return NetUtils.getLinuxDesktopApp();
        }, executorService);

        future.thenAccept(latestList -> {
            executorService.shutdown();
            Log.d(TAG, "refresh linux apps count=" + (latestList == null ? null : latestList.size()));
            if (latestList == null) {
                return;
            }
            // Replace the in-memory list so getDesktopMap() resolves the newest IconPath when the
            // linux app icons are re-rendered below.
            listDeskTopLinux = latestList;
            runOnUiThread(() -> {
                // Re-bind the already loaded model so linux app icons are re-drawn using the
                // updated IconPath files (no addDesktopFiles / full workspace rebuild).
                //getModel().rebindCallbacks("refresh-linux-app-icons");
                getModel().forceReload("");
            });
        });
    }

    public void rearray(Context context,String type){
        List<ItemInfo> rearrayList = getModel().rearray(context,type);
        if (rearrayList == null) {
            return;
        }
        for (int i = 0 ; i < rearrayList.size() ; i++){
            ItemInfo info = rearrayList.get(i);
            getModelWriter().modifyItemInDatabase(info, LauncherSettings.Favorites.CONTAINER_DESKTOP, 0,
                    info.cellX, info.cellY, info.spanX, info.spanY);
        }
        bindWorkspace();
    }

    public  ItemInfo findNextCoordinate(ItemInfo item) {
        int xindex = item.cellX;
        int yindex = item.cellY ;
        CellLayout cl = mWorkspace.getScreenWithId(item.screenId);
        InvariantDeviceProfile idp = LauncherAppState.getIDP(Launcher.this);

        if (cl != null && cl.isOccupied(xindex, yindex)) {
            if(yindex >= idp.numRows ){
                yindex = 0;
                xindex++;
            }else{
                yindex++;
            }
            item.cellX = xindex;
            item.cellY = yindex;
            return findNextCoordinate(item);
        }else{
            return item ;
        }
    }
    /**
     * Only for use in tests, this API is only visible for LauncherQuickstep.
     */
    @VisibleForTesting
    public boolean isOnBackInvokedCallbackEnabled() {
        return false;
    }

    @Subscribe
    public void onMessageEvent(MessageEvent event) {
        String method = event.getMethod();
        String message = event.getMessage() ;
        Log.d(TAG," onMessageEvent message "+message + ",method "+method);

        if(FileUtils.REMOVE_APP.equals(method)){
            //如果是卸载则删除所有
            if(FileUtils.isOpenAppFusion()){
               List<Map<String, Object>> result = listDeskTopLinux.stream()
                .filter(map -> map.get("Path").toString().contains(message))
                .collect(Collectors.toList());
                result.forEach(
                    map ->{
                        String fileName = map.get("FileName").toString();
                        gotoDocApp(FileUtils.DELETE_FILE,FileUtils.PATH_ID_DESKTOP+""+fileName);
                    }
                );
                SPUtils.putUserInfo(Launcher.this,message, "");
            }else{
                String fileName = message + "_fde.desktop";
                DbUtils.deleteTitleFromDatabase(getModel().getModelDbController(),fileName);
                gotoDocApp(FileUtils.DELETE_FILE,FileUtils.PATH_ID_TEMP+""+fileName);
                bindForceWorkspace();
            }

            //
        // }else if("requestFocus".equals(method)){
        //     mOverviewPanel.requestFocus();
        }else if(FileUtils.RELOAD_APP.equals(method)){
            // FDE fork: single-item refresh for the android app icon that was just committed to
            // the desktop (title = "<packageName>_fde.desktop") instead of re-scanning every
            // linux/android app icon.
            addShortCutInternal(message, false);
        }else if(FileUtils.REFRESH_APP.equals(method)){
            refresh();
        }else if(FileUtils.INSERT_APP.equals(method)){
            //if app_fusion close
            String packageName = message.split("###")[0];
            addShortCut(packageName);
        }else{
            gotoDocApp(method,message);
        }
    }

    private void initFde(){
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override
                public void run() {
                   if("0".equals(FileUtils.getSystemProperty(FileUtils.FDE_INIT_DONE, "0"))){
                        String packageName = getString(R.string.download_package_name);
                        boolean isAppInstalled  = FileUtils.isAppInstalled(Launcher.this,packageName);
                        if(isAppInstalled){
                            FileUtils.createAllAndroidIconToLinux(Launcher.this,packageName);
                            FileUtils.createLinuxDesktopFile(Launcher.this,getString(R.string.download_name),packageName);
                            if(FileUtils.isOpenAppFusion()){

                            }else{
                                addShortCut(packageName);
                            }
                           
                        }
                        FileUtils.setSystemProperty(FileUtils.FDE_INIT_DONE, "1");
                    }
                }
            }, ON_ACTIVITY_RESULT_ANIMATION_DELAY * 20);

    }

    private void addShortCut(String packageName ){
        addShortCutInternal(packageName, true);
    }

    /**
     * Adds a single android app shortcut (file "<packageName>_fde.desktop") to the desktop without
     * a full workspace rebuild.
     *
     * @param packageName the android package to add.
     * @param refreshAfter if true, triggers a single-item refresh after inserting; if false the
     *                     caller handles the refresh.
     */
    private void addShortCutInternal(String packageName, boolean refreshAfter){
        new Thread(new Runnable() {
                @Override
                public void run() {
                    String fileName = packageName + "_fde.desktop";
                    Log.d(TAG," addShortCut fileName "+fileName);
                    List<Map<String,Object>> list = DbUtils.queryItemsFromDatabase(getModel().getModelDbController(),fileName);
                    if(list != null){
                        return ;
                    }
                    List<Point> listIdle = FileUtils.getAllIdlePoints(Launcher.this,getModel().getModelDbController());
                    WorkspaceItemInfo info = new WorkspaceItemInfo();
                    info.title = fileName;
                    info.container = -100;
                    info.screenId = 0;
                    Intent intent = new Intent();
                    intent.putExtra("App", fileName);
                    intent.putExtra("Path", "");
                    intent.putExtra("packageName", packageName);
                    intent.setPackage(getPackageName());
                    info.intent = intent;
                    info.mComponentName = new ComponentName(packageName,packageName+".MainActivity");
                    info.appWidgetProvider = packageName;
                    info.itemType = LauncherSettings.Favorites.ITEM_TYPE_ANDROID_APP;
                    info.cellY = listIdle.get(0).y;
                    info.cellX = listIdle.get(0).x;
                    // Ensure getDesktopMap() can immediately resolve this app's display label so
                    // the icon shows the app name (not the <pkg>_fde.desktop file name) right away.
                    ensureDesktopAppEntry(packageName, resolveAndroidAppName(packageName));
                    insertOrUpdateFavorites(info);
                    if (refreshAfter) {
                        EventBus.getDefault().post(new MessageEvent(FileUtils.REFRESH_APP, packageName));
                    } else {
                        // Single item refresh instead of the full refresh() re-scan.
                        getModel().forceReloadByTitle(fileName);
                    }
                }
            }).start();
    }

    /** Resolves the installed app display label for [packageName], falling back to the package name. */
    private String resolveAndroidAppName(String packageName) {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo appInfo = pm.getApplicationInfo(packageName, 0);
            CharSequence label = pm.getApplicationLabel(appInfo);
            return TextUtils.isEmpty(label) ? packageName : label.toString();
        } catch (Exception e) {
            return packageName;
        }
    }
}
