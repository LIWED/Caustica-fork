# 26.3 Pass B / RIS / SER 性能演进与 Nsight 追踪分析（2026-11-30 至 2026-12-06）

本文记录 `codex/mc26.3-perf-opt` 分支在 Pass A 将 `air_field` 压入约 `2 ms` 后，自 2026-11-30 起围绕 **Pass B（[world.rgen.slang](../../shaders/world/world.rgen.slang)）、RIS 光源采样（[lighting.slang](../../shaders/world/lighting.slang) / [presample_local_lights.comp.slang](../../shaders/world/presample_local_lights.comp.slang)）与 Shadow SBT（[world_shadow.rahit.slang](../../shaders/world/world_shadow.rahit.slang)）** 的连续优化与 14 份 NVIDIA Nsight Graphics GPU Trace 实测对比。

## 1. 测试口径与共同前提

- **统一场景与设置**：街道户外固定视点，内部光追分辨率 `1485×818`（显示输出 `2560×1411`）、1 SPP、8 弹（`bounces=8`）、8 个 RIS 候选（`candidates=8`）、DLSS-RR 开启、体积空气雾关闭（`fogMask=0`）、约 44.6k 发光面（`2026-12-06` 日志实测 `lights=44650`）。
- **时钟稳定性**：全部 14 份 Trace 中 GPU 频率高度一致——`gpc` 稳定在 `1919.7–1919.9 MHz`，`sys` 在 `1690.1–1694.6 MHz`，`dram` 固定 `8162.8 MHz`。
- **已知采集差异说明**：
  - `1202-P1q#2`（含 HUD 与手持烟花）及之前 Trace 为开启 HUD 采集；`1204-P0F` 与 `1206-P1F` 抓帧时隐藏了 HUD（按 `F1`）。
  - `1206-P1F` 于 `2026-12-06 10:37:47..49` 完成完整 `1485×818` 抓帧（`frame.gpu_time_ms = 19.943 ms`）；`latest.log` 中 `10:37:51..53` 的 `495×278` 记录发生在抓帧结束并将窗口缩放至 `854×480` 之后，不影响本 Trace 数据有效性。

## 2. 14 份 Nsight GPU Trace 全量对比

所有指标均直接读自 `E:\NVIDIA Nsight Graphics\documents\*.ngfx-gputrace`（通过 `ngfx-mcp` 导出）。

