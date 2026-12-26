# 虚拟速度与里程（公路车估算）

骑行时 RideLab 根据瞬时功率估算虚拟速度并累计虚拟里程。普通骑行按**平路**
计算；模拟路段骑行会额外使用路书当前位置的**坡度**，上坡减速、下坡滑行加速；同一坡度还会通过 FTMS/FE-C 控制骑行台自动变阻。
模拟路段开始前可设置**车重**、**胎压**和**CdA**（普通骑行不使用这些设置）；历史
详情页会从已保存的样本和设置快照重放同一套计算。

## 模型与假设

气动公路车 **Specialized Tarmac SL9** 参数：

| 参数 | 值 |
| --- | --- |
| 默认整车质量（S-Works，56 码，公开数据） | 6.5 kg，**仅模拟路段可调**（4–25 kg，可设 0.5 kg 步进） |
| 默认 CdA（老鸟 / 典型公路骑姿） | 0.32 m²，**仅模拟路段可选** |
| 旧版本固定 CdA（升级旧骑行时保留） | 0.2227 m² |
| 默认滚动阻力系数 Crr（90 psi 参考） | 0.0045 |
| 胎压 | **仅模拟路段可调**，40–140 psi，5 psi 步进，默认 90 psi |
| 空气密度 | 1.225 kg/m³ |
| 重力加速度 | 9.80665 m/s² |

整车质量来自 BikeRadar 对 2026 Tarmac SL9 的报道。旧版本的 0.2227 m² 是该报道的
厂商标称加权 CdA，更接近低风阻竞赛姿态，不适合作为普通骑行的默认值；现在按骑行
姿势选择 CdA，范围见下。

### CdA 选项

| 下拉选项 | CdA |
| --- | --- |
| 新人 | 0.40 m² |
| 老鸟（默认） | 0.32 m² |
| PRO | 0.25 m² |
| 自定义 | 0.18–0.60 m² 之间自行输入 |

CdA 越小，相同功率下风阻越小、速度越快。自定义值必须是有限数字且在
`0.18..0.60 m²` 内；超出范围或非数字不保存、不参与计算，输入框显示错误提示。
CdA 的选择与自定义值保存在 `simulation_setup`；开始骑行时把当前数值快照到
`RideSession.simulationCdaM2`。旧版本没有该列，迁移 7→8 时旧记录写入 0.2227，
保持历史回放结果不变；新记录默认 0.32。

模拟路段的胎压用简化模型换算滚动阻力：

```
Crr(P) = 0.0045 × 90 / P(psi)     // 开 40–140 psi，90 psi 时仍是 0.0045
```

这是可调的相对估算，不是某条轮胎的滚阻曲线：胎压越低，Crr 越高，相同功率下
速度越慢；胎压越高，Crr 越低。车重、胎压和 CdA 随骑行开始时一起快照到
`RideSession`；普通骑行始终使用 6.5 kg / 0.0045 / 新默认 CdA 0.32，不受模拟
路段设置影响。

令 `θ = atan(gradePct / 100)`（`gradePct > 0` 为上坡，`< 0` 为下坡）：

```
F(v) = Crr(P) · (m_rider + m_bike) · g · cosθ
     + (m_rider + m_bike) · g · sinθ
     + 0.5 · ρ · CdA · v²

d(½ · m_total · v²)/dt = P − F(v) · v
```

- `P` 使用 `trainerPowerWatts`（与 RideLab 现有 NP/TSS 分析采用的功率一致）；
- `m_rider` 使用本次骑行开始时保存的 `RideSession.bodyWeightKg` 快照；`m_bike`、
  `Crr(P)` 和 `CdA` 来自本次模拟路段的 `simulationBikeWeightKg` /
  `simulationTirePressurePsi` / `simulationCdaM2` 快照（缺失、越界时回退默认值）；
- 用上一个样本的功率、当前速度和当前坡度，把 `dt` 分成不超过 0.05 秒的子步按
  动能方程推进速度，距离用两端速度平均乘以 `dt`；
- **上坡**：`m g sinθ` 变成额外阻力；
- **下坡**：`m g sinθ` 变成额外驱动力；即使 **0 W** 也能靠重力滑行加速，
  直到滚阻/风阻平衡或到达骑手制动上限；
