# 2026-12-06 参考 ITRP 的 DH 渲染架构优化（P0–P3）

- 参考架构：`F:\mygit\test\Caustica_n\shaders\itrp`（`DH_Terrain_VS.glsl`、`DH_Terrain_FS.glsl`、`DiffuseTracing_FS.glsl`、`SpecularTracer.glsl`、`GbufferScale.glsl`）
- 基线与前序实验：[2026-12-06 DH-0 基准报告](2026-12-06-dh0-benchmark.md)、[2026-12-06 DH MRT 优化记录](2026-12-06-dh-mrt-opt.md)
- 代码提交：`codex/mc26.3-dh-perf-opt`（原 `59eda30`，`2026-12-07` 补充修复 `DhSurfaceCapture.resolveShaders()` 递归缺陷）
- 部署测试包：`build/libs/caustica-0.5-mc26.3-dh-itrp-opt-test-20261207-214736.jar`（已安装至 `E:\Minecraft\.minecraft\versions\26.3-Fabric 0.19.5\mods`，SHA-256 `0363afa5b9838c82805341a3c574b9d9d4ebad44f8089d48f49a810f08915da3`；原 `20261206-173223` 包因 `StackOverflowError` 已禁用保留）

---

## 1. ITRP vs Caustica 架构对照摘要

| 维度 | ITRP (`shaders/itrp`) | Caustica Vulkan RT (`Unified Native Surface`) | 借鉴落点 |
|---|---|---|---|
| **DH 几何输出** | [DH_Terrain_VS/FS.glsl](../../../shaders/itrp/Lib/Programs/Gbuffers/DH_Terrain_FS.glsl)：仅输出 G-buffer（albedo、meta、packed normals），无 `uBlockAtlas`，仅用 `v_color` + 程序化 `DH_noise`，VS 线性传递光照 | 原先 [DhSurfaceShaders.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceShaders.java) 复制完整原生 Lit Color（`fragColor`、`uLightMap`）与 RT 所需的 `albedo`、`meta`，并随后运行 DH SSAO 与 `distant_terrain.comp` | 开启远景光追且 metadata 完整时，裁剪冗余 Lit Color、SSAO 与合成写回（P1 无损）；另设独立可选快速材质模式（P3 实验） |
| **近远景深度与交接** | `DiffuseTracing_FS.glsl` / `SpecularTracer.glsl`：优先消费近景深度，越界回退至 `LOD_DEPTH_TEX`，体素/SST/IRC 混合 | `world_primary`（`native_surface_math.slang` `3×3` + `lodNearCovered`）与 `RtLodScene` 覆盖位图协同确定主命中，二次射线与阴影接入 `RtLodScene` BLAS 及 `RtLodShadowGrid` 柱状场 | 已通过 `DH-1B`/`P0` 明确近远景所有权边界；保持近景覆盖未就绪与不信任生成数据的兼容回退 |
| **分辨率缩放** | [GbufferScale.glsl](../../../shaders/itrp/Lib/FSR2/GbufferScale.glsl)：FSR2 开启时将 DH 缩放至渲染内部分辨率再统一放大 | `distantLowResolution` 已支持在开启 RR 时按内部光追分辨率（`1485×818`）渲染 DH；默认关闭以保持 `2560×1411` 全分辨率亚像素纹理锐度 | 维持默认不降清，评估 Vulkan `RenderPassDescriptor` 单通道同尺寸约束与双路径切换 |

---

## 2. P0：显存驻留、DH 资源生命周期与 `OPAQUE_SNAPSHOT` 审查

### 2.1 RTX 4060 Laptop（`8 GB` / WDDM `6,364.80 MiB` 预算）全链路显存清单

依据实测日志与 Nsight Trace（`1485×818` 渲染 → `2560×1411` 显示，DH 3.3.2 激活 `688` 个区块、`~38.46M` 估算三角面）：

