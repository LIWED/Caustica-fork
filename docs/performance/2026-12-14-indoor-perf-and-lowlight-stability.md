# 2026-12-13 ~ 2026-12-14 光照稳定性、室内性能瓶颈定位（P0-1 / P0-2）与 SHaRC + 可见性阴影裁剪优化（P1-A / P1-B）报告

> **工作树与分支**：`F:\mygit\test\Caustica_n\Caustica-dh-rt-perf`（`codex/mc26.3-dh-perf-opt`，基线提交 `8df20bd`）  
> **硬件与配置**：RTX 4060 Laptop 8 GiB，`2560×1411` 显示 / `1485×818` 渲染（DLSS-RR Quality=1），`max-bounces = 8`，`spp = 1`，`ris-candidates = 8`，`distant-horizons = false`，城市存档（`lights ≈ 45,200–48,600`）。

---

## 1. 前置基线：DLSS 4.5 升级、光源稳定性修复与 Reflex 接入（2026-12-13）

1. **DLSS 4.5 RR 混合打包与 FG 恢复**：
   - 升级 `nvngx_dlssd.dll` 至 `310.9.16.0`（`48,343,664 B`）；因 `nvngx_dlssg.dll` `310.9.16.0` 在当前接入路径下导致帧生成失效（帧率无提升、输入延迟升高且轻微撕裂），在 [build.gradle](../../build.gradle) 引入 `DLSSG_SDK` 混合打包策略，保留已验证顺滑的 `nvngx_dlssg.dll` `310.7.0.0`（`7,519,856 B`），并修正 [RtFramePresenter.java](../../src/main/java/dev/comfyfluffy/caustica/rt/RtFramePresenter.java) 交换链尺寸匹配。实机确认 FG 顺滑恢复。
2. **发光方块剧烈闪烁与高光光斑修复**：
   - 在 [lighting.slang](../../shaders/world/lighting.slang) 与 [world.rgen.slang](../../shaders/world/world.rgen.slang) 引入 **NEE↔BSDF Veach Power-Heuristic MIS**；将 [RtLightGrid.java](../../src/main/java/dev/comfyfluffy/caustica/rt/terrain/RtLightGrid.java) 局域网格距离权重升级为 **`1/d⁴`（同区块 16× 权重，同区占比 `11.8% -> 56.3%`）**；默认关闭帧级相关预采样池（`presample-pool = false`）；加入 `MAX_INDIRECT_CONTRIB_LUM = 20.0` 间接萤火虫钳制。实机确认室内外发光方块闪烁与光斑搅动彻底消除。
3. **视频设置接入 NVIDIA Reflex**：
   - 在 [RtVideoOptions.java](../../src/main/java/dev/comfyfluffy/caustica/client/RtVideoOptions.java)、[RtDeviceBringup.java](../../src/main/java/dev/comfyfluffy/caustica/rt/RtDeviceBringup.java)、[VulkanGpuSurfaceMixin.java](../../src/main/java/dev/comfyfluffy/caustica/mixin/VulkanGpuSurfaceMixin.java) 与 [MinecraftMixin.java](../../src/main/java/dev/comfyfluffy/caustica/mixin/MinecraftMixin.java) 开放热切换 `关闭 / 开启 / 开启 + 增强`。

---

## 2. 负收益/回退实验归档（保留教训）

| 实验项 | 测试 JAR | 实测现象与量化结论 | 回退原因 |
|---|---|---|---|
| **屏幕空间 ReSTIR DI**（时域+空域 Reservoir 复用） | `caustica-0.5-mc26.3-restir-di-indoor-reflex-20261213-185650.jar` | 夜晚室外与室内墙面出现满墙剧烈波动的“萤火虫”光斑，帧率无改善。 | (1) `restirPack` 对遮挡样本 `W=0` 误清零 `M` 引发权重震荡；(2) 更本质地，空域/时域复用把高权重样本克隆成 `12–20 px` 空间/时间相关斑块，与基于白噪声假设训练的 DLSS 4.5 RR 根本冲突。已全量移除。 |
| **全屏首弹双 Reservoir RIS（`shadePrimaryDualRisMis`）** | `caustica-0.5-mc26.3-lightgrid-d4-dualris-reflex-20261213-201715.jar` | 光照恢复稳定，但未消除暗室边缘暗纹；Nsight 实测额外开销 **`3.61–4.70 ms`**，`Stalled on No Instructions` 翻倍（`8.94 -> 16.37`）。 | 复制 RIS 循环并迫使 `shadeReservoirMis` 退化为非内联调用，I-Cache 与寄存器代价过高。已移除，仅保留 `1/d⁴` LightGrid。 |
| **视口边缘动态多 SPP（`gMotion` 触发 `2/4 spp`）** | `caustica-0.5-mc26.3-planA-edgespp-d4-cloudguard-20261213-211333.jar` | 快速移动或转视角（`mv = 150–300 px/帧`）时 `40–70%` 画面触发 `2–4 spp`，帧率暴降、FG 掉帧产生“瞬移感”，且仍未消除暗部彩色暗纹。 | 运动峰值射线量激增 `2.5–3.5×`，直接击穿帧时间预算。已立即移除，仅保留 [cloud_nubis.slang](../../shaders/world/cloud_nubis.slang) `segmentMayCrossClouds` 高度早退（室内省 `~0.44 ms`）。 |

