# Caustica 全管线 Nsight GPU Trace 硬件 CT 分析与 2× 帧率优化路线图（2026-12-16）

## 1. 测试背景与样本信息

- **代码基线**：`codex/mc26.3-dh-perf-opt`（含 P1-A SHaRC 高精度随机舍入与全光滑漫反射覆盖 + P1-B 世界空间可见性引导无偏 Shadow RR）
- **实测部署包**：`caustica-0.5-mc26.3-p1b-sharc-visrr-20261214-230025.jar`
- **硬件环境**：NVIDIA GeForce RTX 4060 Laptop GPU，Driver `621.24`，VRAM 预算 `6868 MiB`
- **Trace 文件**：
  - 室内：`E:\NVIDIA Nsight Graphics\documents\室内 (1).ngfx-gputrace`（Frame 3929，`VRAM Committed = 5684 / 6868 MiB`，`VRAM Bytes Demoted = 0 MiB`）
  - 室外：`E:\NVIDIA Nsight Graphics\documents\室外 (1).ngfx-gputrace`（Frame 3526，`VRAM Committed = 5428 / 6868 MiB`，`VRAM Bytes Demoted = 0 MiB`）
- **实机 PCL 基线（`latest.log` 240 帧窗口，`1485×818 → 2560×1411`，DLSS-RR Balanced，FG 关）**：
  - `primary` (Pass A)：p50 = `3.41 ms` (`16.2%`)
  - `indirect` (Pass B)：p50 = `11.02 ms` (`52.2%`，p90 = `15.92 ms`，暗室最差已从 `40.91 ms` 降至 `3.73–6.42 ms`)
  - `rr` (DLSS 4.5 RR)：p50 = `6.14 ms` (`29.1%`)
  - 其他（TLAS / SHaRC Resolve / Exposure / Display）：`0.55 ms` (`2.6%`)
  - **整帧 GPU 耗时**：p50 = **`21.11 ms` (`47.4 FPS` 原生)** → **2× 帧率目标**：`≤ 10.5 ms` (`≥ 95 FPS` 原生，开 FG 约 `180+ FPS`)

---

## 2. 为什么开启 Nsight 抓取时游戏性能明显更低？

Nsight Trace 的 `InfoTable[3]` 与硬件计数器直接给出了精确原因：

1. **GPU 频率被 Nsight 强制锁在基础频率（`GPU Clocks: Locked to Base`）**：
   - Trace 实测 `GPC Frequency = 1920.0 MHz`，而 RTX 4060 Laptop 正常 PCL 运行时会 Boost 至 `~2450–2550 MHz`。
   - 仅锁频一项就使 GPU 耗时整体放大约 **1.30×**（与实测完全吻合：DLSS-RR 在 PCL 下为 `6.14 ms`，在 Nsight 下为 `8.016 ms`，比值恰好 `1.305×`）。
2. **持续硬件 PMA / 512 周期 Warp PC 采样回传占用 PCIe 与采集开销**：
   - `Notifications` 记录 `Sample duration = 2000ns; Warp State Sampling Interval = 512; GPU PMA Buffer Size = 4000 MB`。
   - 每帧通过 PCIe TX 持续向主机内存写出 **`70.1–80.7 MB/frame`**（占满 `17.2%` PCIe TX 带宽），同时叠加 Vulkan Profiler Layer 拦截开销。
3. **帧生成未叠加**：Nsight 统计的是原始非补帧 GPU 帧时间，正常用 PCL 游玩若开启 DLSS-FG 则体感帧率接近翻倍。

> 结论：Nsight 的锁频与 PMA 采样是刻意为了**消除 Boost 频率波动、获得可复现的微架构指标**；横向对比 Pass 占比与瓶颈结论完全准确，绝对 ms 需按 `÷ 1.305` 折算回正常 Boost 状态。

---

## 3. 全管线 Nsight 硬件 CT 总表（锁频 1920 / 8163 MHz）

| 阶段 / 硬件指标 | `室内 (1)` (P1-B) | `室外 (1)` (P1-B) | 对比 `12-13` (P1 前) | 核心硬件诊断 |
|---|---:|---:|---:|---|
| **整帧 GPU 总耗时** | **`29.892 ms`** | **`25.998 ms`** | 室内 `~40+ ms` | 0 MiB VRAM Demoted，无显存降级干扰 |
| **TLAS / BLAS Build** | `0.435 ms` | `0.408 ms` | — | 占比 `< 1.6%`，非瓶颈 |
| **Pass A (`TraceRays#0`)** | **`2.314 ms`** | **`3.177 ms`** | — | `RTCORE = 62.1–62.9%`，`VRAM Write = 21–28%`，`Active Threads = 29.9–31.1/32` |
| **Pass B (`TraceRays#1`)** | **`18.541 ms`** | **`13.716 ms`** | **室内 `-10.77 ms (-36.7%)`<br>室外 `-7.23 ms (-34.5%)`** | **SM 仅 `22–23%`、RTCore 仅 `11–17%`、VRAM 仅 `15–17%`！被 I-Cache 饥饿与寄存器上限锁死！** |
| **SHaRC Resolve** | `0.112 ms` | `0.150 ms` | — | `VRAM = 87–93%`，`Occupancy = 84%`，极轻量 |
| **DLSS-RR (`Evaluate`, 19 passes)** | **`7.966 ms`** | **`8.016 ms`** | — | `SM Tensor Pipe = 53.2–53.5%`，`Active Threads = 31.5/32`，纯 Tensor 计算密集 |
| **Exposure + Display + Present** | `0.269 ms` | `0.273 ms` | — | 占比 `< 1.1%`，非瓶颈 |

---

## 4. 四大铁证级架构瓶颈（源码行 + 硬件计数器闭环）

### 瓶颈 #1（最致命）：Pass B 2.11 MB 单体 Mega-Kernel 导致 I-Cache 崩溃 + 寄存器锁死 + 线程束减半

Pass B 占整帧 `52–62%`，但 GPU 所有硬件执行单元几乎都在**空转**：
- **SM Throughput 仅 `22.0%`（室内）/ `23.0%`（室外）**
- **RTCore Throughput 仅 `17.1%` / `11.4%`**
- **VRAM Throughput 仅 `17.0%` / `14.9%`**（L2 命中率高达 `95.8–96.8%`）

