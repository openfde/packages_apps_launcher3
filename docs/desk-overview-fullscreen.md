# Desk 概览（recents）里"全屏窗口"这条链路的代码地图

> 目的：把"全屏窗口在 recents 里怎么变成顶部条上的一张卡、舞台上的一页、以及窗口画面谁在摆位置"讲清楚，
> 方便自己改。所有行号是当前工作区（未提交改动）的状态，改了会漂，按方法名搜更稳。

---

## 0. 一句话架构

```
系统任务列表 (RecentsModel)                ← 数据源，GroupTask：DesktopTask(每个 desk 一个) / SingleTask(全屏任务)
        │
        ├─ DeskStripModel.build()        ← 变成顶部条模型：desk 卡 + 全屏窗口卡，算 itemKey / recency / label
        │        └─ DeskStripView.submit() → DeskCardView（画卡）
        │        └─ DeskThumbnailLoader   ← 窗口内容快照（TaskThumbnailCache），填入卡里的小图
        │
        └─ RecentsView.applyLoadPlan()   ← 变成轮播页：DesktopTaskView（desk）/ TaskView(SINGLE)（全屏任务）
                 ├─ updateTaskSize()     ← 页面尺寸：desk 页和全屏页都用"舞台矩形"
                 └─ updateFullscreenPagePresentation()
                                          ← 把全屏窗口的 surface(live tile) 变换到舞台里的 75% 内圈
```

关键概念：**舞台（stage）** = 顶部条以下、taskbar 以上的矩形（1920×1080 上是 `201,196 - 1718,994`）。
desk 卡和全屏卡都是"舞台大小、居中"，区别只是 desk 卡里是多个窗口，全屏卡里是一个窗口。

---

## 1. 顶部条：全屏窗口卡

| 文件 | 内容 |
| --- | --- |
| `quickstep/src/com/android/quickstep/views/desk/DeskCardInfo.kt` | `DeskWindow`（taskId/bounds/isMinimized/thumbnail）、`DeskCardInfo`（deskId/number/isPrimary/windows/**fullscreenTaskId**/**label**）。`itemKey` = desk 用 deskId，全屏用 `-taskId`。`withWindowThumbnail()` 更新单张卡里某个窗口的快照。 |
| `quickstep/src/com/android/quickstep/views/desk/DeskStripModel.kt` | `build(taskGroups, displayId, w, h)`：`DesktopTask` → desk 卡（按 deskId 升序，recency = 窗口 lastActiveTime 最大值）；`SingleTask` → 全屏卡（label = task.title，recency = lastActiveTime）。**全屏卡按 recency 插入到第一个更旧的 desk 之前，desk 之间顺序不变**。`tasksOf()` 给出需要抓快照的 task 列表。 |
| `quickstep/src/com/android/quickstep/views/desk/DeskStripView.kt` | 条本身：`submit(items, currentItemKey, canCreateDesk, canRemoveDesks)`、`setRevealProgress()`（跟随概览 content alpha 淡入）、`setTopInset()`、`updateWindowThumbnail()`、`removeWindowLocally()`、`moveWindowLocally()`、`updateExternalWindowDrag()`（拖拽命中）、`findCardAt()`、底部 1px 分隔线（`dispatchDraw`）、`Callback`（onDeskSelected / onFullscreenSelected / onDeskCloseRequested / onCreateDeskRequested / onTaskDroppedOnDesk）。 |
| `quickstep/src/com/android/quickstep/views/desk/DeskCardView.kt` | 单张卡的绘制：desk 卡画多个 mini 窗口（有快照就画快照，没有画白块+标题条），全屏卡画单窗口 + "全屏"徽标（`desk_card_fullscreen_badge`）。选中环、hover、关闭按钮就在这里。 |
| `quickstep/src/com/android/quickstep/views/desk/DeskThumbnailLoader.kt` | 用 `RecentsModel.thumbnailCache.getThumbnailInBackground(task)` 异步取窗口内容快照。 |

RecentsView 侧的接线：

