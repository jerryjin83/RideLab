# CyclingClaw → RideLab 集成

CyclingClaw 是 RideLab **唯一允许联网的目标**。登录 CyclingClaw 后，RideLab 会
把 CyclingClaw 的 FTP 和体重同步到本机设置，并可以列出账号下的骑行课程和路书，
把选中的课程以 `.zwo` 导入本地课程库、把选中的路书导入模拟路段；也可以把已完成的
RideLab 骑行经 CyclingClaw 上传到 Strava。模拟路段还可选择显示 Google Street View 实景（单独开关、经 CyclingClaw
代理；见 [STREETVIEW.md](STREETVIEW.md)）。蓝牙、录制、历史、课程库等本地功能仍然
完全离线可用；不需要登录也能使用这些本地功能。

当前版本已经移除了原来的 AI 服务商配置、连接测试和只读 AI 分析（包括它们对应
的网络代码、界面、资源和测试）。现在没有任意 API 地址、API Key 或其他云服务入口。

## RideLab 访问权限

CyclingClaw 管理员可在 adminweb 的用户 Preferences 中开启 **RideLab Access**（`can_use_ridelab`）。没有该权限时：

- `POST /api/auth/native-login` 返回 403，并提示联系管理员开启 RideLab 访问；
- 即使已有 Bearer token，下一次使用任一 CyclingClaw API 也会返回 403；
- 普通网页版本使用 Cookie 会话，不受该权限影响。

因此管理员撤销权限后 RideLab 的实际调用立即失效；重新登录也只会在权限恢复后成功。

## 使用流程

1. 在 RideLab 底部打开 **CyclingClaw** 标签。
2. 填写服务器地址（默认 `https://cyclingclaw.icu`，也可填自建地址）、用户名和
   密码，点击「登录」。
3. RideLab 调用 `POST /api/auth/native-login`。成功后保存服务器地址、用户名和
   Bearer token（加密、不参与备份）；**密码只在本次登录请求中发送，不落盘**。
4. 登录成功后 RideLab 调用 `GET /api/me/profile`，把 `ftp` 和 `weight_kg` 写入 RideLab
   已有的 FTP / 体重设置（FTP 有效范围 50–500 W，体重 20–300 kg；空值或超出范围的
   字段不会覆盖本机原值）。设置页和首页的 FTP / 体重随后刷新。
5. 登录后的页面用两个 Tab 分别承载两类导入：**训练课程** 和 **路书**；内容互不混入。
   登录后自动加载 `GET /api/me/training-events`（只展示骑行台训练课程）和
   `GET /api/routes`（路书）。
6. 课程 Tab 点「导入」：RideLab 调用
   `GET /api/me/training-events/{event_id}/workout.zwo`，把响应字节交给现有的
   `WorkoutRepository.importZwo()`；校验通过后课程出现在本地课程库中。
7. 路书 Tab 的「导入」下载完整轨迹并保存到本地，成功提示后留在当前页；已导入路书在
   「首页 → 模拟路段」中查看、预览和开始。路书导入入口已从模拟路段页移到 CyclingClaw。
8. 已连接卡片上的「同步个人资料」可随时重新拉取 FTP / 体重；每个 Tab 的「刷新课程」
   /「刷新路书」只重新拉取对应列表；「退出登录」会清除本机 token 并清空两类列表。
   返回 401 时同样会清除 token，并提示重新登录。

这次直接导入和之前实现的文件导入可以并存：CyclingClaw 网页仍可「导出 .zwo」，
Android 通过系统分享/打开交给 RideLab；RideLab 的「导入 .zwo」文件选择器也仍可用。
文件路径完全不依赖账号和网络。

### 课程库来源与删除

- `WorkoutSource.CYCLINGCLAW` 区分 CyclingClaw 导入与本地 `.zwo` 导入；文件 ID 的
  `cyclingclaw_` 前缀让来源在应用重启后仍然保持（无需 Room 迁移）。