真正卡死 Pass B 的是三大 Mega-Kernel 病理指标：
1. **指令缓存（I-Cache）灾难性饥饿：`Stalled on No Instructions = 13.0%`（`6.24` Warps，室内）/ `15.1%`（`7.26` Warps，室外）**：
   - 活跃 Warp 总数只有 `14.1–14.2`，意味着**将近一半（44%–51%）的活跃 Warp 全程僵死在等待取指令**！
   - 根因：编译产物 `world_volume_psr_ser.rgen.spv` 高达 **`2.11 MB`**（`world_psr_ser.rgen.spv = 2.07 MB`），远超 Ada SM 的 L0/L1 指令缓存容量。
   - 源码级铁证：`world.rgen.slang` 占 Pass B 总采样的 **`49.9%`（室内）/ `52.2%`（室外）**，其中连入口 `world.rgen.slang:939 (if (pc.debugView != 0u) return;)` 的停顿构成中 **`66–73%` 都是 `No Instructions`**；`traceRadianceReordered` 为 `74–78%`；`sampleGGXVNDF / cosineDir / surfaceBsdfPdf` 高达 **`70–85%`**！
2. **寄存器严重超标：`CS Warp Can't Launch - Register Limited = 43.7% / 44.3%`**，SM Occupancy 被压死在 **`29.5%`**。
3. **Warp 分支发散：`Active Threads Per Warp = 15.7–15.9 / 32`（`49.0–49.7%` Coherence）**，一半 SIMD 通道处于闲置。

Pass B 函数耗时分布（占 Pass B 总 Warp 采样）：
- `world.rgen` (`49.9% / 52.2%`)：
  - `risInitialWithBudgetAndContext` + `shadeReservoirMisWithIrrad`：**`22.5%` 室内 / `19.9%` 室外**（`selectLightGridLight` `4.9%` + `evalAcceptedSample` `3.5%` + `unpackLightAxes` `1.6%` + `pcg/rndf` `4.8%`）
  - `[Self: main]` + `[Self: tracePath]`：**`12.7%` / `14.8%`**（巨型状态机与寄存器搬运）
  - `traceRadianceReordered` + `visibility`：**`3.4%` / `5.3%`**
  - `waterCaustic`（在 `world.rgen.slang:720` 与 `:829` **被双份内联**）：**`1.71%` 室内 / `1.62%` 室外**
  - SHaRC 全部开销合计（`Insert + Query + Deposit + ShadowProb + RecordVis`）：仅 **`3.2%` / `3.2%`**（极高性价比！）
- `[Ray Tracing Traversal]`：**仅 `15.8%` 室内 / `10.7%` 室外**
- `[Ray Tracing Scheduler]`：**`12.7%` / `11.6%`**
- `world.rchit`：`5.2%` / `4.2%`（其中在次级反弹上仍在跑 `materialParallaxUv` 占 `0.67–0.85%`）
- `world.rmiss`：室外 **`5.85%`**（其中 `atmosphere()` 嵌套大气散射 Raymarch 占 **`4.75%`**！）

### 瓶颈 #2：Pass A 暗藏“每像素 4 条体积光柱阴影射线”与全量 POM 自阴影

Pass A 在 PCL 下为 `3.41 ms`（Nsight `2.31–3.18 ms`），`RTCORE = 62.1–62.9%`：
1. **`air_volume.slang:143-162` (`integrateAirVolume`) 占 Pass A 总采样 `10.41%`（室内）/ `9.95%`（室外）**，且 `trace.slang:183 [visibility]` 成为 Pass A 室外 **#2 热点（`2.12%`）**：
   - 每个主视角像素在 `world_primary.rgen.slang:71` 中默认发射 **`AIR_VOLUME_SLICE_COUNT = 4` 条额外 `visibility()` 阴影射线**，即使在 3 米的室内房间（`safeDistance > 0.05`）也会执行！这意味着 Pass A 实际每像素发射最多 **5 条射线**（1 主射线 + 4 光柱射线）。
2. **`world.rchit.slang` (`19.9%` 室内 / `18.4%` 室外)**：
   - **`materialParallaxUv`** 占 Pass A 室外 **`8.85%`**（其中 **`parallaxSelfShadow` 16 步占 `3.65%`**，**`parallaxTrace` 占 `2.94%`**），室内占 **`5.24%`**，且次级反弹同样未跳过！
   - `world.rchit.slang:469` (`HitTriangleVertexPosition(0)`) 占 `4.58%` 室内 / `2.65%` 室外。
3. **`world_psr_primary.rgen.spv` 高达 `2.38 MB`**（`world_primary.rgen.spv = 1.78 MB`）。

### 瓶颈 #3：室外 `world.rmiss` 逐射线执行双层大气散射 Raymarch

- `world.rmiss.slang:83-133`（`atmosphere()`）在每条射向天空的 Miss 射线上执行 `ATMOS_PRIMARY_STEPS × ATMOS_LIGHT_STEPS` 嵌套 `exp()` 积分，占室外 Pass B 的 **`5.85%`（约 `0.80 ms` Nsight / `~0.60 ms` PCL）**。
- 业界标准方案（*Hillaire EGSR 2020 / UE5*）为每帧预计算一张 `128×64` RGBA16F Sky-View LUT（Compute 耗时 `< 0.02 ms`），`world.rmiss` 仅需一次双线性纹理采样，零视觉损失。

### 瓶颈 #4：DLSS 4.5 Ray Reconstruction 占据固定 `6.14 ms`（`29.1%` 整帧时间）

- `nvngx_dlssd.dll 310.9.16.0` 运行 19 个 Compute Pass，**`SM Tensor Pipe Active = 53.5%`**，`8.016 ms`（Nsight）/ `6.14 ms`（PCL）。
- 核查 DLSS 4.5 SDK 头文件 `nvsdk_ngx_defs_dlssd.h` 确认：旧版 CNN Preset A/B/C 已移除，当前支持：
  - `Preset_D (4)`：DLSS 4.0 Transformer
  - `Preset_E (5)`：Transformer（DoF 增强版）
  - `Preset_F (6)`：RR2 默认模型（当前 `PRESET=0` 可能默认启用最重的 RR2！）
- **关键算术约束**：若想达成 **2× 帧率（`21.1 ms → ≤ 10.5 ms` 原生）**，即便把 Pass A + Pass B 从 `14.4 ms` 暴砍至 `4.5 ms`，若 DLSS-RR 仍维持 `6.14 ms` 也只能做到 `11.2 ms`（`89 FPS`，`1.88×`）。因此必须**同时优化渲染管线与评测 DLSS-RR Preset D/E/F + Performance 档位**（或未来可选轻量降噪 + DLSS-SR）。

---

## 5. 达成 2× 帧率（`47 FPS → 95–105 FPS` 原生）四阶段实施路线图

