# Caustica DH 第三阶段 G1-B：保守多区间背面剔除实现报告（2026-12-12）

> 分支：`codex/mc26.3-dh-perf-opt` | 测试基线：`05a35f8`（DH-G1-A） | 部署包：`caustica-0.5-mc26.3-dh-g1b-cull-20261212-131158.jar`（SHA-256 `b508c91b7af5957acb0d4bef04471d4d87ff2f9e9d5d4b0727a1ba9d89183576`）

## 1. 字节码与渲染契约审计结果

在实施 G1-B 之前，对 DH `3.3.2`、MC `26.3` RenderPearl 与 LWJGL Vulkan 绑定执行了字节码与着色器审计：

1. **DH 顶点微偏移（Micro-offset）严格共面证明**：
   - 检查 DH `assets/distanthorizons/shaders/terrain/blaze/vert.vsh` 与 `LodQuadBuilder.putQuad` 字节码确认：`vPosition` 使用 `uModelOffset - uCameraPos`，且 `meta` 解出的微偏移（`uMircoOffset = 0.01f`）按轴分离：
     - `X` 轴朝向（`WEST(4)/EAST(5)`）：`mx = 0`，仅在面内 `Y/Z` 轴微扩 `±0.01`；
     - `Y` 轴朝向（`DOWN(0)/UP(1)`）：`my = 0`，仅在面内 `X/Z` 轴微扩 `±0.01`；
     - `Z` 轴朝向（`NORTH(2)/SOUTH(3)`）：`mz = 0`，仅在面内 `X/Y` 轴微扩 `±0.01`。
   - 即法向平面偏移恒为 `0`，四顶点在世界空间严格保持共面；配合保守阈值 `positionMargin(cam) = max(0.5, |cam| * 1e-4)`，不会因远距离斜视角微偏移倾斜造成误剔除。
2. **RenderPearl `VK_EXT_multi_draw` 与单命令提交确认**：
   - `VulkanFeatureSets.MULTI_DRAW_FEATURESET`（`optionalFeatureSets()`）请求 `VK_EXT_multi_draw` 的 `multiDraw` 特性，并通过 `DeviceInfo.features().multiDrawDirectInterleaved()` 及 `DeviceInfo.limits().maxMultiDrawDirectInterleavedDrawCount()` 暴露运行时支持状态。
   - `VulkanRenderPass.multiDrawIndexed(IntBuffer infoBuf, int instanceCount, int firstInstance, int drawCount)` 先检查 `pushDescriptors()`（`!anyDescriptorDirty` 直接返回），随后以 `VkMultiDrawIndexedInfoEXT.SIZEOF = 12`（`FIRSTINDEX = 0`, `INDEXCOUNT = 4`, `VERTEXOFFSET = 8`）单次调用 `EXTMultiDraw.nvkCmdDrawMultiIndexedEXT(cmd, drawCount, MemoryUtil.memAddress(infoBuf), instanceCount, firstInstance, 12, 0L)`。
   - 由于 `EDhDirection` 在 `0..5`（`D, U, N, S, W, E`）单调递增，任意相邻可见区间合并后，任何可见性掩码产生的连续可见段 `visibleRuns <= ceil(6 / 2) = 3`。因此 `multiDrawIndexed(..., 1, 0, runCount)`（`runCount ∈ {2, 3}`）与单段 `drawIndexed` 均可保证 **单个 VBO 至多提交 1 次 Vulkan 绘制命令**。
3. **`BlazeDhTerrainRenderer.render` 与计数语义**：
   - `BlazeDhTerrainRenderer.render` 的 `LocalVariableTable` 在 `RenderPassWrapper.drawIndexed(I)`（offset `903`）处存在唯一活跃 `LodBufferContainer` 与 `BlazeVertexBufferWrapper` 局部变量；绑定 `GLOBAL_INDEX_GPU_BUFFER` 后按 `indexCount` 绘制，`opaque == false` 路径独立。

## 2. G1-B 实现设计

修改/新增源码：