- `getDeskStrip()`（懒解析 `R.id.desk_strip`，同时注册 `DeskStripView.Callback`）
- `buildDeskCardInfos()` ← 调 `DeskStripModel.build()`，并把已加载的快照回填到模型
- `onDeskThumbnailLoaded()` → `mDeskThumbnails`（taskId → Bitmap，**拖拽浮层也用它**）+ `strip.updateWindowThumbnail()`
- `syncDeskStrip()` → `strip.submit(items, getCurrentStripItemKey(), …)`
- `getCurrentStripItemKey()`：当前页是 desk → 返回 deskId；是单任务页 → 返回 `-taskId`
- `updateDeskStripReveal()`：`reveal = isDeskOverviewMode() ? mContentAlpha : 0`，同时驱动 `DeskStripView` 和 `DeskBackdropView` 的显示/隐藏；`reveal==0` 时清 `mRequestedDeskThumbnails` 并 restore 全屏呈现
- 点击回调：`switchToDeskFromStrip(deskId)` / `switchToFullscreenTaskFromStrip(taskId)`（后者只是把轮播 snap 到那页，并记下 `mFullscreenSelectedInStrip`，真正"进入窗口"发生在 `LauncherRecentsView.applyDeskSelectedInOverview()`）

---

## 2. 轮播页：全屏窗口在概览里是哪一页

- `RecentsView.applyLoadPlan()`：遍历 `mLastTaskGroups`（`RecentsViewUtils.sortDesktopTasksToFront()` 先把 desk 排到末尾），倒序 `addView` → 结果是 **desk 页在前（index 0..N-1），全屏任务页在后**。每个全屏任务是普通 `TaskView`（`app:id/task_view_single`）。
- `updateDeskPageVisibility()`：概览静止时只让当前页 VISIBLE（滑动过程中全部可见），所以一次只看到一张卡。
- `isFullscreenOverviewTask(taskView)`：`isDeskOverviewMode() && !(taskView instanceof DesktopTaskView)`（不看 grid 标记）。
- `updateTaskSize()`（RecentsView，约 2403 行）：对每个 TaskView 调 `taskView.updateTaskSize(mLastComputedTaskSize, mLastComputedGridTaskSize)`；**我加的那段**：非 desk 页把 layoutParams 强制成 `mLastComputedTaskSize`（= 舞台大小，和 desk 卡一致），并 `setBorderEnabled(false)` + `setDismissButtonSuppressed(true)`；如果这次改了尺寸就 `post(updateScrollSynchronously)` 让 PagedView 重算滚动偏移把页居中。
- `TaskView` 侧新增的两个开关（`quickstep/src/com/android/quickstep/views/TaskView.kt`）：
  - `dismissButtonSuppressed`：隐藏页面右上角 ×（`setTaskDismissButtonState()` 里提前返回）；
  - `drawsHoverAndFocusBorders`（`TaskView.draw()` 里判断）：`DesktopTaskView` 已覆盖为 false（桌卡无边框）。
- `setTaskBorderEnabled(boolean)`（RecentsView，约 1635 行）：状态切换时统一开关边框的入口。

### 窗口画面本身怎么定位（最容易踩坑的地方）

全屏窗口的画面不是页面里画的，而是 shell 在进入概览时交给 launcher 的 **leash（live tile）**，由 `RemoteTargetGluer.RemoteTargetHandle` 里的 `TaskViewSimulator` 摆位置：

- `RecentsView.mRemoteTargetHandles`：进入概览时由手势/状态机填好（`RemoteTargetGluer.assignTargetsForDesktop()` 给每个 app 建一个 handle）；
- `updateFullscreenPagePresentation()`（RecentsView，约 5727 行）：
  ```java
  RemoteTargetHandle handle = RemoteTargetHandleUtilKt.getRemoteTargetHandle(mRemoteTargetHandles, taskId);
  Matrix transform = new Matrix();
  transform.setRectToRect(new RectF(0,0,displayW,displayH), new RectF(inner), Matrix.ScaleToFit.FILL);
  handle.getTaskViewSimulator().setTaskRectTransform(transform);
  handle.getTaskViewSimulator().apply(handle.getTransformParams());
  ```
  `inner` = `getFullscreenOverviewTaskSize()` = `DeskOverview.getFullscreenTaskSize()`，即舞台 × `desk_fullscreen_task_scale`（默认 0.75）居中 → 1920×1080 上是 `391,296 - 1528,894`。
- 调用点：`applyLoadPlan()` 里一次（desk handles 分配之后）、`onPageEndTransition()` 里一次、`onAttachedToWindow` 初始化里一次（搜 `updateFullscreenPagePresentation();`）。
- **注意**：这条路径依赖"该 task 在 `mRemoteTargetHandles` 里有 handle"。没有 handle 时什么都不做（窗口保持它原来的位置），日志会缺 `updateFullscreenPagePresentation - task …` 这一行。
- desk 页的窗口定位逻辑在 `DesktopTaskView.positionTaskWindows()`（`quickstep/src/com/android/quickstep/views/DesktopTaskView.kt`，搜 `setTaskRectTransform`），是同一套 API，可以对照抄。

