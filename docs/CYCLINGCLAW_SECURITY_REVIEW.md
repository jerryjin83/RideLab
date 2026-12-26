# CyclingClaw 集成安全审查

审查范围：RideLab 的 CyclingClaw 登录、课程列表和 `.zwo` 导入，以及 CyclingClaw
对应的 `native-login` 与 ZWO 导出接口。重点检查凭据、网络边界、输入校验和授权。
结论：修复下文列出的问题后，没有发现阻断上线的高危问题；仍有少量已接受的风险。

## 已修复的问题

| 严重度 | 问题 | 修复 |
| --- | --- | --- |
| 高 | 密码通过 `rememberSaveable` 保存，可能写入 Activity saved-state Bundle | 改为普通 `remember`，只在当前组合中保留；登录成功即清空；不存 ViewModel、SharedPreferences 或账号文件 |
| 中 | 只有单次 `readTimeout`，恶意服务器可以每次拖 30 秒、无限发送慢字节 | 增加整个请求的 60 秒总期限，每次读取前把 `readTimeout` 收缩为剩余预算；超时映射为 TIMEOUT |
| 中 | JSON 最大 2 MiB，却在主线程解析 | 列表 JSON 解析移到 `Dispatchers.Default` |
| 中 | 服务器返回重复课程 ID 时 LazyColumn key 冲突可崩溃 | 列表按 id 去重 |
| 低 | `CyclingClawAccount` 的 data-class `toString()` 会包含 token | 覆写 `toString()`，token 永远显示为 `***` |
| 低 | 服务器控制的 token 可含换行，理论上注入请求头 | 登录 token 限定 `[A-Za-z0-9._~+/=-]{1,4096}`，否则按响应错误处理 |
| 加固 | 补充 ZWO XML 的 DOCTYPE/外部实体回归测试 | `ZwoParser` 在测试中拒绝该输入，继续使用原有安全解析配置 |

## 已确认的安全控制

- **凭据**：密码只出现在一次 `POST /api/auth/native-login` JSON 请求中，不写文件、
  不进日志、不进 saved state；退出时清空。存储的 server URL、用户名、token 都在
  `noBackupFilesDir`，使用 AndroidKeyStore 的 AES-256-GCM 加密，AAD 绑定用途版本。
- **授权**：课程列表/导出都要求有效登录；ZWO 导出接口按 `user_id` 校验所属，
  允许管理员；`native-login` 复用网页登录的密码校验、邮箱验证和登录限流。
- **个人资料同步**：只在登录成功后或用户点「同步个人资料」时 GET `/api/me/profile`。
  仅取 `ftp` / `weight_kg`，先按 RideLab 的 50–500 W / 20–300 kg 范围校验；空值、
  非法值不会写入或清空本机数据。不会拉取或展示 CyclingClaw 的健康备注等其他资料。
- **网络边界**：RideLab 只有 `CyclingClawClient` 一个网络调用点。默认 HTTPS；
  HTTP 仅允许 localhost/`.local`/私有 IPv4，且必须显式勾选允许。地址拒绝
  userinfo/fragment/非法端口/基础地址查询参数/`..` 路径；不跟随重定向；请求前
  再次校验最终 URL；`.local` 解析后校验仅指向回环/私有地址。
- **响应约束**：连接/读取/总时长有上限；JSON 2 MiB、ZWO 512 KiB；超出立即失败；
  不重试。课程 ID 和 token 都按白名单字符集校验。
- **导入完整性**：下载的字节不直接落库，必须经过现有 `ZwoParser`（XML 安全配置、
  步骤/时长/功率/踏频上限）和 `WorkoutRepository`。导入文件名由本地仓库生成
  UUID，不使用服务器文件名做路径。
- **导出**：ZWO 文本由 ElementTree 转义；文件名会移除路径/引号/控制字符并对
  `filename*` 做 RFC 5987 URL 编码；响应带 `nosniff`、`private, no-store`。
- **日志**：新增代码没有记录密码、token 或响应体；失败信息中的服务端 `detail`
  截断到 500 字符后作为普通文本显示，不做 HTML/Markdown 渲染。
- **广播/分享**：`ACTION_SEND`/`ACTION_VIEW` 的外部文件仍按不可信输入处理，
  大小与 XML 限制和手动文件选择器共用同一解析入口。

