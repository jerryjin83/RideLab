# 中断骑行与暂停

## 暂停 / 恢复

骑行中「暂停骑行」会立即：

- 冻结骑行时钟（暂停时长不计入已骑行时间）；
- 追加一个空的功率边界样本，随后采样循环不再写入任何样本；
- 保留 BLE 连接和当前课程/骑行状态，直到用户点「继续骑行」。

暂停期间不会写入重复的时间戳或虚构数据；继续后从暂停前的 elapsed 继续。相关测试见
`RideRecorderTest.pauseExcludesTimeAndAddsNullBoundaryWithoutDuplicatingSession`，
以及真机验证中暂停期间样本计数和 `durationMillis` 均保持不变。

## 进程中断后的恢复

若 App/Service 被系统杀死或被 force-stop，Room 中的 `ACTIVE` 会话不再在服务
启动时自动标记为 `ABORTED`。`RideRecordingService` 读取最新 ACTIVE 会话后：

- 首页显示「上次骑行中断」卡片，包含已记录时长、模拟路段名称和「继续骑行 / 放弃」；
- 无骑行台连接时「继续骑行」禁用并提示先连接骑行台；「放弃」需二次确认；
- 点击「继续骑行」会恢复**同一个 session id**，不新建记录；原样本历史保留；
- 从上次保存的 elapsed 继续计时，中断期间不计入骑行时长；采样时间戳保持单调；
- 模拟路段会重放已有样本来恢复虚拟里程、速度、位置与坡度，地图/KOM/赛段状态继续；
- 设备重连后的心率、功率等新样本追加到同一会话；
- 新开始一次骑行会先放弃旧的 ACTIVE 会话（沿用 `recoverInterrupted`）；「放弃」操作
  同样把 ACTIVE 会话标记为 `ABORTED`，历史中可见。
- 历史列表中 `ACTIVE` 和 `ABORTED` 的「已中断」记录都显示「继续骑行」。后者通过
  `requestResumeHistoryRide(sessionId)` 将同一条记录重新置为 ACTIVE（仅在没有其他
  ACTIVE 会话时），恢复原 session id、样本、时长与模拟路段位置；连接骑行台前按钮
  禁用。若仍有更早的活动中断记录，需先继续或放弃它，避免两个会话争用唯一 activeSlot。

结构性训练课程的控制器状态尚未持久化；恢复后继续记录为普通骑行，不会自动恢复
课程步骤或自动发送目标功率。

## 涉及的数据路径

- `RideDao.activeSession()` 读取 ACTIVE 会话（`activeSlot` 唯一索引保证至多一条）；
- `RideRecorder.resume(session, lastEpoch, monotonicMs)` 以保存的 duration 为基准
  重新挂接同一会话；
- `RideSession.restoreInterrupted(...)` 重建 ACTIVE 状态，并用
  `now - elapsed` 作为 startedAt，使中断时间不进入骑行时钟；
- `onDestroy` 不再异步调用 `recorder.abort()`；只有保存失败或用户放弃才标记 ABORTED。