---

## 3. 舞台几何（desk 卡 / 全屏卡共同的框）

| 位置 | 代码 |
| --- | --- |
| 舞台矩形怎么算 | `quickstep/src/com/android/quickstep/BaseContainerInterface.java` → `calculateTaskSize()`：desk 模式下直接 `calculateStageTaskSize()`，用 `DeskOverview.getStageTop()` 到 taskbar 上沿，按显示比例 fit 居中，`maxScale=1`（不再用 0.7 的上限）。 |
| 舞台参数 | `quickstep/src/com/android/quickstep/views/desk/DeskOverview.kt`：`ENABLED`（总开关）、`getStatusBarOffset()`、`getStripTop()`、`getStripContentHeight()`、`getStageTop()`、`getFullscreenTaskSize()`。 |
| 尺寸资源 | `quickstep/res/values/dimens.xml`：`desk_strip_card_width/height`、`desk_strip_padding`、`desk_strip_top_margin`、`desk_overview_status_bar_height`、`desk_overview_extra_top_offset`、`desk_stage_top_gap/side_margin/bottom_margin`、`desk_backdrop_blur_radius`、`desk_fullscreen_task_scale`（float）。 |
| 页面 padding | `RecentsView.updateSizeAndPadding()`：`setPadding(left=taskRect.left, top=taskRect.top, right=width-taskRect.right, bottom=height-taskRect.bottom)`。**右边这 202px 就是 padding 区**，磨砂背景/DragLayer 满屏宽时会出现"右侧一条"的色差（见第 5 节）。 |

---

## 4. 磨砂背景（高斯）

- 视图：`quickstep/src/com/android/quickstep/views/desk/DeskBackdropView.kt`
  - `ensureWallpaper()`：`WindowManagerGlobal.mirrorWallpaperSurface(displayId)` 拿壁纸图层 → 后台 `ScreenCaptureInternal.captureLayers(root, bounds, 0.16f)` 抓一张小图 → 放大绘制（=低通，磨砂感）；失败则用 `WallpaperManager.getWallpaperColors()` 三色渐变兜底。
  - `onSizeChanged()`：`setRenderEffect(RenderEffect.createBlurEffect(radius…))`，`radius` 来自 `desk_backdrop_blur_radius`（60dp）；同时生成上深下浅的遮罩渐变（常量 `SCRIM_TOP/MIDDLE/BOTTOM_COLOR`，当前 20%/10%/5%）。
  - `setRevealProgress(p)`：`alpha=p`，`GONE/VISIBLE` 由它控制。
- 摆放位置：`quickstep/res/layout/overview_panel.xml` 的**第一个子 View**（`R.id.desk_backdrop`），inflate 进 `DragLayer`，因此位于 `LauncherRecentsView` 之下、Workspace 之上。
- 显示时机：`RecentsView.updateDeskStripReveal()` → `backdrop.setRevealProgress(reveal)`，`reveal = isDeskOverviewMode() ? mContentAlpha : 0`。
- 懒解析：`RecentsView.getDeskBackdrop()`（`rootView.findViewById(R.id.desk_backdrop)`）。

### 已知问题：右侧那条暗边

- 现象：舞台右边界 `taskRect.right`（1920 屏上是 1718）处有一条硬边界，1718..1920 比左边暗约 13%。
- 事实：`DeskBackdropView` 的 bounds 是 `0,0-1920,1080`（满屏）， `RecentsView` 的 padding 右边是 202px；desk/全屏卡都只覆盖到 1718。
- 结论待定：要么磨砂层应该只画到 1718（我试过在 `updateSizeAndPadding()` 里改 backdrop 的 `layoutParams.width = mLastComputedTaskSize.right`，**已按要求回退，不在了**），要么是另有一层只覆盖 0..1718 的亮色视图；用
  `adb shell dumpsys activity top | grep -E "desk_backdrop|task_view_single|Workspace|Scrim"`
  对比 bounds 能确认。
- 相关代码位置：`RecentsView.updateDeskStripReveal()` / `getDeskBackdrop()` / `updateSizeAndPadding()`、`DeskBackdropView.onDraw()/onSizeChanged()`。

---

## 5. 其它相关链路（同一次改动里加的，供参考）