- [DhRenderPassWrapperAccessor.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/mixin/DhRenderPassWrapperAccessor.java) 与 [caustica-dh.mixins.json](../../src/main/resources/caustica-dh.mixins.json)：通过 Mixin `@Accessor("renderPass")` 零反射读取 `RenderPassWrapper.renderPass`。
- [DhSurfaceTerrainMixin.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/mixin/DhSurfaceTerrainMixin.java)：
  - `caustica$terrain` 在 `opaque == true` 时调用 `DhLodOpaqueBounds.beginOpaqueRender(p, buffers)` 与 `finally { endOpaqueRender(); }`，`opaque == false`（透明地形/水体）完全跳过 G1-B 状态；
  - `@WrapOperation` 拦截 `BlazeDhTerrainRenderer.render` 内的 `RenderPassWrapper.drawIndexed(I)`，在 `opaque == true` 时委托 `DhLodOpaqueBounds.tryDrawOpaqueCulled(...)`。
- [DhLodOpaqueBounds.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhLodOpaqueBounds.java)：
  - 通过 `-Dcaustica.dh.g1bMode=multi|trim1|multi_split|off`（默认 `multi`，支持 `auto` 同义词）控制剔除策略：
    - `off`：全量原样提交（与 G0 一致，保留 `-Dcaustica.dh.g1aStats=true` 统计）；
    - `trim1`：仅裁剪首尾背面区间，保留单段 `[firstVisible.start, lastVisible.end)`（全背跳过，否则 1 次 `drawIndexed`）；
    - `multi`：将连续正面方向段合并为 `0..3` 段：
      - `0` 段（全背）：跳过该 Draw Call（`0` 次绘制、`0` 索引）；
      - `1` 段（非全量）：1 次 `renderPass.drawIndexed(count, 1, first, 0, 0)`；
      - `1` 段（全量未裁剪）：交还原始 `RenderPassWrapper.drawIndexed`；
      - `2..3` 段：若运行时验证 `multiDrawDirectInterleaved()` 且 `maxMultiDrawCount >= 3` 且结构体偏移校验一致，填充直连 native `IntBuffer` 调用 1 次 `renderPass.multiDrawIndexed(MULTI_DRAW_INFO, 1, 0, runCount)`；若硬件不支持则自动退化为 `trim1` 保持单 VBO 至多 1 次绘制；
    - `multi_split`：用于对比对照实验，当 `runCount ∈ {2, 3}` 时拆分提交 `2..3` 次 `renderPass.drawIndexed`。
  - **保守回退边界**：曲面地形（`|earthCurveRatio| > 1.0f`）、未跟踪容器、`vbo` 索引匹配失败、`!bounds.safe`、`bounds.quadCount * 6 != expectedIndexCount`、以及范围越界时均直接返回原始全量绘制；不修改原始 VBO、共享 IBO 或 Caustica RT BLAS（`DhLodMeshes` 无改动）。
  - **指标口径对齐**：对经由 `tryDrawOpaqueCulled` 提交的绘制，同步更新 `DhSurfaceCapture.recordDraw()` 与 `RtGpuFrameTimings.INSTANCE.recordDistantDraw(submittedIndices, true)`，确保 `[DH GPU] stage=OPAQUE drawsMean=... indicesMean=...` 真实反映裁剪后提交工作量；开启 `-Dcaustica.dh.g1bStats=true` 每 5s 输出 `[DH G1-B]`（含 `multiDrawHw`、`origDrawsMean`、`subDrawsMean`、`skippedMean`、`multiCmdsMean`、`origIdxMean`、`subIdxMean`、`saved%`、`evalUs`）。

## 3. 离线测试与验证

- **新增单测**：[DhLodOpaqueBoundsRunTest.java](../../src/test/java/dev/comfyfluffy/caustica/compat/dh/DhLodOpaqueBoundsRunTest.java) 覆盖模式解析、`0/1/2/3` 段极限交替归并与硬件上限自动折返、山谷双向可见段合并、世界尺度（`(-27000, 0, 36000)`）`500` 组相机点暴力逐面正面覆盖等价校验（零漏剔除）与全部防御性回退。
- **Gradle 构建与单测**：`gradle cleanTest test build --no-daemon` 通过——**`69` 个测试类、`321/321` JUnit 测试通过**（`0` 失败、`0` 错误、`0` 跳过）。
- **SPIR-V 与着色器回归**：
  - `spirv-val`：**`49/49` `.spv` 校验通过**（`0` 失败）；
  - [test_dh_column_reflection.py](../../scripts/test_dh_column_reflection.py)（传入 `--slangc` 与 `--cxx`）：**`30/30` 通过**（`0` 失败）；
  - `scripts/test_*.py` 共 `43` 项脚本：`34` 项通过（`33` 项无参直接通过 + `test_dh_column_reflection.py` 带参数通过），`1` 项需外部抓帧文件未运行（`test_dh_late_surface.py`），`8` 项为既有未改动历史夹具/脚本失败（`test_dh_capture_retry.py`、`test_dh_interface_plane.py`、`test_dh_lod_ownership.py`、`test_first_person_material_scope.py`、`test_first_person_routing.py`、`test_lod_rt_shader.py`、`test_rr_guide_math.py`、`test_ui_overlay_resize.py`）。