- 课程库筛选条：**全部 / 内置 / 已导入 / CyclingClaw**。「已导入」包含所有非内置
  来源；「CyclingClaw」只显示来自 CyclingClaw 的课程。
- 内置课程不可删除；所有非内置课程（本地 `.zwo` 导入和 CyclingClaw 导入）都可
  从详情页删除，或在课程列表向左滑动 → 确认后删除。删除只移除本地文件，不会删除
  CyclingClaw 服务器上的课程。
- 只有来源为 CyclingClaw 的课程显示 CyclingClaw 来源徽标；普通 `.zwo` 仍显示
  Zwift `.zwo` 徽标。

### 课程日历与今日训练

- 首页新增 **CyclingClaw 课程日历**入口；卡片同时列出今天未完成的课程（名称、时长）
  和剩余数量。已登录时打开首页、课程日历或回到首页会重新拉取
  `GET /api/me/training-events`，同步完成状态；没有后台轮询。
- 日历中「同步课程」重新拉取服务器列表；「删除」需确认，调用
  `DELETE /api/me/training-events/{id}`。删除的是 CyclingClaw 日历事件，不会影响
  已经导入本地的常驻课程或历史骑行。
- 日历页按「今天 → 最近未来 → 最近过去」排列，每张课程卡片按需读取
  `workout.zwo` 并按结构化步骤绘制强度图（与训练课程库相同的 `WorkoutProfileBar`）；
  图表只在卡片进入可见区域时下载并缓存，不会把日历课程存入常驻课程库。同步或
  删除后会清空对应预览缓存。**只有日期为今天、未完成且有结构化步骤的课程**显示
  「开始今天课程」；过去的显示「已过期」，未来的显示「未到日期」，已完成/无步骤的
  不能开始。点击开始会下载课程 `.zwo`，只保存在临时内存中并在
  `RideSession.calendarEventId` 记录来源；它不会进入课程库，也不会出现在 CyclingClaw
  的常驻课程导入列表。原有 CyclingClaw 标签的「导入」仍是永久课程。
- 骑行结束并成功保存为 `COMPLETED` 后，RideLab 通过
  `PUT /api/me/training-events/{id}` 发送 `{"completed": true}`，随后更新本机列表和
  首页今日未完成清单。中断/失败的骑行不会标记完成。完成状态保存在 CyclingClaw
  `training_events.completed`，后续同步仍会保留。旧版服务端没有该字段时按未完成处理。
- 开骑时仍会记录课程描述（供 Strava description）、结构化训练步骤快照和
  `calendarEventId`。历史列表会把这些骑行标注为「课程训练」，详情页额外显示
  「训练结构」卡片：按计划时长绘制的分段强度图、课程名、步骤数及时间范围。
  递增测试没有固定总时长，只绘制热身和示意性递增段并显示说明。没有结构化快照的
  旧课程记录仍保留文字说明。数据库升级到 v11；历史备份格式 v9 保存这些字段，
  旧备份仍可读取。

## 网络边界

- 地址约定：`https://host[:port][/path]` 或 `http://本机/局域网地址[:port][/path]`；
  地址本身可以是 `.../api`，客户端会正确拼接，不会重复 `/api`。
- 默认只接受 HTTPS。HTTP 只允许 `localhost`、`*.local` 和私有 IPv4
  （10/8、172.16–31/12、192.168/16），并且必须在登录表单里显式勾选
  「允许局域网 HTTP」；勾选状态随账号一起保存。`.local`/localhost 在连接前
  会解析并确认只指向回环/私有地址。
- 不接受带 userinfo、fragment、非法端口；基础地址不能带查询参数。所有请求关闭
  重定向跟随；连接 10 秒、单次读取 30 秒、整次请求 60 秒总期限；JSON 响应上限 2 MiB，ZWO 响应上限
  沿用 `ZwoParser.MAX_BYTES`（512 KiB）。事件 ID 限制为 `[A-Za-z0-9_-]{1,128}`。
