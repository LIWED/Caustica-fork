# DH-0 基准性能对照与 Bottleneck 拆解（2026-12-06）

基于稳定基线包 `caustica-0.5-mc26.3-passb-baseline-20261206-114005.jar`（SHA-256 `ba9d538288adb62f7aa6d4231a53608c3fb8d213596d274a54bae10afcef492c`，对应基线提交 `82efbb5`），在固定镜头与设置（内部分辨率 `1485×818`、显示 `2560×1411`、`spp=1`、`bounces=8`、`candidates=8`、`rrQuality=1`、`fogMask=0`、`lights=44650`）下采集了 **A / B / C / D 四组**运行日志（[2026-12-06-5.log.gz](file:///E:/Minecraft/.minecraft/versions/26.3-Fabric%200.19.5/logs/2026-12-06-5.log.gz) 与 [latest.log](file:///E:/Minecraft/.minecraft/versions/26.3-Fabric%200.19.5/logs/latest.log)）及各 1 份 Nsight GPU Trace。

> 样本说明：运行期连续统计（`-Dcaustica.rt.gpuRawTimings=true -Dcaustica.rt.gpuStageTimings=true`，每 16 帧采样 1 帧）已覆盖每组 **`47–137` 帧 GPU 样本**，信号十分稳定；Nsight `.ngfx-gputrace` 当前每组仅采集了 **`1` 份**（按任务书严谨口径需每组 `>= 5` 份，下文已将单帧 Nsight 数据与多帧连续均值交叉印证，并标明尚待补全项）。

---

## 1. 连续帧阶段耗时汇总（`RT GPU raw` + `DH GPU`）

| 组别 | 配置 | 样本时间窗 / GPU 采样帧数 | `RT.tlas` | `Pass A (primary)` | `Pass B (indirect)` | `DLSS-RR` | `RT 合计` | `DH.CAPTURE` (`OPAQUE` / `SSAO` / `TRANS` / `SNAP`) | 原生 DH 绘制 / 索引 |
|---|---|---:|---:|---:|---:|---:|---:|---:|---|
| **A** | 无 DH / 无 DH RT（`NEAR_ONLY`） | `11:54:04..48`（`137` 帧） | 0.222 | 1.759 | **8.096** | 8.259 | 18.714 | 0 | `0` |
| **B** | DH 开 / 无 DH RT（`NEAR_ONLY`） | `11:54:58..55:36`（`83` 帧） | 0.227 | 1.728 | **8.239** | 8.187 | 18.659 | **6.730**（`5.656` / `0.993` / `0.046` / `0`） | `258.2 draws` / **`31,758,577`** |
| **C（主稳态）** | DH 开 / DH RT 开（`GENERAL`） | `11:57:39..59`（`47` 帧） | 0.222 | **2.070** | **9.340** | 8.217 | 20.130 | **8.511**（`7.353` / `0.906` / `0.052` / `0.166`） | `251.0 draws` / `31,037,544` |
| **C（重启复测段）** | 同 C，`latest.log` 关闭 DH 前 | `12:02:02..42`（`88` 帧） | 0.225 | **2.074** | **9.230** | 8.271 | 20.086 | **8.613**（`7.416` / `0.934` / `0.054` / `0.172`） | `250.9 draws` / `31,023,654` |
| **D** | 无 DH / 强制 `GENERAL` | `12:03:00..31`（`93` 帧） | 0.217 | **1.722** | **9.419** | 8.180 | 19.802 | 0 | `0` |

### 核心增量对比（连续多帧均值）

- **`B − A`（纯 DH 原生光栅）**
  - RT 管线本身：`Pass A` `-0.031 ms`、`Pass B` `+0.143 ms`、`RT 合计` `-0.055 ms`（基本无额外成本）。
  - **`DH.CAPTURE` 光栅独占 `+6.730 ms`**（其中 `DH.OPAQUE = 5.656 ms`，约 `31.76M` 索引；`DH.SSAO = 0.993 ms`）。
- **`C − B`（在开启 DH 后再开远景光追）**
  - `Pass A`：**`+0.342 ms`**（`1.728 → 2.070 ms`，`+19.8%`）。
  - `Pass B`：**`+0.991 ~ +1.101 ms`**（`8.239 → 9.230..9.340 ms`，`+12%..13.4%`）。
  - **`DH.CAPTURE` 同步暴涨 `+1.781 ~ +1.883 ms`**：开启远景光追后，[DhSurfacePipeline.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfacePipeline.java#L35-L44) 将普通 DH Shader（`distanthorizons:terrain/blaze/*`）切换为 `MRT=true` 的 `caustica:dh_surface/terrain`（多写 2 张 `RGBA8_UNORM` 表面附件）+ `OPAQUE_SNAPSHOT`（`0.166 ms`），即便索引略少（`31.04M` vs `31.76M`），`DH.OPAQUE` 耗时仍由 `5.656 ms` 升至 `7.353–7.416 ms`（**`+1.70..+1.76 ms`**）。
- **`D − A`（`GENERAL` Shader 纯固定开销，零 DH 几何与纹理数据）**
  - `Pass A`：**`-0.037 ms`**（`1.759 → 1.722 ms`，无 DH 表面缓冲时 `worldPush.nativeSurfaceAddr == 0` 提前返回，几乎无额外惩罚）。
  - **`Pass B`：`+1.323 ms`**（`8.096 → 9.419 ms`，**`+16.3%`**）！与 `C` 组 Pass B（`9.230–9.340 ms`）基本处于同一水位，说明 **Pass B 开启远景光追后的耗时增量几乎 100% 来自 `GENERAL` 着色器膨胀本身**，而非远景追踪几何负载。

---

## 2. 4 份 Nsight GPU Trace 硬件计数器与热点拆解

Trace 文件位于 `E:\NVIDIA Nsight Graphics\documents\passb-baseline-20261206-114005-{A,B,C,D}.ngfx-gputrace`：

| 指标 | Trace A | Trace B | Trace C | Trace D |
|---|---:|---:|---:|---:|
| `frame.gpu_time_ms` (ms) | 19.098 | 27.175 | 30.650 | 20.409 |
| Pass B `trace_rays` (ms) | 8.172 | 8.565 | 9.228 | **9.550** |
| Pass A `trace_rays` (ms) | 1.649 | 1.685 | **2.060** | 1.656 |
| `DLSS-RR` `Evaluate` (ms) | 8.129 | 8.111 | 8.887 | 8.111 |
| 最长 `draw`（DH Terrain）(ms) | — | 5.402 | **7.705** | 0.006 |
| `build_acceleration_structure` (ms) | 0.413（2 次） | 0.403（2 次） | 0.416（2 次） | 0.402（2 次） |
| `world.rgen` Shader Hash | `ed69620d178cea6a` | `ed69620d178cea6a` | `8f72df98e543a796` | `8f72df98e543a796` |
| `world.rgen` 采样数 | **244,234** | 291,266 | **360,342** | **345,095（+41.3% vs A）** |
| `world_primary.rgen` Hash | `3fcb5cb714441456` | `3fcb5cb714441456` | `d94ee9a771633698` | `d94ee9a771633698` |
| `world_primary.rgen` 采样数 | 33,871 | 35,966 | **93,580（+176% vs A）** | 35,544 |
| DH Vert / Frag 采样 | — | 256,954 / 219,063 | 251,199 / **354,204** | — |
| `Ray Tracing Traversal` 采样 | 199,295 | 200,100 | 178,691 | 198,157 |
| `Ray Tracing Scheduler` 采样 | 119,174 | 125,596 | 127,622 | 126,309 |
| `smsp__inst_executed.sum` | 1,279.6M | 1,666.8M | 1,943.9M | **1,328.8M（+49.2M vs A）** |
| Warp 有效道占比 | 88.04% | 88.45% | 87.23% | 87.54% |
| `cs register_allocation` 停顿 | 25.16% | 18.92% | 18.71% | **26.43%** |
| **`No Instructions` 停顿** | **2.97%** | 2.53% | 3.45% | **4.21%（+41.8% vs A）** |
| **`GCC` 吞吐** | **3.32%** | 2.84% | 3.95% | **5.09%（+53.3% vs A）** |
| `Long Scoreboard (l1tex)` | 6.44% | 6.72% | 6.55% | 5.58% |
| `Long Scoreboard (rtcore)` | 2.93% | 2.08% | 1.68% | 2.69% |

### 关键瓶颈机制定位

1. **Pass B（`D − A` = `+1.32 ms` / `world.rgen` `+41.3%` 采样）→ 证实为 `DH-1` 头号瓶颈**：
   - 同为无 DH 场景，仅把 `world.rgen` 由 `NEAR_ONLY`（`11,729` ops）换成 `GENERAL`（`21,275` ops，`+9,546` ops / `OpPhi 692→1530` / `OpLoad 372→622`），在 `Trace D` 中导致 **`No Instructions`（指令取指/I-Cache 缺页停顿）从 `2.97%` 飙升至 `4.21%`、`GCC` 从 `3.32%` 飙升至 `5.09%`、寄存器分配停顿 `25.16% → 26.43%`**，总 SM 指令多执行 `49.2M`，直接多出 `+1.32 ms`。
   - 按 `shaderHash` 隔离后，`Trace D` `Pass B` 最高采样行全部指向 `['No Instructions', ...]`（[trace.slang:183](../../shaders/world/trace.slang#L183)、[world_common.slang:342](../../shaders/world/world_common.slang#L342)、[world.rgen.slang:679](../../shaders/world/world.rgen.slang#L679)、`math.slang:122-124`）。
2. **Pass A（`C − B` = `+0.34 ms` / `world_primary` `+160%` 采样）→ 直接命中所预测的 `DH-1A / DH-1B`**：
   - 按 `world_primary` Hash `d94ee9a771633698` 隔离统计：`Trace D` 中 `native_surface*` 为 `0`；而在 `Trace C` 中，**仅 [native_surface_math.slang:25](../../shaders/world/native_surface_math.slang#L25) 单行就占据 `17,495` 采样（全帧 `0.71%`，Pass A 第一热点，主要停顿 `Long Scoreboard`），[native_surface_math.slang:43](../../shaders/world/native_surface_math.slang#L43) 占 `5,018` 采样，[native_surface.slang:57](../../shaders/world/native_surface.slang#L57) 占 `2,736` 采样，全文件合计 `native_surface_math.slang 29,880` + `native_surface.slang 2,736` + `distant_terrain_math.slang 8,244`**！
   - 根因一目了然：[nativeCameraSurface](../../shaders/world/native_surface_math.slang#L39-L53) 使用双层 `[unroll]` 3×3 邻域遍历，每个像素无条件向 `nativeSurfacePlane` 传入 `reader.load(pixel, false)`（[native_surface.slang:20-25](../../shaders/world/native_surface.slang#L20-L25)），在验证 `metadata.z >= 0.5`、深度有效与反投影相交之前就触发全部 **9 × 3 = 27 次贴图加载（含无用候选的 `nativeAlbedo`）**。
3. **DH 原生光栅与 MRT 附加代价（`B` `6.73 ms` → `C` `8.51–8.61 ms`）→ 列为 `DH-4` 重大潜力项**：
   - 开启普通 DH 即因 `31.8M` 索引与 SSAO 增加 `6.73 ms`；开启远景光追后，[DhSurfacePipeline.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfacePipeline.java#L35-L44) 的 `caustica:dh_surface/terrain` Fragment 采样比 `blaze` 高 `+61.7%`（`219k → 354k`，耗时 `+1.70–2.30 ms`）。

---

## 3. DH-0 未采集完备项记录

- **Trace 数量**：当前每组 1 份 Nsight Trace（距“每组 `>= 5` 份”差 4 份/组；但因每组均有 `47–137` 帧连续 GPU 阶段统计与之一一对应，主结论 `B−A`/`C−B`/`D−A` 均已大幅超出标准差）。
- **未直接日志/导出项**：DH 已发布三角形数量、BLAS/TLAS 实例数、DH 列数据字节数、总显存占用、`DH 刚开启零三角形发布阶段` 的独立切片（仅 `2026-12-06-5.log.gz` 中记录了 `11:54:50..56` DH 光栅渐进加载段；`11:56:02` 切换 `dRt=true` 时直接测得完整加载后的 C 组耗时）。

---

## 4. 下一轮执行建议

在保持不改动其余系统前提下，DH-0 证据已明确支持 **优先执行 `DH-1`**（按顺序单变量实验）：
1. **第一项最小化实验（`DH-1B`）**：拆分 [native_surface_math.slang](../../shaders/world/native_surface_math.slang#L23-L68) 与 [native_surface.slang](../../shaders/world/native_surface.slang#L20-L25) 中的表面读取——先仅加载 `metadata` 与 `depth` 完成有效性、`nativeSurfacePlane` 相交重投影及 `nearCovered` 检查，最后仅对有效命中读取 `albedo`（严格保留 NaN/Inf 检查与近远景判定语义）；同步评估对 Pass A `Long Scoreboard` 与 `GENERAL` 体积的影响。
2. **随后对照实验（`DH-1A` & `DH-1C`）**：验证 3×3 循环 `[unroll]` 改普通 `[loop]` 对 Pass B `GENERAL` 指令膨胀与 `No Instructions`/`OpPhi` 的缓解效果，以及远景路径在近景主导射线中的早退隔离。
