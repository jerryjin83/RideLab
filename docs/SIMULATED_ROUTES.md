# 模拟路段骑行（CyclingClaw 路书 + OpenStreetMap）

**首页 → 模拟路段** 是独立于训练课程的骑行模式。它从 CyclingClaw 导入路书，在地图上
显示赛段与当前位置；骑行记录、暂停、虚拟里程/速度照常，**不提供 ERG 控制**。
模拟路段会把当前路书坡度发给骑行台做**自动变阻**（FTMS / FE-C 的坡度模拟），
上坡加阻、下坡减阻。

## 用户流程

1. 首页点「模拟路段」，打开路书页；这里只显示内置路书、已导入路书和一个
   「前往 CyclingClaw」的导入入口，不再在这里拉取远端路书。
2. 底部打开 **CyclingClaw**，登录后在「路书」标签中浏览 `GET /api/routes`；「刷新路书」
   重新拉取列表。点「导入」下载 `GET /api/routes/{id}` 的完整轨迹（含 3k–19k 个点），
   保存到 `filesDir/simulated_routes/<sha256(routeId)>.json`。成功后留在当前页并弹出
   成功提示，路书出现在「已导入路书」中；点卡片打开详情/地图预览。
3. 预览页的「开始模拟路段」会调用 `RideRecordingService.requestSimulatedRoute`，
   服务进入 `RideState.simulatedRoute`（id/name/总长），UI 跳到骑行页。
4. 开始前在预览页可调 **车重**（默认 6.5 kg）与 **胎压**（默认 90 psi）；胎压通过
   `Crr = 0.0045 × 90 / P(psi)` 影响滚动阻力，并同时用于虚拟速度与骑行台
   模拟阻力。普通骑行不使用这两个设置。预览页还可开启「显示街景」（默认关闭）：
   骑行时按当前位置显示 Google Street View，需 CyclingClaw 服务器配置 Google key；
   中国大陆内置路段没有 Google 覆盖。详见 [STREETVIEW.md](STREETVIEW.md)。
5. 骑行页顶部显示「赛段地图」：Leaflet 折线 + 当前位置圆点。当前位置由
   `RideState.virtualDistanceMeters` 在路书轨迹上插值得到（含进度、剩余距离、
   当前坡度/海拔）。速度与距离使用已有的惯性模型，并把路书当前**平滑坡度**作为
   重力/滚阻变量：上坡变慢，下坡（包括 0 W）加速。
6. 骑行中该页面不显示 ERG 控件，服务层 `setTargetPower` 也会直接拒绝目标功率；
   `workout` 会被重置，不显示 `WorkoutProgress`。这只影响目标功率，不影响功率/心率/
   踏频记录。
7. 服务在每次采样后按当前虚拟里程计算平滑坡度，经 `FtmsClient.setSimulationGrade`
   发给骑行台。首次会先发 `REQUEST_CONTROL`，随后发模拟参数；坡度每变化至少 0.1%
   （或每 10 秒）重发一次，至少间隔 1 秒，避免高频写入控制点。暂停保持当前阻力；
   结束 / 录音失败会发送 0% 坡度，避免骑行台停在最后一个坡上。

CyclingClaw 页面登录后分为「训练课程」和「路书」两个 Tab；路书 Tab 与课程 Tab 共用同一
份登录态和账号（`GET /api/routes`、`GET /api/routes/{id}`），两者互不混入列表。

需要连接骑行台；有骑行进行中、服务未就绪或正在准备其他训练时「开始模拟路段」
不可用并显示原因。开始流程沿用 Android 13+ 通知权限请求和系统 `REQUEST_NOTIFICATIONS`
结果回调。

## 数据

- `SimulatedRouteSummary/Point/Route/Position`：`data/model/SimulatedRoute.kt`
  - 路书 ID、名称、总距离、累计爬升、难度、爬坡数、最大坡度；
  - 点包含 lat/lng/elevation/grade；
  - 解析后按 GPS 大圆距离重算 `distanceMeters`（API 原本把距离四舍五入到
    0.01 km，直接用会让点位置跳动）。`positionAt(distance)` 用二分查找后线性插值。
- `SimulatedRouteStore`：仅 app-private 文件，SHA-256 文件名，原子写入，最大
  16 MiB/文件、100k 点；导入会覆盖同 ID 的路书。已导入路书在列表中**向左滑动**
  后弹出确认框删除；内置路书不经过该 store，也明确拒绝删除。