- 联网只由用户操作触发：点登录、刷新、导入，或在已登录状态下打开首页/课程日历
  （拉取一次今日课程列表）、打开 CyclingClaw 标签（拉取一次课程和路书列表）；
  模拟路段街景还需要用户预先开启「显示街景」并在骑行页前台骑行。没有后台轮询或
  后台同步；冷启动后若已保存登录态，进入首页会刷新一次今日课程列表。
  已发起的请求由 Activity 作用域的 ViewModel 管理；Activity 重建不会重放登录。
- **唯一显式例外：智能 ERG 调整。** 用户必须在自由骑行开始前主动开启；仅在
  ACTIVE 阶段由 `RideRecordingService` 每 60 秒请求一次
  `POST /api/me/smart-erg/adjust`（不看屏幕也继续，暂停/关闭/结束立即停止）。
  模拟路段和课程训练永不调用。心率锁定完全在本地，不联网。
- 错误映射：401 → 重新登录；403/429 → 登录/请求受限；422 等拒绝响应的服务端
  `detail` 会直接展示；网络、超时、响应过大、非法地址等各有本地化提示。

关键实现：

- `cyclingclaw/CyclingClawEndpointPolicy.kt`：默认地址、URL 校验和私有地址规则。
- `cyclingclaw/CyclingClawClient.kt`：`HttpURLConnection` + `kotlinx.coroutines`，
  无第三方网络依赖。
- `data/repository/CyclingClawAccountStore.kt`：AndroidKeyStore AES-GCM 加密，
  `noBackupFilesDir/cyclingclaw-account.bin`，保存 server URL、username、token、
  allowLocalHttp；不存密码。
- `ui/cyclingclaw/CyclingClawViewModel.kt`、`CyclingClawScreen.kt`：账号状态、课程
  列表、导入动作和 Compose 渲染；CyclingClaw 页面接收 `SimulatedRouteViewModel` 的
  路书状态，以「训练课程 / 路书」两个 Tab 渲染两类导入。
- `server/routes/streetview_routes.py`：受认证的 Google Street View 图片代理
  （`GET /api/me/streetview/image`）；`GOOGLE_STREETVIEW_API_KEY` 配在服务端。
  图片不可缓存，只返回 pano ID/覆盖元数据；详见 [STREETVIEW.md](STREETVIEW.md)。
- `AppShell` 的 CyclingClaw 顶层标签由 MainActivity 注入；原 AI 顶层标签和入口
  已移除。

## CyclingClaw 接口

### 原生登录

```
POST /api/auth/native-login
{"username": "...", "password": "..."}
→ 200 {"access_token": "<JWT>", "token_type": "bearer", "user": {...}}
```

与网页登录 `POST /api/login` 共用同一套账号检查（密码、邮箱验证、登录速率限制）。
网页登录仍然只设置 HttpOnly Cookie，响应体不返回 token。原生登录不清/不设置
Cookie，只返回 Bearer token；JWT 有效期仍为 7 天，过期后由 401 提示重新登录。

### 个人资料

```
GET /api/me/profile  (Authorization: Bearer <token>)
→ 200 {"name": "...", "ftp": 245, "weight_kg": 68.4, "max_heart_rate": 190, ...}
```

RideLab 只读取 `ftp`（整数 W）和 `weight_kg`（kg），写入本机 FTP / 体重设置。其他
字段（姓名、最大心率、目标、健康备注等）RideLab 没有对应模型，不会保存或显示。
登录成功会同步一次；之后只有用户点「同步个人资料」才会再次请求，恢复登录状态或
打开标签页不会自动覆盖本机手动设置。

### 自由骑行智能 ERG（CyclingClaw）