| 功能 | 入口 | 说明 |
| --- | --- | --- |
| 拖窗口换 desk | `TaskContentView.onTouchEvent()`（`quickstep/src/com/android/quickstep/task/thumbnail/TaskContentView.kt`）→ `RecentsView.startDeskWindowDrag()/updateDeskWindowDrag()/finishDeskWindowDrag()`（约 3764/3824/3849 行）→ `DeskStripView.updateExternalWindowDrag()` → `moveTaskToDeskFromStrip()` → `SystemUiProxy.moveTaskToDeskWithoutActivation()` | 按住窗口即可拖（无长按）；浮层是 `mDeskThumbnails` 里的快照，按屏幕 Y 缩放（`DESK_DRAG_START_SCALE=0.8`→最大 1.0），拖动时源窗口 `INVISIBLE`；落下调 base 的非激活移动接口，1.2s 后 `reloadDeskData()` 校正。 |
| 关窗口同步条 | `RecentsView.dismissTask()` → `DeskStripView.removeWindowLocally()` + 1.2s 后 `reloadDeskData()` | 关窗口不一定改变任务列表 id，所以强制刷新。 |
| 移动后刷新 | `RecentsView.reloadDeskData()` | `invalidateTaskList()` + `getTasks()` + `applyLoadPlan()`。 |
| Ctrl+←/→、Ctrl+H | `RecentsView.handleDeskSwitchShortcut()` / `LauncherRecentsView.dispatchKeyEvent()`（Ctrl+H 关概览）；base: `PhoneWindowManager` + `ITaskSwitchService.isOverviewVisible` | Ctrl+方向键在概览里交给 launcher 切 desk；Ctrl+H 由 PwM 调 `showRecentApps()` 打开、launcher 关闭。 |
| 全屏任务 base 接口（**目前停用**） | `DeskOverview.FULLSCREEN_OVERVIEW_PRESENTATION = false`；launcher `SystemUiProxy.showTaskInOverview()/restoreTaskFromOverview()`；base `IDesktopMode.showTaskInOverview/restoreTaskFromOverview` + `DesktopTasksController`（移动 surface、屏蔽 input） | 这条是"把真实窗口摆到 75%"的 shell 方案，开关关掉后完全不会调用。 |

---

## 6. 我最近几轮改动清单（哪些还生效、哪些已回退/停用）

| 改动 | 位置 | 状态 |
| --- | --- | --- |
| 全屏页尺寸 = 舞台大小 + 无边框 + 无 × + 尺寸变化后 `updateScrollSynchronously` | `RecentsView.updateTaskSize()`；`TaskView.dismissButtonSuppressed` | **生效** |
| 全屏窗口画面变换到 75% 内圈 | `RecentsView.updateFullscreenPagePresentation()` | **生效**（依赖 handle） |
| 全屏卡在顶部条（模型/绘制/点击） | `DeskStripModel`、`DeskCardInfo`、`DeskStripView`、`DeskCardView` | **生效** |
| 磨砂背景（满屏） | `DeskBackdropView` + `overview_panel.xml` | **生效**（右侧色差问题未解决） |
| 磨砂层宽度钳到 `taskRect.right` | `RecentsView.updateBackdropBounds()` | **已回退**（本次） |
| 快照卡片（`mFullscreenPreview` / ImageView） | RecentsView | **已删除** |
| shell 呈现真实窗口（leash/freeform 两版） | base `IDesktopMode` + `DesktopTasksController`；launcher `SystemUiProxy` | **停用**（flag=false，代码保留） |
| 拖动浮层、关闭同步、Ctrl 键、移动窗口接口 | 见第 5 节 | 生效（依赖 base 重编） |

---

## 7. 调试入口速查

- 日志 TAG：`RecentsView`（`updateSizeAndPadding - desk=… fullscreen=…`、`updateFullscreenPagePresentation - task … inner=…`、`updateDeskSwitchShortcut`、`startDeskWindowDrag`）、`SystemUiProxy`（`showTaskInOverview …`）、shell 侧 `ShellDesktopMode`。
- 命令：
  - `adb shell dumpsys activity top | grep -E "LauncherRecentsView|TaskView|task_view_desktop|task_content_view|desk_strip|desk_backdrop"` —— 看页面/卡的真实 bounds；
  - `adb shell dumpsys activity recents | grep -E "Recent #|windowingMode"` —— 看任务是不是"root 全屏任务"；
  - `adb shell dumpsys window windows | grep -E "Window #|desktopclock|launcher3"` —— 看窗口层级/真实 frame。
