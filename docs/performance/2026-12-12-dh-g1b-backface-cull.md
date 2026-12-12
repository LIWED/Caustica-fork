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