自由骑行开始前可勾选“智能调整”，并选择本次训练意图（恢复 / 耐力 / 节奏 / 阈值）。
第一分钟只采集基线；之后每 60 秒向 `POST /api/me/smart-erg/adjust` 发送最近一分钟的
**聚合数据**：12 个 5 秒桶（训练台功率、踏频、心率）及趋势统计、当前 ERG 目标/范围、
意图、FTP、最大心率（如有）和最近至多 3 次建议摘要。不发送 GPS、原始逐秒流或聊天。
返回 `action`、`target_w`、`intent_state`、`confidence`、`reason`，客户端再次校验区间、
步进和骑行台设置后才下发目标；失败/超时/越界均保持当前目标，连续失败自动暂停。

这是“用户发起并明确开启”的周期性例外，不是后台同步。**心率锁定**与之互斥，纯本地
约 15 秒周期，不调用 CyclingClaw，不产生 token。只对模拟路段和课程训练不开放。
详见 [`SMART_ERG.md`](SMART_ERG.md)。

### 课程列表与导出

```
GET /api/me/training-events  (Authorization: Bearer <token>)
→ 200 {"events": [{id, date, time, name, description, type, duration_min, tss, ...}]}

GET /api/me/training-events/{event_id}/workout.zwo  (Authorization: Bearer <token>)
→ 200 application/xml，Content-Disposition 附件
→ 422 {"detail": "课程描述没有可识别的训练时长；..."} 等
```

CyclingClaw 课程类型现在包括：`Ride`（路骑）、`IndoorRide`（骑行台训练）、
`Strength`（力量训练）、`Stretch`（拉伸）、`Run`、`Rest`、`Other`。RideLab 的
课程列表和课程日历只显示 `IndoorRide`（兼容 `VirtualRide`）——路骑、力量训练、
拉伸、跑步和休息不会进入 RideLab，也不能在 RideLab 启动。旧的 `Ride` 事件按
路骑处理；如要在 RideLab 使用，请在 CyclingClaw 将其类型改为「骑行台训练」。
列表按日期倒序（新的在前），同一天按时间倒序；服务端原本按升序返回，客户端在
去重后排序。没有步骤描述的事件会显示「无结构化步骤」并禁用导入。失败时
服务端 `detail` 用于向用户解释原因。

### 上传已完成的骑行到 Strava（经 CyclingClaw）

RideLab 不直接连 Strava，也不接触 Strava token：上传由已登录的 CyclingClaw 服务器
转发，保持「RideLab 只连接 CyclingClaw」的边界。

1. 在 CyclingClaw 网页设置中连接 Strava。OAuth scope 现在是
   `read,activity:write`（上传活动 + 读取模拟路段赛段）；**以前连接过的账号需要
   重新连接一次** 才能获得 `read` 赛段读取权限。
2. 在 RideLab 的「骑行历史 → 某条已完成骑行」点「上传到 Strava」。仅 `COMPLETED`
   且有采样的骑行会显示/执行上传。按钮上方的「虚拟骑行」开关默认开启；关闭时该次
   上传按普通 `Ride` 处理，记录数据本身不变。
3. RideLab 在本地生成 TCX 2.0（UTC 时间、`TotalTimeSeconds`、`Trackpoint`）：
   - `HeartRateBpm`、`Cadence` 取自记录样本；
   - 功率优先取外部功率计：`externalPowerWatts` → `externalPowerWatts2` →
     `trainerPowerWatts`（逐样本回退，缺失不补零）；普通分析仍单独使用自己的功率源；
   - 普通骑行：距离只按已记录速度且间隔 1–1.5 秒的区间积分；没有速度数据时省略距离；
   - **模拟路段骑行**：上传时把骑行样本与路书合并。每个 Trackpoint 根据坡度感知的
     虚拟里程从路书插值出 `<Position>` 的经纬度和 `<AltitudeMeters>`；距离改用该
     虚拟里程，TPX `Speed` 改用同一模型的虚拟速度，功率/心率/踏频仍来自记录样本；
   - 速度写入 `ns3:Speed`（m/s），功率写入 `ns3:Watts`，文件根节点声明
     `xmlns:ns3="http://www.garmin.com/xmlschemas/ActivityExtension/v2"`；有外部功率计读数时
     Watts 使用外部数据（第一路优先，其次第二路），不再使用骑行台功率。
   - **课程骑行**：开骑时把课程名称、总时长、每一步的类型/时长/目标功率与 FTP
     百分比（固定递增测试则记录起始功率和每分钟增量）快照到该次骑行。上传时把该
     摘要作为 `description` 发送；自由骑行不发送描述。摘要上限 1000 字符，超出时
     按行截断并标注省略，不影响活动数据。
   - 必须使用显式的 `ns3:` 前缀，并且 TPX 子元素要按 Garmin ActivityExtension
     XSD 的顺序输出：`Speed` → `Watts`。Strava 的 TCX 解析器会忽略默认命名空间
     或顺序错误的 TPX 内容，随后按速度和海拔自行估算功率，导致上传后的功率明显高于
     RideLab 记录值。
