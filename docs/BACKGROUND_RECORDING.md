# ColorOS 后台断录修复

## 现象与证据

OPPO / ColorOS 17 上，骑行切到其他应用后小组件/流体云仍能看到功率变化，但数据库出现
一段没有采样的空洞。一次实测（session 32）在 14:46:04.888 到 14:46:27.581 之间缺了
22.693 秒采样；同期系统日志显示：

- `OplusProxyWakeLock ... RideLab:ActiveRide ... to FroceReleaseWakeLock list`
- `BroadcastQueue ... com.isaac.ridelab policy: 2 defer: true`
- `OAppNetControlService Hans update:[10566=true] ... blackList ...`

即 ColorOS 的 `OplusHansManager` 在应用离开前台约 5 秒后冻结该 UID 并强制释放
WakeLock，即使已有 `connectedDevice` 前台服务也不够。应用恢复前台后日志显示
`Hans update:[10566=false]`、WakeLock 恢复，采样也随之恢复，所以这不是采样算术或
Room 写入错误，也不是普通 Android 前台服务生命周期问题。

## 修复

ColorOS 的电池优化白名单（“允许后台运行 / 无限制 / 不优化电池”）可以阻止该冻结。
应用不能静默给自己授权，因此在 OPPO / OnePlus / realme 设备上：

1. `AndroidManifest.xml` 声明 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`。
2. 新增 `BackgroundRecordingProtection`：
   - 用 `PowerManager.isIgnoringBatteryOptimizations(packageName)` 读取状态；
   - `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`（`package:` URI）打开系统授权页；
     失败时回退到电池优化列表 / 应用详情页。
3. 开始进入 `RidePhase.ACTIVE` 且不在白名单时，主界面弹出说明，提供“去允许”；
   用户可“暂不”，但下次开始骑行仍会再次提醒。回到前台（`ON_RESUME`）会重新读取状态。
4. 「设置 → 后台运行保护」显示“已允许 / 未允许”，可随时再次打开系统页面；只在
   OPPO 系设备显示。其他品牌继续依赖系统前台服务和 WakeLock。
5. 状态只在内存中读取，不写入骑行数据；授权本身由系统设置拥有。

## 验证

用 `adb shell cmd deviceidle whitelist +com.isaac.ridelab` 将应用加入电池优化白名单后，
在 app 处于后台且活动骑行进行中按 Home 12 秒，再取数据库：样本数从 614 增至 627，
最大相邻采样间隔仍约 1 秒，无新空洞（修复前约 5 秒会被冻结）。这是系统白名单的
实测；手机上的“流体云显示实时活动”与电池优化白名单是两个独立开关，都需要打开。

仍需注意：强制停止、重启或系统/厂商强杀进程无法被普通应用阻止；白名单也不能
绕过 Android 对后台启动前台服务的限制。`START_NOT_STICKY` 和中断恢复流程保持不变。

实现文件：`ui/shared/BackgroundRecordingProtection.kt`、`ui/screen/AppShell.kt`、
`ui/settings/SettingsDestination.kt`、`AndroidManifest.xml`。