| 简称 | Trace 文件 | 整帧 (ms) | Pass A (ms) | Pass B (ms) | DLSS-RR (ms) | smsp Inst | Warp Eff | reg_alloc | GCC | LTS Hit | DRAM | rtcore | world.rgen 样本 (占比) | Traversal 样本 | AnyHit 样本 | 后端形态 |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `1129-O3` | `26.3-passa-o3-airfield-test-20261129-231508` | 28.859 | 5.135 | 14.401 | 8.127 | 1739.3M | 86.76% | 29.88% | 3.59% | 92.97% | 35.11% | 21.94% | 607,384 (25.5%) | 340,022 | 28,836 | 基线 |
| `1130-RIS` | `26.3-passb-ris-pool-test-20261130-194250` | 28.222 | 5.116 | 13.850 | 8.132 | 1657.9M | 88.55% | 29.86% | 4.39% | 92.60% | 36.74% | 23.61% | 543,016 (23.2%) | 359,889 | 30,682 | 基线 |
| `1130-AB` | `26.3-passab-opt-test-20261130-205840` | 24.544 | 2.165 | 12.766 | 8.470 | 1389.6M | 86.39% | 29.31% | 5.74% | 94.62% | 24.92% | 15.44% | 597,861 (30.2%) | 226,549 | 15,626 | Mode B |
| `1201-UBO` | `26.3-worldpush-ubo-test-20261201-201919` | 21.977 | 1.688 | 11.005 | 8.112 | 1369.4M | 86.85% | 28.39% | 4.79% | 92.94% | 28.01% | 17.19% | 422,806 (23.4%) | 237,094 | 20,705 | Mode B |
| `1201-Unroll` | `26.3-p0-water-unroll-test-20261201-205034` | 23.004 | 1.759 | 11.748 | 8.419 | 1373.2M | 86.61% | 28.45% | 5.59% | 93.24% | 26.10% | 16.59% | 456,019 (24.4%) | 243,757 | 21,947 | Mode B (回退) |
| `1201-P0live` | `26.3-p0-livestate-test-20261201-213052` | **19.168** | 1.605 | 8.316 | 8.116 | 1292.3M | 87.73% | 25.85% | 3.23% | 91.49% | 24.24% | 18.22% | 259,916 (16.6%) | 200,379 | 17,773 | **Mode A** |
| `1201-P1coal` | `26.3-p1-layout-coalesce-test-20261201-225242` | 19.751 | 1.778 | 8.548 | 8.126 | 1304.8M | 87.91% | 26.11% | 3.42% | 91.19% | 24.59% | 18.76% | 268,866 (16.7%) | 217,865 | 18,583 | **Mode A** |
| `1202-P1ovlp` | `26.3-p1-overlap-test-20261202-212343` | 22.203 | 2.008 | 11.135 | 8.132 | 1372.7M | 86.66% | 28.96% | 5.88% | 93.70% | 26.03% | 15.58% | 480,849 (26.3%) | 211,976 | 12,913 | Mode B (回退) |
| `1202-P1lpool` | `26.3-p1-local-pool-test-20261202-221345` | 19.180 | **1.583** | 8.202 | 8.115 | **1274.7M** | **87.98%** | **25.11%** | 3.04% | 90.66% | 26.50% | 18.21% | **243,857 (15.7%)** | 200,974 | 10,075 | **Mode A** |
| `1202-P1q#1` | `26.3-p1-quad-single-test-20261202-225133` | 22.474 | 2.305 | 10.553 | 8.360 | 1373.5M | 86.54% | 27.69% | 5.01% | 93.06% | 27.22% | 16.98% | 419,096 (23.1%) | 235,183 | 22,926 | Mode B (同包#1) |
| `1202-P1q#2` | `26.3-p1-quad-single-test-20261202-225133-2` | 19.247 | 1.714 | 8.108 | 8.106 | 1307.0M | 87.69% | 25.52% | **3.01%** | 91.31% | 24.91% | 18.83% | 244,421 (15.5%) | 210,458 | 17,673 | **Mode A** (同包#2) |
| `1203-P0E` | `26.3-p0-shadow-sbt-test-20261202-233819` | 22.617 | 1.694 | 11.187 | 8.560 | 1364.6M | 86.72% | 27.10% | 5.09% | 93.20% | 26.07% | 16.59% | 416,920 (23.2%) | 235,302 | 18,927 | Mode B |
| `1204-P0F` | `26.3-p0f-passb-livestate-test-20261204-223331` | 19.790 | 1.949 | **7.968** | 8.648 | 1305.7M | 87.95% | 25.29% | 4.01% | 91.09% | **24.26%** | 16.59% | 288,556 (18.2%) | **174,076** | **6,539** | **Mode A** |
| `1206-P1F` | `26.3-p1f-ris-cull-pack-test-20261204-230918` | 19.943 | 2.070 | 8.258 | 8.541 | 1314.1M | 87.39% | 26.05% | 4.00% | 91.11% | 24.64% | 18.00% | 296,232 (18.4%) | 196,136 | 7,814 | **Mode A** |

> 注：`Pass A / Pass B / DLSS-RR` 在 Nsight 中分别为两个主要 `trace_rays` 动作与 `nv.ngx.dlssd.Evaluate` range（`range.gpu_time_ms`），此外每帧还有 `~1.0–1.4 ms` 的 TLAS 构建、presample compute、exposure/display/copy 与栅格/同步开销。`2026-12-03 P0-E` 起、`P0-F` 与 `P1-F` 中 `DLSS-RR` 稳定在 `8.54–8.65 ms`（高于 `12-01..02` 的 `8.11–8.13 ms` 约 `0.43–0.54 ms`），`P0-F` 与 `P1-F` 中 `GCC` 由 `3.0–3.4%` 变为 `4.00–4.01%`。

## 3. 重要现象：同一份 SPIR-V 存在离散双态（Mode A / Mode B）

`1202-P1q#1` 与 `1202-P1q#2` 使用**同一个 JAR 包**（`caustica-0.5-mc26.3-p1-quad-single-test-20261202-225133.jar`，Pass B Shader Hash 均为 `fd983ce18ccc2675`）与几乎一致的时钟（`1919.8 / 1691.7 / 8162.8 MHz`），重采后直接出现两档离散性能形态，整组 Trace 的非基线样本也严格分裂为两簇：

| 维度 | Mode A（`P0-live`, `P1-coal`, `P1-lpool`, `P1-q#2`, `P0-F`, `P1-F`） | Mode B（`PassAB`, `UBO`, `Unroll`, `P1-ovlp`, `P1-q#1`, `P0-E`） |
|---|---:|---:|
| Pass B 耗时 | `7.968 – 8.548 ms` | `10.553 – 12.766 ms` |
| 整帧 GPU 时间 | `19.168 – 19.943 ms` | `21.977 – 24.544 ms` |
| `world.rgen` 采样 (占比) | `243,857 – 296,232` (`15.5% – 18.4%`) | `416,920 – 597,861` (`23.1% – 30.2%`) |
| `smsp__inst_executed.sum` | `1274.7M – 1314.1M` | `1364.6M – 1389.6M` |
| `No Instructions` 停顿占比 | `2.72% – 3.34%` | `3.67% – 4.59%` |
| `register_allocation` 停顿 | `25.11% – 26.11%` (`221.9M – 239.4M`) | `27.10% – 29.31%` (`282.4M – 331.5M`) |
| `GCC` 吞吐占比 | `3.01% – 4.01%` | `4.79% – 5.88%` |
| `LTS` 扇区命中率 | `90.66% – 91.49%` | `92.94% – 94.62%` |
| Warp 有效道占比 | `87.39% – 87.98%` | `86.39% – 86.85%` |

- **原因推断**：同一 SPIR-V 下出现固定 GPU 频率却相差 `2.45 ms`、`~66.5M` 执行指令和 `No Instructions / GCC / register_allocation` 集体跃迁，符合 NVIDIA 光追管线驱动编译/调度在两种 SASS 寄存器分派或指令缓存调度布局之间的双稳态切换（见 [Bug 记录](../BUGS.md#pass-b-同-spir-v-双态性能跳变)）。因此，单次抓帧落入 `11 ms` 档（如 `1202-P1q#1` 与 `1203-P0E`）不能直接等同于源码退化；优化是否真正缓解压力，还需同时看 `spirv-dis` 跨 `TraceRay/SER` Live-State 与稳定落在 Mode A 时的表现。

## 4. 各阶段改造详情

### 4.1 全局 RIS 池与 Pass A/B 交接优化（2026-11-30，`af9a5f1` / `558be35`）

- [af9a5f1](../../shaders/world/presample_lights.comp.slang)：新增全局光源预采样 compute pass 与紧致结构（[light_common.slang](../../shaders/world/light_common.slang)、`RtLightPresampler`），将 Pass B RIS 全局候选读取转为顺序友好的预采样池查表。
- [558be35](../../shaders/world/segment.slang)：通过 `primaryHitAddr` 将 Pass A 主命中直接传递给 Pass B 跳过 `bounce==0` 重追（[world_primary.rgen.slang](../../shaders/world/world_primary.rgen.slang)、[world.rgen.slang](../../shaders/world/world.rgen.slang)）；并将 `WorldPush` 访问延迟读取、`air_field` 8×8×8 brick 请求合并。
- **效果**：Pass A 由 `5.135 ms` 降至 `2.165 ms`，整帧由 `28.859 ms` 降至 `24.544 ms`，DRAM 吞吐从 `35.11%` 降至 `24.92%`。

### 4.2 UBO 共享、Pass B 降 Live-State 与布局紧致化（2026-12-01，`1da070b`..`9b0b237`）

- [1da070b](../../shaders/world/world_push.slang)：将 `WorldPush` 绑定到 Set 0 Binding 12 UBO（[RtPipeline.java](../../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtPipeline.java)），跨 world RT 各阶段共享只读参数，Pass A 降至 `1.688 ms`，整帧降至 `21.977 ms`。
- [ff42baa](../../shaders/world/water.slang) / [cf8927a](../../shaders/world/water.slang)（**已回退**）：尝试手动展开 `water.slang` 波浪频谱循环以消除局部 `OpVariable`，但 Pass B 从 `11.005 ms` 恶化至 `11.748 ms`（整帧 `23.004 ms`，`GCC 5.59%`），随即回退。
- [f46aeff](../../shaders/world/world.rgen.slang)（`P0-live`）：缩减 Pass B `tracePath` 跨 `TraceRay` 活跃状态并清理循环 `OpPhi` 泄漏（联动 [air_field.slang](../../shaders/world/air_field.slang)、[lighting.slang](../../shaders/world/lighting.slang)、[native_surface.slang](../../shaders/world/native_surface.slang) 等）。**首次将运行稳定落入 Mode A**，Pass B 从 `11.005 ms` 陡降至 `8.316 ms`，整帧降至 `19.168 ms`。
- [9b0b237](../../shaders/world/light_common.slang)（`P1-coal`）：将 `LightGridCell` 压为 `8 B` 并向量化 RIS 光源加载，保持 Mode A（Pass B `8.548 ms`，整帧 `19.751 ms`）。

### 4.3 局部 RIS 索引池、单灯直编与 Shadow SBT 隔离（2026-12-02，`22bcbe1`..`a2e5377`）

- [22bcbe1](../../shaders/world/lighting.slang) / [f5b0874](../../shaders/world/lighting.slang)（**已回退**）：尝试在 `lighting.slang` 中手动展开交叠获取 `LightGridCell` 与成对局部 RIS 候选，导致体积膨胀与寄存器压力上升，抓帧回落 Mode B（Pass B `11.135 ms`，整帧 `22.203 ms`，`GCC 5.88%`），随即回退。
- [751b7db](../../shaders/world/presample_local_lights.comp.slang)（`P1-lpool`）：预采样紧致 `4 B` 每格局部 RIS 索引池，消除追踪阶段沉重的局部索引展开，回归 Mode A（Pass B `8.202 ms`，整帧 `19.180 ms`，`smsp Inst` `1274.7M` 与 `reg_alloc` `25.11%` 均为全系列最低）。
- [744a45e](../../shaders/world/lighting.slang)（`P1-quad`）：单光源网格直接在 Cell 中编码光源引用，局部池按 `uint4` 批量加载；第 1 次抓帧落入 Mode B（`10.553 ms`），第 2 次在完全同包下稳定于 Mode A，Pass B 降至 `8.108 ms`（整帧 `19.247 ms`）。
- [a2e5377](../../shaders/world/world_shadow.rahit.slang)（`P0-E`）：拆分 `ShadowPayload`（`12 B`）与独立 SBT 阴影阶段（[anyhit_common.slang](../../shaders/world/anyhit_common.slang)、[world_shadow.rahit.slang](../../shaders/world/world_shadow.rahit.slang)、[shadow.rmiss.slang](../../shaders/world/shadow.rmiss.slang)），`world_near_ser.rgen.spv` 体积由 `1,151,972 B` 减至 `1,148,844 B`。本次唯一抓帧 `1203-233819` 触发后端 Mode B（Pass B `11.187 ms`，`GCC 5.09%`，且叠加该会话起 `DLSS-RR` 由 `~8.11 ms` 增至 `8.560 ms` 导致整帧 `22.617 ms`），但在后续 `P0-F/P1-F` 中配合呈现出 AnyHit 采样由 `17,673–22,926` 降为 `6,539–7,814` 的持续收益。

### 4.4 `P0-F`：Pass B 跨 `TraceRay / SER` Live-State 压缩（2026-12-04，工作树实测包 `223331`）

在保留 Shadow SBT 改造的基础上，围绕 `world_near_ser.rgen.spv` 的 `TraceRay / OpReorderThreadWithHitObjectEXT` 挂起边界做结构性瘦身：

- [world.rgen.slang](../../shaders/world/world.rgen.slang)：
  - `tracePath` 直接接收 `PackedPathSegment` 并在 `main` 内消除冗余解包副本；将循环态（`bounce`、`indirectDepth`、内外水标志、`showCelestial`、`firstPerson`、`airVolumeConsumed`、`usePrimaryHit`、`twoPointFogPuffs`、PSR 状态等）全部压缩到单 `uint pathState`；介质消光维持 `rgb9e5`、折射率双通道压缩到 `fp16` `uint mediumIors`。
  - 延迟 `worldPush.maxBounces` / `risOn` / `rrStart` 读取并在发射边界外缩小中间向量生命周期，同时延迟 `cloudSunTransmittance()` 至 `vis > 0`（非主太阳探针路径）后执行。
- [cloud_volume.slang](../../shaders/world/cloud_volume.slang)：`cloudSunTransmittance` 增加 `push.cloudAnchor.z <= 0.0` 提前返回，将 `elevation` 与 `depthScale` 提到层循环外。
- **SPIR-V `world_near_ser.rgen.spv` Live-State 实测对比（`P0-E -> P0-F`）**：
  - `OpHitObjectTraceRayEXT`：`55 regs / 364 B` → **`30 regs / 212 B`**
  - `OpReorderThreadWithHitObjectEXT`：`54 regs / 360 B` → **`29 regs / 208 B`**
  - `water_volume OpTraceRayKHR`：`67 regs / 422 B` → **`47 regs / 282 B`**
  - `Sun NEE OpTraceRayKHR`：`60 regs / 384 B` → **`41 regs / 256 B`**
  - `RIS OpTraceRayKHR`：`57 regs / 372 B` → **`36 regs / 236 B`**
  - `SSS OpTraceRayKHR`：`56 regs / 368 B` → **`35 regs / 232 B`**
  - `Particle Sun OpTraceRayKHR`：`49 regs / 316 B` → **`28 regs / 180 B`**
  - `Particle RIS OpTraceRayKHR`：`48 regs / 300 B` → **`25 regs / 156 B`**
  - `traceGuide OpTraceRayKHR`：`54 regs / 316 B` → **`30 regs / 168 B`**
- **Nsight 实测表现（`26.3-p0f-passb-livestate-test-20261204-223331.ngfx-gputrace`）**：
  - 牢牢回到 **Mode A**，**Pass B GPU 时间降至全系列最低的 `7.968 ms`**（首次跌破 `8 ms`），整帧 `19.790 ms`（`DLSS-RR` `8.648 ms`，`Pass A` `1.949 ms`），DRAM `24.26%`、`Traversal` `174,076`、`AnyHit` `6,539`（`world.rahit` `3,622` + `world_shadow.rahit` `2,917`），Warp 效率 `87.95%`、`reg_alloc 25.29%`。

### 4.5 `P1-F`：RIS 背面剔除、内建 Half2 与 `pathState` 位域收尾（2026-12-06 抓帧，工作树当前启用的 `230918`）

在 `P0-F` 上继续追加以下工作树改动（部署包 `caustica-0.5-mc26.3-p1f-ris-cull-pack-test-20261204-230918.jar`，SHA-256 `8d50f964...`）：

- [world_common.slang](../../shaders/world/world_common.slang)：`packHalf2` / `unpackHalf2` 改为内建 `packHalf2x16(v)` / `unpackHalf2x16ToFloat(p)`（`world_near_ser` 中 `PackHalf2x16` 由 0 增至 6，`world_shadow.rahit.spv` / `world.rahit.spv` / `world.rmiss.spv` 等同步减少 `168 B`）。
- [lighting.slang](../../shaders/world/lighting.slang) & [trace.slang](../../shaders/world/trace.slang)：
  - 网格查找抖动将 3 次 `rndf` 压成 1 次 `pcg(proposalSeed)` 位域提取；
  - 全局池读取 `pw3` 前及局部灯 `pcg(seed)` 采样 `(s, t)` 前加入光源朝向/背面剔除（`dot(emitNrm, hitPos - center) <= -1.0e-5` 与 `dot(crossUV, ...)`），将局部 quad `(s, t)` 压成 1 次 `pcg`；
  - `localProbability <= 0.0` 时跳过 `mixProposalPdf()`、`evalLocalLight` 用 `invDist * (invDist * invDist)` 替换除法，并合并 `&` / `|` 位条件减少短分支（含 `trace.slang` 的 `waterReceiver` 检查）。
- [world.rgen.slang](../../shaders/world/world.rgen.slang)、[water_volume.slang](../../shaders/world/water_volume.slang)、[cloud_volume.slang](../../shaders/world/cloud_volume.slang)：消除 `tracePath` 内残留的 `indirectDepth` / `maxBounces` / `rrStart` / `risOn` / `curIors` 活变量，`water_volume` 峰值 live-state 再降到 **`44 regs / 270 B`**（Sun NEE `40 / 252`、RIS `35 / 232`、SSS `34 / 228`、Particle Sun `26 / 172`，`Particle RIS` 与 `traceGuide` 维持 `25 / 156` 与 `30 / 168`，`OpHitObjectTraceRayEXT` 与 `OpReorder` 保持 `30 / 212` 与 `29 / 208`）；`water_volume` 外提 `directSliceScale`，`cloudSunTransmittance` 加 `opticalDepth >= 9.0` 截断。

**`P1-F`（`1206-230918`）vs `P0-F`（`1204-223331`）实测结论**：

1. **保持在 Mode A，但帧时间与 Pass B 未比 `P0-F` 更快**：整帧 `19.943 ms`（`+0.153 ms` vs `P0-F`），Pass B `8.258 ms`（`+0.290 ms`；抓帧时刻日志均值 `8.503 ms`），Pass A `2.070 ms`（`+0.121 ms`），`DLSS-RR` `8.541 ms`（`-0.107 ms`）。
2. **微架构正负抵消**：`P1-F` 成功将 `l1tex` 长计分板停顿压至 **`6.05%`（全 14 份最低）**，`lg_throttle` `0.25% -> 0.20%`，`XU` 指令从 `53.0M` 降至 `52.0M`；但同时新增的预剔除谓词算术使 `world_near_ser.rgen.spv` 扩大 `3,904 B`（`1,154,140 -> 1,158,044 B`），`reg_alloc` 停顿反弹 `25.29% -> 26.05%`（`230.7M -> 239.4M`），Warp 有效道占比由 `87.95% -> 87.39%`。在 `P1-F` 源码热点中，采样重心转向 `world_common.slang:342`（`18,532`）、`math.slang:122..124` `pcg`（`19,063`）和 `lighting.slang:278`（`7,470`），说明在局部预采样池下 `M=8` 时额外前置背面剔除的 ALU/分支开销几乎抵消了其省下的内存加载。
3. **跨会话镜头/云影扰动也贡献了部分遍历差值**：比对 `P0-F` 与 `P1-F` Trace 主截图（同为 `2560×1411` 无 HUD），即使做全图最优平移对齐（`dx=-7, dy=0`）仍有 `26.16%` 像素绝对差 `>20`（前景路面亮度均值从 `[43.4, 50.2, 56.3]` 升至 `[46.9, 53.2, 58.9]`），与之对应的是与 RIS 改动无关的光线遍历采样同步增多：`Ray Tracing Traversal` `174,076 -> 196,136`（`+12.7%`）、`rtcore` `16.59% -> 18.00%`、`world_shadow.rahit` `2,917 -> 4,324`（`+48.2%`），以及未改动目标的 Pass A 也多出 `0.121 ms`。

## 5. 当前状态与下一步建议

- **当前启用包**：`E:\Minecraft\.minecraft\versions\26.3-Fabric 0.19.5\mods\caustica-0.5-mc26.3-p1f-ris-cull-pack-test-20261204-230918.jar`（SHA-256 `8d50f96474e8c5f52d3869f3e25790c5cc4112be8c6377aa44a66b3298421f44`）。
- **验证覆盖范围**（`P1-F` 构建时观测）：`run_13_regressions.py`（13/13 通过，`test_light_presample` `max_rel=2.98e-08`、`max_pdf_err=0.00e+00`）、`scripts/test_cutout_coverage.py`（16 个 CPU 用例与宿主集成检查通过）、`compileShaders -PcausticaLightingProbe=true` 与 `gradle test build` 通过。`P0-F` 与 `P1-F` 改动当前位于工作树且尚未提交。
- **后续方向**：
  1. 在 `M=8` 与当前紧凑局部索引池条件下，`lighting.slang` 的 RIS 加载占比已不再是核心矛盾；继续围绕全局/局部候选加前置几何判断容易推高 `reg_alloc` 与分支分歧，建议评估保留 `P0-F` 与内建 `packHalf2x16` / `water_volume` 循环外提取，同时决定是否简化/回退 `P1-F` 中收益中性甚至负向的 `lighting.slang` 前置剔除逻辑。
  2. 当前渲染总帧 `19.94 ms` 的主导项分布为：`DLSS-RR` `8.54 ms`（~42.8%）、`Pass B` `8.26 ms`（~41.4%）、`Pass A` `2.07 ms`（~10.4%）、`TLAS+Compute+显示` 约 `1.07 ms`。继续压缩 `Pass B` 应优先面向减少总 `TraceRay`/阴影射线触发次数，以及清理 `world.rgen` 跨 `OpTraceRayKHR` / SER 仍常驻的 ~80–100 B 核心循环外与 `payload` 状态，而非继续细碎拆改 RIS 循环内部算术。

---

## 7. P0-F / P1-F 收尾审计与稳定性能基线定稿（2026-12-06）

按照“Distant Horizons 远景光追性能优化任务书”前置要求，对 `P0-F` 与 `P1-F` 工作树全量未提交改动执行了精度/无偏性回归、SPIR-V 逐项消融与全量构建验证，仅保留**无偏且具有真实编译/活跃状态收益**的修改后定稿提交。

### 7.1 精度与统计正确性审查结果

| 改动项 | 所属 | 验证规模与方法 | 实测误差 / 结论 | 处置 |
|---|---|---|---|---|
| 介质压缩（`rgb9e5` 消光 + `fp16` `mediumIors` + `uint pathState`） | `P0-F` | 10,000 组随机水体/玻璃 Slang/Python 数值对照 | `water_max(d<=64)=0.007540`，`glass_max(d<=2)=0.011559`，极端 32 格饱和染玻 `0.089187`；`max \|F0_fp16 - ref\|=1.437e-04`。且 Pass A -> Pass B 的 [PackedPathSegment](../../shaders/world/segment.slang) 原已采用 `rgb9e5 + fp16`，无新增精度退化 | **保留** |
| 内建 `packHalf2x16` / `unpackHalf2x16ToFloat` | `P1-F` | 10,000 组 `slangc -target cpp` 位级往返对照（含 `±0`、次正规、`±65504`） | `0 / 10,000` 位/数值不一致；`world_near_ser` 消融可独立节省约 `141` 条非调试 ops 与 `-168 B` 次级着色器体积 | **保留** |
| 云太阳透射早停与外部坐标复用（`opticalDepth >= 9.0` 等） | `P0-F/P1-F` | 10,000 组 [cloud_volume.slang](../../shaders/world/cloud_volume.slang) `slangc -target cpp` 对照 | `max_diff=1.157e-04`，`p99=1.590e-05`（`exp(-9.0)=1.234e-4` 尾部截断） | **保留** |
| 水体散射常量外提（`directSliceScale`） | `P1-F` | 10,000 组 [water_volume.slang](../../shaders/world/water_volume.slang) `slangc -target cpp` 对照 | `max_diff=7.451e-09`（约 1 ULP），`p99=1.863e-09`，`seed_mismatch=0` | **保留** |
| RIS 全局/局部 `invDist*(invDist*invDist)` 与 `localProbability > 0` 保护 | `P1-F` | 整数位逻辑与 10k 静态检查 | 分支改 `&`、几何项乘法等价 | **保留** |
| RIS `10-bit` `gridJitter` 与 `16-bit (s,t)` 量化 | `P1-F` | 解析均值推导 + 6 组 × 100k Monte Carlo 对照 | `10-bit` `jitter01 - 0.5` 在 `[0, 1023]/1024 - 0.5` 引入固定 **`-1/2048`（`-4.88e-4`）**格点偏差；`16-bit (s,t)` 引入 **`-1/65536`（`-1.53e-5`）**网格系统负偏；且未带来实测收益 | **已回退**（恢复连续 `rndf`） |
| RIS 全局/局部 `hitPos - center` 背面预剔除 | `P1-F` | 100k 边界样本 + `world_near_ser` 逐项 SPV 消融 | 与原有 `cosDot <= 0` 相比虽 `preCullMismatches=0`，但增加了循环分歧与着色器体积（`+592 B`、`+12` ops），且实机 `P1-F` 出现 `reg_alloc 25.29%->26.05%`、`warp 有效道 87.95%->87.39%`，净耗时反略慢于 `P0-F` | **已回退** |
| [world.rgen.slang](../../shaders/world/world.rgen.slang) `risOn` 去重调位 | `P1-F -> 修正` | `world_near_ser.rgen.spv` Live-State 消融 | 将 `risOn` 从介质分支后微调至 `MATERIAL_PARTICLE` 分支之前（位于 `water_volume` 与 `dielectric` `OpTraceRayKHR` 之后、`MATERIAL_PARTICLE` 与主表面之前），既消除了粒子分支内重复读取 `WorldPush.risCandidates`/`lightCount`，又避免让 `risOn`/`maxBounces`/`rrStart` 跨越 `water_volume` 阴影射线（保留 `P1-F` 压低后的 `270 B / 69 dwords` 峰值活跃态） | **保留修正版** |

### 7.2 消融实测对比（`world_near_ser.rgen.spv`）

| 版本 | 字节数 | 非调试代码指令（函数内） | `OpPhi` | `OpLoad` | Top-4 `TraceRay` 活跃寄存器态（Bytes / Dwords） |
|---|---:|---:|---:|---:|---|
| `P0-F` 归档包（`223331`） | 1,154,140 | 11,737 | 689 | 372 | `282 B (72)` / `256 B (64)` / `236 B (59)` / `232 B (58)` |
| `P1-F` 原工作树（`230918`） | 1,157,880 | 11,766 | 694 | 375 | `270 B (69)` / `252 B (63)` / `232 B (58)` / `228 B (57)` |
| 回退 `lighting` 位压缩与预剔除 | 1,157,288 | 11,754 | 694 | 375 | `270 B (69)` / `252 B (63)` / `232 B (58)` / `228 B (57)` |
| 整循环上提 `maxBounces`/`rrStart` | 1,155,844 | 11,727 | 692 | 372 | `282 B (72)` / `256 B (64)` / `236 B (59)` / `232 B (58)`（回涨） |
| **最终稳定基线（`risOn` 置粒子分支前）** | **1,156,640** | **11,729** | **692** | **372** | **`270 B (69)` / `252 B (63)` / `232 B (58)` / `228 B (57)`** |

> 最终稳定基线相对 `P0-F` 在非调试函数体指令（`11,729 vs 11,737`，`-8`）、`OpLoad`（`372` 持平）与 4 个最热 `TraceRay` 挂起边界寄存器态（`282->270 B` 等全线收窄）上同时取得严格占优，且 `world_near_primary` 降至 `12,701` ops（`-111`）、`world_primary` 降至 `24,678` ops（`-312`）。

### 7.3 稳定基线构建产物、验证范围与 DH-0 启动准备

- **最终验证并部署基线 JAR**：`caustica-0.5-mc26.3-passb-baseline-20261206-114005.jar`（SHA-256 `ba9d538288adb62f7aa6d4231a53608c3fb8d213596d274a54bae10afcef492c`，含 `49` 份已校验 `.spv` 与 `ngxshim.dll` / `nvngx_dlssd.dll` / `nvngx_dlssg.dll`）。已替换启用并禁用旧版 `p1f` 包（保留为 `.jar.disabled`）。
- **自动化验证结果**（均于最终着色器编辑后复跑通过；其中 Python 13 项与 Cutout 16 项于最近一次仅 `lighting.slang`/`world.rgen.slang` 收尾编辑后重跑通过，Gradle 与 `check_water_volume.py` 于构建后再次确认）：
  - Gradle `:test --rerun-tasks build`：`67` suites / `309` tests，`failures=0, errors=0, skipped=0`；`49/49` SPIR-V `spirv-val --target-env vulkan1.2` 通过。
  - `run_13_regressions.py`：`13/13 PASSED`。
  - [test_cutout_coverage.py](../../scripts/test_cutout_coverage.py)：`16/16 PASSED`。
  - `water_volume` 10k 对照：`max_diff=7.451e-09`、`seed_mismatch=0`；`cloud_volume` 10k：`max_diff=1.157e-04`；`packHalf2x16` 10k：`0` 不一致。
  - **已知未通过项（范围如实标注）**：[test_lod_rt_shader.py](../../scripts/test_lod_rt_shader.py) 在第 71 行断言失败（`assert [field["name"] for field in tail]==["lodTableAddr","lodCoverageAddr","lodCoverageOrigin","lodCoverageDims"]`），系既往提交（`af9a5f1`、`558be35`、`751b7db`）在 `WorldPush` 末尾追加 `lightGlobalPoolAddr`、`primaryHitAddr`、`lightCellPoolAddr` 后该旧测试脚本未同步，非本次收尾引入。
- **稳定基线 `GENERAL` vs `NEAR_ONLY` SPIR-V 对照（函数内非调试执行指令数）**：
  - `Pass A`：`24,678`（`OpPhi 1,852` / `OpLoad 566`） vs `12,701`（`OpPhi 824` / `OpLoad 278`），差值 **`+11,977`（+94.3%）**。
  - `Pass B SER`：`21,275`（`OpPhi 1,530` / `OpLoad 622`） vs `11,729`（`OpPhi 692` / `OpLoad 372`），差值 **`+9,546`（+81.4%）**。
  - `Pass B TraceRay`：`21,237` vs `11,691`（**`+9,546`**）。
  - `Cloud Pass A`：`24,194` vs `12,217`（**`+11,977`**）。
  - `Cloud Pass B SER`：`21,397` vs `11,851`（**`+9,546`**）。
- **DH 优化分支与 DH-0 基准协议**：已从本稳定基线提交新建独立工作树与分支（不再基于落后 68 个提交的旧 `Caustica-dh-perf-opt`），现存切换开关可直接用于 DH-0 A/B/C/D 四组实机抓帧：
  - `-Dcaustica.rt.gpuRawTimings=true -Dcaustica.rt.gpuStageTimings=true`（A/B/C/D 全开）
  - D 组额外增加 `-Dcaustica.rt.forceGeneralWorldShaders=true`（普通 DH 关 + 远景光追关 + 强制使用 `GENERAL` Shader）