4. `POST /api/me/strava/upload`（Bearer 登录）multipart 表单：`file`（TCX，≤20 MiB）、
   `name`、`external_id`（`ridelab-<sessionId>-<startEpochMillis>`）、
   `sport_type=VirtualRide` 或 `sport_type=Ride`（旧客户端缺省仍为 `VirtualRide`），
   课程骑行另有 `description`（纯文本课程摘要，最长 2000 字符；自由骑行省略）。
   服务器以 `data_type=tcx` 和同一个 `sport_type`、`activity_type` 值提交 Strava
   （`sport_type` 是 Strava 当前字段名，同时保留旧的 `activity_type` 兼容字段），
   `trainer=1`，并短暂轮询 Strava 的上传状态。
5. 成功返回 `{"status":"completed","upload_id":..., "activity_id":...}`；仍在处理返回
   `{"status":"processing","upload_id":...}`。未连接 Strava 返回 409，缺少上传权限
   返回 403（提示重新连接 Strava），其余错误带可显示的中文 detail。上传成功后显示
   「已上传到 Strava」并允许用户关闭对话框；是否已上传不落库，重复上传由 Strava
   的重复活动检测兜底。

注意：上传会发送本次骑行的功率、心率、踏频、速度，以及模拟路段时的路书 GPS/海拔
到 Strava（经 CyclingClaw），只在用户点「上传到 Strava」后发生。intervals.icu 上传
使用完全相同的一份合并 TCX。

### 读取 Strava 赛段（模拟路段直播）

RideLab 不直接调用 Strava API。模拟路段把路书简化为最多 20 个查询框，调用
`POST /api/me/strava/segments/explore`（Bearer 登录），body 为
`{"boxes":[[south,west,north,east], ...]}`。CyclingClaw 使用用户已连接的 Strava
token 调用 `GET /segments/explore?activity_type=riding`，按 segment id 去重后返回
`id/name/distance_m/average_grade_pct/.../start_lat/lng/end_lat/lng`。
`Explore Segments` 在 2026-09 后仅对 Extended Access 应用可用；该调用返回 403 时
服务器改为 `GET /segments/starred`（同样需 `read` scope），只保留落在查询框内
的星标赛段，`source` 标为 `starred`。RideLab 再把赛段起终点投影到当前路书；
全部赛段/当前所在赛段/KOM 位置都只在本地计算。未连接 Strava 返回 409，读取权限
不足或需要重新连接返回 403，均带可显示的中文说明；不会暴露 access token。

KOM 对比数据由 `POST /api/me/strava/segments/leaderboards`（body
`{"segment_ids":[...]}`）批量读取；每个 ID 只取榜首
`/segments/{id}/leaderboard?per_page=1` 的 `elapsed_time`、可选
`average_watts` 与 `athlete_name`。服务器不返回也不猜测 KOM 体重；RideLab 的
秒差使用 KOM 总用时按进度的匀速估算，功体比把 KOM 平均功率按骑手自己的体重
折算，界面均明确标注为估算。