- **0 W 滑行**：不再瞬间归零，速度平滑递减；重新有功率后从当前速度逐渐加速；
- **静止下坡**：到达静止时用下坡净力给动能方程一个种子，避免“下坡也不动”；
- **下坡制动上限**：`MAX_DESCENT_SPEED_MPS = 22.22`（约 80 km/h），防止长陡坡
  无休止加速；
- 只使用实际记录的功率和 1–1500 ms 的相邻采样间隔；缺失功率不插值，该间隔
  不推进；
- 暂停边界样本让下一段间隔被跳过，不跨越暂停累计；实时与历史回放规则一致；
- **没有设置体重时不显示/不计算虚拟里程**，界面会提示「设置体重后估算」；
- 坡度为 `null`/0 时就是平路模型。不使用 `externalPowerWatts` /
  `externalPowerWatts2` 混合数值；虚拟距离仍由骑行台功率驱动，外部功率只用于
  单独显示、上传时的 Watts 选择和历史数据差分析。

## 路书坡度

模拟路段使用 `SimulatedRoute.gradePctAt(distanceMeters)`：

- 从路书 `elevation_m` 取当前位置前后各约 50 m（总 100 m 窗口）的插值海拔差，
  再除以窗口距离得到坡度 %；
- 原始单点 `grade_pct` 噪音很大（实测 GPS 可报 45%），不直接拿来做物理；
  海拔缺失时才回退到原始坡度；
- 结果限制在 ±25%，避免残缺 GPS 数据造成非物理速度；
- 实时地图和码表的当前坡度也是同一个平滑值。

## 历史回放

`RideSession.simulatedRouteId` 会保存模拟路段的路书 ID，`simulatedRouteName`
保存路书名称快照（Room migration 5→6），另外 `simulationBikeWeightKg` /
`simulationTirePressurePsi` / `simulationCdaM2` 保存当时的模拟参数（Room
migration 4→5、7→8；7→8 把旧记录固定为旧 CdA 0.2227）。历史详情加载该路书后，
用 `gradePctAt(distance)` 和同一设置快照重放同样的坡度、滚阻和惯性积分，所以
模拟骑行的历史虚拟里程与实时一致。`.ridelab` 备份格式 v6 保存名字快照、CdA
快照和第二路外部功率计样本；v1–v5 旧备份仍可读取（CdA 回填为旧默认 0.2227）。

实时状态由 `RideRecordingService` 拥有（`RideState.virtualDistanceMeters` 与
`RideState.virtualSpeedKph`）。`RideInsights.virtualDistanceKm` 由同一份
`VirtualDistanceCalculator` / `VirtualDistanceTracker` 计算。Overlay HUD 未
新增虚拟里程/速度。

## 局限

无风、无温度/海拔修正；忽略骑行台飞轮/车轮转动惯量、弯道、传动损耗；CdA 只按
预设/自定义数值输入，不自动测量车手姿态；平滑窗口会抹掉很短的小坡。胎压模型只是
反比近似，不考虑轮胎宽度、路面粗糙度、温度或胎压过低的迟滞效应；车重也仅改变
总质量。FTMS 会把快照 CdA 换算为风阻 Cw 下发给骑行台；FE-C 路径的 Track
Resistance page 只发送 grade/Crr，不发送风阻（T3 主要走 FTMS）。数值只用于比较室内训练量，不是
实际路线时间预测。下坡 80 km/h 是安全上限，不是物理极限。

模拟设置保存在 `simulation_setup` SharedPreferences（`SimulationSetupSettings`），
车重、胎压和 CdA 仅在开始模拟路段时快照进会话；Room 迁移 v4→v5 添加车重/胎压，
v7→v8 添加 CdA。

## 主要文件

- `app/src/main/java/com/isaac/ridelab/analytics/VirtualDistance.kt`
- `app/src/main/java/com/isaac/ridelab/data/model/SimulatedRoute.kt`（坡度口径）
- `RideState.virtualDistanceMeters`：`service/RideSession.kt`
- 采样累加：`service/RideRecordingService.kt`
- 历史回放：`analytics/RideInsights.kt`
- 实时卡片：`ui/screen/RideScreen.kt`；历史详情：`ui/screen/HistoryScreen.kt`
- 测试：`app/src/test/java/com/isaac/ridelab/analytics/VirtualDistanceTest.kt`