## 仍存在 / 已接受的风险

1. **退出登录只删除本地 token**。CyclingClaw 是无状态 JWT（7 天），没有服务端
   吊销/refresh token；token 泄漏后到期前仍有效。需要更强保证时应在 CyclingClaw
   加 token 版本号或黑名单。
2. **不固定证书，也不自定义信任库**。默认信任系统 CA；用户安装的 CA、系统代理
   可以解密流量。自建服务器请使用可信 HTTPS；HTTP 选项明确提示不加密。
3. **旧版本的 `ai-providers.bin` 不会读取，也不会自动删除**。其中是旧 AI API
   Key 的加密数据。需要完全清理时应卸载应用或手动删除该文件；新版本没有读取它的代码。
4. **用户可以把服务器地址指向任意 HTTPS 主机**，这是自建服务器需求。服务器和
   客户端是同一信任域；恶意服务器可以看到用户主动输入的密码（因此不要连接
   不可信地址）。官方服务器默认填入，但地址仍可编辑。
5. **无离线登录锁定之外的客户端防爆破**。`native-login` 沿用服务端的内存限流
   （按 IP）；部署侧仍应使用 HTTPS、访问日志和持久限流策略。
6. **没有证书固定/Pinning 与生物识别解锁**。token 加密保护静态数据，但设备已
   解锁且应用进程被攻破时，内存中的 token 可被读取；与现有应用威胁模型一致。

## 验证

- RideLab 全量单元测试通过（含新增的超时、token 注入、重复 ID、xxe 测试）。
- `assembleDebug`、`compileDebugAndroidTestKotlin` 通过。
- CyclingClaw `native-login`、ZWO 导出与全量回归通过。

本审查是代码级审查，不等同于渗透测试或真机验证。

## Strava 上传补充审查

- 上传只由 RideLab 骑行历史详情中的「上传到 Strava」按钮触发，且仅限 `COMPLETED`
  骑行。TCX 在本地生成后经已登录的 CyclingClaw 服务器中转；RideLab 从不接触
  Strava token，也不新增直连 Strava 的网络目标。
- CyclingClaw 仅在用户已连接 Strava 时接受上传（`get_strava_token`），转发的
  multipart 文件限制 20 MiB；活动使用 `trainer=1`、`activity_type=Ride`，上传到
  用户自己的 Strava 账号。服务器不记录 TCX 正文或 access token。
- Strava 返回 403/401（例如旧连接没有 `activity:write`）时会提示用户重新连接
  Strava；错误 detail 截断到 300 字后作为纯文本显示。token 刷新仍走原有加密存储
  的 `update_strava_token`。
- 请求仅在用户点上传按钮后发生；上传状态只在 ViewModel 内存中，不落库。重复
  上传依靠 Strava 的重复活动检测；没有本地「已上传」标记。
- 模拟路段的 Strava 赛段读取同样只经 CyclingClaw：RideLab 发送路书派生的查询框，
  服务器使用已连接用户 token 读取公开赛段并去重返回；不返回 token，不读取历史
  活动。`GET /segments/explore` 无 Extended Access 权限时回退到用户 starred
  segments。读取失败时界面提示重新连接/不可用，不伪造赛段。
- 剩余风险：连接 Strava 的授权 scope 为 `read,activity:write`（读取公开赛段、
  上传活动），旧连接必须重新授权；上传的 TCX 包含功率、心率、踏频和速度，属于
  用户主动选择发送到 Strava 的数据。


## intervals.icu 上传补充审查

- 上传入口与 Strava 相同：只在 `COMPLETED` 骑行详情中、用户点「上传到 intervals.icu」
  后触发；TCX 经已登录的 CyclingClaw 服务器转发，RideLab 不接触 intervals.icu 的
  API Key，也不增加第二个网络目标。
- CyclingClaw 用服务端保存的加密 API Key/Athlete ID 调用 intervals.icu，缺失时
  在发请求前返回 409；文件限制 20 MiB；intervals.icu 的 HTTP 错误、限流和认证失败
  分别映射为可显示的错误，不记录 TCX 正文或 API Key。
- 重复上传由 intervals.icu 的 200 响应表示，界面提示已存在；不会把重复当成新活动。