### 上传已完成的骑行到 intervals.icu（经 CyclingClaw）

与 Strava 上传一样，RideLab 不直接连 intervals.icu：使用同一个「上传到 Strava」旁
的「上传到 intervals.icu」按钮，TCX 与外部标识经 CyclingClaw 转发到用户在
CyclingClaw 中绑定的 intervals.icu 账号。

- 前置条件：CyclingClaw 已保存 intervals.icu API Key 和 Athlete ID（用户设置的
  `intervals_api_key` / `intervals_athlete_id`）。
- 接口：`POST /api/me/intervals/upload`（Bearer 登录）multipart：`file`（TCX，
  ≤20 MiB）、`name`、`external_id`。服务器使用该用户的 API Key 调
  `POST /api/v1/athlete/{athlete_id}/activities?name=...&external_id=...`。
- intervals.icu 返回 201 表示新建活动（`created=true`，返回 `activity_ids`）；
  200 表示相同文件/活动已存在，RideLab 显示「该活动已存在于 intervals.icu，未重复
  上传」，不记为失败。
- 未绑定 intervals.icu 返回 409；API Key/Athlete ID 无效返回 403 并提示重新绑定；
  文件解析失败、限流或网络错误返回可显示的中文 detail。
- 上传入口仅对 `COMPLETED` 且有样本的骑行显示；发起前需要已登录 CyclingClaw。
  与 Strava 上传相同，不会自动上传，也不写入额外数据库状态；external_id 同样为
  `ridelab-<sessionId>-<startEpochMillis>`。

### 模拟路段路书（CyclingClaw → RideLab）

独立于训练课程的「首页 → 模拟路段」功能通过同一 CyclingClaw 客户端读取路书：

- `GET /api/routes` 列表；`GET /api/routes/{id}` 详细轨迹（`maxBytes` 16 MiB）。
  只有进入路书页或用户点刷新/导入时才会请求。路书仅存 app-private 文件，不写
  数据库。
- 地图使用与 CyclingClaw Web 相同的 Leaflet + OpenStreetMap 资源；瓦片优先经
  `GET /api/me/map/tiles/{z}/{x}/{y}.png`（Bearer 登录）代理；代理未部署时回退到
  同源的 `tile.openstreetmap.org`，受固定主机、超时、大小和 PNG 校验限制。详见
  [SIMULATED_ROUTES.md](SIMULATED_ROUTES.md)。
- 服务端路书、地图瓦片仍只发送到用户自己的 CyclingClaw；本地骑行数据不会自动
  上传。

### 文本语法 → ZWO 映射

CyclingClaw 的 `workout/builder.py` 产出的 intervals.icu 文本是转换输入：

| CyclingClaw description | 生成的 ZWO 元素 | RideLab 模型 |
| --- | --- | --- |
| `- 10m 55%` | `<SteadyState Duration="600" Power="0.55"/>` | `FtpPercent(0.55)` |
| `- 10m ramp 50-70%` | `<Warmup>` / `<Ramp>` / `<Cooldown>`，含 `PowerLow` / `PowerHigh` | `Ramp(0.50, 0.70)` |
| `- 30s 120% 90rpm` | 上例 + `Cadence="90"` | `targetCadence = 90` |
| `3x` + 后续步骤 + 空行/段标题 | 按 `3x` 把整组步骤展开后写入 | 每条展开为独立 `WorkoutStep` |
| `- 10m free` | `<FreeRide Duration="600"/>` | `WorkoutTarget.FreeRide` |
| 段标题（`Warmup`、`Main Set` 等） | 不生成步骤，原文保留在 `<description>` 中 | — |

首个上坡 ramp 写为 `<Warmup>`，最后一个下坡 ramp 写为 `<Cooldown>`，其余为
`<Ramp>`。不生成 `<textevent>`。导出校验与 RideLab `ZwoParser` 的限制一致：
400 步、重复 100 次、12 小时、5–300% FTP、30–160 rpm。