| 阶段 | 核心架构改造（全部独立可测、可回退） | 针对瓶颈 | 预计收益 (PCL 实机) | 画质影响 |
|---|---|---|---:|---|
| **Stage 1：低风险快赢四件套** | 1A. Pass A 体积光柱 `4→1` 随机分层射线（无偏 ×4 权重 + 距离门控）<br>1B. `world.rchit` 次级反弹跳过 POM + `parallaxSelfShadow` 步数自适应 (`16→6–8`)<br>1C. `world.rmiss` 大气散射改 `128×64` 每帧预计算 Sky-View LUT (`0.02 ms`)<br>1D. 视频设置暴露 DLSS-RR Preset (`Auto/D/E/F`) 并实测 Preset D vs F 耗时 | Pass A 光柱/POM<br>Pass B 天空 Miss<br>DLSS-RR Tensor | **`-2.5 ~ -4.5 ms`**<br>(视 Preset D vs F 差异而定) | **无损 / 等价**（1 射线无偏经 RR 重建；Sky LUT 视觉完全等价） |
| **Stage 2：拆解 2.11 MB Pass B Mega-Kernel（核心突破）** | 2A. **生产版 Pass B 编译期瘦身**：剔除 `primaryHitAddr==0` 兼容分支、`debugView`、`lightingProbe`、`sharcDiagAdd`、间接反弹空气/云体积；消除 `waterCaustic` 双份内联 → 目标 `.spv` `2.11 MB → < 0.6 MB`<br>2B. **Wavefront 拆分 Pass B1 + Pass B2**：<br>  - **Pass B1（轻量 Compute + `VK_KHR_ray_query`）**：仅读 `PackedPrimaryHit` 做 Bounce-0 太阳/RIS 直接光照与阴影查询（Warp Coherence `49% → ~95%`，I-Cache 停顿 `< 1%`，Occupancy `29% → ~60%`）<br>  - **Pass B2（精简间接反弹 RT）**：仅处理 Bounce `1..N`（移除所有 Bounce-0 / PSR / 第一人称代码，次级 RIS 预算按需缩减，跳过已终止/天空像素） | Pass B `No Instructions 15%`<br>`Reg Limited 44%`<br>`Coherence 49%`<br>`RIS 22%` | **`-4.0 ~ -6.5 ms`** | **完全无损**（数学等价重构） |
| **Stage 3：半分辨率 / 棋盘格间接漫反射 GI（可选高速模式）** | Bounce-0 直接光照、阴影、高光/镜面/玻璃反射保持 **100% 渲染分辨率**；Bounce ≥ 1 漫反射间接 GI 采用 **棋盘格（50% 像素/帧）+ SHaRC + DLSS-RR 时域重建** | Pass B2 间接射线量减半 | **`-2.0 ~ -3.5 ms`** | **极低感知差异**（漫反射 GI 天生低频；作为可选开关保留全分辨率默认） |
| **Stage 4：终极天花板（按需）** | 4A. **光栅化主视角 G-Buffer** 替代 Pass A 主射线 BVH 遍历（`Pass A 2.0ms → ~0.5ms`）<br>4B. **DLSS-RR Performance (0.5×)** 或可选 **轻量化 SVGF + DLSS-SR (`~1.5ms`)** 打破 `6.14 ms` 天花板 | Pass A `RTCORE 63%`<br>DLSS-RR 固定墙 | **`-3.0 ~ -5.0 ms`** | 4A 无损；4B 为独立性能模式 |

### 叠加后预期总耗时（PCL Boost，原生非补帧）
- 当前基线：**`21.1 ms` (`47.4 FPS`)**
- 完成 **Stage 1 + Stage 2（纯无损重构）**：预计 **`11.0–13.5 ms` (`74–91 FPS`，约 `1.6–1.9×`)**
- 叠加 **Stage 3（棋盘格漫反射 GI）或 DLSS-RR 档位/Preset 优化**：预计 **`8.5–10.5 ms` (`95–118 FPS`，达成 `2.0–2.5×`！开 FG 可达 `190–220 FPS`)**

---

## 6. Stage 1 实机验收与 Stage 2 编译审计记录（2026-12-17）

### 6.1 Stage 1 实机 PCL 数据（`1485×818 → 2560×1411`，DLSS-RR Balanced，252 帧窗口）
- **画质验收**：天空 LUT、1 射线体积光柱、次级 POM 跳过与自适应自阴影全部无异常。
- **`Pass A (primary)`**：p50 由 **`3.41 ms` → `2.231 ms`（`-1.18 ms / -34.6%`）**（命中预期 `-1.1 ~ -1.4 ms`）。
- **`DLSS-RR (rr)` 四档模型预设实测**：`Preset F (RR2) = 6.136 ms`、`Auto = 6.251 ms`、`Preset D (RR1) = 6.345 ms`、`Preset E (DoF) = 6.362 ms`，四档差距约 1 FPS，`Auto/F` 最优。
- **`Pass B (indirect)`**：p50 = `12.608 ms`（p90 = `16.863 ms`），占整帧约 `60%`，成为 Stage 2 主攻目标。

### 6.2 Stage 2 编译期 SPIR-V 拆解对比（`world_direct.comp` + 瘦身 `world.rgen`）

| 着色器 | 改造前可执行 Ops / 大小 | Stage 2 后可执行 Ops / 大小 | OpPhi / Trace / HitObj / Reorder |
|---|---:|---:|---|
| **`world_direct.comp.spv`（新增 Pass B1）** | — | **`4,606` ops (`540 KB`)** | `OpPhi=291`, **`RQ=2`, `Trace=0`, `HitObj=0`, `Reorder=0`** |
| **`world_direct_volume.comp.spv`（新增 Pass B1）** | — | **`4,296` ops (`521 KB`)** | `OpPhi=291`, **`RQ=2`, `Trace=0`, `HitObj=0`, `Reorder=0`** |
| `world_near_ser.rgen.spv`（Pass B2） | `13,506` ops (`1,340 KB`) | **`9,961` ops (`1,131 KB`, `-26.2%`)** | `OpPhi 981→803`, **`HitObj 3→1`, `Reorder 3→1`** |
| `world_ser.rgen.spv`（Pass B2） | `21,427` ops (`1,832 KB`) | **`17,878` ops (`1,623 KB`, `-16.6%`)** | `OpPhi 1831→1650`, **`HitObj 3→1`, `Reorder 3→1`** |

- **部署包**：`caustica-0.5-mc26.3-stage2-wavefront-direct-rq-debloat-20261217-213148.jar`（SHA-256 `1da59cb6eacb7334e583a75251fa69c2f799e361a6d784551efc49c750b200b1`），支持 `-Dcaustica.rt.directCompute=false` 同包 A/B 验证。

### 6.3 Stage 2 实机 PCL 验收数据（`1485×818 → 2560×1411`，Balanced，363 帧窗口）

