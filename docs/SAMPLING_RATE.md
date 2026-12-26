# 采样频率（1–4 Hz）

骑行记录的采样频率可在 **设置 → 采样记录 → 采样频率** 中选 **1 / 2 / 3 / 4 Hz**。
默认是 **1 Hz**，保持此前行为；设置保存在 `recording_settings` SharedPreferences 的
`sampling_hz`，非法值会退回 1 Hz。

## 记录循环

- `RideRecordingService` 在每一轮循环后读取频率，用 `SamplingRate.nextSampleAt()`
  计算下一个采样点；骑行中修改时从下一轮采样开始生效。
- 频率按有理数槽位排程（3 Hz 不会因为整数 333 ms 周期而漂移）：
  `slot = floor(elapsed_ms × hz / 1000) + 1`，
  `next = start + ceil(slot × 1000 / hz)`。
- 循环只跳过延误的槽位，不补造 catch-up 样本。
- `RideRecorder.sample()` 不再按“每秒一条”拒绝样本，而是只拒绝 `elapsedMillis`
  非递增的重复时间戳。暂停边界、会话 finalize、恢复和虚拟里程逻辑保持不变。
- 采样数据仍由服务直接写 Room；切换频率不改变数据库 schema，也不自动上传任何数据。

## 对分析的影响

- `RideInsights`、`PowerAnalysis` 和虚拟里程都按实际 `dt` 积分，已支持 250–1000 ms
  间隔（仍沿用 1–1500 ms 有效间隔上限）。
- `TrainingAnalytics.normalizedPower()` 仍按每秒聚合为 1 个值（同秒多样本取平均；
  同秒任一样本无效则整秒无效），所以 NP/IF/TSS 的口径仍是一秒一个功率值。
- 实时趋势图刷新仍是 UI 侧独立的 1 Hz；记录样本和文件导出使用上述频率设置。

## 修改文件

- 设置存储：`data/repository/SamplingSettings.kt`；范围/排程：`data/model/SamplingRate.kt`
- 设置 UI：`ui/settings/SettingsContract.kt`、`SettingsDestination.kt`、
  `SamplingSettingsViewModel.kt`
- 服务：`service/RideRecordingService.kt`、`service/RideRecorder.kt`
- 测试：`SamplingRateTest.kt`、`RideRecorderTest.kt`
