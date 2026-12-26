# 模拟路段实景街景（Google Street View）

模拟路段骑行时可显示一张**朝向前进方向**的 Google Street View 静态图。位置来自虚拟里程，
不会读取手机 GPS。功能是 opt-in：路书详情的「模拟骑行参数」卡里「显示街景」默认关闭。

## 前置条件与覆盖

- CyclingClaw 服务器配置 `GOOGLE_STREETVIEW_API_KEY`（Street View Static API，启用计费）。
  key 只存在服务器，不在 APK、日志或客户端请求里。
- 手机仍然只连接 CyclingClaw；由 CyclingClaw 服务端访问 Google。
- Google 街景覆盖台湾和欧洲大多数爬坡；**中国大陆基本没有 Google 街景**。妙峰山、折多山、
  巴朗山、白马雪山、秦岭等会显示「当前路段没有可用街景」，不影响骑行。
- 没有配置 key 时显示「CyclingClaw 尚未配置街景服务」，不会请求 Google。

## 服务端接口

`GET /api/me/streetview/image?lat=&lng=&heading=&fov=&pano=`

- 需要 CyclingClaw Bearer 登录（`get_current_user`）。
- `lat` -90..90、`lng` -180..180、`heading` 0..360、`fov` 50..100；固定 640×360。
- 没有 `pano` 时先查 Google Street View metadata（半径 50 m、outdoor）。`ZERO_RESULTS` → 404
  `X-StreetView-Reason: no-coverage`；拿到 `pano_id` 后再取图。
- 可传客户端缓存的 `pano` 跳过 metadata。已失效的 pano 返回 404
  `X-StreetView-Reason: stale-pano`，客户端清除缓存并按 lat/lng 重试一次。
- 成功响应 `image/jpeg`，头包括 `X-StreetView-Pano`、`X-StreetView-Provider`、
  `X-StreetView-Attribution`。响应 `Cache-Control: private, no-store`。
- 无 key → 503 `not-configured`；上游限流 → 429；网络/异常响应 → 502。
- 不缓存图片：不写磁盘、不写长期服务端缓存；只在本响应中读取。
- 测试：`tests/test_server/test_streetview_routes.py`（httpx mock，不访问 Google）。

## 缓存边界（Google 条款）

[Google Street View Static API 政策](https://developers.google.com/maps/documentation/streetview/policies?hl=en)
禁止预取、索引、存储或缓存街景图片；**panorama ID** 是可长期保存的例外。因此：

- 图片只在当前内存显示；退出骑行/关闭开关即丢弃；不提供离线街景。
- App 仅持久化**元数据**：`filesDir/streetview_metadata/<sha256(routeId)>.json`，每 100 m
  一个距离桶，保存 `panoId`、`hasCoverage`、查询时间；30 天后过期。没有图片字节。
- 同一路书再骑时可复用 panoId 跳过 metadata，但取图仍是一次新的 Google 请求；没有覆盖的
  距离桶会直接显示无覆盖并退避 400 m。
- 如果希望图片本身可以持久缓存/离线，需要 Mapillary、KartaView 等开放许可来源（当前未接入）。

## Android 流程

- `SimulationSetupSettings.streetViewEnabled` 默认 false。
- `RideScreen`（经 AppShell）只有在 `RidePhase.ACTIVE`、页面在前台 STARTED、路书为当前
  模拟路段且开关开启时才请求。暂停不请求；离开骑行页、结束、关闭开关时清除在途请求和缓存图片。
- 每 100 m 或方向变化约 45° 才重新请求，最小间隔 8 秒；4 Hz 采样不会变成 4 Hz 网络请求。
- 朝向由 `SimulatedRoute.bearingDegreesAt(distance)` 计算：当前点到前方约 30 m 的路线点；
  终点用最后一段的方向。
- `StreetViewRequestGate` 是纯逻辑，单元测试覆盖距离/方向桶、8 秒门控、无覆盖 400 m 退避。
- `StreetViewPanel` 显示：加载中、有图（640×360，后台 BitmapFactory 解码）、无覆盖、未配置、
  未登录、暂时不可用。新文案在 7 个 locale 中齐全。
- 客户端 API 结果：`CyclingClawStreetViewResult.Success / NoCoverage / StalePano /
  NotConfigured / Failure`。

## 隐私与网络

- 请求坐标是路书的虚拟位置（不是真实 GPS）；按 100 m 桶发送。
- 不保存真实位置轨迹；不上报给其他服务。
- Phone 仍只访问 CyclingClaw；CyclingClaw 服务器访问 Google 的 Street View 端点，仅此一个
  新的服务端出站目标。`GOOGLE_STREETVIEW_API_KEY` 不提交仓库。