| 阶段 | P1-B 基线 | Stage 1 | **Stage 2** | Stage 2 单步变化 |
|---|---:|---:|---:|---:|
| `Pass A (primary)` p50 | `3.410 ms` | `2.231 ms` | **`2.032 ms`** (p10=`1.70`, p90=`2.44`) | `-0.20 ms` |
| `Pass B (B1+B2)` p50 | `11.020 ms` | `12.608 ms` (p90=`16.863`) | **`8.531 ms`** (p10=`7.14`, p90=`11.001`) | **`-4.08 ms (-32.3%)` / p90 `-5.86 ms (-34.8%)`** |
| `DLSS-RR (rr)` p50 | `6.140 ms` | `6.319 ms` | **`6.158 ms`** (稳态 `6.10–6.39`) | 固定墙（占整帧 `36.0%`） |
| `TLAS + exp + disp + copy` | `0.550 ms` | `0.403 ms` | **`0.410 ms`** | — |
| **整帧 GPU p50 合计** | **`21.11 ms` (`47.4 FPS`)** | **`21.56 ms` (`46.4 FPS`)** | **`17.13 ms` (`58.4 FPS` 原生)** | **`-4.43 ms (-20.5%)` / `+25.9% FPS`** |

- **画质与卡顿记录**：画面稳定无回归；用户反馈偶发单帧抽帧一顿，`latest.log` 显示 GPU 无异常长帧但 `[Reflex pacing]` 每数秒出现 `maxSleepMs = 50.3–84.8 ms`，已记录至 [BUGS.md](../BUGS.md) 待排查。

---

## 7. Stage 3：棋盘格纯间接 SHaRC 漫反射 GI + Pass B1/B2 独立计时（2026-12-17）

### 7.1 架构与数学不变量
1. **纯间接 SHaRC 通道（`+10 MiB` VRAM，`SharcConfig` `96 B` 零填充）**：
   - 原 `resolvedBuf` 存储 `direct + indirect` 总辐照度（用于多反弹传播）；若在 Bounce 0 直接叠加会造成直达光 2× 重复计数或体素边缘漏光。
   - 新增 `indAccumBuf`（`uint4[512K]`，8 MiB）与 `indResolvedBuf`（`uint[512K]` `rgb9e5`，2 MiB），由 `sharcDepositSplit()` 将 Bounce 0 直达光与 Bounce ≥ 1 纯间接光拆分累积；`indResolvedBuf` 天然保留 NEE↔BSDF Veach MIS 互补项且不含 Bounce 0 直达阴影。
   - `spirv-dis` 核验 `SharcConfig_std430` `ArrayStride 96`（8×`uint64_t` 偏移 `0..56`、`worldOrigin` `64`、`params` `80`）。
2. **Pass B1 棋盘格无偏早退与训练路径保护**：
   - 仅在漫反射分支（`rndf >= ps`）、非金属/非镜面/非第一人称且热体素（`count >= 8`）命中时，对 `((tid.x ^ tid.y ^ frameIndex) & 1u) != 0u` 像素直接合入 `(throughput * diffAlb / (1 - ps)) * cachedIndIrrad`（钳位 `20.0`）并写 `PATH_DONE` 跳过 Pass B2。
   - 该奇偶条件与 Pass B2 `sharcUpdatePath`（`((3x + 5y + frameIndex) & 7u) == 0u`）严格同余互补，保证 **100% 多反弹训练路径继续在 Pass B2 运行**；镜面/高光/水/玻璃与冷体素保持全分辨率追踪。
3. **独立 B1 / B2 GPU 计时与实时热开关**：
   - `RtGpuFrameTimings` 新增 `stage=direct`（`DIRECT_STAGE = 11`），分别记录 Pass B1 (`direct`) 与 Pass B2 (`indirect`)；视频设置新增 `间接漫反射棋盘格加速`（`lights.checkerboard-diffuse-gi`，默认开，可局内零重建热切换对照）。

### 7.2 离线验证与部署产物
- `spirv-val`: **`53/53 PASS`**
- JUnit: **`321/321 PASS`**（0 失败/错误/跳过）
- Python 回归：`test_air_density.py`、`test_light_presample.py`、`test_cloud_temporal.py` 全通过
- **部署包**：`caustica-0.5-mc26.3-stage3-checkerboard-gi-b1b2timing-20261217-223429.jar`（SHA-256 `ebfe31f9dab989ab9b60bd4bf878c9b76d02b0549d99f1777166046a1dabc6a9`）

### 7.3 Stage 3-v1 实机 PCL 数据（159 帧窗口，首次拆分 B1 / B2）与画质问题
- **Pass B1 (`stage=direct`)**：p50 = **`1.538 ms`**（p10=`1.174`, p90=`1.898`），验证内联 `RayQuery` 计算通道极轻量。
- **Pass B2 (`stage=indirect`) 室内同机位 A/B**：
  - 棋盘格 **OFF**（`22:40:32–42`）：`direct = 1.57–1.60 ms`，`indirect = 8.03–8.11 ms`，整帧 GPU `17.84–18.14 ms`（`55 FPS`）。
  - 棋盘格 **ON**（`22:40:04–30` / `22:40:45–51`）：`direct = 1.59–1.65 ms`，`indirect = 5.88–6.08 ms`（**`-2.09 ms / -26%`**），整帧 GPU `15.84–15.90 ms`（`63 FPS`）；较开阔视角最低降至 `direct 1.34 + indirect 3.67 + primary 2.18 + rr 6.25 = 13.46 ms`（**`74.3 FPS` 原生**）。
- **画质回归**：主命中直接最近邻读取 `0.5m` SHaRC 体素在室内平墙与楼梯底形成明显 `0.5 × 0.5` 格方格与黄/灰不均匀色块，并被 DLSS-RR 锁死。

### 7.4 Stage 3-v2 修复：屏幕空间 1 像素双边棋盘格间接 GI（Pass B3 `world_gi_fill.comp`）
- 彻底移除主命中 `0.5m` SHaRC 查表，改由本帧刚追踪出的 **4 个紧邻 `±1 px` 正交邻居**按世界空间点到平面距离（`planeDist < max(0.06, 0.003*dist)`）与法线权重（`dot > 0.65`）在 [world_gi_fill.comp.slang](../../shaders/world/world_gi_fill.comp.slang) 中逐通道双边重建（复用 `primaryHitBuffer[pixelIndex].surf1.zw`，**0 额外显存**；`ps < 0.5` + 同平面邻域护栏保护 1 像素边缘与高光面）。
- 校验：`spirv-val` **`54/54`**、JUnit **`321/321`**、Python 回归全通过；原子部署 **`caustica-0.5-mc26.3-stage3v2-bilateral-cb-gi-20261217-230434.jar`**（SHA-256 `667cb6b726dcf81ed63d89dab344404ef703d9cf1faabbd9e6f5fe50e83bf68b`）。
- **实机复核（回退）**：`0.5m` 方格消失，但 1-spp 原始 MC 萤火虫跨邻域克隆击穿 DLSS-RR 剔除，导致昼夜平滑路面/人行道出现大量飞舞白点且稳定性下降；同时 `direct = 1.754 ms`、`indirect = 7.073 ms`（收益比 v1 缩水 `~1.1 ms`）。