---

## 3. Nsight 室内 vs 室外硬件拆解（2026-12-13）

使用 `ngfx-mcp.exe` 对比同机无显存降级（`0 MiB VRAM Bytes Demoted`、`5,553 / 6,801 MiB`、`GPC 1920 MHz / VRAM 8163 MHz`）的室内与室外抓帧：

- **Pass A**：室内 `2.80 ms` vs 室外 `3.06 ms`（基本一致）；**DLSS-RR**：`7.96 ms` vs `7.99 ms`（完全一致）。
- **Pass B**：室内 **`29.313 ms`** vs 室外 **`20.948 ms`（`+8.365 ms` / `+40%`）**：
  - `[RT Traversal]` `+3.05 ms`（`5.83` vs `2.78 ms`，`RTCore 26.1%` vs `16.8%`）
  - `[RT Scheduler]` `+1.69 ms`（`4.17` vs `2.48 ms`）
  - `world.rchit` `+1.12 ms`、`world.rahit + world_shadow.rahit` `+1.03 ms`（Any-Hit Warps 室内高 `4×`）
  - 次级 `risInitial` `+1.19 ms`、`tracePath` 循环 `+1.30 ms`
  - 室内 `world.rmiss` 仅 `0.036` Warps（室外 `0.831`，差 `23×`）：封闭房间内几乎无天空逃逸，路径持续跑满 8 次反弹。
  - Pass B 总体严重受寄存器占用限制：`CS SM Warp Occupancy = 14.1%–14.6%`，`Register Limited = 43.7%–45.2%`。

---

## 4. P0-1 / P0-2 实机科学测量（2026-12-14）

实现热重载诊断框架 [RtIndoorDiag.java](../../src/main/java/dev/comfyfluffy/caustica/rt/RtIndoorDiag.java)（`config/caustica-p0.properties` 4 Hz 轮询，提供 64-uint 逐反弹硬件路径遥测与 8 缓冲全分辨率线性 HDR + Guide 读回）与自动化脚本 [run_p0_indoor_sweep.py](../../scripts/run_p0_indoor_sweep.py)、[analyze_p0_results.py](../../scripts/analyze_p0_results.py)。

### 4.1 P0-1：无光源室内性能消融（`1485×818`，`lights ≈ 45,224–45,951`，FG 关）

#### 场景 1：完全封闭无光源暗室（`dark_window_room`，`rough_p50 = 0.074`，`rough < 0.35` 占 `96.0%`）

| 实验组 | Primary | **Indirect (Pass B)** | 对比 `sharc_off` | 活跃路径 (b0→b8) | RIS 阴影 (遮挡率) | 太阳阴影 (遮挡率) | SHaRC 命中 / 拒绝 |
|---|---:|---:|---:|---|---|---|---|
| `sharc_off_b8` | `2.50 ms` | **`40.91 ms`** | 基线 | `100/100/99/57/45/36/29/23/19%` | `257.8K` (**100.0%**) | `187.0K` (**100.0%**) | `0 / 0` |
| `baseline_sharc_on_b8`（`rough>=0.35`） | `2.96 ms` | `39.02 ms` | `-1.89 ms` (-4.6%) | `100/100/89/51/40/31/25/20/16%` | `219.6K` (100.0%) | `163.0K` (100.0%) | `29.7K` / **`204.8K` rejRough (84.7%)** |
| **`sharc_smooth_b8`**（含光滑漫反射） | `2.80 ms` | **`20.23 ms`** | **`-20.68 ms` (-50.5%，2.02×)** | **`100/100/46/7/3/2/2/1/1%`** | **`98.9K` (-61.6%)** | **`59.1K` (-68.4%)** | **`62.9K` / `0` rejRough** |
| `no_ris_sharc_off_b8` | `2.66 ms` | **`16.59 ms`** | **`-24.32 ms` (-59.4%)** | 同基线 | `0` | `186.1K` (100.0%) | `0` |
| `no_solar_sharc_off_b8` | `2.66 ms` | **`28.22 ms`** | **`-12.69 ms` (-31.0%)** | 同基线 | `256.5K` (100.0%) | `0` | `0` |
| `no_aircloud_b8` | `2.78 ms` | `40.50 ms` | `-0.41 ms` (-1.0%) | 同基线 | `256.8K` (100.0%) | `186.9K` (100.0%) | `0` |
| `bounces = 1 / 2 / 4 / 6 / 8`（关 SHaRC） | `~2.6 ms` | `11.75 / 18.39 / 32.27 / 38.72 / 40.62 ms` | — | `zeroInd = 99.9%` | 随反弹线性增长 | 随反弹线性增长 | `0` |