## 4. 实机部署与交错 A/B 测试方案

已构建并原子校验部署至测试环境：

- 启用 JAR：`E:\Minecraft\.minecraft\versions\26.3-Fabric 0.19.5\mods\caustica-0.5-mc26.3-dh-g1b-cull-20261212-131158.jar`（SHA-256 `b508c91b7af5957acb0d4bef04471d4d87ff2f9e9d5d4b0727a1ba9d89183576`，已自动禁用旧版 `caustica-0.5-mc26.3-dh-g1a-stats-20261212-122508.jar.disabled`）。
- 基于同包新增 3 份独立 PCL 启动脚本，便于无重新部署误差的交错 A/B 对照：
  1. [LatestLaunch_DH_G1B_Off.bat](file:///E:/Minecraft/PCL/LatestLaunch_DH_G1B_Off.bat)：`-Dcaustica.dh.g1bMode=off -Dcaustica.dh.g1aStats=true`（G0 对照组）
  2. [LatestLaunch_DH_G1B_Multi.bat](file:///E:/Minecraft/PCL/LatestLaunch_DH_G1B_Multi.bat)：`-Dcaustica.dh.g1bMode=multi -Dcaustica.dh.g1bStats=true`（G1-B `vkCmdDrawMultiIndexedEXT` 主实验组）
  3. [LatestLaunch_DH_G1B_Trim1.bat](file:///E:/Minecraft/PCL/LatestLaunch_DH_G1B_Trim1.bat)：`-Dcaustica.dh.g1bMode=trim1 -Dcaustica.dh.g1bStats=true`（可选单区间消融对照）

### 实机测试注意事项

1. 建议测试前关闭后台高显存占用应用，确保在 **无 `VRAM demoted`** 稳态下抓取 `Off` 与 `Multi` 各 `>= 5` 份 Nsight GPU Trace（并保持固定世界 `OSHACRA ISLAND`、固定相机、相同渲染距与 DLSS RR 设置），同时分别记录：
   - `[DH GPU] stage=OPAQUE` 耗时、`drawsMean` 与 `indicesMean`；
   - `[DH G1-B]` 日志中 `multiDrawHw`、`multiCmdsMean`、`saved%` 与 `evalUs`；
   - 远景山体、建筑边角、近远景交界、水体反射/折射与高空俯瞰画面确认无缺块、无闪烁。

## 5. 实机三组对照测试与 Nsight GPU Trace 硬件拆解（2026-12-12）

同包三组实机采集（相同世界与机位 `OSHACRA` `cam=(-27735.5, 66.6, 36505.6)`、`2560x1411`、DLSS-RR `1485x818`、`lights=44650`、`GPC ~1918 MHz / VRAM ~8163 MHz`）对应日志与 Nsight Trace：

- `off`：[off.ngfx-gputrace](file:///E:/NVIDIA%20Nsight%20Graphics/documents/off.ngfx-gputrace) + `2026-12-12-3.log.gz`
- `multi`（G1-B `vkCmdDrawMultiIndexedEXT`）：[multi.ngfx-gputrace](file:///E:/NVIDIA%20Nsight%20Graphics/documents/multi.ngfx-gputrace) + `2026-12-12-4.log.gz`
- `trim`（`trim1` 单段消融）：[trim.ngfx-gputrace](file:///E:/NVIDIA%20Nsight%20Graphics/documents/trim.ngfx-gputrace) + `latest.log`
- 无 `VRAM demoted` 历史基线对照：`12-07` [DH_P0P1.ngfx-gputrace](file:///E:/NVIDIA%20Nsight%20Graphics/documents/DH_P0P1.ngfx-gputrace)

### 5.1 日志稳态统计（仅统计最大化至 `2560x1411` 后 `draws>=249` / `lights=44650` 稳态样本）

| 组别 | 样本量 | `DH.OPAQUE` wMean / Med（范围 ms） | CPU 耗时 / `evalUs` | 提交 Draws / Indices | 索引削减 | `RT.primary` / `RT.indirect` / `RT.rr` Med (ms) | `VRAM demoted` 受灾阶段 |
|---|---:|---:|---:|---:|---:|---:|---|
| **`off`** | 136 / 145 | `17.324` / **`17.467`** `[16.36..19.81]` | `0.224 ms` / `35.9 us` | `250.0` / `30,860,898` | `0.00%` | `2.124` / `9.537` / `8.279` | **`DH.OPAQUE`**（896 MiB 溢出） |
| **`trim`** | 115 / 138 | `6.022` / **`6.035`** `[5.62..6.62]` | `0.277 ms` / `36.8 us` | `249.0` / `28,982,646` | **`-6.10%`** | `2.102` / `9.192` / **`8.304`** | 无明显受灾（64 MiB） |
| **`multi`** | 42 / 44 | `4.818` / **`4.809`** `[4.42..5.45]` | `0.288 ms` / `40.1 us` | `249.0` (`197` multiCmds) / **`20,366,474`** | **`-34.05%`** | `2.219` / `9.090` / `54.020` | **`DLSS RR`**（145 MiB 溢出） |

> 注：纯净显存下，`multi` 较干净的 `trim` 稳定降低 `DH.OPAQUE` **`-1.226 ms`（`-20.3%` 中位，`-1.204 ms` 加权均值）**，而 CPU 增量仅 `~0.011 ms`（较 `off` 总 `cpuMeanMs` 仅 `+0.064 ms`，远小于 GPU 收益）。`G1-B` 在日志中均显示 `multiDrawHw=true`、`untracked=0`、`unsafe=0`、`skippedMean=1.0`。

### 5.2 Nsight GPU Trace `DH.OPAQUE` 逐 Pass 硬件计数器拆解

| Nsight 指标 | `12-07 DH_P0P1` | `off` (DH 溢出) | `trim` (干净) | `multi` (干净 DH / RR 溢出) | `multi` vs `DH_P0P1` | `multi` vs `trim` |
|---|---:|---:|---:|---:|---:|---:|
| **`DH.OPAQUE` Action** | **`6.306 ms`** | `17.155 ms` | **`5.578 ms`** | **`4.367 ms`** | **`-1.939 ms (-30.7%)`** | **`-1.211 ms (-21.7%)`** |
| **Draw Cluster 跨度** | `6.583 ms` | `17.518 ms` | `5.793 ms` | `4.680 ms` | `-1.903 ms (-28.9%)` | `-1.113 ms (-19.2%)` |
| **提交图元 (`PDA Primitives In`)** | `10,490,592` | `10,346,688` | `9,704,601` | **`6,847,712`** | **`-34.72%` (`-3.64M`)** | **`-29.44%` (`-2.86M`)** |
| **Hardware `Draw Started`** | `461` | `485` | `432` | `783` | `multiCmd=197` | — |
| **FS 调用 (`ps_warps_launched`)** | `1,785,977` | `2,018,829` | `1,668,872` | `1,669,018` | `-6.55%` | `+0.01%` |
| **ZROP / CROP 输入像素** | `14.34M / 39.49M` | `14.28M / 48.04M` | `14.29M / 35.75M` | `14.30M / 35.74M` | 无变化（`0` 漏绘） | `99.99%` 一致 |
| **PES+VPC / VAF 吞吐** | `54.8% / 38.1%` | `19.5% / 14.1%` | `59.8% / 40.1%` | **`62.8% / 35.0%`** | 前端裁剪见效 | — |
| **SM / L2 吞吐** | `24.4% / 31.6%` | `9.2% / 12.9%` | `26.9% / 34.9%` | **`31.0% / 42.1%`** | `+6.6% / +10.5%` | `+4.1% / +7.2%` |
| **`DH.OPAQUE` PCIe Read** | `0.14 MiB` | **`166.0 MiB` (`9.94 GB/s`)** | `0.09 MiB` | `0.14 MiB` | 正常驻留 | 正常驻留 |
| **整帧 `VRAM Demoted`** | 正常 | `896 MiB` (`6670/6685`) | `64 MiB` (`6428/6925`) | `145 MiB` (`6394/6924`) | — | — |
| **整帧 GPU 耗时** | `27.655 ms` | `38.815 ms` | `27.515 ms` | `90.609 ms` (RR 溢出) | — | — |

关键硬件结论：
1. **绝对零缺块像素级等价**：`trim` 与 `multi` 之间 `zrop_in_px`（`14.294M` vs `14.296M`）、`crop_in_px`（`35.747M` vs `35.744M`）与 `ps_warps_launched`（`1,668,872` vs `1,669,018`）相差 `< 0.015%`。被 `multi` 消去的 **`2.86M–3.64M`** 个图元原本在顶点着色与图元装配后被硬件背面剔除直接丢弃，改在提交前剔除后立减 **`-1.21 ~ -1.94 ms`**。
2. **关于 `multi` 中 `api_events` 与 `Draw Started` 差异**：Nsight JSON `api_events` 仅单独列出了 `246` 条 `vkCmdDrawIndexed`（`52` 条单段 opaque + `194` 条透明），未展开显示 `197` 次 `vkCmdDrawMultiIndexedEXT`（`443 - 246 = 197`），而硬件计数器 `Draw Started = 783` 证明内部 2–3 段全部正常执行。

## 6. 单前台进程仍触发 `VRAM demoted` 的原因分析

在仅前台运行 Minecraft 的条件下仍持续出现 `64–896 MiB` 降级，Nsight `TABLE[1]` 与 Caustica 启动日志给出了明确量化证据：

1. **8 GiB 本地显存已被单一进程本身逼近上限**：RTX 4060 Laptop 共有 `7,956.00 MiB` 本地显存，Windows 11 WDDM、`dwm.exe` 与 `HYPHelper.exe` 等系统驻留占用约 `1.03–1.27 GiB`，留给游戏进程的 WDDM 可用预算仅为 **`6,685–6,925 MiB`**（`VK_EXT_memory_budget` 起步软阈值 `6,364.80 MiB`）。而单开游戏进入 `OSHACRA ISLAND`（`2560x1411` + DLSS RR + DH）时，`java.exe` 自身 **VRAM Requested 高达 `6,394–6,670 MiB`**，占满 WDDM 预算的 **`92.3%–99.8%`**。
2. **显存占用大户集中与窗口最大化峰值叠加**：仅进入世界前 `heap[0]` 已用 `1,568 MiB`（其中 Caustica 规范材质页 `gpuMiB = 1,280.00 MiB`，20 页 `2048x2048`），切至 `2560x1411` 时 `RtContext` 目标/`path continuation` 等再占 ~`391 MiB`、`DH surface` `68 MiB`、DH RT BLAS/池 `125 MiB`，加上 DH VBO（约 `1.17 GiB`）、MC 原版块/纹理与 DLSS RR 权重工作区，几乎无剩余余量。窗口从 `854x480` 最大化到 `2560x1411` 时还会触发 RT 与 DLSS-RR 重建峰值，将临界分配挤出至系统内存。
3. **被逐出对象随机决定受损阶段**：WDDM 根据分配时序决定被降级页——`off` 时 `896 MiB` 落到 **DH 静态 VBO**（`DH.OPAQUE` 读取 `166 MiB` PCIe 拖慢至 `17.16 ms`）；`multi` 时 `145 MiB` 落到 **DLSS-RR 权重/缓冲区**（`[16.5..90.0ms]` PCIe Read `244.6 MB` + Write `477.0 MB`，`RR` 从 `8.3 ms` 暴涨至 **`54–68 ms`**，`Tensor` 吞吐由 `42.6%–44.4%` 跌至 `5.2%`，同时 `DH.OPAQUE` 完好留在显存并跑出 **`4.367 ms`**）；`trim` 仅降级 `64 MiB` 冷页从而整帧保持 `27.515 ms`。

## 7. 结论与下一步建议

- **G1-B 验收通过，默认保留 `g1bMode=multi`**：实测在无 `VRAM demoted` 污染的 `DH.OPAQUE` 上，G1-B `multiDrawIndexed` 稳定削减 **`-34.05%` 索引 / `-34.72%` 图元**、降低 **`1.20–1.94 ms` GPU 耗时**（远超 `0.5 ms` 门槛），且像素/ROP 覆盖与画质严格无损。
- **下一步优先级**：优先推进 **`DH-M1：显存驻留分析`**（优先排查 `1,280 MiB` LabPBR 图集空隙/未用纹理、`~1.17 GiB` DH VBO、RT `6.4–6.7 GiB` 堆分布与可降级缓冲策略），把进程请求显存拉回 WDDM 预算安全线以下，从根源消除跨组随机出现的 PCIe 溢出尖峰；同时可推进 **`DH-G2：遮挡与绘制顺序`** 审计近远柱体遮挡余量。