### 7.5 Stage 3-v3：切平面 4 点双线性纯间接 SHaRC 棋盘格 GI
- 移除 `world_gi_fill` 与 Pass B2 写回，回归零萤火虫克隆的纯间接 SHaRC 缓存，并在 [sharc.slang](../../shaders/world/sharc.slang) 实现 4 点切平面 $C^0$ 双线性插值（`sharcReadIndirectIrradBilinear`，离线 5 级 LOD 边界跳变 `< 4.4e-5`、Rebase 误差 `3.77e-15`，墙内/台阶外空体素自动权重为 0 防漏光）；同步将热身样本升至 `24`、[sharc_resolve.comp.slang](../../shaders/world/sharc_resolve.comp.slang) 衰减调至 `0.985`（低流量体素累积量 `~3×`）。
- 校验：`spirv-val` **`53/53`**、JUnit **`321/321`**、Python 回归全通过；原子部署 **`caustica-0.5-mc26.3-stage3v3-bilinear-sharc-gi-20261217-233731.jar`**（SHA-256 `06c61c1bb66e994c695fa1ec870a75fbdcdc1eff3e4e23fbbce1e4f77a1772a8`）。
- **Stage 3-v3 实机数据与 Bug 定位**：`latest.log` 实测 `primary = 1.75–1.83 ms`、`direct = 1.69–1.72 ms`、`indirect = 4.63–4.71 ms`、`rr = 6.17–6.26 ms`，整帧 GPU 已降至 **`14.5–14.8 ms`（`~68–70 FPS` 原生 / `~135 FPS` FG）**；但室内与夜晚白墙出现大面积彩虹斑块。反汇编实证根因为既有 [radiance_pack.slang](../../shaders/world/radiance_pack.slang) `packRgb9e5` 对负 `floor(log2(maxChannel))` 生成 `OpConvertFToU`，被 NVIDIA GPU 钳位为 `0u` 致指数死锁 `16`（`1/256` 量化步长把暗灰压成 1-bit RGBCMY 并在 EMA 中锁死）。

### 7.6 Stage 3-v4：`packRgb9e5` 符号修复 + `indResolvedBuf` 升格全精度 `float3`（2026-12-18）
- 修复 [radiance_pack.slang](../../shaders/world/radiance_pack.slang) 使用有符号转换 `OpConvertFToS`（`[2⁻¹⁶..65408]` 相对误差 `0.096%`，同步修复全管线暗部 `throughput`/`prevSharcDirectBits`），并将 `indResolvedBuf` 升格为全精度 `float3`（`uint4`，8 MiB，`.w` 自带计数，双线性 4 点查表缓存行减半 `8→4` 路、零量化粘滞）。
- 校验：`spirv-val` **`53/53`**、JUnit **`321/321`**、Python 回归全通过；原子部署 **`caustica-0.5-mc26.3-stage3v4-rgb9e5fix-f32sharc-20261218-212252.jar`**（SHA-256 `5a5eb7371d1dc0ebaf99f06a9f43b5bab6b705835c0a3524509876861210402a`）。
- **Stage 3-v4 实机 PCL 验收（`latest.log` `n=472`，`1485×818 → 2560×1411` Balanced）**：
  - `primary` p50 = **`1.890 ms`**（p10=`1.608`, p90=`2.269`）
  - `direct (B1)` p50 = **`1.595 ms`**（p10=`1.281`, p90=`1.901`）
  - `indirect (B2)` p50 = **`5.926 ms`**（p10=`4.689`, p90=`7.152`）
  - `rr` p50 = **`6.271 ms`**（p10=`6.104`, p90=`6.536`），`tlas+exp+disp+copy` = `0.512 ms`
  - **整帧 GPU p50 ≈ `16.19 ms`（`61.8 FPS` 原生 / `~123 FPS` FG；p10 `~14.2 ms` / `70 FPS` 原生）**；彩虹斑块与 `0.5m` 方格完全消失。

### 7.7 Stage 3-v5：手持光源及残余 Firefly 7 项综合治理（2026-12-18）
- 针对实机反馈主手持有海晶灯等发光方块时 Firefly 明显及空手残余少量 Firefly，实施 7 项零额外显存着色器优化（详见 [BUGS.md](../BUGS.md)）：
  1. `PAYLOAD_ENTITY_EMITTER`（bit 30）对非闪电发光实体（尤其 `MASK_SECONDARY` 第三人称手持海晶灯）在漫反射/粗糙高光次级反弹平滑衰减归零，保留主视角与水/镜/玻璃锐利反射 100% 亮度；
  2. 移除 `MATERIAL_WATER || MATERIAL_DIELECTRIC` 对 `LOOP_SHOW_CELESTIAL` 的无条件置位，修复漫反射穿窗二次计数灯具与太阳圆盘的焦散 Firefly；
  3. 收紧 `sharcShadowProbabilities` 门限 `0.08 → 0.015` 恢复室外夜间 `emitterMisActive`，并对 Pass B1/B2 的 `1/visProb` 放大项限幅；
  4. 无偏视角相关 Fresnel `bsdfLobeProbability(diffAlb, F0, ndv, exactSpecular)`，抑制掠射角 `F/ps` 尖峰至 `<= ~1.8×`；
  5. `bounce > 0 && !showCelestial` 路径空间正则化（`rough >= 0.35`）；
  6. `world.rmiss` `stars()` 门控至 `showCelestial && rayConeSpread < 0.04`；
  7. 昼夜自适应间接钳位 `lerp(4.5, 20.0, day)` + 稀疏非 RIS 地形自发光 `lerp(1.5, 6.0, day)` + 粗糙/漫反射次级天空 Miss 与 SHaRC 沉积限幅。
- 校验：`spirv-val` **`53/53`**、JUnit **`321/321`**（0 失败/错误/跳过）、8 项 Python/Slang 回归通过（已知历史夹具失败 1 项：`scripts/test_solar_brdf_finite.py`）；原子部署 **`caustica-0.5-mc26.3-stage3v5-firefly-opt-20261218-220935.jar`**（SHA-256 `f6841eec9d614a953c224a51b3868384254882d0d6fc3558b86eba9cc1f22e19`），待实机复测确认后进入 **Stage 4（Pass B2 流压缩 Stream Compaction）**。