#### 场景 2：微弱透光门窗暗室（`dim_window_room`，`rough_p50 = 0.075`，`rough < 0.35` 占 `90.2%`）

- `sharc_off_b8`：`43.12 ms`（RIS `253.3K` **100.0% 被挡**，太阳 `175.4K` **99.8% 被挡**，`lum ind = 0.0029`）
- `baseline_sharc_on_b8`：`42.54 ms`（`197.0K` 因光滑被拒，`lum ind = 0.0020`）
- `sharc_smooth_b8`：**`20.36 ms`（`-22.76 ms` / 2.12×）**（活跃路径 `100/100/39/4/2/1/1/0/0%`，`lum ind = 0.0010` 偏低暴露出 `1024×` 定点量化下溢）
- `no_ris_sharc_off_b8`：`17.47 ms`（`-25.65 ms`）；`no_solar_sharc_off_b8`：`29.00 ms`（`-14.12 ms`）；`no_aircloud_b8`：`43.20 ms`（`~0 ms`）

**P0-1 核心结论**：
1. **90.5% 的无灯室内 Pass B 耗时是 100% 撞墙的无效阴影射线**：全城 `45,951` 光源触发每帧 ~`412 万`条全遮挡 RIS 阴影射线（`24.3–25.7 ms`），加上 ~`299 万`条 99.8–100% 遮挡太阳阴影射线（`12.7–14.1 ms`）；纯 8 反弹几何追踪仅占 `~3.9 ms`。
2. **LabPBR 光滑墙面（`rough ≈ 0.075`）占室内 90–96%**：旧 SHaRC 门限 `rough >= 0.35` 拒绝了 `85%` 命中，放开光滑非金属漫反射面后单靠 SHaRC 即腰斩 Pass B（`-20.7 ~ -22.8 ms`）。

### 4.2 P0-2：微光暗室静止与运动抓拍（`dim_window_room`）

| 组别 | 状态 | Pass B | `pre_rr` 纯黑占比 | `post_rr` 画面观测 |
|---|---|---:|---:|---|
| `sharc_off`, `spp=1` | 静止 | `43.89 ms` | **`99.6%`**（`max=21.3` 稀疏爆点） | 静止几十帧后被 DLSS-RR 抹平（`lum mean=0.00240`） |
| `sharc_off`, `spp=16` 参考 | 静止 | `3614 ms` | `94.9%` | 真值基准（`lum mean=0.00278`，无偏） |
| `motion_rr_on_sharc_off_autoexp` | 转动（`74.8 px/帧`） | `42.58 ms` | **`99.5%`** | **墙面/天花板/台面出现大片红/橙/蓝/绿油污状彩色暗纹** |
| `motion_rr_on_sharc_on_autoexp` | 转动（`332.8 px/帧`） | `41.02 ms` | `61.6%` | 彩色暗纹面积缩小约 80%，仅右上角少量残留 |
| **`motion_rr_on_sharc_smooth_autoexp`** | 转动（`67.6 px/帧`） | **`20.79 ms`** | **`17.5%`** | **彩色油污暗纹几乎完全消失**，画面干净均匀 |

**P0-2 核心结论**：移动时暗部彩色光斑的根因并非 RIS 或自动曝光，而是**极低透光概率（`p ≈ 0.004`）下 `pre_rr` 99.5% 为纯黑 + 0.5% 极高饱和孤点**，视角移动失去时间历史后，DLSS-RR 空间插值在稀疏红/蓝爆点间抹出低频彩色泥巴暗纹。SHaRC 覆盖光滑非金属漫反射面后，单帧 `pre_rr` 纯黑率由 `99.5%` 骤降至 `17.5%`，直接从源头治愈该问题。

---

## 5. P1 数据驱动优化实施