| 资源模块 | 实测 / 计算占用（MiB） | 说明与出处 |
|---|---:|---|
| GPU 本地堆物理总容量 / WDDM 预算 | `7,956.00` / `6,364.80` | `RTX 4060 Laptop GPU` `heap[0]`；超出 `6.22 GiB` 即易触发 Windows WDDM `VRAM demoted` |
| LabPBR 材质页表（`RtBlockMaterials`） | `1,280.00` | `20` 页 `2048×2048` RGBA8 × 3 张 + mips |
| DH 原生 GPU VBO（`[DH RT capture]`） | `1,173.70` | `1,230,754,880 B`（`active=688`）+ 全局共享 IBO |
| 近景 `RtTerrain` BLAS / 几何 / OMM / 光源 | `~363.6+` | `1,643.60 - 1,280.00` MiB（输出分辨率重建前） |
| Caustica `RtComposite` 帧目标与队列（基准） | `~310.0` | `continuationQueue` (`111.24`), `primaryHitBuffer` (`55.62`), `gNormal/Albedo/SpecAlbedo/output` (`37.1`), `gDepth/Motion/SpecMotion` (`13.9`), `gPrimaryProtection` (`18.54`), `rrOutput` (`27.56`), `displayImage` (`13.78`), `distantTerrain.output` (`27.56`) 等；`RtContext` 总 `VMA usage = 1,990.82 MiB` |
| `RtLodScene` + `RtLodShadowGrid` | `127` + 最高 `~40` | `521,234` 裁切三角面（上限 `192 MiB`）+ 4 槽环形阴影/反射列缓冲 |
| DH 原生 FBO（`dhColor`/`dhDepth` + `ssao*`） | `55.12` | 每张 `2560×1411` `4B/px = 13.78 MiB`（`dhColor`, `dhDepth`, `dh_ssao_color`, `dh_ssao_depth`） |
| Caustica 原先 `DhSurfaceCapture`（5 纹理） | `68.90` | `textures[0..3]` RGBA8 + `textures[4]` D32F（`5 × 13.78 MiB`） |
| 其它（DLSS-RR NGX、MC 16K/8K 图集、交换链） | 数百 MiB | 叠加后台桌面/浏览器应用极易突破 `6,364.80 MiB` WDDM 预算 |

> 注：同时修正了 [DhSurfaceCapture.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceCapture.java) 仅在启动 `854×480` 打印一次日志的问题，改为每次分辨率或懒分配状态变化时准确报告实际尺寸与拥有纹理数。

### 2.2 五纹理生命周期与 `OPAQUE_SNAPSHOT`（`153.6 us`）优化