### 7.8 Stage 3-v6：解析 NEE 动态手持光源（2026-12-19）
- Stage 3-v5 实机确认 Firefly 大幅缓解，但因过去手持照明依赖无 MIS 实体随机命中副产物，抑制后失去动态移动光源。
- 新增解析球光源 NEE 动态手持光源（`lights.handheld-light` 默认 `true`，`WorldPush` 扩至 `976 B`，专用阴影位 `0x40` 排除自身躯体/视图模型/粒子/雨丝/DH LOD，支持主副手双持、F5、真实方块材质取色缓存与非方块发光物品表，`level.clip` 防穿墙，Pass B1 + Pass B2 Bounce ≤ 1 + 粒子求值且不写入 SHaRC 防拖影）；未手持时 `handLightPos.w <= 0` 零开销早退。
- 校验：`spirv-val` **`53/53`**、JUnit **`325/325`**（70 类，0 失败/错误/跳过）、8/8 Python/Slang 回归全通过；原子部署 **`caustica-0.5-mc26.3-stage3v6-handlight-20261219-112821.jar`**（SHA-256 `aea8f1e0aa3094ac45b1398c34527f1f00db1a100ae99765446f6c9390a7f5e6`），待实机验证后进入 **Stage 4（Pass B2 流压缩 Stream Compaction）**。

---

## 8. Stage 4：Pass B2 `8×8` Tile 2-Bucket 流压缩（`vkCmdTraceRaysIndirectKHR`）（2026-12-19）

### 8.1 Stage 3-v6 实机基线（`latest.log`，用户验收通过）
- 配置：`1485×818 → 2560×1411`（Balanced）、`rrQuality=1`、`lights=48739`、`bounces=8`。
- 阶段耗时：`tlas` `0.210–0.214 ms`、`primary` `1.781–1.879 ms`、`direct (B1)` `1.832–2.070 ms`、**`indirect (B2)` `6.221–7.118 ms`**、`rr` `6.075–6.122 ms`、`exposure/display/copy` `0.093 / 0.086 / 0.048 ms`。

### 8.2 架构与实现要点
1. **无额外 Compute Pass / 无额外描述符集的 `8×8` Tile 2-Bucket 压缩**：
   - 在 Pass B1（[world_direct.comp.slang](../../shaders/world/world_direct.comp.slang)）尾部复用既有 `8×8` 工作组共享内存（`gsDiffCount`、`gsOtherCount`、`gsGlobalBase`），提取 `shadePrimaryDirect()` 确保边缘 Tile 与全部早退像素统一到达 3 次 `GroupMemoryBarrierWithGroupSync()`。
   - 跳过已 `PATH_DONE` 像素并增加无偏零吞吐提前终止（`max(nextThroughput) <= 1.0e-5`）；将剩余活跃像素按 **Bounce-1 漫反射（Bucket 0）在前、其它活跃像素（高光/天空/折射/水/DH，Bucket 1）在后** 紧密打包进 `compactPixelBuffer`（`W×H×4 B`，`(x16 | y16<<16)`），每 Tile 单次 `InterlockedAdd(indirectBuf[0], tileTotal, base)`。
2. **1D 间接派发下 2D 坐标兼容性修复**：
   - Pass B2（[world.rgen.slang](../../shaders/world/world.rgen.slang)）通过 `outImage.GetDimensions` 取代 `DispatchRaysDimensions()` 获取真实渲染宽高与 `psrSize`，并在 `compactPixelAddr != 0` 时解包 2D 屏幕坐标。
   - 为避免 Pass A 与 Pass B1 共用 `worldPush` 时误读未写入的 `compactPixelBuffer`，在 [world_core.slang](../../shaders/world/world_core.slang) 引入私有静态 `gLogicalDispatchPixel` / `gLogicalDispatchDims`，仅在 `world.rgen.slang` 写入，`nativeSeed`（[native_surface.slang](../../shaders/world/native_surface.slang)）与 `firstPersonPixel`（[trace.slang](../../shaders/world/trace.slang)）读取逻辑 2D 坐标，而 Pass A（`world_primary.rgen.slang`）保持零值折叠直接走 `DispatchRays*()`。
3. **特性探测、ABI 与显式同步**：
   - [RtDeviceBringup.java](../../src/main/java/dev/comfyfluffy/caustica/rt/RtDeviceBringup.java) 启用可选 `rayTracingPipelineTraceRaysIndirect` 并校验 `vkCmdTraceRaysIndirectKHR`；[CausticaConfig.java](../../src/main/java/dev/comfyfluffy/caustica/CausticaConfig.java) 新增 `lights.compact-indirect`（默认 `true`）。
   - `WorldPush` 扩至 **`992 B`**（`compactPixelAddr @976`、`indirectDispatchAddr @984`）；[RtPipeline.java](../../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtPipeline.java) 新增 `traceIndirect(...)`；[RtComposite.java](../../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java) 在 `vkCmdUpdateBuffer(0, 1, 1)` 与 `dispatchDirect → traceIndirect` 之间插入显式 `DRAW_INDIRECT` / `TRANSFER` / `COMPUTE` / `RAY_TRACING` 内存屏障，并在不支持特性或关闭开关时自动回退 2D `vkCmdTraceRaysKHR`。

### 8.3 验证与部署
- `verify_compaction.py`：5/5 场景（`1485×818`）双射、0 碰撞、0 越界、Tile 内漫反射严格在其它像素之前。
- `spirv-dis`：确认 `world_direct.comp.spv` 含 `Workgroup` 共享变量 / `OpControlBarrier` / `OpAtomicIAdd`、`world_primary.rgen.spv` 零值折叠且不读 `compactPixelAddr`、`world.rgen.spv` 使用 `OpImageQuerySize`。
- `gradle compileShaders test jar`（`16m 49s`）：JUnit **`325/325`**（70 类，0 失败/错误/跳过），`spirv-val` **`53/53`**，**8/8** Python/Slang 回归全通过（`test_air_density`、`test_light_presample`、`test_cloud_temporal`、`test_dh_lod_emission`、`test_half_normal_brdf`、`test_primary_hit`、`test_psr_actual` `171/171`、`test_first_person_trace`），JAR（`38,394,470 B`）含 `53` SPV、`fabric.mod.json` 与 3 份 Windows DLL。
- 原子部署：**`caustica-0.5-mc26.3-stage4-compact-b2-20261219-121706.jar`**（SHA-256 `f2e28d2e459642a7ce36699e6ecd76e3a787671dcc499c0b5666c320a3113bbd`），旧 Stage 3-v6 JAR 已禁用为 `.jar.disabled`。