#### 自然语言描述的兜底解析

很多 CyclingClaw 历史课程把课时写成教练口吻的文字，例如
`热身10min→40min Z2巡航(170-190W)→冷身5min`，并没有 intervals.icu 的 `- 10m 55%`
行。若描述里没有任何 ICU 步骤行，后端会改用保守的自然语言解析（`parse_workout_steps`）：

- 按 `→` 分段，识别每段时长与功率：`170-190W`、`65-75%FTP`、`<65% FTP`、`<165W`；
- `2×8min ... /3min恢复`、`4×5min ...，组间休息3min` 会展开为重复组；
- 热身 / 冷身 / 恢复没有给目标时使用 50% FTP；
- 功率区间取中点（不是 ramp）；`<X% FTP` 取 X−5 个百分点（不低于 5%）；时长区间取较低值；
- 文本没有时长时使用事件的 `moving_time` 或 `duration_min`；仍没有则 422，**不猜时长**；
- 瓦数目标需要 FTP：读取用户已缓存的 CyclingClaw 个人资料 FTP 换算为百分比；没有 FTP
  时返回明确的 422，不会猜测；
- `前10分钟从100W慢慢爬` 这类前缀可生成热身步骤；整段踏频区间取中点并限制 30–160 rpm；
- 明确识别休息日（`休息日` / `完全休息`）与按距离分段（`0-10km 热身 130-160W`）以及
  无目标 / 无时长的描述，返回具体 422 说明，不生成假课程。

自然语言解析只覆盖 CyclingClaw 当前常见的“时长 + 目标”文字写法；它不是任意中文
自由文本的通用解析器。ICU 行里的 `200w` 绝对功率和 `Z2` 区间仍按原规则不支持。

不支持的输入（返回 422）：空描述、休息日、只有距离分段没有时长、没有功率目标或
没有可识别时长、瓦数目标但未设置 FTP、非骑行类型、超过 RideLab 限制等。

## 测试

```bash
# CyclingClaw：原生登录接口 + ZWO 转换/导出 + Strava 上传
.venv/bin/python -m pytest tests/test_server/test_native_login.py tests/test_workout/ tests/test_server/test_strava_upload.py tests/test_server/test_strava_segments.py tests/test_server/test_intervals_upload.py -q

# RideLab：地址策略、HTTP 客户端、账号编解码、课程兼容
ANDROID_HOME=$HOME/Library/Android/sdk bash ./gradlew :app:testDebugUnitTest
```

手工验证：

1. `https://cyclingclaw.icu`（或自建地址）登录 → 课程列表出现；
2. 选一门结构化骑行课程导入 → RideLab 提示成功 → 在课程库可见（步骤、FTP
   百分比、踏频、时长完整）；
3. 故意分享/导入一个非结构化课程 → 显示「未找到可导出的结构化训练步骤」；
4. 错误密码/过期 token → 回到登录表单并提示；
5. 关闭「允许局域网 HTTP」后用 `http://192.168.x.x` → 拦在请求之前。

## 已知边界

- 还没有做「从 CyclingClaw 进入 RideLab」的深链或配对码，入口在 RideLab 内；
- JWT 7 天过期后需要重新输入密码；没有 refresh token；
- 只支持单课程导入，没有批量同步/自动同步；导入后的课程是本地副本，不会反向
  修改 CyclingClaw 的课程或完成状态；
- 个人信息只同步 FTP 和体重（RideLab 现有的两个资料参数）；CyclingClaw 的其他
  资料如最大心率、静息心率、年龄、目标不会进入 RideLab；
- 旧版本安装留下的 `ai-providers.bin` 不会被新版本读取，但也不会自动删除。

安全审查记录见 [CYCLINGCLAW_SECURITY_REVIEW.md](CYCLINGCLAW_SECURITY_REVIEW.md)。