### 5.1 P1-A：SHaRC 高精度无偏微光缓存 + 光滑非金属漫反射全覆盖（实机验收通过）

- **部署包**：`caustica-0.5-mc26.3-p1a-sharc-smooth-stoch-20261214-222556.jar`（SHA-256 `cb22d6eb8c319e21...`；`spirv-val` `50/50`、`JUnit` `321/321`、`test_light_presample.py` PASS）。
- **改动**：
  1. [sharc.slang](../../shaders/world/sharc.slang)：`SHARC_RADIANCE_SCALE` `1024 -> 32768`，单通道限幅 `32.0`，加入**无偏随机舍入**彻底消除暗室蓝/绿弱通道截断与偏橙色偏。
  2. [sharc_resolve.comp.slang](../../shaders/world/sharc_resolve.comp.slang) / [RtRadianceCache.java](../../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtRadianceCache.java)：样本上限 `48 -> 2048`，单帧权重封顶 `1/8`，避免高流量近景体素在微光零命中帧洗空历史。
  3. [world.rgen.slang](../../shaders/world/world.rgen.slang)：所有非金属非纯镜面（`metal < 0.5 && !exactSpecular`）在漫反射反弹（`!showCelestial`）上启用 SHaRC，镜面/水/玻璃反射保持原样锐利；`12.5%` 训练路径（`sharcUpdatePath`）贯穿全部反弹持续无偏灌入缓存。
- **实机反馈与日志数据（`latest.log` `22:37`，`1485×818`，FG 开）**：
  - 光照稳定性大幅提升，暗部运动彩色暗纹消失，并顺带消除了染色玻璃等透明方块边缘长期存在的不稳定亮纹。
  - **Pass B 耗时**：室外降至 **`8.03–9.15 ms`**（原 `20.95 ms`），室内降至 **`17.53–17.94 ms`**（原 `40.91–43.12 ms`，**2.3× 提速**）；但室内仍比室外慢 ~`9 ms`（剩余 `bounce 0/1` 上全遮挡 RIS + 太阳阴影射线）。
  - 用户同时反馈**夜晚画面出现越来越亮现象**，已纳入 P1-B 与后续专项排查。

### 5.2 P1-B：世界空间体素可见率驱动的无偏阴影轮盘赌（Visibility-Guided Shadow RR）

- **目标**：在不引入任何物理偏差或亮部/半影噪点的前提下，消除室内 `bounce 0/1` 剩余 `~9–11 ms` 100% 撞墙的 RIS 与太阳阴影射线，同时抑制昼夜切换残留与高反照率无限反弹过亮。
- **核心设计**：
  - 复用 SHaRC 512K 哈希表，在 `SharcConfig`（`80 B`，零隐藏 padding）扩展 `visAccumBuf`（`8 MiB` `uint4`）与 `visResolvedBuf`（`2 MiB` 紧致 `uint32`：`sunVis8|sunConf8|risVis8|risConf8`），单次哈希定位同时服务辐亮度缓存与可见率查询。
  - **零亮部代价 + 快速唤醒**：仅当 `conf >= 32` 且 `vis < 0.08` 时才启用无偏阴影 RR（`p = clamp(vis * 12.5, minProb, 1.0)`，`bounce 0` 最低 `12.5%`、`bounce >= 1` 最低 `6.25%`），命中时贡献除以 `p` 保持严格无偏；`risProb < 1.0` 时连同 8 候选 `risInitial` 一并跳过，并自动关闭该节点漫反射 MIS 防双计；`sharc_resolve` 对任意非遮挡探针执行**快攻（`max(ema, frameVis)`）**，放火把/破墙 1 帧内即把 `p` 拉回 `1.0`。
  - **防残留与防过亮保护**：[RtRadianceCache.java](../../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtRadianceCache.java) 在日夜切换时自动清空 SHaRC、主光源移动 `> 5.7°` 时自动刷新可见率缓冲；[sharc_resolve.comp.slang](../../shaders/world/sharc_resolve.comp.slang) `MAX_ACCUM_SAMPLES` 收敛至 `512` 并增加低流量体素每帧年龄衰减（`0.95^age`）；[world.rgen.slang](../../shaders/world/world.rgen.slang) 在 `sharcDeposit` 中将反弹传播反射率上限钳制至 `0.88`，防止高反照率白墙无限次迭代超过 8 反弹物理上限。
  - 提供 `-D` / `caustica-p0.properties` 开关 `disableVisRr=true` 支持同机位 A/B 对照。
- **待实机验证**：构建校验与部署后，复测室内/室外 Pass B 耗时、有灯/无灯室内画质一致性以及夜晚亮度变化排查。