### 8.4 待实机 A/B 验收项
- 启动日志确认 `RtDeviceBringup` 含 `traceRaysIndirect`。
- 相同机位对比默认（开启压缩）与 `-Dcaustica.rt.compactIndirect=false`（回退 2D 派发）下 `latest.log` 的 `stage=direct`、`stage=indirect` 与整帧 GPU ms。
- 核对画面等价性：DH 远景交界、第一人称手部/手持发光方块、水面反射/折射与透明玻璃边界无缺失、偏移或闪烁。

---

## 9. Stage 3-v6 vs Stage 4 Nsight CT 对照与 Stage 4-R A 步（2026-12-19）

### 9.1 Stage 4 实机与 Nsight CT 诊断（确认回退）
- 抓帧：[stage3v6.ngfx-gputrace](file:///E:/NVIDIA%20Nsight%20Graphics/documents/stage3v6.ngfx-gputrace) vs [stage4.ngfx-gputrace](file:///E:/NVIDIA%20Nsight%20Graphics/documents/stage4.ngfx-gputrace)（锁频 `1920 MHz / 8163 MHz`，`1485×835 → 2560×1440`）与稳态日志（`lights > 40,000`）：

| 指标 | Stage 3-v6 | Stage 4 | 变化 |
|---|---:|---:|---|
| 日志稳态 `direct (B1)` p50 | `2.340 ms` | `2.331 ms` | 持平（单帧 Nsight `2.098 → 2.168 ms`） |
| 日志稳态 `indirect (B2)` p50 / mean | **`6.413 / 6.416 ms`** | **`6.958 / 6.818 ms`** | **慢 `+0.40 ~ +0.55 ms`** |
| 日志稳态整帧 GPU p50 | `20.036 ms` | `20.636 ms` | **负收益** |
| Nsight `PASS_B2` 发射 Warp | `2,091` | `1,401` | `-33.0%` |
| Nsight `PASS_B2` `Active Threads/Warp` | `16.99 (53.1%)` | `16.61 (51.9%)` | `-1.2%` |
| Nsight `PASS_B2` `No Instructions` | `5.59 (11.64%)` | **`6.24 (13.00%)`** | **恶化（占驻留 Warp `47.7%`）** |
| Nsight `PASS_B2` `Register Limited` | `39.74%` | `40.84%` | 略恶化 |
| Nsight `PASS_B1` `Stalled on Barrier` | `0.00` Warp | `0.85` Warp (`4.02%`) | 新增屏障等待 |

- **根因**：`PASS_B2` 中 `SM = 17.24%`、`RTCORE = 14.76%`、`VRAM = 22.50%`、`L2 = 27.44%`，全硬件被 **L1 I-Cache 饥饿（`47.7%`）** 阻塞；此外 1D `DispatchRaysIndex().xy` 破坏 `world.rahit` / `world_shadow.rahit` / `world.rmiss` 哈希导致零星 Firefly，且 Bounce 0 手持光高光未限幅。

### 9.2 Stage 4-R A 步 SPIR-V 结构对比（实测）

| 着色器 | Stage 4 大小 / 可执行 Ops | **Stage 4-R 大小 / Ops** | `OpPhi` | `OpTraceRayKHR` | `RQ` / `Fn` / `Calls` | `FnVars` |
|---|---:|---:|---:|---:|---|---:|
| **`world_near_ser.rgen.spv`** | `1,223 KB / 13,015` | **`1,152 KB / 11,890 (-8.6%)`** | `875 → 769` | **`9 → 1 (-89%)`** | `1 / 12 / 22` | `57 → 64` |
| **`world_ser.rgen.spv`** | `1,723 KB / —` | **`1,669 KB / 22,133`** | `1,737 → 1,624` | **`12 → 4 (-8)`** | `1 / 12 / 22` | `59 → 66` |
| **`world_near_primary.rgen.spv`** | `1,198 KB / 13,899` | **`1,180 KB / 13,159`** | `832 → 798` | **`7 → 5`** | `1 / 7 / 9` | `138 → 107` |
| **`world_direct.comp.spv`** | `671 KB / 7,261` | **`595 KB / 6,133 (-15.5%)`** | `426 → 351` | `0` | `1 / 4 / 5` | `17 → 10` |
| **`world_direct_near.comp.spv`** | — | **`564 KB / 5,831 (-19.7% vs S4 B1)`** | `336` | `0` | `1 / 4 / 5` | `10` |

### 9.3 验证与部署
- `gradle compileShaders test jar`（`11m 6s`，较 Stage 4 `16m 49s` `-34%`）：JUnit **`325/325`**（70 类，0 失败/错误/跳过），`spirv-val --target-env vulkan1.2` **`55/55`**，**8/8** Python/Slang 回归全通过，JAR（`38,530,526 B`）含 `55` SPV、`fabric.mod.json` 与 3 份 Windows DLL。
- 原子部署：**`caustica-0.5-mc26.3-stage4r-rq-icache-20261219-143717.jar`**（SHA-256 `46369e420fc2a8343cfc1c3993bdc79b6c2c7025e77c4d3323054b069141ef37`），旧 Stage 4 JAR 已禁用为 `.jar.disabled`。
- **实机验收项**：(1) 确认零星 Firefly 消失、手持发光/玻璃/水体/树叶阴影无回归；(2) 同场景对比 `stage=direct`、`stage=indirect`（Stage 3-v6 稳态 `2.34 / 6.41 ms`）与整帧 GPU ms；(3) 可选再抓 1 份 Nsight 核验 `PASS_B2` `Stalled on No Instructions` 与 `SM Throughput` 变化，再决定是否进入 **Stage 4-R B 步**（纯不透明 Bounce 1+ 续体移入独立 Compute）。

---

## 10. Stage 4-R A 步实机 Nsight CT 验收与 Stage 4-R B 步（2026-12-19）

### 10.1 `stage3v6` vs `stage4` vs `stage4r` 硬件 CT 与稳态日志对比

数据源：[stage3v6.ngfx-gputrace](file:///E:/NVIDIA%20Nsight%20Graphics/documents/stage3v6.ngfx-gputrace)、[stage4.ngfx-gputrace](file:///E:/NVIDIA%20Nsight%20Graphics/documents/stage4.ngfx-gputrace)、[stage4r.ngfx-gputrace](file:///E:/NVIDIA%20Nsight%20Graphics/documents/stage4r.ngfx-gputrace)（锁频 `1920 / 8163 MHz`，`1485×835 → 2560×1440`）与 `2026-12-19-1/2/5/6/7.log.gz` / `latest.log`（`lights ≥ 40,000`）：

| 阶段 / 指标 | Stage 3-v6 | Stage 4 | **Stage 4-R A** | 4-R A vs 3-v6 |
|---|---:|---:|---:|---|
| **Nsight `PASS_B2` 耗时** | `6.820 ms` | `6.466 ms` | **`4.957 ms`** | **`-1.863 ms (-27.3%)`** |
| Nsight `PASS_B2` `No Instructions` | `5.59 (11.64%)` | `6.24 (13.00%)` | **`1.71 (3.56%)`** | **`-69.4%`（占驻留 `43.8% → 13.4%`）** |
| Nsight `PASS_B2` `Active Threads/Warp` | `16.99 (53.1%)` | `16.61 (51.9%)` | **`20.94 (65.4%)`** | **`+23.3%`** |
| Nsight `PASS_B2` `RTCORE / SM` | `13.29% / 17.52%` | `14.76% / 17.24%` | **`19.57% / 20.64%`** | **`+47.3% / +17.8%`** |
| Nsight `PASS_B2` `Long Scoreboard` | `2.14 (4.47%)` | `2.00 (4.17%)` | **`4.18 (8.70%)`** | 新 #1（访存/SHaRC） |
| **Nsight `PASS_B1` 耗时** | **`2.098 ms`** | `2.168 ms` | **`3.330 ms`** | **`+1.232 ms (+58.7%)` 回退** |
| Nsight `PASS_B1` `SM 发射指令` | `157.46M` | `161.54M` | **`221.31M`** | **`+40.5%` ABI 调用膨胀** |
| Nsight `PASS_B1` `Branch Resolving` | `0.48 (1.01%)` | `0.51 (1.07%)` | **`2.42 (5.04%)`** | **`5.0×` 暴增** |
| **Nsight 日志 p50 (`1485×835`)** `A / B1 / B2` | `2.442 / 2.340 / 6.413` | `2.517 / 2.331 / 6.958` | **`2.380 / 3.113 / 4.813`** | `B2 -1.600 ms`，`B1 +0.773 ms` |
| **Boost 日志 p50 (`1485×818`)** `A / B1 / B2` | `1.781 / 1.682 / 5.842` | `1.928 / 1.835 / 5.868` | **`1.920 / 2.694 / 4.598`** | `B2 -1.244 ms`，`B1 +1.012 ms` |

- **关键硬件洞察**：
  1. 消灭 `8` 处阴影 `OpTraceRayKHR` 续体拆分 + Raygen 外提彻底击穿 `PASS_B2` 的 L1 I-Cache 墙。
  2. `PASS_B1` 回退完全源于 `[noinline]` 误施于原本已在 I-Cache 内的计算着色器 `world_direct.comp`：`lighting_ris.slang:421`（`return r;`，56 B `Reservoir` ABI 返回）单行占 `7.76%`（`68%` `Branch Resolving`），令 `risInitialWithBudgetAndContext` 样本飙升 `2.62×`、`visibilityInline` 飙升 `2.57×`。
  3. `PASS_B2` 新 #1 源码热点为 `sharc.slang:309`（`sharcRecordSunVis` 重复加载 96 B `SharcConfig`，`3.08%`，`65%` `Long Scoreboard`），且 `risInitialWithBudgetAndContext` ABI 返回仍占 `8.02%`。

### 10.2 Stage 4-R B 步优化与 4 项 Firefly 根治

1. **性能（SPIR-V 实测）**：
   - 仅向 Raygen 传入 `-DCAUSTICA_OUTLINE_RAYGEN=1`，`world_direct_near.comp.spv` 恢复 **`funcs = 1, calls = 0, rq = 3`**（彻底消除 `PASS_B1` `+1.01 ms` Boost / `+1.23 ms` Nsight 回退）。
   - 移除 `risInitialWithBudgetAndContext` 的 `[noinline]`，改为将 `world.rgen` 极冷 `MATERIAL_PARTICLE` 整体外提为 `[noinline] shadeParticleVertex`（`2,779` ops），使 `world_near_ser.rgen.spv` 在内联单点 RIS 后 `main` 反降至 **`13,940` ops**（`-300` ops、`calls 19 → 15`），同步省去 Pass B2 `8.02%` 的 `56 B Reservoir` ABI 拷贝。
   - `sharc.slang` 新增 `sharcLoadConfig` + `*Cfg` / `sharcRecord*VisAddr`，每顶点仅加载 1 次 `SharcConfig`（不跨 `TraceRay` 驻留），已收敛体素（`conf >= 64 && visProb >= 1.0`）原子刷新率从 `1/4` 降至 `1/16`。
2. **残余 Firefly 4 项根治**：
   - 将 `sharpMirrorRay` / `stars()` / 实体微光源衰减门限由 `0.04`（误放过 `rough < 0.114` 普通光滑方块）收紧至 **`0.008`**（对应 `rough < 0.023`，仅放行真镜面/水/玻璃/雨洼）。
   - `lighting_ris.slang:evalAcceptedSample` 改为解析约去 `ndl` + `halfLen2 > 0` + `!isDeltaAlpha`，并给 Bounce 0 RIS 增加 `2.0×` 护栏。
   - `world.rgen` 为全部 `bounce > 0` 太阳/月亮 NEE 补齐 `clampIndirectContribution` 并施加渐进 `S→S` 粗糙度正则化（`rough >= 0.25`，完全保留纯镜面与 PSR 链）。
   - 手持光源分离软阴影抖动（`±0.08 m`，带切平面兜底）与未抖动球心方向 + Karis 球面粗糙度展宽 `saturate(rough + R / max(2d, 0.1))`，Bounce 0 护栏收敛至 `1.5×`。
3. **验证与部署**：
   - `gradle compileShaders test jar`（`5m 43s`）：JUnit **`325/325`**（70 类，0 失败/错误/跳过），`spirv-val --target-env vulkan1.2` **`55/55`**，**8/8** Python/Slang 回归全通过（含 `test_light_presample.py` `3072+512` `max_rel=1.49e-08`、`test_psr_actual.py` `171/171`），JAR（`38,629,311 B`）含 `55` SPV、`fabric.mod.json` 与 3 份 Windows DLL。
   - 原子部署：**`caustica-0.5-mc26.3-stage4rb-b1inline-sharc-firefly-20261219-161844.jar`**（SHA-256 `2453229d1c43e234519b813fca9822e41707adf9603e1be407c879888ca3ef89`），旧 Stage 4-R A 包已禁用为 `.jar.disabled`。