- **为何不能简单拆分透明/不透明后直接混合**：Pass A `nativeCameraSurface` 的 `3×3` 邻域循环每次同时查水表（`native*`）与水下不透明实体（`nativeOpaque*`）；若不透明与透明各自独立渲染且不拷贝合并，Pass A 需要对全部屏幕像素额外采样水体层，显著增加 `Long Scoreboard` 停顿。
- **P0 落地改动**：
  1. **零透明绘制动态跳过快照拷贝**：[DhLodBuffers.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhLodBuffers.java) 在 `TRANSPARENT` Pass 前沿用 DH 原生条件（`uploaded && vertexCount != 0 && indexCount > 0 && !isClosed`）检查 `vboTransparentWrappers`。当不透明阶段无透明缓冲时，[DhSurfaceCapture.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceCapture.java) 在 `terrainEnd()` 延后 `OPAQUE_SNAPSHOT`；若进入 `TRANSPARENT` 时仍无任何有效透明绘制，**跳过全部 3 次全屏 `copyTextureToTexture`（`-153.6 us`）**，并直接将 `opaqueAlbedo/Meta/Depth` 别名指向当帧不透明缓冲与 `dhDepthTexture`（已在 [RtNativeSurface.java](../../src/main/java/dev/comfyfluffy/caustica/rt/RtNativeSurface.java#L70-L71) 补充 `VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT` + `VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT` 内存屏障保证安全）。
  2. **懒分配 `opaque*` 备份纹理（`-41.34 MiB` 陆地场景）与 `legacyAlbedo`（`-13.78 MiB`）**：`Resources` 启动时仅分配 **1 张** `meta` 纹理（`13.78 MiB` `@2560×1411`）；仅当帧真正出现透明绘制触发 `takeOpaqueSnapshot()` 时懒创建 `opaqueAlbedo/Meta/Depth`（+`41.34 MiB`），且仅当发生兼容回退时懒创建 `legacyAlbedo`。若从启动起处于陆地视角（无水体透明网格），Caustica 自有 DH 纹理总占用由 `68.90 MiB` 降至 **`13.78 MiB`（`-55.12 MiB`）**。

---

## 3. P1：Dedicated RT Capture 精简数据采集与冗余消除（默认无损开启）

### 3.1 原生 Lit Color 与 SSAO / Composite 消费者审计

1. 当 `DISTANT_RAY_TRACING` 开启、`completeGenerationMetadata == true`（且 `material != 14`）且 `lodFrame.nearCoverageReady()` 时：
   - Pass A/B（[RtNativeSurface.java](../../src/main/java/dev/comfyfluffy/caustica/rt/RtNativeSurface.java)）**从不绑定 `dhColorTexture`**；
   - [distant_terrain.comp.slang](../../shaders/world/distant_terrain.comp.slang#L96-L103) 对所有 `metadata.z > 0.5 && face < 6 && material < 16 && material != 14` 的像素直接 `return false`，将 `rrOutput` 原样复制到 `distantTerrain.output`（**`0.432 ms` / `27.56 MiB` 纯冗余**）；
   - `BlazeDhSsaoRenderer`（`OPAQUE` 之后、`TRANSPARENT` 之前运行）仅读取 `dhDepthTexture` 并将结果写入 `dhColorTexture`（**`0.869–0.906 ms` / `27.56 MiB` 纯冗余**）。

### 3.2 Dedicated RT 双附件模式（`-Dcaustica.rt.dhDedicatedRtCapture=true`）

- [DhSurfaceShaders.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceShaders.java) 新增 `adaptRtOnly(...)`（保留原有 `adapt(...)` 用于回退）：
  - **Vertex Shader**：移除 `uLightMap` 采样与 `vertexColor` 输出（RenderPearl + `spirv-opt -O` 验证 `453 -> 417` ops，**-36 ops/顶点**）；
  - **Fragment Shader**：移除 `fragColor` 混合、噪音与输出，仅输出 2 个附件（`location=0 causticaSurfaceAlbedo`、`location=1 causticaSurfaceMeta`），并跳过水体分枝的图集采样；`spirv-opt -O` 验证 `460 -> 391` ops（**-69 ops / `-15.0%`**）；
- [DhSurfacePipeline.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfacePipeline.java) & [DhSurfacePassDescriptor.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfacePassDescriptor.java)：
  - 在 `rtOnly` 模式下将 `dhColorTexture` 直接作为 Attachment 0（`causticaSurfaceAlbedo`）复用，且对 **Opaque 与 Transparent（水体）管线统一设置 `Optional.empty()` 无混合 `ColorTargetState`**（避免水体在复用 `dhColorTexture` 时按原生 `BlendFunction.TRANSLUCENT` 错误 alpha 混合），同时从 `BindGroupLayout` 省略未使用的 `uLightMap`。
- **完整安全回退门控**：
  - [DhSurfaceShade.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceShade.java) 新增 `allContainersTrusted(...)`，仅当全部可见 `LodBufferContainer` 的生成期 6 面 shade 元数据有效、近景覆盖已就绪（[RtComposite.java](../../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java)）、未请求诊断回读（[RtNativeSurfaceProbe.java](../../src/main/java/dev/comfyfluffy/caustica/rt/RtNativeSurfaceProbe.java) `captureRequested()`）且未显式传入 `-Dcaustica.rt.dhDedicatedRtCapture=false` 时才启用 `rtOnly`；否则自动退回 3-MRT + `dhColor` 原生 Lit Color。
- **SSAO 与 `distant_terrain.comp` 跳过 + 输出释放**：
  - [DhSsaoTimingMixin.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/mixin/DhSsaoTimingMixin.java) 在 `DhSurfaceCapture.shouldSkipSsao()` 成立时直接跳过 `BlazeDhSsaoRenderer.render`（**`-0.87 ms`** 且阻止懒分配 `27.56 MiB` SSAO 纹理）；
  - [RtComposite.java](../../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java) 与 [RtDistantTerrainPipeline.java](../../src/main/java/dev/comfyfluffy/caustica/rt/RtDistantTerrainPipeline.java) 在 `rtOnly && completeGenerationMetadata && nativeSurfaceAddress != 0 && nearCoverageReady && !captureRequested` 时跳过 `distant_terrain.comp`（**`-0.43 ms`**），并在连续跳过 ≥8 帧后调用 `releaseOutput(ctx)` 释放 `27.56 MiB` `distantTerrain.output`（需要回退时再懒重建）。

> **合计量化节省（默认无损开启动态收益）**：`DhSurfaceCapture` `-13.78~-55.12 MiB` + `DH SSAO` `-27.56 MiB` + `distantTerrain.output` `-27.56 MiB` = **总计释放 `68.90–110.24 MiB` 显存**；静态节省 `DH SSAO`（`~0.87 ms`）+ `distant_terrain.comp`（`~0.43 ms`）+ `OPAQUE_SNAPSHOT`（陆地帧 `~0.15 ms`）= **约 `1.3–1.45 ms` + 2-MRT 双附件片元/带宽下降**。

### 3.3 不同分辨率分离渲染的可行性分析

- Vulkan `RenderPassDescriptor` 严格要求同一 RenderPass 内所有颜色/深度附件分辨率一致，若将 `albedo/meta` 设为 `1485×818` 而 `dhColor` 保留 `2560×1411`，必须拆分为两次光栅绘制，会成倍放大 `~30.88M` 索引的顶点与光栅前端成本；
- 在 P1 Dedicated RT 模式下已不再需要渲染高分辨率原生 `dhColor`，用户仍可通过已有的 `distantLowResolution`（可选降至 `1485×818`）进一步换取带宽/显存；按任务要求“不降低默认 DH 渲染清晰度”，默认维持显示分辨率 `2560×1411`（实测稳定不丢亚像素细节）。

---

## 4. P2：Pass B `Primary Hit` 编译期特化与可选轻量化光照

### 4.1 无损编译期特化（`CAUSTICA_SPECIALIZE_PRIMARY_HIT`，默认启用，`-Dcaustica.rt.specializePrimaryHit=false` 可回退）

- [RtComposite.java](../../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java) `ensureOutput()` 恒定分配非空 `primaryHitBuffer`（`worldPush.primaryHitAddr != 0`）。[world.rgen.slang](../../shaders/world/world.rgen.slang#L123-L188)、[build.gradle](../../build.gradle#L182-L195) 与 [RtPipeline.java](../../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtPipeline.java) 为全部 Pass B 变体编译了带 `-DCAUSTICA_SPECIALIZE_PRIMARY_HIT=1` 的生产变体 `*_ph.rgen.spv` / `*_ph_ser.rgen.spv`（完整保留原非特化兼容 `.rgen.spv` / `_ser.rgen.spv`），在编译期剪除 `primaryHitAddr == 0` 对应的 `traceCameraNativeOnly`、`traceFirstPerson` 与 `traceCameraRadiance`，完整保留 Secondary、Native Continuation、Water Exit、Column Reflection、Primary Miss、PSR、第一人称与 SER/非 SER 路径。
- **SPIR-V 实测对照（Vulkan SDK `spirv-opt -O --target-env=vulkan1.2` 后）**：

| 变体 (`spirv-opt -O`) | 原兼容版 Size / Ops / OpPhi / Vars | 特化版 (`_ph`) Size / Ops / OpPhi / Vars | 变化 |
|---|---:|---:|---|
| `world.rgen.spv` | `1,929,340 B` / `61,261` / `1,889` / `158` | `1,678,540 B` / `50,910` / `1,478` / `158` | **`-10,351` ops (`-16.9%`), `-411 OpPhi`, `-250.8 KB`** |
| `world_ser.rgen.spv` | `1,935,744 B` / `61,376` / `1,890` / `161` | `1,685,108 B` / `51,020` / `1,479` / `160` | **`-10,356` ops (`-16.9%`), `-411 OpPhi`, `-1 FuncVar`, `-250.6 KB`** |
| `world_psr_ser.rgen.spv` | `2,181,188 B` / `70,382` / `2,263` / `161` | `1,929,920 B` / `60,004` / `1,847` / `160` | **`-10,378` ops (`-14.7%`), `-416 OpPhi`, `-1 FuncVar`** |
| `world_volume_ser.rgen.spv` | `1,967,192 B` / `62,400` / `1,946` / `161` | `1,716,532 B` / `52,044` / `1,535` / `160` | **`-10,356` ops (`-16.6%`), `-411 OpPhi`, `-1 FuncVar`** |
| `world_near_ser.rgen.spv` | `1,209,724 B` / `32,093` / `697` / `159` | `1,193,868 B` / `31,572` / `668` / `158` | `-521` ops (`-1.6%`), `-29 OpPhi`, `-1 FuncVar` |
| `world_near_psr_ser.rgen.spv` | `1,453,336 B` / `41,044` / `1,050` / `159` | `1,437,568 B` / `40,523` / `1,018` / `158` | `-521` ops, `-32 OpPhi`, `-1 FuncVar` |

### 4.2 远景专用光照策略与可选性能模式（`DISTANT_FAST_LIGHTING`）

- 审计 [world.rgen.slang#L508-L558](../../shaders/world/world.rgen.slang#L508-L558) 与 [native_lighting_math.slang](../../shaders/world/native_lighting_math.slang)：当前无损默认路径下，`useNativeLightmap == true`（绝大多数 DH 不透明漫反射远景）在日/月 NEE 后已立即执行 `nativeDiffuseFill` 并 `break` 跳过 RIS、SSS 与后续弹射；唯一高成本区在于首弹太阳阴影仍对最远 `10,000` 格发射完整 BVH `visibility()` 射线并随后叠加 `traceLodShadowColumns`。
- 因简化 BVH 阴影会改变近景/悬空结构向 DH 远景投射的阴影精度，**不修改默认无损路径**，而是在 [CausticaConfig.java](../../src/main/java/dev/comfyfluffy/caustica/CausticaConfig.java)、[RtVideoOptions.java](../../src/main/java/dev/comfyfluffy/caustica/client/RtVideoOptions.java)、[world_common.slang](../../shaders/world/world_common.slang#L50)（`flags` bit `2`）与 [world.rgen.slang#L508-L545](../../shaders/world/world.rgen.slang#L508-L545) 新增独立可选开关 `caustica.rt.dhFastLighting`（默认 `false`），开启后对非水体 `bounce == 0 && nativeSurfaceHit && useNativeLightmap` 直接使用 `traceLodShadowColumns` 高度场柱状阴影 + 云影透射，跳过 10k-block BVH `visibility()`。

---

## 5. P3：可选 DH 快速材质模式（`DISTANT_FAST_MATERIAL`，默认 `false`）

- 在 [CausticaConfig.java](../../src/main/java/dev/comfyfluffy/caustica/CausticaConfig.java)（`caustica.rt.dhFastMaterial`）、[RtVideoOptions.java](../../src/main/java/dev/comfyfluffy/caustica/client/RtVideoOptions.java)、[DhSurfaceShaders.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceShaders.java) (`fastMaterial`) 与 [DhSurfacePipeline.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfacePipeline.java) 中实现独立可选实验路径：
  - 移除 `vBlockPos`、`vTextureTileId`（减少 4 个 PS 输入标量）与 `uBlockAtlas` 图集采样（`rt_fast.frag` 在 `spirv-opt -O` 后由 `460` ops 降至 **`281` ops**，`OpImageSampleImplicitLod = 0`、`OpImageQuerySizeLod = 0`）；
  - 保留水体下沉（`-LodWaterSurface.LOWERING`）、生物群系原生水色（`causticaIsWater` 不叠噪点）、Bayer Dither / `uClipDistance` 裁剪与完整 `causticaSurfaceMeta` 编码；对非水体启用 `causticaShadeNoise`（参照 ITRP `DH_Terrain_FS.glsl`）。

---

## 6. 回归与 RTX 离屏验证汇总

1. **Gradle 测试与构建（2026-12-07 修复后复测）**：`gradle cleanTest test build --no-daemon`（传入 `CAUSTICA_DH_JAR` 与 `DLSS_SDK`）全部通过 —— JUnit **`316/316`**（`67` 个测试类、`failures=0`, `errors=0`, `skipped=0`），新增 `DhSurfaceShadersTest.resolveShadersHandlesAllFlagCombinationsWithoutRecursion` 覆盖全部 16 组 `(mrt, packed, useRtOnly, fastMat)`；打包包含 `65` 份 `.spv`（含 `16` 份 `_ph` 变体）与 `windows-x64` 3 份原生库（`ngxshim.dll`、`nvngx_dlssd.dll`、`nvngx_dlssg.dll`）。
2. **RTX 4060 Laptop 无头 Vulkan 离屏 96 组实渲染对照（2026-12-06 `59eda30`，Shader 未再变更）**：覆盖 `vTextureTileId ∈ {0, 1, 257}` × `causticaSurfaceTag ∈ {0, 256, 12, 268}` × `uDitherDhRendering ∈ {0, 1}` × `uNoiseEnabled ∈ {0, 1}` × `uNoiseDropoff ∈ {0, 200}`，共 `393,216` 像素（含 `328,896` 写入像素 + `64,320` discard 像素，使用非零清屏哨兵 `(33,69,105,135)` 验证 discard 掩码）：
   - `adapt()`（附件 1/2）对比 `adaptRtOnly()`（附件 0/1）：**`max_albedo_diff = 0`**、**`max_meta_diff = 0`**；
   - `fastMaterial(adaptRtOnly, true)`：水体反照率差异 **`max_water_albedo_diff = 0`**、元数据差异 **`max_meta_diff = 0`**，非水体纹理方块触发程序化噪点差值（`164,034` 差异字节）。
3. **Python / Slang 回归（2026-12-07 复测）**：[test_dh_column_reflection.py](../../scripts/test_dh_column_reflection.py) **`30/30` controls `0` 失败**；17 项无参/独立 Python/Slang 回归脚本 **`17/17` 通过**（`test_dh_protection.py`、`test_distant_terrain.py`、`test_distant_terrain_runtime.py`、`test_primary_hit.py`、`test_psr_actual.py`、`test_dh_interface_runtime.py`、`test_dh_lighting_packet.py`、`test_dh_lighting_probe.py`、`test_dh_lod_emission.py`、`test_dh_native_lighting.py`、`test_dh_native_near.py`、`test_dh_native_optical.py`、`test_dh_native_surface.py`、`test_dh_native_water_exit.py`、`test_dh_water_color.py`、`test_lod_coverage.py`、`test_lod_coverage_cache.py`）。
   - **已知既有测试局限（非本轮引入）**：[test_dh_capture_retry.py](../../scripts/test_dh_capture_retry.py) 因独立 `javac` 参数清单未同步纳入 `LodShadowVolume.java` 而编译失败（同名逻辑已由 JUnit `DhCaptureRetryPolicyTest` 覆盖）；[test_lod_rt_shader.py](../../scripts/test_lod_rt_shader.py#L71)（及其调用方 [test_dh_interface_plane.py](../../scripts/test_dh_interface_plane.py)、[test_dh_lod_ownership.py](../../scripts/test_dh_lod_ownership.py)）因历史 `WorldPush` 尾字段断言过时存在既有失败；[test_dh_late_surface.py](../../scripts/test_dh_late_surface.py) 需传参指定采集 JSON 文件。

---

## 7. 实机 Nsight GPU Trace 分步 A/B 验证计划

请在**关闭多余后台显存占用（消除 `VRAM demoted`）**并固定同一世界/视角/分辨率/DLSS-RR 档位后，依次采集并对照以下配置（每组 ≥ 5 份 Nsight Trace + ≥ 100 帧日志样本，并保存对比截图）：

| 实验组 | 运行参数 / 视频设置 | 验证目标 |
|---|---|---|
| **Ctrl（DH-0 / 兼容 3-MRT）** | `-Dcaustica.rt.dhDedicatedRtCapture=false -Dcaustica.rt.specializePrimaryHit=false` | 同机位无 `VRAM demoted` 基线对照（含 SSAO + Composite + 未特化 Pass B） |
| **P0+P1（默认无损开启）** | 默认启动（`dhDedicatedRtCapture=true`, `specializePrimaryHit=true`）或先单独 `-Dcaustica.rt.specializePrimaryHit=false` 隔离 | 记录显存峰值、PCIe 吞吐、`DH.OPAQUE`（2-MRT）、`OPAQUE_SNAPSHOT`（陆地=0）、`DH SSAO`（跳过）、`DH Composite`（跳过）与画质一致性 |
| **P2 特化（`_ph`）** | 对比 `-Dcaustica.rt.specializePrimaryHit=false` vs `true` | 对比 Pass B ms、`NONE/NEAR_ONLY/GENERAL` 占用率、寄存器/Spill 与 I-cache 指标 |
| **P2 可选快速光照** | 视频设置开启 `DH 快速柱状阴影（实验）`（默认关） | 记录 Pass B ms 与悬空/近景阴影画质差异截图 |
| **P3 可选快速材质** | 视频设置开启 `DH 快速程序化材质（实验）`（默认关） | 记录 `DH.OPAQUE` ms、L2/纹理吞吐与远景材质细节截图对比 |

---

## 8. 实机 4 组对照测试与 Nsight GPU Trace 硬件拆解（2026-12-07）

基于部署包 `caustica-0.5-mc26.3-dh-itrp-opt-test-20261207-214736.jar`（提交 `9589f72`，SHA-256 `0363afa5b9838c82805341a3c574b9d9d4ebad44f8089d48f49a810f08915da3`），在相同场景、`2560×1411` 显示 / `1485×818` RT 渲染（DLSS-RR Quality 1、8 弹、8 RIS 候选）及锁定时钟（`gpc 1919.3–1919.8 MHz` / `sys 1690.2–1693.9 MHz` / `dram 8162.8 MHz`）下完成 4 组实机测试，画面渲染正常（截图 `E:\Minecraft\.minecraft\versions\26.3-Fabric 0.19.5\screenshots\2026-12-07_21.54.04.png`）。

> 样本说明：当前每组已采集 **1 份 Nsight GPU Trace**（严格按“≥ 5 份 Trace”口径仍待按需补采，但运行期 `[DH GPU]` / `[RT GPU raw]` 已覆盖每组 `64–135` 帧稳态匹配机位样本与 `122–359` 帧全流程样本）。

### 8.1 Trace 与稳态日志文件清单

| 实验组 | 配置标签 | Nsight GPU Trace（各 1 份） | 运行日志及稳态匹配窗口 |
|---|---|---|---|
| **Ctrl** | `dhDedicatedRtCapture=false, specializePrimaryHit=false` | `E:\NVIDIA Nsight Graphics\documents\DH_ctrl.ngfx-gputrace` | `2026-12-07-1.log.gz`（稳态 `21:54:01..21:54:36`，`n=64`，`draws=254` / `31.27M` indices） |
| **P0+P1** | `dhDedicatedRtCapture=true, specializePrimaryHit=false` | `E:\NVIDIA Nsight Graphics\documents\DH_P0P1.ngfx-gputrace` | `2026-12-07-2.log.gz`（稳态 `21:56:28..21:57:01`，`n=69`，`draws=254` / `31.27M` indices） |
| **Full Off** | 默认无损（`dedicated=true, specializePrimaryHit=true`，双实验关） | `E:\NVIDIA Nsight Graphics\documents\DH_Full_关设置.ngfx-gputrace` | `latest.log`（稳态 `21:58:35..21:59:06`，`n=65`，`draws=250` / `30.86M` indices） |
| **Full On** | 默认无损 + 开启 `distantFastMaterial` 与 `distantFastLighting` | `E:\NVIDIA Nsight Graphics\documents\DH_Full_开启设置.ngfx-gputrace` | `latest.log`（稳态 `22:00:01..22:01:02` `n=135`；抓帧后 `22:00:31..22:01:02` `n=73`，`draws=250` / `30.86M` indices） |

### 8.2 Nsight 单帧硬件指标对照

| 指标 | `DH_ctrl` | `DH_P0P1` | `DH_Full_Off` | `DH_Full_On` |
|---|---:|---:|---:|---:|
| **`frame.gpu_time_ms`（ms）** | `30.663` | **`27.655`**（`-3.008`） | `27.844`（`-2.819`） | **`27.188`**（`-3.475`） |
| `DH.OPAQUE` 主 draw action（ms） | `8.284` | **`6.306`**（`-1.978`） | `6.272` | **`5.163`**（`-1.109` vs Off） |
| `Pass A` `trace_rays`（ms） | `2.176` | `2.101` | `2.412` | `2.804` |
| `Pass B` `trace_rays`（ms） | `9.284` | `9.429` | `9.287` | `9.260` |
| `nv.ngx.dlssd.Evaluate`（ms） | `8.358` | `8.133` | `8.477` | `8.363` |
| `pcie__read_bytes`（MB / 帧） | `15.24`（`warns=1`） | **`1.88`**（`-87.7%`） | **`2.23`**（`warns=0`） | **`2.31`** |
| `pcie__write_bytes`（MB / 帧） | `82.63` | `71.09` | `71.42` | `69.66` |
| `fe__cycles_stalled_cmd_wfi_queue_sync` | `6.131%` | **`3.326%`** | `3.726%` | `3.301%` |
| `reg_alloc` 停顿 / `warps_inactive` | `18.70% / 64.92%` | `21.13% / 66.81%` | `20.77% / 66.25%` | `21.03% / 65.50%` |
| `world.rgen` Hash / 采样占比 | `51240c467fe5` / `362,901` (`14.73%`) | `51240c467fe5` / `382,982` (`16.88%`) | `210654d330fb` (`_ph`) / `373,447` (`16.51%`) | `210654d330fb` (`_ph`) / `371,030` (`16.88%`) |
| `DH` Shader / VS+FS 样本 | `dh_surface/terrain` `301,742 + 309,214` | `dh_rt/terrain` `259,969 + 251,137` | `dh_rt/terrain` `255,333 + 251,891` | `dh_rt/terrain_fast` `235,613 + 220,032` |
| `DH SSAO` / `distant_terrain.comp` 样本 | `53,352 + 23,671` / `30,557` | **`0` / `0`** | **`0` / `0`** | **`0` / `0`** |

### 8.3 稳态日志多帧中位数对照（同场景相机与图元负载）

| 阶段（中位数 ms，括号为批均值区间） | `Ctrl`（`n=64`） | `P0+P1`（`n=69`） | `Full Off`（`n=65`） | `Full On`（`n=135` / 抓帧后 `n=73`） | 对比 `Ctrl` 变化 |
|---|---:|---:|---:|---:|---:|
| `DH.OPAQUE` | `7.912` `[7.46..8.20]` | **`6.344`** `[6.00..6.97]` | `6.300` `[5.59..6.44]` | `5.457` / **`5.298`** `[5.18..5.57]` | `-1.57`（无损） / **`-2.61`**（P3） |
| `DH.OPAQUE_SNAPSHOT` | `0.167` | `0.168` | `0.171` | `0.165` | 沿海含水视角正常保留 |
| `DH SSAO` | `0.908` `[0.91..1.13]` | **`0.000`** | **`0.000`** | **`0.000`** | **`-0.908`** |
| `DH TRANSPARENT` | `0.059` | `0.049` | `0.049` | `0.048` / `0.047` | `-0.011` |
| **`DH CAPTURE` 合计** | `9.078` | **`6.616`** | `6.577` | `5.716` / **`5.548`** | **`-2.462`**（无损） / **`-3.530`**（P3） |
| `RT tlas` | `0.224` | `0.217` | `0.219` | `0.218` | 持平 |
| `RT primary`（Pass A） | `2.254` | `2.163` | `2.189` | `2.189` / `2.196` | 持平 |
| `RT indirect`（Pass B） | `9.654` | `9.645` | **`9.493`** | `9.473` / `9.494` | `_ph` 仅 `-0.15~-0.16`；快光 `~0` |
| `RT dhComposite` | `0.356` `[0.35..0.44]` | **`0.000`** | **`0.000`** | **`0.000`** | **`-0.356`** |
| `RT rr + exposure + display + copy` | `8.644` | `8.510` | `8.539` | `8.584` / `8.680` | 持平 |
| **稳态阶段中位总和** | **`30.210`** | **`27.151`**（`-3.059`） | **`27.017`**（`-3.193`） | **`26.180` / `26.137`**（`-4.073`） | **`-10.1%~-13.5%`** |

### 8.4 逐项评估与结论建议

1. **P0+P1（Dedicated 2-MRT RT Capture + 生命周期释放 + 跳过 SSAO & `distant_terrain.comp`）—— 达到超预期收益（`>= 0.5 ms` 优等保留）**：
   - 无损减少整帧 GPU 耗时 **`3.01–3.06 ms`**（`30.66 -> 27.66 ms` / 稳态日志 `30.21 -> 27.15 ms`），其中 2-MRT（去 `uLightMap` 与 `fragColor`）贡献 `DH.OPAQUE` `-1.57 ~ -1.98 ms`，跳过 DH SSAO 贡献 `-0.91 ms`，跳过 `distant_terrain.comp` 贡献 `-0.36 ms`。
   - 同时显存生命周期精简将 PCIe 读流量从 `15.24 MB/帧` 压低至 `1.88–2.31 MB/帧`（`-85%~-88%`），同步屏障停顿 `fe__cycles_stalled_cmd_wfi_queue_sync` 由 `6.13%` 降至 `3.30–3.73%`。
2. **P2 `CAUSTICA_SPECIALIZE_PRIMARY_HIT`（`_ph`）—— 收益边缘（`~0.14–0.16 ms`）**：
   - 虽静态 SPIR-V 缩减 `-16.9%`、Nsight 中 `world.rgen` 采样占比亦小降（`382,982 -> 373,447`），但因活跃 Warp 仍受 `No Instructions` 与 `Long Scoreboard` 限制，Pass B 实机仅差 `-0.14 ~ -0.16 ms`（低于 `0.2 ms` 显著线）。因回退兼容版仍保留且编译期无损，可保留或依维护偏好取舍。
3. **P2 可选 `distantFastLighting` —— 无实机收益（`~0.00–0.03 ms`，建议淘汰）**：
   - `Full_Off` 对比 `Full_On` 中 Pass B 无论单帧 `trace_rays`（`9.287 -> 9.260 ms`）还是稳态日志（`9.493 -> 9.473/9.494 ms`）均无有效收益：仅跳过远景漫反射首跳太阳 BVH 阴影射线会被同 Warp 内近景/次级射线尾部延迟完全掩盖。按实验规范（`< 0.2 ms` 且无额外独立价值），后续可移除或保持关闭不再投入。
4. **P3 可选 `distantFastMaterial` —— 额外显著提速 **`-0.84 ~ -1.11 ms`****：
   - 开启后 `DH.OPAQUE` 再从 `6.27–6.30 ms` 降至 `5.16–5.30 ms`（`-16%~-18%`），`caustica:dh_rt/terrain_fast` 片段采样数降 `-12.6%`（`251,891 -> 220,032`），整帧压至 `26.14–27.19 ms`（对比 `Ctrl` 累计 `-3.48 ~ -4.07 ms`）。因省略远景方块图集纹理采样、仅保留顶点色+噪点（水体无损），维持默认关闭、作为“远景性能模式”独立选项提供给玩家非常合适。
5. **注**：实机验证结束时测试目录 `E:\Minecraft\.minecraft\versions\26.3-Fabric 0.19.5\config\caustica.toml` 保存了 `distant-fast-material = true` 与 `distant-fast-lighting = true`，后续继续测无损默认档前需在设置中关闭这两项实验开关。

### 2026-12-12 终选定稿：仅保留无损 P0+P1、移除 P2/P3

- 根据实机 4 组结果，用户最终确定采用 **纯无损 P0+P1** 方案并移除 **P2**（`CAUSTICA_SPECIALIZE_PRIMARY_HIT` / `_ph` SPV 变体及 `distantFastLighting`）和 **P3**（`distantFastMaterial`）。
- 已从源码、着色器、`build.gradle`、配置项、UI 与单测中彻底移除 P2/P3，保留全部 P0+P1 无损优化及 `9589f72` `resolveShaders()`/回退锁修复。
- 复核验证：`gradle compileShaders cleanTest test build --no-daemon` 通过（JUnit **`314/314`**、`0` 失败/错误/跳过），`spirv-val --target-env vulkan1.2` **`49/49`** 通过（`0` 个 `_ph` 变体），[test_dh_column_reflection.py](../../scripts/test_dh_column_reflection.py) `30/30`（`0` 失败），**33** 项无参 Python/Slang 脚本 `exit=0`（已知既有/夹具失败 8 项：`test_dh_capture_retry.py`、`test_lod_rt_shader.py` L71、`test_dh_interface_plane.py`、`test_dh_lod_ownership.py`、`test_first_person_material_scope.py`、`test_first_person_routing.py`、`test_rr_guide_math.py`、`test_ui_overlay_resize.py`）。
- 已清理 `E:\Minecraft\.minecraft\versions\26.3-Fabric 0.19.5\config\caustica.toml` 中的 `distant-fast-material` 与 `distant-fast-lighting`，并原子部署定稿 JAR：**`caustica-0.5-mc26.3-dh-p0p1-lossless-20261212-114641.jar`**（SHA-256 `3929252b7a0db00b9948033ffb8be57300966e6d2dd267ac09f756a3a8f4b059`）。
