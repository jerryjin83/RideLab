# 自由骑行智能 ERG 与心率锁定

适用：**仅自由骑行**。模拟路段不提供 ERG；结构化课程/ramp test 继续由
`WorkoutController` 独占训练台，两者都不显示、不启动、不请求这些辅助。

## 两种互斥模式（开始前选择）

### 智能调整（CyclingClaw）

- 用户选择本次训练意图（恢复 45–55% FTP、耐力 56–75%、节奏 76–87%、阈值 88–102%）。
- 第一分钟只采集基线，之后每 60 秒请求一次 CyclingClaw；每次最多上调/下调
  `clamp(round(FTP×5%), 5, 15) W`，并受意图区间、骑行台范围、总步进限制约束。
- 请求体只包含最近 60 秒的 12 个 5 秒聚合桶、统计、当前 target、意图、FTP/最大
  心率（如有）、范围及最近至多 3 次建议摘要；不含 GPS、原始逐秒流或聊天文本。
- 需要已登录 CyclingClaw。请求由 `RideRecordingService` 发起，Compose 不直接联网。
- 最大心率来自 CyclingClaw 个人资料同步（本地只读缓存）。缺失时不因心率低而上调。
- 每次目标应用后重新等 60 秒；暂停时间不计入窗口；同一时刻最多一个请求。
- 请求超时、429、非法 JSON、越界 target、过期窗口号等一律保持当前目标。连续
  3 个失败窗口或认证失效会暂停智能调整，保留当前 ERG，不结束骑行。

`POST /api/me/smart-erg/adjust` 是专用的一次性接口，不复用 `/api/chat`，不创建
聊天会话或工具调用。详见 CyclingClaw 的 `docs/SMART_ERG.md`。

### 心率锁定（本地）

- 完全在本机运行，不调用 CyclingClaw，不产生 token。
- 开始前设目标心率（60–220 bpm），初始 ERG 目标沿用当前手动目标。
- 每 15 秒评估最近 15 秒有效平均心率；与目标差 ±2 bpm 内保持。超过 +2 bpm 下
  调一档，低于 −2 bpm 上调一档。
- 步进约 3% FTP，限制 5–15 W；两次实际修改至少间隔 30 秒，一分钟累计不超过
  15 W；目标受 `105% FTP`、启动目标及骑行台范围约束。
- 需要有效心率；踏频平均低于 40 rpm 或数据不完整时本轮保持。心率丢失立即保持，
  持续 30 秒暂停本模式；暂停、结束、手动改 ERG、切课程/模拟路段时同样退出。
- 这是训练辅助，不是医疗判断，也不保证锁定在精确 bpm。

## UI 与生命周期

- 只有 `simulatedRoute == null && workout.definition == null` 的自由骑行显示该卡片。
- 只有开始前 `RidePhase.IDLE` 可开启；一个开启时另一个禁用（互斥）。
- 开启后手动 ERG +/- 与手输 target 锁定，关闭后保留当前 target 并恢复手动编辑。
- 任一模式在骑行中可关闭；关闭/结束/切换 workout 或模拟路段时取消调度与请求。
- 暂停期间不请求、不计时；恢复后从新的完整窗口开始。
- 进程重启/恢复中断骑行后辅助不自动恢复，保持原 ERG 目标，需新骑行重新选择。
- 运行态不持久化、不新增 Room 表；已应用的 target 已进入现有 `RideSample`。
  只记忆上次意图和目标心率作为下次默认值。

## 实现归属

- `analytics/ErgAssistPolicy.kt`：纯区间/步进/心率死区规则。
- `analytics/ErgAssistWindow.kt`：60 s / 15 s 窗口聚合（从现有 1–4 Hz 快照，仅内存）。
- `service/ErgAssistController.kt`：服务层状态机、定时、网络和最终校验。
- `service/RideRecordingService.kt`：唯一所有者；处理 start/pause/resume/stop/manual/route/workout。
- `cyclingclaw/CyclingClawClient.kt`：`suggestSmartErgAdjustment`，20 秒总超时、64 KiB 响应上限。
- `ui/screen/ErgAssistControls.kt`：只渲染状态并转发动作，不拥有定时器或 BLE。

## 隐私

开启智能调整后，每 60 秒向用户自己的 CyclingClaw 服务器发送最近一分钟的聚合功率、
踏频、心率及目标/FTP/最大心率等边界。仅用于教练数据分析；停用后不再发送。
心率锁定纯本地。详见 [`USER_DATA_TERMS`](../../CyclingClaw/docs/USER_DATA_TERMS.md)。
