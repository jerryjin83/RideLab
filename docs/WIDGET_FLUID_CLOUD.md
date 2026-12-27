# 桌面小组件与 OPPO 流体云

## 桌面小组件

`RideLabWidgetProvider` 提供一个 4×2 的只读实时骑行卡片，用户可在 ColorOS 桌面长按 →
卡片/小组件中添加 RideLab。点击卡片任意位置打开 RideLab，不提供从桌面直接开始/结束骑行的动作。

- 自由骑行：实时功率（`trainerPowerWatts`）、虚拟速度、虚拟里程、已用时间和「骑行中」状态。
- 暂停：显示已暂停状态和暂停时的数据/时间。
- 未骑行：显示「开始骑行 / 点击打开 RideLab」。
- **训练课程进行中**：换用紧凑的课程布局。上部完整显示课程名（最多两行）、结构化课表
  轮廓图和当前课程步骤（步骤类型、目标功率、目标踏频、该步骤剩余时间）；下部三列显示
  功率、心率、踏频。缺失读数显示 `--`。自由骑行的速度/里程/时间不在课程布局中重复，
  以保持紧凑。课程内容来自服务持有的 `WorkoutState`，同样每秒随快照更新。
- 课程轮廓图与课程页共享 `workoutProfileBlocks()` 几何：条宽按该步骤时长占比，条高按
  目标强度，沿用功率区间配色；未来步骤变暗，当前步骤中的白色游标按步内进度移动。
  通过 RemoteViews 支持的 `ImageView` + `Bitmap` 上传（不是自定义 View），并按课程/当前
  步骤/进度缓存，避免每秒重建。结构图也支持 Ramp、FreeRide、绝对功率和递增测试。
- **模拟路段进行中**：使用路线专用卡片。上部是路线名的状态头、并排的 **路线地图**
  （北向、按经纬度等比例拟合的路线折线，起终点弱标记）和 **海拔曲线**
  （横轴为路书里程、纵轴为海拔，含面积填充）；两图都用醒目的当前点标记当前虚拟
  里程在路线/海拔上的位置。下部同样只显示功率、心率、踏频三列。地图是离线路线投影，
  不依赖在线街道瓦片；海拔缺失时保留地图并省略海拔曲线。实时位置每移动 25 m 重新
  生成一次位图并缓存，避免每秒整图重画。
- 视图只使用 RemoteViews 支持的 `LinearLayout`、`TextView` 和 `ImageView`。ColorOS 的
  RemoteViews inflater 上 `Space`/`View` 等占位控件曾导致“载入窗口小部件时出现问题”，
  不要换回；课程轮廓图和路线/海拔图都是通过 `setImageViewBitmap` 传入位图。
- 组件状态来自 `RideRecordingService` 当前内存中的 `RideState` + `LiveRideData`，
  不写数据库；`RideWidgetUpdater.publish()` 由前台服务在通知刷新时（最多 1Hz）推送。
  桌面/启动器刷新时 `onUpdate` 读取这一内存快照。服务正常结束时主动推送空闲态。
  如果进程被系统强杀，桌面会保留最后一张 RemoteViews，直到启动器刷新（组件配置了
  系统允许的 30 分钟兜底 `updatePeriodMillis`）或打开 App（`MainActivity.onCreate`
  会调用 `updateAll`，新进程的快照为空并渲染空闲态）。
- 骑行中服务每秒直接调用 `AppWidgetManager.updateAppWidget`；`updatePeriodMillis`
  只是进程异常死亡后的兜底，不是实时刷新来源，也不会在服务正常结束后轮询。

## OPPO 流体云（Android 16 Live Updates）

ColorOS 16 / Android 16 及以上版本把 Android 原生的 Live Updates 映射为「流体云」。
这里不依赖 OPPO 私有 SDK，也不使用推送：它由现有的骑行前台服务通知直接触发。

通知需同时满足：

- Manifest 声明普通权限 `android.permission.POST_PROMOTED_NOTIFICATIONS`。
- `contentTitle`、`setOngoing(true)`、非 `IMPORTANCE_MIN` 的渠道。
- 不使用自定义 `RemoteViews`、不做 group summary、不 `setColorized(true)`。
- `NotificationCompat.Builder.setRequestPromotedOngoing(true)`。
- API 36+ 上使用 `NotificationCompat.ProgressStyle` 富样式，并设置
  `setShortCriticalText`；否则 OPPO 状态栏胶囊不能可靠显示文本。
- `NotificationManager.canPostPromotedNotifications()` 为 true。ColorOS 17 实测即使
  Manifest 已声明 `POST_PROMOTED_NOTIFICATIONS` 且权限为 granted，新安装的 app 仍默认
  关闭这个按应用开关；需要到「设置 → 通知 → RideLab → 流体云显示实时活动」开启
  （`Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS`，附带
  `Settings.EXTRA_APP_PACKAGE`）。关闭时系统不会提升通知，但普通骑行通知仍正常保留。

实现：

- 活动/暂停状态使用 ProgressStyle；有模拟路书时进度条按虚拟里程/路书总里程推进，
  自由骑行使用不定进度条。
- 状态胶囊（`shortCriticalText`）在有功率时显示功率（如 `190 W`），暂停显示「已暂停」。
- 标题/正文展示当前状态和 `功率 · 速度 · 距离`；暂停后保留最后读数。
- `RideRecordingService` 在采样循环中每秒最多刷新一次通知并同步组件；计时器仍由
  系统 Chronometer 走秒，暂停/恢复使用同一条通知 ID。
- 仅骑行/暂停时请求提升；设备保持连接或普通「骑行中」之外的空闲通知不请求流体云。

主要文件：`service/RideRecordingService.kt`、`widget/RideWidgetUpdater.kt`、
`widget/RideLabWidgetProvider.kt`、`res/layout/widget_ridelab.xml`、
`res/xml/ride_lab_widget_info.xml`、`AndroidManifest.xml`。

## 验证要点

1. 安装新版后，在 ColorOS 桌面添加上 RideLab 小组件；空闲态显示「开始骑行」。
2. 连接骑行台后开始骑行，确认桌面组件显示功率、速度、里程、已用时间并持续变化；
   暂停/结束/重新开始时分别出现暂停态/空闲态/活动态。
3. 背景/锁屏继续骑行时，通知栏应保留骑行通知，状态栏/通知中心出现流体云；
   ColorOS「通知设置 → 实时/置顶通知」中 RideLab 应允许。若胶囊未显示，先检查
   `dumpsys notification` 中该通知是否有 `PROMOTED_ONGOING` flag；必要时在
   `RideLab` 的通知设置里开启「流体云显示实时活动」。
4. 训练课程骑行时，确认课程名、结构化课表图/当前步骤光标、当前步骤/目标/剩余时间及
   功率、心率、踏频三列完整显示；课程切换/暂停后一秒内刷新。模拟路段时确认路线地图、
   海拔曲线、当前点标记和底部三列指标显示。
5. 流体云与桌面组件均由同一个前台服务更新；强制停止应用、重启或系统/厂商杀进程后
   活动会结束，不伪造继续记录。
6. ColorOS 的后台冻结不由前台服务/流体云解决：需在电池设置允许 RideLab
   “无限制 / 允许后台运行”。见 [BACKGROUND_RECORDING.md](BACKGROUND_RECORDING.md)。