- **内置路书**：`assets/routes/*.json` + `BuiltInSimulatedRoutes` 共 11 条，列表
  默认显示「内置 / 不可删除」，不会进入导入路书 store：
  - 台湾西进武岭
  - 国内：北京妙峰山、四川折多山、四川巴朗山、云南白马雪山、陕西秦岭分水岭
  - 国外：Alpe d'Huez、Mont Ventoux、Passo dello Stelvio、Col du Tourmalet、
    Alto de l'Angliru
  - 数据来自 CT Yeh 公路車基地的路书库（[西進武嶺](https://ctyeh.com/routes/wuling-west)
    及对应 `/routes/<slug>` 页面）；逐条的 GPX 链接和下载统计在
    `assets/routes/builtin_sources.txt`，武岭的原始来源记在
    `assets/routes/wuling_west_source.txt`。GPX 只重新计算累计距离、爬升和 100 m
    窗口坡度，不改轨迹点高度。
- 当前活动的路书引用在 `RideState.simulatedRoute`；`activeRoute` 完整对象由
  `SimulatedRouteViewModel` 持有，Activity 重建时通过 `ensureActiveRoute` 从本地
  文件恢复。服务状态是权威；ViewModel 不会另建骑行状态。RideSession.simulatedRouteId、
  路书名称快照 simulatedRouteName 与模拟车重/胎压保存到 Room (schema v6，
  migration 5→6)，用于历史坡度/虚拟里程回放和记录展示。
- 服务和历史回放加载路书统一用 `BuiltInSimulatedRoutes.loadById()`：先找内置路书，
  再找导入的本地文件。否则内置路书在服务里会拿不到海拔，导致没有坡度/虚拟速度。

## 地图与网络

CyclingClaw Web 使用的是 **Leaflet + OpenStreetMap**（`tile.openstreetmap.org`，
`© OpenStreetMap contributors` 署名）。RideLab 用同样的 Leaflet 1.9.4 资源（从
CyclingClaw 的 `node_modules/leaflet/dist` 复制到 `assets/leaflet/`，含 MIT
LICENSE）放在本地 WebView 的 `assets/route_map.html` 中：

- 折线最多发送 2000 个采样点（`routePolylineJson`）；圆点位置使用完整轨迹；
- WebView 的 `shouldInterceptRequest` 只允许 `file://` 本地资源和
  `https://ridelab.invalid/map-tiles/{z}/{x}/{y}.png`，后者由
  `SimulatedRouteViewModel.loadTile` 经 `CyclingClawClient.downloadMapTile` 获取；
  其余网络请求全部返回 403；
- 首选 CyclingClaw 的认证代理 `GET /api/me/map/tiles/{z}/{x}/{y}.png`（Bearer 登录）：
  校验 `0 ≤ z ≤ 19` 和 x/y 范围，响应体上限 512 KiB，只接受 PNG，带专用
  User-Agent、10 秒超时、不跟随重定向，服务器 24 小时内存缓存最多 512 张瓦片；
- **旧后端兜底**：如果代理不可用（当前线上尚未部署时返回 404），RideLab 回退到
  与 CyclingClaw 相同的 `https://tile.openstreetmap.org/{z}/{x}/{y}.png`：固定
  主机、无重定向、5 秒连接 / 12 秒读取、1 MiB 上限、校验 PNG、专用 User-Agent，
  同样不发起其他网络请求。恢复登录/刷新后会重新尝试代理。此兜底在用户明确要求
  修复地图显示后加入，仅用于 OSM 瓦片；
- RideLab 侧再保留最多 512 张瓦片的内存 LRU（同一 Zoom 的瓦片只请求一次）。加载
  失败返回空图块，不抛给 Leaflet；地图署名仍显示。

## 历史记录显示

模拟路段的历史记录会在列表行和详情头卡的日期下方显示「模拟路段 · 路书名」。
新骑行在开始时把路书名称写入 `RideSession.simulatedRouteName` 快照，因此即使之后
删除了导入的路书，记录仍能显示当时匹配的路段；旧记录只有 `simulatedRouteId`
时，历史 ViewModel 会从内置路书和已导入路书中解析名称。完整备份格式 v6 也保存
该快照。

## 上传时合并路书

对仿真完成的骑行，历史页「上传到 Strava」/「上传到 intervals.icu」使用同一个合并
TCX：

- 按历史回放同一套坡度虚拟里程，把每个 Trackpoint 映射到 `route.positionAt()`；
- 写入 `<Position><LatitudeDegrees>/<LongitudeDegrees>` 和 `<AltitudeMeters>`；
- `<DistanceMeters>`（Lap 与 Trackpoint）改用虚拟里程，TPX `<Speed>` 改用虚拟
  速度；功率、心率、踏频仍来自记录样本；
- 普通骑行上传逻辑不变（无 GPS 点、速度积分距离）。
- 模拟路段的上传活动标题会附加 `· 路书名`（最长 60 字符）；普通骑行保持原格式。
- 合并需要骑行开始时的体重快照；缺失时退回普通 TCX（无地图/路书合并）。


## Strava 赛段直播

模拟路段预览/开始时，RideLab 从路书抽样生成多个小查询框，经已登录的 CyclingClaw
调用 `POST /api/me/strava/segments/explore` 读取 Strava 赛段；与某条赛段起点/终点
在路书 150 m 内且方向一致时，将它的起终点投影到虚拟里程。骑行中当前虚拟里程位于
赛段区间时：

- 骑行页顶部显示「赛段开始」、赛段名、KOM（赛段终点）位置、当前位置、剩余距离、
  平均坡度和进度条；
- 同时在 `POST /api/me/strava/segments/leaderboards` 读取每个已匹配赛段的榜首
  leaderboard（KOM）：显示与 KOM 的秒差、当前速度与 KOM 均速的速度差、
  你当前 W/kg 与 KOM 平均功率的功体比差，以及 KOM 均速/均功；
- 秒差 = 你进入赛段后的有效用时 − KOM 总用时 × 当前进度；KOM 总用时没有分段
  数据，因此按 KOM 匀速推进到当前位置估算，正值为落后。速度差 = 当前虚拟速度 −
  KOM 平均速度（赛段距离 / KOM 用时）。KOM 体重不公开，功体比差 = 你当前功率
  （外部功率计优先，其次骑行台）/ 你的体重 − KOM 榜首平均功率 / 你的体重；
  界面会明确标注该等体重折算与匀速估算。
- KOM 用时或功率缺失时对应差值显示 `--`；不会用 0 填补或伪造。
- 地图上额外的金色 KOM 标记与当前位置标记同时显示；离开赛段后 KOM 标记消失。

Strava 授权 scope 现为 `read,activity:write`；旧连接需要重新连接 Strava 才能读取
赛段。Strava 的 Explore Segments 自 2026-09 起需要 Extended Access，服务器会在此
接口 403 时自动改为读取用户的 starred segments，再按路书投影匹配。读取失败会显示
说明，不会伪造赛段或提示。赛段命名/坐标/距离来自 Strava，路线投影与当前位置由
RideLab 计算；不会自动上传活动。

## 自动坡度变阻

- **FTMS**：`Set Indoor Bike Simulation Parameters`（`0x11`）7 字节：
  wind speed = 0（0.001 m/s）、grade（0.01% 有符号）、Crr（0.0001 单位）、
  Cw = round(本次骑行 CdA × ρ / 0.01)。例如老鸟 CdA 0.32 → Cw 39；
  具体数值取本段骑行开始时保存的 `simulationCdaM2`，与虚拟速度使用同一 CdA。
  要求 Target Setting Features bit 13 (`feature[5] & 0x20`) 且是同一套 FTMS
  控制点。
- **FE-C over BLE**：Track Resistance page `0x33`，grade 按 spec 的 **-200% 偏移**
  和 0.01% 单位编码，Crr 以 5×10⁻⁵ 单位编码（0.0045 → 90），并重新计算 ANT XOR
  校验。FE-C 的默认风阻字段没有发送（T3 主要走 FTMS）。
- 开始模拟路段前需要骑行台能力位的 `indoorSimulation`；不支持时预览页的
  开始按钮会禁用并说明原因。模拟骑行页完全不显示 ERG 控件或其文案，只显示
  「坡度自动变阻已开启」等状态。
- **竖屏/普通手机**：骑行中地图以半透明浮层初始显示在页面右上方，不占据正常内容流
  的高度，底层功率、心率等布局不因地图插入而移动；浮层右上角继续显示当前位置
  （路线 km、经纬度）和当前坡度。地图支持双指缩放和拖拽平移；按住地图标题栏拖动
  可移动整个浮层（自动限制在屏幕内，暂停导致底部操作区变化时也会重新夹紧位置）。
  Leaflet 缩放按钮和双指缩放均可用。地图标题栏的窗口 −/+ 或双指捏合会缩放整个悬浮
  窗（0.75–2.5 倍，按屏幕大小和现有高度限制最大值）；缩放、拖动和暂停后都会重新
  限制在可见区域。
- **竖屏结构化课程**：地图位置显示课程进度浮层（课程名、结构条和当前步骤光标、
  当前步骤/总步骤、本步剩余、总时长进度）。整个浮层可单指拖动，双指捏合缩放，
  也可用标题栏 −/+ 按钮缩放；右下/左上不会越出屏幕。课程浮层的拖放状态与地图
  浮层彼此独立。
- **大屏/折叠屏展开/手机横屏**：屏幕可用宽度 ≥ 600dp 或宽度大于高度时，模拟
  骑行与结构化课程都使用**等宽**左右两列（50/50）：左列是骑行状态、功率、心率、
  踏频、虚拟里程/速度、实时曲线等数据；模拟骑行右列是赛段开始/数据差提示、
  Strava 错误提示、可交互的地图（含 Street View 区域）；课程骑行右列是完整
  课程面板（课程结构、当前步骤/下一步、目标功率、本步剩余和已进行时间）。两列
  独立滚动，不互相覆盖。普通自由骑行维持原布局。
- 地图右上角的位置 HUD 只依赖本地路书、虚拟里程和坡度计算，不依赖地图瓦片或
  Strava 网络。断网时即使底图瓦片不显示，浮层与坡度仍会保留。
- 当前骑行位置使用蓝色圆点（白色描边），与橙色路线、金色 KOM 标记区分。
- 目前没有做「未结束但用户停止踩踏后的持续阻力自动维持」等额外控制；没有手动的
  坡度/阻力调节按钮。ERG 仍然被禁用，不能在模拟路段中改成功率目标模式。

## 明确不做

- **不发送 ERG 目标功率**；模拟路段只用坡度模拟参数（不是目标功率）。
- 不支持把功率或 Cadence 当控制目标。
- 不会自动上传骑行数据；只有用户在历史页点 Strava / intervals.icu 上传时，才会把
  合并 TCX 经 CyclingClaw 发出。地图只下载路书和瓦片；实景街景需要用户开启并显式
  请求 CyclingClaw 街景代理（见 STREETVIEW.md）。
- 不提供路线搜索、编辑、导航转向提示；只支持左滑删除**已导入**路书，内置路书
  不可删除。路线操作仍只做「导入—预览—开始」。
- 普通骑行仍按平路估算；模拟路段的坡度物理见 `VIRTUAL_DISTANCE.md`。
- 坡度从海拔 100 m 窗口平滑得到，原始单点 `grade_pct` 不直接用于速度/阻力。

## 模拟设备测试夹具（不暴露在 UI）

设备选择页不再展示 **CYCPLUS T3（模拟）**、**心率带（模拟）** 或任何模拟设备；
debuggable 构建也只显示真实扫描结果。底层模拟状态注入代码保留给单元测试与历史
地址识别，但用户无法从界面选择：

- T3：FTMS、`indoorSimulation=true`、`automaticErg=true`，功率范围 50–1500 W（1 W 步进）；
  每 250 ms 生成功率（约 190±30 W）、踏频、速度；模拟路段会写入 `Simulation grade sent`
  日志，坡度值随虚拟里程变化。它同时支持普通手动 ERG 和结构化课程的自动 ERG 目标推送，
  课程目标按步骤/坡度变化通过 `setTargetPower(WORKOUT)` 下发，不再因 5 W 步进或
  `automaticErg=false` 被拒绝。
- 心率带：约 134 bpm 起，按时间缓慢升高并有起伏；每 250 ms 更新。
- 所有读数都带「模拟」设备名，只用于调试/验收，不伪装成真实传感器。

## 相关文件

- UI：`ui/route/SimulatedRouteScreen.kt`、`SimulatedRouteMap.kt`、
  `SimulatedRouteViewModel.kt`
- 服务：`service/RideRecordingService.kt`（`requestSimulatedRoute`、禁止 ERG）、
  `service/RideSession.kt`（`simulatedRoute`）
- 数据：`data/model/SimulatedRoute.kt`、`data/repository/SimulatedRouteStore.kt`
- CyclingClaw：`server/routes/map_routes.py`、客户端 `downloadMapTile`
- 地图资源：`app/src/main/assets/leaflet/`、`app/src/main/assets/route_map.html`
