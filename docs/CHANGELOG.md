# 更新日志

## 26.3 DH 第三阶段 G1-B：保守多区间背面剔除与 `multiDrawIndexed` 提交 - 2026-12-12

- **DH 微偏移与 Vulkan Multi-Draw 契约确认**：验证 `terrain/blaze/vert.vsh` 与 `LodQuadBuilder.putQuad` 对三轴朝向面的法向微偏移均为 `0`（仅面内切向扩 `±0.01f`），四顶点保持严格共面；确认 RenderPearl `VulkanFeatureSets.MULTI_DRAW_FEATURESET` / `VulkanRenderPass.multiDrawIndexed` 通过 `EXTMultiDraw.nvkCmdDrawMultiIndexedEXT` 提交交错 `VkMultiDrawIndexedInfoEXT`（`SIZEOF=12`），`pushDescriptors()` 在绑定未脏时跳过描述符重写。
- **G1-B 保守背面剔除实现**：
  - 新增 [DhRenderPassWrapperAccessor.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/mixin/DhRenderPassWrapperAccessor.java) 并注册至 [caustica-dh.mixins.json](../src/main/resources/caustica-dh.mixins.json)。
  - 扩展 [DhLodOpaqueBounds.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhLodOpaqueBounds.java) 与 [DhSurfaceTerrainMixin.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/mixin/DhSurfaceTerrainMixin.java)：默认启用 `-Dcaustica.dh.g1bMode=multi`（支持 `multi`/`trim1`/`multi_split`/`off`）；每帧先复制容器映射以无哈希/无锁查找 VBO 边界，将不透明 VBO 相邻可见段归并为 `0..3` 段——全背面跳过提交、单段裁剪单次 `RenderPass.drawIndexed`、`2..3` 段通过单次 `RenderPass.multiDrawIndexed` 提交（硬件不支持时退化为 `trim1`）；透明/水体 pass、曲面地形、未跟踪、安全校验未过或索引数不一致均回退原始完整绘制；同步向 `RtGpuFrameTimings` 上报裁剪后实际提交索引数与绘制次数，可通过 `-Dcaustica.dh.g1bStats=true` 输出 `[DH G1-B]` 日志。
- **测试与部署**：新增 [DhLodOpaqueBoundsRunTest.java](../src/test/java/dev/comfyfluffy/caustica/compat/dh/DhLodOpaqueBoundsRunTest.java)；`gradle cleanTest test build --no-daemon` 通过（JUnit **`321/321`**，`69` 类、`0` 失败/错误/跳过）、`spirv-val` **`49/49`**、[test_dh_column_reflection.py](../scripts/test_dh_column_reflection.py) `30/30` 及 `34/43` Py/Slang 回归通过（`1` 需外部抓帧文件未测、`8` 既有失败同 `4adafaa`）。原子部署 **`caustica-0.5-mc26.3-dh-g1b-cull-20261212-131158.jar`**（SHA-256 `b508c91b7af5957acb0d4bef04471d4d87ff2f9e9d5d4b0727a1ba9d89183576`），生成同包 A/B 启动脚本 [LatestLaunch_DH_G1B_Off.bat](file:///E:/Minecraft/PCL/LatestLaunch_DH_G1B_Off.bat)、[LatestLaunch_DH_G1B_Multi.bat](file:///E:/Minecraft/PCL/LatestLaunch_DH_G1B_Multi.bat) 与 [LatestLaunch_DH_G1B_Trim1.bat](file:///E:/Minecraft/PCL/LatestLaunch_DH_G1B_Trim1.bat)，报告见 [2026-12-12 DH-G1-B 实现报告](performance/2026-12-12-dh-g1b-backface-cull.md)。
- **实机三组对照与硬件验证（`off` / `multi` / `trim`）**：同机位 `2560x1411`（`GPC ~1918 MHz`、`VRAM ~8163 MHz`）稳态验证 `multi` 提交索引由 `30.88M` 降至 **`20.37M`（`-34.05%`）**、Nsight 图元由 `10.49M`（`DH_P0P1`）降至 **`6.85M`（`-34.72%`）**，`zrop_in_px`/`ps_warps` 差异 `<0.015%`；在 DH 缓冲正常驻留时，`DH.OPAQUE` 耗时由 `6.306 ms`（`DH_P0P1`）/ `5.578 ms`（`trim`，稳态中位 `6.035 ms`）降至 **`4.367 ms`（稳态中位 `4.809 ms`）**，稳定节省 **`1.23–1.94 ms`（`-20% ~ -31%`）**，CPU 开销仅 ~`35–40 us`。同步拆解 `off`（`896 MiB` 降级打中 DH 致 `17.16 ms`）、`multi`（`145 MiB` 降级打中 DLSS RR 致 `54–68 ms`）与 `trim`（`64 MiB` 冷页降级，整帧 `27.515 ms`），确认单游戏进程自身请求显存 `6,394–6,670 MiB` 占满 8 GiB 显卡 `6,685–6,925 MiB` WDDM 预算是反复发生 `VRAM demoted` 的根因，建议后续进入 **DH-M1**。

## 26.3 DH 第三阶段 G1-A：远景不透明几何朝向区间与裁剪统计 - 2026-12-12

- **DH 3.3.2 / Vulkan 几何契约确认**：`BlazeDhTerrainRenderer` + `LodQuadBuilder` 按 `EDhDirection` 单调序 `0..5`（`D/U/N/S/W/E`）发出 `64 B/quad` 并沿同序切分 `vboOpaqueWrappers[]`（上限 `2,097,152 B`），Windows 端全局共享单 IBO（`[4q+0..4q+3]`）；同步捕获 `BufferQuad.hasError` 会强制覆写 `irisNormal=0` 的潜在异常，详见 [2026-12-12 DH-G1-A 研究报告](performance/2026-12-12-dh-g1a-geometry-study.md)。
- **无侵入 G1-A 区间统计接入**：新增 [DhLodOpaqueBounds.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhLodOpaqueBounds.java) 及 [DhLodOpaqueBoundsTest.java](../src/test/java/dev/comfyfluffy/caustica/compat/dh/DhLodOpaqueBoundsTest.java)（含 6 朝向投影/微偏移、`hasError` 拦截与 `visibleRunCount` 测试），并通过 [DhLodMeshCaptureMixin.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/mixin/DhLodMeshCaptureMixin.java) 与 [DhSurfaceTerrainMixin.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/mixin/DhSurfaceTerrainMixin.java) 采集帧级区间可剔除索引与连续段数（默认关闭，`-Dcaustica.dh.g1aStats=true` 开启；不改任何绘制提交、BLAS 或透明地形/水体）。
- **多生态/多高度离线回放结论**：基于 `Greenfield v0.5.4` 与 `OSHACRA ISLAND` 真实 SQLite `FullData` 重放 5 大场景（城市/山地/森林/平原/海岸 × `Y=66..420`）共计 `3,915` 个真实 VBO（`~3.78 亿` 索引），`unsafeVbos = 0`（`0.000%`）；95° 视锥下 `trim1` 仅可省 `8.3%–19.0%`（地面）/`18.0%–24.7%`（高空），而合并区间剔除 `multiCull` 仅需 `avgRuns = 1.77–2.06`（`max 3`）即可省 **`28.7%–37.1%`（地面）/`40.0%–43.0%`（高空）**。
- **实机 DH-G0 + `[DH G1-A]` 抓取与 `VRAM demoted` 诊断**：实机西北地面视角（`cam=(-27735.5,66.6,36505.6)`、`251 draws`、`31.32M` 索引）确认 `unsafe=0`、`evalCpuUs=31–39 us`、`trim1` 仅 **`6.69%`** 而 **`multiCull` 达 `34.13%`（`avgRuns=2.31`、`max 3`，高位 `44.07%`）**；对比 [dh-g1a-stats-20261212-122508.ngfx-gputrace](file:///E:/NVIDIA%20Nsight%20Graphics/documents/dh-g1a-stats-20261212-122508.ngfx-gputrace) 与 `DH_P0P1`（同钟 `1919/8163 MHz`、同图元 `10.50M`）定位本次 `DH.OPAQUE`（`6.306 -> 20.759 ms`、`42.946 vs 27.655 ms`）主因为重度 `VRAM demoted`（`pcie__read 1.88 -> 228.13 MiB/帧`、`121.4×`、`pcie__write 71.09 -> 175.43 MiB/帧`）。
- **验证与部署**：`gradle cleanTest test build --no-daemon` 通过（JUnit **`317/317`**，`68` 类、`0` 失败/错误/跳过）、`spirv-val` **`49/49`**、Py/Slang 回归 `34/43` 通过（`test_dh_late_surface.py` 跳过，已知既有/夹具失败 `8` 项同 `4adafaa`）；原子部署 `caustica-0.5-mc26.3-dh-g1a-stats-20261212-122508.jar`（SHA-256 `9d7118c53b1fb9d5cb6babe047301de149c011433dbed930db003b9beef049bb`）并生成 [LatestLaunch_DH_G1A.bat](file:///E:/Minecraft/PCL/LatestLaunch_DH_G1A.bat)。

## 26.3 DH 架构收敛为无损 P0+P1 定稿（移除 P2/P3 实验改动） - 2026-12-12

- **收敛策略**：按实验收益确认保留 **P0+P1 无损优化** 与 `9589f72` 稳定性修复，移除 **P2**（`CAUSTICA_SPECIALIZE_PRIMARY_HIT` / `_ph` 着色器变体与 `distantFastLighting`）及 **P3**（`distantFastMaterial`）。
- **代码清理**：
  - [build.gradle](../build.gradle)、[world.rgen.slang](../shaders/world/world.rgen.slang)、[world_common.slang](../shaders/world/world_common.slang)、[RtPipeline.java](../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtPipeline.java) 与 [RtComposite.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java)：移除 `_ph`/`_ph_ser` 编译分支、`SPECIALIZE_PRIMARY_HIT`、`specializedPrimaryHit` 与 `worldPush.flags` bit 2 `dhFastLighting` 分支，SPIR-V 产物恢复为 **`49`** 个，日志与描述符路径恢复常规路径。
  - [DhSurfaceShaders.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceShaders.java)、[DhSurfacePipeline.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfacePipeline.java)、[DhSurfaceCapture.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceCapture.java)、[DistantHorizonsCompat.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DistantHorizonsCompat.java) 与 [DhClientBridge.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhClientBridge.java)：移除 `fastMaterial`，将着色器与管线缓存阵列收敛回 3 位键（`8` 槽位）并保留 `resolveShaders()` 8 组合无递归逻辑。
  - [CausticaConfig.java](../src/main/java/dev/comfyfluffy/caustica/CausticaConfig.java)、[RtVideoOptions.java](../src/main/java/dev/comfyfluffy/caustica/client/RtVideoOptions.java)、[en_us.json](../src/main/resources/assets/caustica/lang/en_us.json) 与 [zh_cn.json](../src/main/resources/assets/caustica/lang/zh_cn.json)：移除 `DISTANT_FAST_MATERIAL`、`DISTANT_FAST_LIGHTING` 及对应中英文设置项。
  - [RtWorldShaderVariantTest.java](../src/test/java/dev/comfyfluffy/caustica/rt/pipeline/RtWorldShaderVariantTest.java)、[DhSurfaceMrtCompilerTest.java](../src/test/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceMrtCompilerTest.java)、[DhSurfaceShadersTest.java](../src/test/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceShadersTest.java) 与 [DhSurfacePipelineTest.java](../src/test/java/dev/comfyfluffy/caustica/compat/dh/DhSurfacePipelineTest.java)：清理 P2/P3 断言并保留 8 组合防递归测试。
- **构建、回归与部署**：重编 MSVC Release `ngxshim.dll`，`gradle compileShaders cleanTest test build --no-daemon` 通过（JUnit **`314/314`**，`0` 失败/错误/跳过）、`spirv-val` **`49/49`**（`0` `_ph`）、[test_dh_column_reflection.py](../scripts/test_dh_column_reflection.py) `30/30` 及 **33** 项独立 Python/Slang 回归通过（已知历史/夹具失败 8 项：`test_dh_capture_retry.py`、`test_lod_rt_shader.py` L71 及调用方 `test_dh_interface_plane.py`/`test_dh_lod_ownership.py`、`test_first_person_material_scope.py`、`test_first_person_routing.py`、`test_rr_guide_math.py`、`test_ui_overlay_resize.py`）。清理 `caustica.toml` 废弃项并原子部署 **`caustica-0.5-mc26.3-dh-p0p1-lossless-20261212-114641.jar`**（SHA-256 `3929252b7a0db00b9948033ffb8be57300966e6d2dd267ac09f756a3a8f4b059`）。

## 26.3 ITRP DH 架构优化 4 组实机对照结果归档 - 2026-12-07

- **实机性能结论**（基于 `caustica-0.5-mc26.3-dh-itrp-opt-test-20261207-214736.jar` / `9589f72`，完整数据见 [2026-12-06 参考 ITRP 的 DH 渲染架构优化报告 §8](performance/2026-12-06-itrp-dh-arch-opt.md#8-实机-4-组对照测试与-nsight-gpu-trace-硬件拆解2026-12-07)）：
  - **P0+P1（默认无损，强烈保留）**：整帧由 `30.663 ms` 降至 `27.655 ms`（`-3.008 ms`，稳态日志 `30.210 -> 27.151 ms` `-3.059 ms`）；`DH.OPAQUE` `-1.57 ~ -1.98 ms`，`DH SSAO`（`-0.908 ms`）与 `distant_terrain.comp`（`-0.356 ms`）完全消除，`pcie__read` 降 `-87.7%`（`15.24 -> 1.88 MB`）。
  - **P2 `_ph` & `distantFastLighting`**：`_ph` Pass B 仅降 `-0.14 ~ -0.16 ms`（边界收益）；`distantFastLighting` 仅 `-0.027 ms` / 稳态 `~0 ms`（无效，建议淘汰）。
  - **P3 `distantFastMaterial`（保留为可选性能模式）**：`DH.OPAQUE` 再降 `-0.84 ~ -1.11 ms`（`6.27–6.30 -> 5.16–5.30 ms`），整帧 `27.188 ms` / 稳态 `26.137 ms`（对比基线累计 `-3.48 ~ -4.07 ms`）。

## 26.3 修复 `DhSurfaceCapture.resolveShaders()` 无限递归与回退状态清理 - 2026-12-07

- **根因修复**：修正 [DhSurfaceCapture.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceCapture.java#L336-L357) 中 `resolveShaders()` 在 `if (!packed && !fastMat)` 之前先求解 `base` 导致的 `StackOverflowError`（此前在开启 `DISTANT_RAY_TRACING` 触发 `mode=mrt+lit` 时立刻异常并回退原版渲染，进而因原版区块尚未编译完成且 DH 启用 `overdrawPrevention` 造成前景区块短暂缺块；详见 [BUGS.md](BUGS.md)）。
- **状态保护**：在 [DistantHorizonsCompat.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DistantHorizonsCompat.java#L86-L95) 中捕获 `Error` 时复位 `ownsRenderFrame`；在 [VanillaRenderController.java](../src/main/java/dev/comfyfluffy/caustica/client/VanillaRenderController.java#L145-L151) 与 [CausticaClient.java](../src/main/java/dev/comfyfluffy/caustica/client/CausticaClient.java#L69-L73) 同步复位 `failureLatched`。
- **测试与部署**：[DhSurfaceShadersTest.java](../src/test/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceShadersTest.java#L54-L74) 新增全部 16 组 `(mrt, packed, useRtOnly, fastMat)` 防递归断言；`gradle cleanTest test build --no-daemon` 全部通过（JUnit **`316/316`**，`failures=0`, `errors=0`, `skipped=0`）；Python/Slang 回归中 [test_dh_column_reflection.py](../scripts/test_dh_column_reflection.py)（`30/30`）与 17 项 DH/Primary-Hit/PSR/Coverage 独立脚本通过（已知失败：`test_dh_capture_retry.py` 独立 `javac` 命令清单未包含 `LodShadowVolume.java`；`test_lod_rt_shader.py` 第 71 行及其调用方因既有 `WorldPush` 尾字段断言过时失败；`test_dh_late_surface.py` 需传入采集 JSON 参数）。已原子部署 `caustica-0.5-mc26.3-dh-itrp-opt-test-20261207-214736.jar`（SHA-256 `0363afa5b9838c82805341a3c574b9d9d4ebad44f8089d48f49a810f08915da3`），旧包 `20261206-173223` 已转为 `.jar.disabled`。

## 26.3 参考 ITRP 的 DH 架构精简、显存生命周期与 Pass B 编译期特化 - 2026-12-06

- 完整 VRAM 盘点、ITRP 对照分析、RTX 4060 96 组离屏逐像素验证与实机 A/B 计划见 [2026-12-06 参考 ITRP 的 DH 渲染架构优化报告](performance/2026-12-06-itrp-dh-arch-opt.md)。
- **P0 显存与快照生命周期优化**：[DhLodBuffers.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhLodBuffers.java) 在 `TRANSPARENT` Pass 前按原生上传条件检测 `vboTransparentWrappers`，无透明绘制时跳过 `OPAQUE_SNAPSHOT` 3 次全屏拷贝并直接别名不透明表面与 `dhDepth`（[RtNativeSurface.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtNativeSurface.java) 补充深度写内存屏障）；[DhSurfaceCapture.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceCapture.java) 改为按需懒分配 `opaque*` 3 张备份与 `legacyAlbedo`（陆地场景自带纹理 `68.90 -> 13.78 MiB`），并按实际分辨率变化准确记录显存占用。
- **P1 Dedicated RT Capture（默认无损，`-Dcaustica.rt.dhDedicatedRtCapture=false` 可回退）**：在 [DhSurfaceShade.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceShade.java) 新增 `allContainersTrusted`、配合近景覆盖与探针门控，将正常 Unified Native Surface 帧切入 2-MRT `adaptRtOnly`（复用 `dhColor` 作为 `location=0` 且强制 opaque/water 均不启用 alpha 混合，移除 `uLightMap` `-36` VS ops 与 `fragColor` `-69` FS ops）；[DhSsaoTimingMixin.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/mixin/DhSsaoTimingMixin.java) 在 `completeMetadata` 成立时跳过无消费的 `BlazeDhSsaoRenderer`（`-0.87 ms` / `-27.56 MiB`）；[RtComposite.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java) 与 [RtDistantTerrainPipeline.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtDistantTerrainPipeline.java) 跳过冗余 `distant_terrain.comp`（`-0.43 ms`）并在连续跳过 8 帧后释放 `27.56 MiB` `output`。
- **P2 Pass B `Primary Hit` 编译期特化与可选轻量化光照**：[build.gradle](../build.gradle)、[world.rgen.slang](../shaders/world/world.rgen.slang) 与 [RtPipeline.java](../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtPipeline.java) 新增 `-DCAUSTICA_SPECIALIZE_PRIMARY_HIT=1` 生产变体（默认开启，`-Dcaustica.rt.specializePrimaryHit=false` 回退兼容版），移除 Pass B 中已由 `primaryHitAddr != 0` 担保不成立的 `traceCameraNativeOnly`/`traceFirstPerson`/`traceCameraRadiance`（`spirv-opt -O` 验证 `world_ph_ser` `-10,356` ops / `-16.9%`、`-411 OpPhi`、`-250.6 KB`）；同步新增默认关闭的 `caustica.rt.dhFastLighting`（`worldPush.flags` bit 2，跳过首弹 10k-block BVH 阴影射线改用柱状高度场阴影）。
- **P3 可选 DH 快速程序化材质（默认关闭）**：新增 `caustica.rt.dhFastMaterial` 配置与中英文视频设置项，[DhSurfaceShaders.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceShaders.java) `fastMaterial` 移除 `uBlockAtlas` 与 `vBlockPos`/`vTextureTileId` varying（`rt_fast.frag` `460 -> 281` ops / 0 采样）并对非水体使用 `causticaShadeNoise`，水体保持原始生物群系色彩与 Meta。
- **验证与部署**：JUnit `315/315`、`65/65` SPIR-V、`30/30` 列反射、18 项 Python/Slang 回归（已知既有 `test_lod_rt_shader.py:71` 及调用方除外）及 RTX 4060 96 组（`393,216` 像素）离屏对比 `max_albedo_diff = 0` / `max_meta_diff = 0` 通过。已部署 `caustica-0.5-mc26.3-dh-itrp-opt-test-20261206-173223.jar`（提交 `59eda30`，SHA-256 `1dedbc279740dc6c5dac4b45566a778f0c3caf71d0948dd6cc54fca933ca2b28`）。

## 26.3 DH MRT Fragment 公共计算合并（第二阶段 P0） - 2026-12-06

- 完整分析、SPIR-V 对照与 RTX 离屏 3-MRT 逐像素等价验证见 [2026-12-06 DH MRT 优化记录](performance/2026-12-06-dh-mrt-opt.md)。
- **问题定位**：实机 Nsight（`BASE_B` vs `BASE_C`/`DH1B2_2`）与 `spirv-opt -O` 证实 [DhSurfaceShaders.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceShaders.java) 原版 `causticaUnlitMain()` 整体复制原生片元导致 `DH FRAG` 样本 `+62%`（`219k -> 355k`，`5.402 -> 7.705/7.938 ms`）、函数体 ops 翻倍（`229 -> 471`），且驱动未消除双份 `texture(uBlockAtlas)`（两处 PC 各自等待 `24k+26k` `Long Scoreboard`）、`textureSize`（`20k+20k`）、`bayerMatrix4x4`（`56k`）及 `applyNoise`。
- **代码改动**：重构 [DhSurfaceShaders.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceShaders.java#L45-L120) 将 UV、图集采样、视距、Bayer/裁剪 `discard`、Noise 导数/随机因子及距离衰减合并为单次计算，抽出 `causticaShadeNoise` 分别调制原生色与非水体 `causticaLocalAlbedo`，水体直通 `causticaUnlitColor`；同步更新 [DhSurfaceShadersTest.java](../src/test/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceShadersTest.java)、[DhWaterSurfaceContractTest.java](../src/test/java/dev/comfyfluffy/caustica/compat/dh/DhWaterSurfaceContractTest.java) 与 [DhSurfaceMrtCompilerTest.java](../src/test/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceMrtCompilerTest.java)。
- **验证与部署**：`spirv-opt -O` 体积由 `11,228 B` 降至 `8,684 B`（函数体 ops `471 -> 328`，`-30.4%`）；RTX 无头 Vulkan 96 组（`393,216` 像素）离屏对比原生及旧 MRT 均 `max_diff = 0`；`309/309` JUnit（67 组）、`30/30` 列反射及 18 项独立 Python 回归通过（已知历史失败同前：`test_lod_rt_shader.py` L71 及调用方）。已部署 `caustica-0.5-mc26.3-dh-mrt-shared-test-20261206-162304.jar`（SHA-256 `ce93865c14127a3374edc79e507e68bfcc6f8edb1fb988b90447f6b44d450b1d`），旧包禁用保留。
- **实机复测与 P1 定位（`P0_1..5` + `latest.log` `>=16:28:00`）**：`DH_frag` 样本如期大降 **`-19.5%`**（`354k–355k -> 284.6k–287.7k`，双份采样消除、`bayerMatrix4x4` `55.7k -> 37.8k–39.2k`），但该轮抓帧触发 **`VRAM demoted`**（`pcie__read_bytes` `6.60 -> 23.41 MB`，`pcie__write` `80.2 -> 90.8 MB`）致 `DH_vert` 暴涨 `+38%`（`248k -> 342.6k`）并抵消 `DH_draw`（`8.38–8.79 ms`）；同步定位此前 `DH1B2_1`（`18.020 ms`）亦由重度 `VRAM demoted`（`pcie__read 181.93 MB/帧`、`27.6×`）而非 GPU 降频（`dramc 8,162.8 MHz`）引发。下一步在无 `VRAM demoted` 状态下复核 `P0` 净耗时或推进 **P2（Pass B Primary Hit 特化）**。

## 26.3 DH 远景光追 DH-0 基准与 DH-1 首轮（DH-1B） - 2026-12-06

- **DH-0（A/B/C/D 同包基准矩阵，基于基线包 `caustica-0.5-mc26.3-passb-baseline-20261206-114005.jar`）**：完整日志均值与 4 份 Nsight GPU Trace 分析见 [2026-12-06 DH-0 基准报告](performance/2026-12-06-dh0-benchmark.md)。证实 Pass A 开启远景 RT（C vs B `1.728 -> 2.070–2.074 ms`）首号热点为 [native_surface_math.slang](../shaders/world/native_surface_math.slang#L25)（`17,495` 样本 `Long Scoreboard`），同时 Pass B 在关闭 DH 时强制 `GENERAL`（D vs A `8.096 -> 9.419 ms`）存在明显指令与寄存器固定膨胀。
- **DH-1 首轮（`DH-1B`：`nativeCameraSurface` 延迟表面读取）**：详细实验数据见 [2026-12-06 DH-1 优化记录](performance/2026-12-06-dh1-opt.md)。
  - 在 [native_surface_math.slang](../shaders/world/native_surface_math.slang) 与 [native_surface.slang](../shaders/world/native_surface.slang) 中为 `INativeSurfaceReader` / `NativeGpuReader` 增加按字段读取（`loadMetadata`、`loadDepth`、`loadAlbedo`），将 `nativeCameraSurface` 的 `3×3` 循环拆为 `metadata`（共享 `nativeSurfacePlaneMeta`）→ `depth` 平面求交/裁剪 → `nearCovered` → 最终仅对通过候选读取 `albedo` 并保留 `NaN/Inf` 邻域回退等价性。
  - 编译产物：`world_primary` 执行 ops 仅 `+17` / `OpPhi +8`，`world_ser` 执行 ops `+10` / `OpPhi +4`，`NEAR_ONLY` 全变体 `+0`。
  - 验证通过：4,000 组 `slangc -target cpp` 位等价测试 `0` 差异（均值纹理读取 `25.95 -> 13.23` 次，`-49.0%`；`albedo` `-97.8%`）、[test_dh_column_reflection.py](../scripts/test_dh_column_reflection.py)（30/30）、18 项独立 Python/Slang 回归、`67` 组 / `309` 项 JUnit（0 失败/0 跳过）及 `49/49` SPIR-V 校验（已知遗留失败：[test_lod_rt_shader.py](../scripts/test_lod_rt_shader.py) L71 及调用它的两个接口脚本）。已部署测试包 `caustica-0.5-mc26.3-dh1b-cam-split-test-20261206-124017.jar`（SHA-256 `8c5a6c566d7685b834bad827a95ee40f3e9cc625c3099b08fa230d9568d64eaf`），旧包已禁用保留。
  - 实机复测（5 份 Nsight Trace `dh1b-cam-split-test-20261206-124017-{1..5}` 与 `latest.log` 稳态窗口 `n=37`）：`Pass B` `9.099–9.192 ms`（基线 C `9.228 ms`）；`Pass A` `2.154–2.162 ms`（基线 C `2.060 ms`，主因本次镜头 `dh_surface/terrain` 片元采样 `+45.6%` / draw `7.705 -> 13.148 ms` 致整帧 `30.650 -> 35.86–36.24 ms`）。`loadAlbedo` 已完全退出 Pass A Top 40 热点，但将 `loadDepth` 置入 `loadMetadata` 分支之后产生两段串行 `Long Scoreboard`（`:32` `15.3k–15.4k` + `:63` `9.0k–9.3k`），下一步先试“并发读 `Depth + Metadata`、仅延迟 `Albedo`”再测 `DH-1A` / `DH-4`。
- **DH-1 次轮（`DH-1B-v2`：并发 `Depth + Metadata`、仅延迟 `Albedo`）**：详情见 [2026-12-06 DH-1 优化记录](performance/2026-12-06-dh1-opt.md)。将 [native_surface_math.slang](../shaders/world/native_surface_math.slang#L59-L63) 中 `loadDepth` 移至 `nativeSurfacePlaneMeta(...)` 前与 `loadMetadata` 同基本块并发发射，保留 `nearCovered` 后读 `albedo`（`world_primary` 执行 ops `+17`/`OpPhi +8`，`world_ser` `+10`/`OpPhi +4`；`spirv-dis` 验证两路 `OpImageFetch` 处于同一基本块）。4,000 组位等价 `0` 差异（`albedo -97.8%`）、`309/309` JUnit、`49/49` SPIR-V、`30/30` 列反射及 18 项独立回归通过；已部署 `caustica-0.5-mc26.3-dh1b2-metadepth-test-20261206-154158.jar`（SHA-256 `be81a6cc2c53b0d41dafca7ef901c496da3da80d136ec05595aa1a1fdccf6b54`）。实机 3 份 Nsight 复测证实：`DH1B2_1`（`41.420 ms`）属首 run `DH_frag +61%`（`570k` / `draw 18.02 ms`）且 `RT tlas` 异常升至 `0.379 ms` 的非同条件样本；同机位 `DH1B2_2/3`（`29.730 / 28.643 ms`，`DH_frag 355k` 与 `BASE_C 354k` 对齐）已完全消除 `:63` 串行等待（`:61` 单次 `17.5k` 样本），Pass B 为 `8.136 / 8.106 ms`（属 Mode A/B 正常范围不强归因），Pass A 为 `2.111–2.113 ms`（vs 基线 `2.060 ms`，`Long Scoreboard` 仍由 `metadata + depth` 主导），结论为 **收益不显著**，下一步转向 `DH-1C` 早退隔离与 `DH-1A`。

## 26.3 Pass B / RIS / SER 性能演进与 P0-F / P1-F 实测记录 - 2026-12-06

- 完整 Nsight 14 份对照表、同 SPIR-V 双态（Mode A / Mode B）分析与各轮定位见 [2026-12-06 Pass B / RIS / SER 性能演进记录](performance/2026-12-06-passb-ris-ser-optimization.md)。
- **RIS 全局池与 Pass A/B 交接（11-30，`af9a5f1`、`558be35`）**：加入全局 RIS 预采样池（[presample_lights.comp.slang](../shaders/world/presample_lights.comp.slang)）；通过 `primaryHitAddr` 将 Pass A 主命中传给 Pass B 跳过首弹重追，合并 `air_field` brick 并延迟读取 `WorldPush`。整帧自 O3 基线 `28.859 ms`（Pass A `5.135` / Pass B `14.401`）降至 `24.544 ms`（Pass A `2.165` / Pass B `12.766`），DRAM 吞吐 `35.11% -> 24.92%`。
- **UBO 共享、降 Live-State 与局部池（12-01..12-02，`1da070b`..`a2e5377`）**：
  - 将 `WorldPush` 改为 Set 0 Binding 12 跨阶段 UBO（`1da070b`，整帧 `21.977 ms`）；实测并回退两项负收益尝试：`water.slang` 波浪循环展开（`ff42baa`/`cf8927a`，Pass B 反弹 `11.748 ms`）与 `lighting.slang` 交叠候选预取（`22bcbe1`/`f5b0874`，`GCC 5.88%`、Pass B `11.135 ms`）。
  - `P0-live`（`f46aeff`）压低跨 `TraceRay` Live-State 与循环 `OpPhi`，首次稳定进入 **Mode A**（Pass B `8.316 ms`，整帧 `19.168 ms`）；后续完成 `LightGridCell` 8 B 紧致化（`9b0b237`，`19.751 ms`）、4 B 局部 RIS 索引预采样池（`751b7db`，[presample_local_lights.comp.slang](../shaders/world/presample_local_lights.comp.slang)，整帧 `19.180 ms`、`smsp` 指令全系列最低 `1274.7M`）、单光源直编与 `uint4` 批加载（`744a45e`，同包两次抓帧揭示 Mode B `10.553 ms` vs Mode A `8.108 ms`），以及 Shadow SBT 与 `12 B ShadowPayload` 隔离（`a2e5377`，[world_shadow.rahit.slang](../shaders/world/world_shadow.rahit.slang)，抓帧落 Mode B `11.187 ms`，`world_near_ser.rgen.spv` 缩小 `3,128 B`）。
- **P0-F 跨 `TraceRay / SER` Live-State 压缩（12-04 工作树，`caustica-0.5-mc26.3-p0f-passb-livestate-test-20261204-223331.jar`）**：[world.rgen.slang](../shaders/world/world.rgen.slang) 直接传 `PackedPathSegment`、以单 `uint pathState` 压缩循环态并用 `rgb9e5`/`fp16` 存介质、延迟读取 UBO 与 `cloudSunTransmittance()`。`world_near_ser.rgen.spv` 挂起边界活跃状态大幅收窄（`OpHitObjectTraceRayEXT` `55->30 regs`、`water_volume` `67->47 regs`、`Sun NEE` `60->41 regs`、`RIS` `57->36 regs`、`SSS` `56->35 regs`），Nsight 稳居 **Mode A**、**Pass B 降至全系列最低 `7.968 ms`**、整帧 `19.790 ms`（`DLSS-RR` `8.648 ms`，`Traversal` `174,076`，`AnyHit` `6,539`）。
- **P1-F 审计收尾与稳定基线定稿（12-06 收尾，部署包 `caustica-0.5-mc26.3-passb-baseline-20261206-114005.jar`，SHA-256 `ba9d538288adb62f7aa6d4231a53608c3fb8d213596d274a54bae10afcef492c`）**：
  - 早期探索包 `230918`（[world_common.slang](../shaders/world/world_common.slang) `packHalf2x16` + [lighting.slang](../shaders/world/lighting.slang) 背面预剔除/`10-bit`/`16-bit` 位打包 + [water_volume.slang](../shaders/world/water_volume.slang) / [cloud_volume.slang](../shaders/world/cloud_volume.slang) 收尾）在 `1485×818` Nsight 下维持 **Mode A**（`19.943 ms`、Pass B `8.258 ms`、`l1tex 6.05%`），但 `reg_alloc 26.05%`、Warp 有效道 `87.39%` 未优于 `P0-F`。
  - 经 10,000 组 `slangc -target cpp` 与 Monte Carlo 审计：回退引入固定格点偏差（`-1/2048` jitter、`-1/65536` `(s,t)`）且增加分歧体积（`+592 B`）的 RIS 位压缩与背面预剔除，保留 `P0-F` 介质压缩、`packHalf2x16`（10k `0` 差异）、`water_volume` `directSliceScale`（10k `max_diff 7.45e-9`）及 `cloud_volume` 截断外提（10k `max_diff 1.16e-4`），并将 [world.rgen.slang](../shaders/world/world.rgen.slang) `risOn` 移至 `MATERIAL_PARTICLE` 前消除重复读取同时维持 `270 B` 峰值活跃态。
  - 验证通过：`run_13_regressions.py`（13/13）、[test_cutout_coverage.py](../scripts/test_cutout_coverage.py)（16 用例）及 Gradle `test --rerun-tasks build`（67 suites / 309 tests、0 failures/errors/skipped、`49/49` SPIR-V 校验通过）；仅遗留已知旧测试 [test_lod_rt_shader.py](../scripts/test_lod_rt_shader.py) L71 `WorldPush` 尾字段断言失败（来自既往新增全局/局部光池地址提交）。基于本提交新建独立 DH 性能分支。

- 2026-11-30 P2.1e-9 复用偏移起点与续段编码，使直视 TIR 首段 Guide 使用 Pass B 的相交范围和次级掩码。保留现有 PSR 分流及辐射采样。

## 26.3 Pass A/B 空气噪声去膨胀与 8x8x8→4x4x4 双层暴露场加速 - 2026-11-29

- 复查 `26.3-passa-rain-brick4-test-20261129-190838.ngfx-gputrace`（`frame.gpu_time_ms` `30.279 ms`，`Pass A` 已由 `6.426 ms` 降至 `5.454 ms` / `-0.972 ms`、`air_field.slang` 由 `106,208` 降至 `61,641` 样本、实机日志 `stage=primary` `6.060–6.352 ms`；整帧略增主要来自同期 `Pass B` `14.038 -> 15.560 ms` 及 `DLSS-RR` 时钟/画面波动）：源码与 SPIR-V 反汇编证实，`world_near_volume_primary.rgen.spv` 主函数单体仍含 `106,843` 行与 `1,700` 个局部 `OpVariable`（因 `fogPuffIntegral` 3 处 `fogPuffSide` × `airFieldOpticalDepthCore` 7 处 `airMaskedSpan` + `air_volume:49` 共 24 份展开，直接引发 `world_primary.rgen:356/397` 计 `18,052` 样本的 `LG Throttle` 局部栈溢流，以及 `world.rgen:581` `72,389` 样本）；同时纯 `4x4x4` 砖块使开阔天空遍历步数翻倍且仍每砖调用 `airFieldCellAt`。
- 在 `shaders/world/air_noise.slang` 中将 `fogPuffIntegral` 的 3 处 `fogPuffSide` 收敛为 1–2 次循环的单一调用点；在 `shaders/world/air_field.slang` 中将前后越界段、混合砖块与断点求值统一为单主循环内的 1 处 `airMaskedSpan` 与 1 处 `airMixedSpan` 调用点（且断点仅局部求值不切分 `spanStart`/`t`，保持满射线等价性），并在 `shaders/world/air_volume.slang` 中移除 `fogExposureAddr == 0` 重复分支（传 `dims = 0` 复用同一核心），同时提前 `sliceOpticalDepth <= 0.0` 并剪枝 `< 1e-4` 极微弱体积光 `visibility()` 射线。
- 在 `RtFogExposureField.java` 与 `shaders/world/air_field.slang` 中实现 `8x8x8` 宏砖块（`384` `uint`s / `1,536 B`）+ `4x4x4` 微砖块（`3,072` `uint`s）双层结构，开阔天空一次跃过 8 格而建筑附近仍保持 `4x4x4` 粒度，并同步更新 `RtFogExposureFieldTest.java` 与 `fog_puff_test.slang`（`3456u`）。
- 预检无调试信息 SPV：`world_near_volume_primary.rgen.spv` 由 `2,717,496 B` / `1,700` 局部变量降至 `239,008 B` / `137` 局部变量，`world_near_volume_ser.rgen.spv` 降至 `219,652 B` / `158` 局部变量；正式构建（含调试信息）`world_near_primary.rgen.spv` 由 `2,716,720 B` 降至 `1,559,928 B`，`world_near_volume_primary.rgen.spv` 降至 `1,560,784 B`，`world_near_volume_ser.rgen.spv` 由 `2,774,528 B` 降至 `1,617,720 B`，`world_primary.rgen.spv` 由 `3,652,332 B` 降至 `2,495,556 B`，JAR 体积由 `47,439,806 B` 降至 `38,463,494 B`（`-8.98 MB`）。
- 全套回归通过：`test_fog_phase2.py`（565 条单次断点射线最大透过率偏差 `0.00000000`，reads `7666 vs 27254`；Java 打包场最大误差 `0.00011029` / max `135` reads）、`test_air_density.py`（1091 + 16 + 4）、`test_fog_puffs.py` 默认与 `--two-point`（各 1278 例）及其余 5 项 Python/Slang 回归、`302/302` JUnit（66 组，0 失败 0 跳过）、`46/46` SPIR-V 一致及 `ngxshim.dll` SHA-256 校验通过；已部署测试包 `caustica-0.5-mc26.3-passa-debloat-macro8-test-20261129-210739.jar`（SHA-256 `c69149a406a53416343be6b2f1f46aa2e1ecd6b8fc241239a21e74214cabab5c`），旧包禁用保留，待实机复抓 Trace。

## 26.3 Pass A 雨水独立 TLAS 位隔离与 4x4x4 暴露度砖块细分 - 2026-11-29

- 对比 `26.3-passa-dda-opt-test-20261129-182946.ngfx-gputrace`（`29.671 ms`、Pass A `6.426 ms` / `282,745` 样本）与 `0.5` 基线 `trace-05-balanced.ngfx-gputrace`（`25.431 ms`、Pass A `2.430 ms`）：定位两大 Pass A 残余瓶颈：其一为雨天（`weather.x > 0`）下 `RtEntities.captureWeatherMesh` 将雨滴面片放入 `PARTICLE_MASK = 0x02`（`CULL_PRIMARY`），且 `traceRainLayer` 使用 `CULL_PRIMARY` + `MISS_RADIANCE`，导致主光线与雨水查询反复击中/穿透地形镂空面片与粒子（`world.rahit.slang` 样本 `42,776` vs 基线 `10,367`，`traceRainLayer` `4,568` 样本）；其二为 `RtFogExposureField` 的 `8x8x8` 砖块在外缘 2 格边界衰减下有 `240/384`（`62.5%`）被污染为逐格混合步进，`air_field.slang` 仍占整帧 `4.30%`（`106,208` 样本）。
- 在 `RtEntities.java` 中新增独立 TLAS 可见性位 `RAIN_MASK = 0x20` 并提取 `emitWeatherKind` 将 `Kind.RAIN`（`RAIN_MASK`）与 `Kind.SNOW`（`PARTICLE_MASK = 0x02`）分离；在 `shaders/world/trace.slang` 中新增 `CULL_RAIN = 0x20u` 并将 `traceRainLayer` 切换为 `CULL_RAIN` + `MISS_GUIDE`（实读确认 `world_guide.rmiss.slang` 仅写 `normal` 与 `flags`，保留其余 payload 不变）。
- 在 `RtFogExposureField.java` 与 `shaders/world/air_field.slang` 中将暴露场砖块尺寸由 `8x8x8`（`BRICK = 8`）细分为 `4x4x4`（`BRICK = 4`），同步更新 `CAPACITY`、`compress()` `headerBytes` 与砖块位移掩码并移除 `stepMask` 冗余 `(!parallel) &&`；更新 `RtFogExposureFieldTest.java`（`(N / BRICK)^3 * 4`）及 `fog_puff_test.slang` 缓冲边界校验以适配新砖块布局。
- `world_near_primary.rgen.spv` 为 `2,716,720 B`，`world_near_volume_primary.rgen.spv` 为 `2,717,496 B`，`world_near_ser.rgen.spv` 为 `2,690,620 B`，`world_primary.rgen.spv` 为 `3,652,332 B`；8 项 Python/Slang 回归全部通过（565 条单次断点射线最大透过率偏差 `0.00000000`，稀疏场 reads `7614 vs 26728`）、`302/302` JUnit（66 组，0 失败 0 跳过）、`46/46` SPIR-V 校验一致且 `ngxshim.dll` SHA-256 匹配（`d0049c1c...`）。
- 测试包 `caustica-0.5-mc26.3-passa-rain-brick4-test-20261129-190838.jar` 已部署（SHA-256 `3dadd2942aeed07c46d9cf92ae55abf506e72c56e9559920636a64338bc1385e`），`caustica-0.5-mc26.3-passa-dda-opt-test-20261129-182946.jar` 已禁用保留；待实机重抓 Nsight GPU Trace 验证效果。

## 26.3 Pass A 增量空气场 DDA、标量断点追踪与寄存器活跃期瘦身 - 2026-11-29

- 复查 `caustica-0.5-mc26.3-singlepass-air-test-20261129-174813.ngfx-gputrace`：`frame.gpu_time_ms` `30.748 ms`（Pass A `world_primary.rgen` 由 `7.743 ms` 降至 `7.039 ms`、样本 `-27.5%`，实机未采样日志 `primary` 在 `4.742–5.451 ms`），Pass A 自身采样仍约 `54.5%` 集中于空气场步进计算（`air_field.slang:127` 动态 `float4` 断点下标 `0.71%`，`:84–89` / `:121–124` 逐格重算交点与坐标约 `3.7%`）。
- 在 `shaders/world/air_field.slang` 中重构 `airFieldOpticalDepthCore` 与 `airMixedSpan`：混合 `8x8x8` 砖块内改用增量 Amanatides-Woo `tMax`/`tDelta1` 步进并仅在进出砖块时通过 `airFieldCellAt` 对齐体素，完全消除每步动态 `float4` 断点索引（改为标量 `nextBpDist` 比较 + `airFieldStoreBp`），跳过 `spanExposure == 0.0` 无效积分，并将 8 角点提取一次移出混合单元 3 点高斯循环。
- 在 `shaders/world/air_volume.slang` 中消除 `fogExposureAddr == 0` 路径及 4 slice 循环内的动态 `float4` 索引并提炼循环外不变量 `shaftScale`；在 `shaders/world/world_primary.rgen.slang` 中推迟 `PathSegment` 返回构造与水体变量计算到 `traceCameraGuide`/`integrateAirVolume` 之后，释放 5 次 `TraceRay` 挂起点期间的冗余寄存器压力。
- `world_near_primary.rgen.spv` 进一步降至 `2,716,736 B`，`world_near_volume_primary.rgen.spv` 降至 `2,717,496 B`，`world_near_ser.rgen.spv` 降至 `2,690,660 B`；8 项 Python/Slang 回归（565 条单次断点射线最大透过率偏差保持 `0.00000000`、reads `8732` vs `30667`）、`302/302` JUnit（66 组）及 `46/46` SPIR-V 校验全部通过。
- 测试包 `caustica-0.5-mc26.3-passa-dda-opt-test-20261129-182946.jar` 已部署（SHA-256 `d1e5c550dd55128ce9a4322e4327a05319fff5307b68aae51eef7dfffcb0adb5`），旧包禁用保留；实机 Nsight GPU Trace 待复测。

## 26.3 空气体积单次遍历多断点合并与 SPIR-V 调用点收敛 - 2026-11-29

- 复查 `26.3-ser-psr-probe-strip-test-20261129-164824.jar.ngfx-gputrace`：`frame.gpu_time_ms` 已降至 `31.135 ms`（`world.rgen` `13.965 ms`，`world_primary.rgen` `7.743 ms`，`DLSS-RR` `8.122 ms`）；Pass A 剩余主热点为 `air_field.slang`（`8.39%`）+ `air_volume.slang`（`0.53%`），源于 `integrateAirVolume` 对同一条主射线从 `t = 0` 重复走 4–5 遍稀疏暴露场。
- 在 `shaders/world/air_field.slang` 中重构共享核心 `airFieldOpticalDepthCore` 并导出 `airFieldOpticalDepthBreakpoints`，在单次稀疏砖块遍历内同步输出 4 个体积光断点光学深度（合并盒外快速返回到循环后统一尾部，避免重复内联介质积分）。
- 在 `shaders/world/air_volume.slang` 中提前评估太阳光线与云影门控，并将 `integrateAirVolume` 收敛为单一 `airSceneOpticalDepthBreakpoints` 调用点（`!fogEnabled && runShafts` 时遍历上限由 `safeDistance` 缩至 `shaftDistance` 即 `<= 96 m`）；`world_near_primary.rgen.spv` 缩至 `2,833,800 B`（上轮 `3,580,628 B`），`world_near_ser.rgen.spv` 缩至 `2,807,548 B`（上轮 `3,555,336 B`）。
- 于 `fog_phase2_test.slang` / `test_fog_phase2.py` 与 `air_volume_test.slang` / `test_air_density.py` 增补单次遍历断点等价性与单调用点门控回归：565 条射线单次遍历与独立多次调用的最大透过率偏差 `0.00000000`，稀疏场总读取数由 `30603` 降至 `8711`；全部 8 项 Python/Slang 回归、`302/302` JUnit（66 组）与 `46/46` SPIR-V 校验通过。
- 测试包 `caustica-0.5-mc26.3-singlepass-air-test-20261129-174813.jar` 已部署（SHA-256 `697e4b673e85ef7bfa217f362a8a3fc8a2dddc1c192d1fa0bbfb53bc197580f2`），旧包禁用保留；实机 Nsight GPU Trace 待复测。

## 26.3 编译期剥离 PSR 与 lighting_probe 并移除 disableSer 开关 - 2026-11-29

- 补查 `mc26.3-airfield-probe-opt-test-20261129-151236.jar.ngfx-gputrace`：`frame.gpu_time_ms` `36.08 ms`，Register allocation stall `31.39%`，`lighting_probe_math:12` 仍占 `2.34%`；确认仅靠运行时早退无法消除寄存器/溢出压力。
- 移除 `RtDeviceBringup` 中的 `-Dcaustica.rt.disableSer` 隐藏开关，保持支持设备默认启用 `SER=EXT`。
- 将 `lighting_probe.slang` 收敛至 `CAUSTICA_LIGHTING_PROBE` 编译宏（默认关闭，可通过 `-PcausticaLightingProbe=true` 开启），默认构建直接编译为空操作。
- 为 `world.rgen.slang`、`world_primary.rgen.slang`、`guides.slang`、`build.gradle`、`RtPipeline` 与 `RtComposite` 拆分 `CAUSTICA_PSR` 编译变体；默认（PSR 开关及调试视图 8/9/10 关闭时）使用精简 SPIR-V（`world_near_ser.rgen.spv` 3,555,336 B vs `world_near_psr_ser.rgen.spv` 7,259,692 B，约 -51.0%），启用 PSR 或视图 8/9/10 时按需切换到 `_psr` 管线。
- 302/302 项 JUnit（66 组）、46/46 份 SPIR-V 及 8 项 Python/Slang 回归（1278 fog puffs、565 fog phase2、1091+16 air density、2048 lighting probe、808 DH protection、16 cutout coverage、22+检查 RR guide math、171 PSR actual）通过；测试包 `caustica-0.5-mc26.3-ser-psr-probe-strip-test-20261129-164824.jar` 已部署（SHA-256 `9a565d869e2060b63c2be0d6386939802e02d11f27efb0dbd6e1886c480535e7`），旧包禁用保留；实机 GPU 帧时待复测。

## 26.3 空气场后续优化与 SER A/B 开关 - 2026-11-29

- 实机两份优化 Trace 显示主射线/Guide pass 从约 `9.34 ms` 降到 `7.19–7.87 ms`，`air_field` 退出热点前列；总帧约 `36.65 → 35.02–35.32 ms`。
- `lightingProbeRegion` 在 probe 标志关闭时立即返回，避免每像素计算区域。
- 新增隐藏 JVM 开关 `-Dcaustica.rt.disableSer=true`，默认仍自动启用 EXT SER；用于对照 `trace_ser` 的运行时开销。
- 321 项 JUnit、Shader 编译与 34/34 SPIR-V 通过。测试包 `caustica-0.5-mc26.3-airfield-probe-opt-test-20261129-151236.jar` 已部署，SHA-256 `d71afe36abfa52b9c78fb45c5454c329584cae1f0eb2a21ad98e8a86d08b5c41`；旧 airfield 包和 PSR p2.1e-7 包均已禁用保留。

## 26.3 空气暴露场遍历优化 - 2026-11-29

- 优化 `air_field.slang` 稀疏砖块遍历：`/8`、`%8` 改为位移/掩码，`cell/size` 改为对齐位运算，预计算 `1/rd`，并缓存同一 brick 的 header。
- 生产 fog 契约全部通过；565 条射线测试的最大 field 读取次数由 `208` 降至 `117`，最大透过率误差保持 `0.00007597`。
- 321 项 JUnit、Shader 编译与 34/34 SPIR-V 通过。测试包 `caustica-0.5-mc26.3-airfield-opt-test-20261129-143737.jar` 已部署，SHA-256 `bd0c11c4b9ca42606fc38ae5adf7386d23ca5c8225b2e8da2e21971cbc2603eb`；旧 `caustica-0.5+mc26.3.jar` 已禁用保留。实机 GPU Trace/FPS 待复测。

- 2026-11-28 记录 e-6-control 帧率恢复与偶发左下角乱码，重进后未复现；无运行时代码改动。

- 2026-11-28 P2.1e-6-control：移除高光分离实验，恢复 e-5 的运行时和 Shader，保留中英文各 16 项通俗说明；验证后部署性能对照包。

- 2026-11-28 记录 P2.1e-6 无画质收益及疑似性能回退，核查 Shader 差异、安装哈希和 RR 分辨率日志；无运行时代码修改。

## 26.3 PSR P2.1e-6 全内反射高光分离 - 2026-11-28

- 新增 TIR 高光所有权独立开关，保留普通虚拟 Guide，恢复首玻璃界面高光信息；中英文 16 项已有悬浮说明改为画面目标和实测结论导向。通过定向编译与回归验证，已部署。

- 2026-11-28 记录 TIR/直视 Guide/DLAA 三组对照及 TIR 高光所有权诊断方向；无运行时代码修改。

- 2026-11-28 补录 P2.1e-5 每帧重置无收益且稳定性恶化的反馈、实际 NGX 重置/遮罩提交日志；无运行时代码修改。

## 26.3 PSR P2.1e-5 RR 时域历史隔离 - 2026-11-28

- 新增独立默认关闭的 RR 每帧历史重置诊断及成功 Evaluate 状态变化日志。原 Shader/Native 不变；Java 与回归验证通过，已部署。

- 2026-11-28 记录关闭 RR 后折射滞后消失及亮边不确定的对照反馈，确认 PSR 调试黑色门控；无运行时代码修改。

- 2026-11-28 补录 P2.1e-4 遮罩覆盖正确但画质无收益的实机反馈及 NGX 初始化核验；无运行时代码修改。

## 26.3 PSR P2.1e-4 局部遮挡遮罩（源码阶段） - 2026-11-28

- 新增窄范围 TIR 前帧失配 R8_UNORM 遮罩、Vulkan 资源与 NGX 兼容调用、独立默认关闭选项和黑白诊断。CPU/Java/Shader 验证通过；MSVC 工具链安装后 Native Release 构建、导出/依赖及实际 DLL 加载通过，完整测试包已部署，实机 RR 待测。

- 2026-11-28 补录 P2.1e-3 实测无明显收益及橙色窄边 RGB 校验，下一阶段转向局部遮挡遮罩；无运行时代码修改。

## 26.3 PSR P2.1e-3 边缘失配回退 - 2026-11-28

- 独立默认关闭的物理首玻璃 Guide 回退，仅用于前帧 TIR/wedge 失配；细分当前/前帧光路、表观位置及投影诊断。PSR 覆盖/原因视图 SDR 绕过曝光和 AgX；辐射、成功路径不变。不接入局部历史遮罩。

- 2026-11-28 记录 P2.1e-2 截图像素与 AgX 诊断色比对，定位窄边投影回退及 TIR 成功区域；无运行时代码修改。

## 26.3 PSR P2.1e-2 非平行折射重投影 - 2026-11-28

- 静态平滑玻璃双非平行界面有界逆向 Snell 求解与当前场景光路验证，改善前帧入射方向计算；独立默认关闭开关、成功/求解/验证失败诊断。深度为近似，保留旧回退与着色。

- 2026-11-28 补录 P2.1e-1 玻璃边缘微亮边及移动折射滞后反馈，复核前帧回退近似与 RR 调试开关；无运行时代码修改。

## 26.3 PSR P2.1e-1 玻璃全内反射 Guide - 2026-11-28

- 独立实验开关：单次静态玻璃内部全反射后的展开平行出口及实体/天空 Guide，累计吸收与 Fresnel，检查两帧平面拓扑，失败保留原 Guide。新增 TIR 成功、未解析和非平行出口诊断；不改变实际着色。

- 2026-11-28 记录 P2.1d 成功场景与残余玻璃边缘亮纹；后续优先非平行界面/TIR，无运行时代码修改。

## 26.3 PSR P2.1d 玻璃后镜面链 - 2026-11-28

- 新增独立默认关闭开关，复用直视平行板探测后延伸纯金属镜面链，先展开镜面再求表观位置，支持天空与有效实体终点；累计 Fresnel/吸收，统一普通/高光 Guide，失败回退，原辐射不变。蓝紫色成功诊断，设置切换重置 RR 历史。

- 2026-11-28 记录 P2.1c-1 实测及安装校验，定位玻璃续段 PSR 覆盖缺口，调整后续实验顺序；无运行时代码修改。

## 26.3 PSR P2.1c-1 玻璃法线隔离 - 2026-11-28

- 新增默认关闭的「玻璃光学法线平滑」，地形玻璃/冰可使用原几何法线一致地生成光路和 Guide，保持颜色/AO/粗糙度/吸收，不增加射线。细分直视和镜中玻璃回退原因，保留原回退算法。有效选项变化重置 RR 历史。

- 2026-11-28 补录染色玻璃 PBR 材质包对照与法线源码分析，调整 P2.1c 排查优先级；无运行时代码修改。

- 2026-11-28 记录 P2.1b 游戏实测与安装哈希核验；染色玻璃回退诊断待细分。本轮无运行时代码修改。

## 26.3 PSR P2.1b 直视玻璃折射 Guide - 2026-11-28

- 新增独立实验开关，复用已有单层静态平行玻璃透射走查，以两帧 VP 恢复有效透视眼并求 Snell 表观位置；天空方向无穷远，保留原反射及着色，异常回退。切换重置 RR 历史；青绿色为成功。

- 2026-11-28 记录 P1.1/P2.1a 性能对照，未复现明显回退；暂缓 Shader 变体拆分，恢复玻璃 Guide 优化计划。无运行时代码修改。

- 2026-11-28 P2.1a 实测记录及静态性能排查：记录染色玻璃残余模糊与关闭开关未恢复 FPS；优先同设置旧包对照，暂缓水面。本次无运行时代码修改。

## 26.3 PSR P2.1a 镜中玻璃主导光路 - 2026-11-28

- 独立默认关闭开关，镜面链后玻璃使用稳定主导 Fresnel 分支：强反射一条 Guide 探测、单层平行板透射两条；累计透射衰减并以 Snell 方程求两帧表观深度，天空仍无穷远。恢复原始着色 Payload，混合/复杂光路回退。青绿/浅粉紫成功诊断，设置切换重置 RR 历史。

- 2026-11-28 实验复盘：记录 P1.1 自发光收益、深镜面反弹截断现象及 P0.5 后镂空问题消失；暂停 P0.4b 后续研究。本次无运行时代码修改。

## 26.3 PSR P1.1 镜面链设置与自发光终点 - 2026-11-28

- 多级 PSR 独立开关及 1–8 级滑块（默认 4）；关闭保留单级，实际受反弹预算约束。自发光终点 PSR 独立实验开关（默认关），有效不透明非 delta 终点使用虚像 Guide，发光强度仍由原着色器处理；新增黄金色诊断，变更有效选项重置 RR 历史。

## 26.3 PSR P1 多级镜面反射 - 2026-11-28

- 在实际 Pass B 路径累积最多四级纯金属 delta 反射的虚像变换、Fresnel 乘积与前帧平移；支持普通、薄片 SSS 及天空终点。确定性前缀暂缓轮盘赌以避免随机 Guide 回退，保持最大反弹预算；非解析链仍回退。新增多级实体终点紫罗兰诊断。

## 26.3 PSR P0.5 反射天空终点 - 2026-11-28

- 实际镜面反射 miss 使用无限远方向、reversed-Z 远深度及天空常量 Guide，反照率乘镜面 Fresnel；两个运动向量不含平移，非法投影保留回退。浅蓝表示天空 PSR 成功；新增持续实验记录。

## 26.3 P0.4b 镂空覆盖率过滤（实验） - 2026-11-27

- 新增默认关闭的「镂空覆盖率过滤」与已有 OMM 的重启设置；仅 RR 且 OMM 实际禁用时设置 flags bit1，切换重置 RR 历史。四点分层二值覆盖率采样限制有效 sprite 与最大 8 texel 足迹，保留近距、阴影、实体、透明路径及 OMM 原始判定。增加 CPU 覆盖率回归；未改用低 Mip alpha，避免未知覆盖率策略导致植物消失。

## 26.3 PSR P0.4a 薄片 SSS 支持 - 2026-11-27

- 允许有效不透明、非 delta、非发光薄片 SSS 终点使用真实反射虚像 Guide；SSS 强度不重复乘进反照率，保留现有背光着色。PSR 命中遮罩仍为白色，回退原因视图新增黄绿色表示 SSS 成功，橙色主要表示发光回退。透明、连续 delta、异常数据继续回退。Alpha Test 与 mip 覆盖率策略暂不修改。

## 26.3 PSR P0.3 实际光路一致性 - 2026-11-27

- PSR Guide 改由实际着色路径第一次确定性纯金属镜面反射命中写入；Pass A 始终保留原有物理回退，Pass B 仅在有效终点统一覆盖六个 Guide。调试视图使用同一镜面反弹逻辑，其他样本及透射分支不覆盖；不修改光照估计、队列 ABI 或正常渲染射线数量。新增实际写入及回退 CPU 回归。

- 2026-11-27 新增 scripts/deploy_test_mod.py，按指定 26.3 实例部署验证通过的 Caustica 测试 JAR，按 Fabric ID 识别旧包、保留禁用备份并校验哈希；不涉及渲染功能更新。

## 26.3 PSR P0.1/P0.2 稳定性诊断 - 2026-11-27

- 新增「PSR 回退原因」调试视图（9）：绿=应用，黄=镜面非 delta，蓝=天空，紫=非不透明终点，青=连续 delta，橙=终点发光/SSS，红=无效几何/投影，灰=其余前置条件，深灰=非纯金属，黑=未参与。放宽非 delta 不透明终点材质；对齐反射探测起点、tmin 和累计 ray cone。保留旧遮罩和开关，仍未共享实际着色命中。

## 26.3 镜面 PSR P0（实验） - 2026-11-27

- 增加默认关闭的「镜面 PSR」及「PSR 命中遮罩」。仅单次纯金属 delta 镜面命中非发光粗糙非金属表面时展开虚像深度、法线、运动和反照率；保留辐射积分、路径预算与原有回退。切换重置 RR 历史，避免与共用物理 Guide 的 FG、DH、景深、动态模糊冲突。
- 定向验证 4 个主射线变体，保留其余 30 个已校验的基线 Shader。测试材质包使用 Minecraft 26.3 资源格式 97.1；铁块为理想镜面，石头、砖与混凝土为粗糙非金属。测试 JAR 已通过包内 Shader、配置类和中英文资源校验。实机效果待验证。

## 26.3 RR 反射 Guide 修正 - 2026-11-27

- 修正反射探测命中坐标、前后帧虚像投影与无限远天空的运动矢量，保留水波上一帧法线及实体位移。增加 RG16F 有效性检查及生产 Slang 数值回归；适配现有 DH Guide 测试签名。未调整 DLSS 模型、FG 或追踪预算。

## 26.3 补帧呈现成本复查 - 2026-11-27

- 对齐 26.2 与 26.3 的地图区块和光效设置。用同进程对照量出 26.3 额外交换链呈现、正常插帧及等待范围各自对真实帧率的影响。[实测记录](performance/2026-11-26-port-and-fg-cost.md)

## 26.3 动态模糊 - 2026-11-26

- 在「光线追踪 → 镜头效果与缩放」加入动态模糊开关和 0–200% 强度。默认关闭，启用后强度即时生效。
- 显示阶段使用已有的屏幕运动矢量，限制快速转头的采样范围并按深度减轻轮廓串色。HUD 在这之后合成。实机验证近景、关闭和 0% 的参考、100% 和 200% 的转头，以及分别搭配补帧和景深。

## 26.3 大窗口帧率复查 - 2026-11-26

- 用用户存档副本开展 RIS 新旧 Shader 配对，复核大窗口、补帧与场景开销。对齐 26.2 历史日志的实际光效状态。[对照记录](performance/2026-11-26-oshacra-fps-recheck.md)

## 26.3 同帧局部光计算复用 - 2026-11-25

- RIS 复用入选候选的未遮挡贡献，沿用实时遮挡射线。RTX 4060 的灯房和俯视森林各省约 0.28 ms 的间接阶段 GPU 时间。[对照记录](performance/2026-11-25-orion-upstream-ris.md)

## 26.3 辐亮度缓存原型 - 2026-11-25

- 在隔离客户端验证了稀疏训练、64 位缓冲区原子合并及近景漫反射查询。记录室内、森林与灯具变更的配对耗时和亮度。[实测记录](performance/2026-11-24-sharc-primary-sources.md#2026-11-25-独立缓存原型)

## 26.3 SHaRC 性能研究 - 2026-11-24

- 核对缓存接入、显存与分发条件。RTX 4060 的同进程终止对照量到了森林与测试房间接光照的可替代耗时，并复查了森林亮度波动。[研究记录](performance/2026-11-24-sharc-primary-sources.md)

## 26.3 DH 树木生成复测 - 2026-11-24

- 在用户存档副本确认已显示的粗略地表会继续生成树木。记录 256 区块距离下的两种生成计划对照及原配置的补齐进度。
- 增加 26.2、26.3 同种子空缓存对照。将 26.3 测试实例切到 CHUNKS_ONLY + FEATURES，新远景首次生成就包含地物。现有 Caustica 运行包通过 256 区块复验。

## 26.3 补帧呈现模式 - 2026-11-24

- 补帧生效时选择 FIFO 交换链呈现。游戏内切换触发必要的交换链重建，关闭补帧后恢复按垂直同步选项选择呈现模式。

## 26.3 DH 相机同步 - 2026-11-23

- DH 捕获使用当前光追相机的视图旋转，修复左右远景截断及望远镜内缺远景。实机验证普通视角、转向、缩窄视角、望远镜和普通 DH。

## 26.3 间接雾团采样质量 - 2026-11-23

- 在视频设置的「雾气与体积光」中加入独立的间接雾团质量，高质量使用四点，性能档对普通漫反射使用两点。选项可保存至 TOML，切换即时生效。300 项 JUnit、两档各 1278 项雾积分和 34 份包内 Shader 核验通过。[实机记录](performance/2026-11-23-indirect-optimization.md#质量设置与底层对照)

## 26.3 性能研究 - 2026-11-23

- 完成间接阶段的反弹、RIS 与雾气分项对照。两点雾团求积通过 1278 项数值案例并取得同进程实机收益，等价算术整理和全露天遍历快路径的实机收益较小。原型用于隔离测试。[实验记录](performance/2026-11-23-indirect-optimization.md)

## 26.3 性能 - 2026-11-22

- 第一遍相机射线统一使用 guide miss，天空辐射由第二遍着色。同进程配对验证了近景和普通 DH 的平视收益，并复测俯视及远景光追。[实测记录](performance/2026-11-22-orion-native-architecture.md)

## 0.5+mc26.3 - 2026-11-22

- 迁移到 Minecraft 26.3、Fabric Loader 0.19.5、Fabric API 0.161.0+26.3 与 Gradle 9.6.0。适配 RenderPearl Vulkan 设备、命令提交、世界和手部渲染、界面合成及 SDL 输入。
- 保留 DLSS 光线重建、补帧、Reflex 和 HDR。远景适配 Distant Horizons 3.3.2（26.3，API 7.2），迁移原生地形捕获、MRT 与远景几何桥接。

## 排查（补帧呈现时序诊断） - 2026-11-22

- 增加默认关闭的 JFR 呈现事件，按应用帧关联真实帧与生成帧的 Vulkan 调用。为同一次 PresentMon 采样保留进程级纳秒时间戳。[诊断记录](compatibility/2026-11-22-fg-present-trace/README.md)
- 实机配对 711 组，确认同组呈现调用在应用侧接连发生，长短间隔在系统提交和显示阶段出现。[实机配对](compatibility/2026-11-22-fg-present-trace/README.md#1700-同进程实机)

## 实机对照（补帧显示间隔） - 2026-11-22

- 用同进程 QPC 对齐 PresentMon 数据和前台采样，确认开启补帧时的显示频率增益和长短间隔，以及关闭后的主观变化。[实机结果](compatibility/2026-11-22-fg-display-ab/README.md)

## 排查（发光方块候选预采样） - 2026-11-22

- 在 RTX 4060 上保持 12 个候选和原混合概率，实测 64、256 项池的候选耗时、建表与局部照度波动。当前小池的稳定性与大池的吞吐量都有实测限制。[验证记录](performance/2026-11-22-ris-presampling.md)

## 排查（Caustica 与 RTX Remix 框架） - 2026-11-22

- 对照已安装的 NVIDIA Java Mod 和公开接入源码，核对次级光照工作、呈现所有权、显存分配和 DH 原生几何的实测依据。[研究记录](performance/2026-11-22-caustica-rtx-remix-framework.md)

## 实机试验（DH 顶点传值精简） - 2026-11-22

- 接入普通与 MRT 不透明 Shader 变体，同进程按实际变体计时。High 的实机对照未复现离屏收益。f1ffd 默认使用原始 Shader，保留可选对照模式。[实测结果](compatibility/2026-11-22-dh-opaque-packing/README.md)

## 排查（DH 原生不透明地形 GPU 对照） - 2026-11-22

- 以固定几何测量顶点输出、光照采样位置、图集路径和渲染面积。保留全尺寸及贴图的顶点输出精简在两种绘制顺序均节省约 2.2 ms，合成场景像素一致。[对照结果](performance/2026-11-22-dh-opaque-gpu-study.md)

## 排查（IterationRP 与原生 DH 路径） - 2026-11-21

- 比较两套已安装的 DH 档位、IterationRP 实际 FSR2 设置及原生 OPAQUE 成本，离线验证可将每顶点光照图采样后移到片元阶段。[研究记录](performance/2026-11-21-iterationrp-dh-comparison.md)

## 排查（DH 质量与原生几何） - 2026-11-21

- 以已安装的 DH 枚举和只读缓存拆分横向、纵向质量成本，核对 16 位索引的批次下界并离线验证整段背面裁剪。[研究记录](performance/2026-11-21-dh-native-geometry-study.md)

## 开发中（普通 DH 开销与质量预设） - 2026-11-21

- 单开普通 DH 时使用纯近景光追，原生远景维持选定尺寸。新增原生地形、SSAO、透明地形和快照的采样计时。
- 在 DH 的渲染读取点抑制捕获抗锯齿，修复预设回跳。普通 DH 纳入现有 Reflex 长等待保护。f85d8 的 295 项 JUnit 和整包核验通过，实机验证 High 生效并能切回 Medium。[对照结果](compatibility/2026-11-21-dh-native-preset/README.md)

## 开发中（关闭 DH 时的纯近景 Shader） - 2026-11-21

- 关闭普通 DH 或未装 DH 时，世界主光线和间接光照共用纯近景 Shader 变体。保留通用、体积云和无 SER 驱动的对应模块。首次需要某套管线才创建，随后复用其 SBT。
- 普通和体积云的日月图集修正至绑定 10。添加包内 SPIR-V 绑定与远景资源裁剪回归。[测试包与对照方法](performance/2026-11-21-version-performance-regression/near-only.md)
- b7325 实机同包对照中，纯近景约增加 25.6% 真实 FPS。两组均关闭 DH，固定镜头、分辨率和 DLSS 档位。临时对照参数已恢复。[实机数据](performance/2026-11-21-version-performance-regression/near-only-runtime.json)

## 排查（关闭 DH 的管线开销） - 2026-11-21

- 匹配三版包内世界 Shader 的历史，取得 RTX 4060 驱动栈查询结果。登记 WG-133 天空贴图绑定冲突，离线验证绑定修正。[研究记录](performance/2026-11-21-version-performance-regression/compiler-study.md)

## 实机对照（三版本性能回退） - 2026-11-21

- 同一实例的原始 0.1.1、接入 DH 前的 0.5 和当前 a7bd7 中位数分别为 62.8、49.5、38.1 真实 FPS。对照包已禁用保留，恢复 a7bd7。[帧率与离线 Shader 检查](performance/2026-11-21-version-performance-regression/README.md)

## 实机对照（Minecraft 后台线程数） - 2026-11-21

- 使用同一 a7bd7 包比较默认线程数与 8 线程。在测试路线未观察到值得启用 8 线程上限的稳定收益，临时参数和逐帧采样已恢复。[对照数据](performance/2026-11-21-worker-cap-ab/README.md)

## 实机反馈（撤回补帧调度试验） - 2026-11-21

- 56dd6 实机激活后用户反馈明显卡顿。已恢复 a7bd7，用户复测确认顿挫减轻，分支运行源码与该包对应提交一致。DH 低分辨率开关默认关闭且实机往返验收通过。[回退记录](compatibility/2026-11-21-dh-resolution-option/README.md#帧呈现)

## 开发中（Vulkan 补帧呈现节奏） - 2026-11-21

- 在具备相对显示时间的 Vulkan FIFO 交换链上，按真实帧间隔安排同组生成帧与真实帧。保留 Reflex 的标记和现有 GPU 提交。
- 56dd6 使用交换链本地时钟，实机确认已启用调度。293 项 JUnit 和 28 份 SPIR-V 通过。该版本之后已回退。[显示间隔基线与实机触发](compatibility/2026-11-21-dh-resolution-option/README.md#帧呈现)

## 开发中（可选 DH 低分辨率） - 2026-11-21

- 「DH 低分辨率渲染」默认关闭，DH 采用输出尺寸。选择开启时沿用内部尺寸捕获，模式变化会重置时序历史。
- a7bd7 已在测试实例启用。290 项 JUnit 和 28 份 SPIR-V 通过，保留上一包 afaf4。[本轮验证](compatibility/2026-11-21-dh-resolution-option/README.md)

## 开发中（DH 内部渲染分辨率） - 2026-11-20

- Caustica 捕获 DH 时将原生地形与其后处理目标对齐至光追内部尺寸。合成沿用逐像素源深度验证，容差随源 texel 输出大小调整。
- 新增云环境和 DH 合成的 GPU 计时标记以及捕获命令记录的 CPU 计时标记。afaf4 已启用，290 项 JUnit、28 份 SPIR-V 和整包核验通过。实机确认 DH 尺寸正确，帧率仍低。[实录](compatibility/2026-11-20-dh-native-resolution/README.md)

## 开发中（DH 几何限额与帧等待） - 2026-11-20

- 远景光追三角形和 GPU 预算分别调为 524,288 和 192 MiB。原生相机表面和列数据继续提供远景深度、材质及遮挡。
- 前台 DH 游戏中，未限帧的 Reflex 持续长等待会退回普通提交，保护覆盖换交换链。3d39a 已启用，de805 已保留。290 项 JUnit、28 份 SPIR-V 和整包核验通过。[记录](compatibility/2026-11-20-dh-pacing-budget/README.md)

## 开发中（DH 原生光照图着色） - 2026-11-20

- 原生远景不透明漫反射面在直射阴影之后使用 DH 的天空光和方块光。有效原生相机表面只与近景进行深度竞争。
- de805 已启用、cb390 已禁用保留。287 项 JUnit、14 组射线掩码、11 项光照控制、28 份 SPIR-V 和整包核验通过。[本轮验证](compatibility/2026-11-20-dh-native-lightmap/README.md)

## 开发中（DH 间接光照开销） - 2026-11-20

- 普通与 SER 光追都将空气中的漫反射续射限制到近景，镜面光学和直射阴影继续查 DH。关闭时归还远景帧的列数据、覆盖表和属性表。
- cb390 已启用，235b6 已禁用并留存。287 项 JUnit、13 组射线掩码控制、28 份 SPIR-V 和整包核验通过，实机帧率待复测。[证据](compatibility/2026-11-20-dh-ray-budget/README.md)

## 开发中（分辨率切换恢复与显存优化） - 2026-11-19

- bf70b 实测缩窗恢复补帧，多次显存不足后原生创建补帧崩溃。235b6 改为每次启动最多一次恢复尝试，前提是显示像素至少减半。已启用修正版，287 项 JUnit、28 份 SPIR-V 和整包核验通过。[复测记录](compatibility/2026-11-19-rt-resize-recovery/README.md#实机复测)
- 处理补帧初始化显存不足后持续停用。输出缩小后可重新创建补帧，调整尺寸时回收旧补帧图像。
- 景深和 HDR 关闭时使用 1×1 描述符占位图像，颜色映射跳过未启用的景深深度读写。287 项 JUnit、28 份 SPIR-V 和整包核验通过，bf70b 已启用。[本轮记录](compatibility/2026-11-19-rt-resize-recovery/README.md)

## 开发中（DH 倒影精细列补采） - 2026-11-19

- 完整 DH 主表面工作时，在普通网格请求之后，用空闲上传队列补采可见精细地块的列材质。每 250 毫秒最多检查一次，补采保存与当前原生网格同一代的数据。
- 8388 的有限范围回放补到 173 个底面，285 项 JUnit、提供器测试、28 份 SPIR-V 和整包核验通过。97499 已本地启用，3c8e1 已禁用保留。[本轮记录](compatibility/2026-11-19-dh-reflection-column-capture/README.md)

## 实机反馈（DH 网格发布与远处倒影） - 2026-11-18

- 3c8e1 环带跳变减少，用户反馈可游玩。采集仍存在的倒影缺底面，并记录远景光追开关对新建柱体的影响。[实机记录](compatibility/2026-11-18-dh-reflection-undersides/README.md)

## 开发中（DH 网格发布连续性） - 2026-11-18

- 相机在同一 DH 区域内且 X、Z 各移动少于 32 格时，优先保留上一帧仍就绪且符合当前权属的网格。跨区、达到移动阈值或分配出现压力时按当前目标更新发布。
- 真实目录回放的退场总数由 12 降至 3。284 项 JUnit、28 份 SPIR-V 和整包核验通过。已启用 3c8e1 并保留 df1b3，实机观感待验证。[回放与部署](compatibility/2026-11-18-dh-coverage-residency/README.md)

## 实机反馈（DH 网格交接） - 2026-11-18

- 同范围交接候选移动复测仍有跳变。记录已就绪网格退场、相机和目录输入隔离，以及高空广角裁片范围。[实机记录](compatibility/2026-11-18-dh-region-handoff/README.md#移动复测)

## 开发中（DH 同一区域网格交接） - 2026-11-18

- 原生主表面完整时，同一空间范围的新网格未就绪前，可暂留符合条件的旧网格供反射、阴影和折射续射使用。空间范围、近景权属、原发布预算与实际图形引用参与交接。
- 281项JUnit、8组掩码控制、28份着色器和整包验证通过。已启用df1b3并保留2c24e，环带移动仍待实机对照。[验证记录](compatibility/2026-11-18-dh-region-handoff/README.md)

## 调研（Radiance 的 DH 几何交接） - 2026-11-17

- 核对 DH 启用节点、MCVR 完整发布、近景列所有权和离屏反射的源码路径，与现有环带取证及预算对照。[调研记录](compatibility/2026-11-17-radiance-dh-design/README.md)

## 实机反馈（DH 环带连续性） - 2026-11-17

- 记录2c24e仍有原版加载距离外的局部光照与倒影快速切换。两帧已采到真实列反射。固定现有几何和预算的可见性标记替换回放保持了原发布集。[本轮证据](compatibility/2026-11-17-dh-ring-continuity/README.md)
- 登记关闭DH后残块WG-128、缩小窗口后低帧恢复滞后WG-113、关闭DH后的适配前性能差距WG-129。

## 开发中（DH 水面列反射） - 2026-11-17

- DH 列保存可验证的实际反射材质。水面续射落空时由共享列追踪选最近的可用物理面，供反射运动导向和光照使用。
- 278项JUnit、30组反射、5组真实DH数据点材质、4009组既有列阴影控制及28份SPIR-V通过。已启用2c24e并保留c2a60，观感和帧率待游戏内验收。[本轮核验](compatibility/2026-11-17-dh-column-reflection/README.md)

## 实机诊断（DH 反射首命中） - 2026-11-16

- c2a60 已采破碎与完整倒影。坏帧仅有屏内反射与落空，完整帧恢复三角形底面。
- 用同帧射线、已发布页范围和 DH 存档数据回放现行列追踪，坏帧恢复 3767 条几何交点。材质与运行时接入待实现。[实录](compatibility/2026-11-16-dh-water-ray-probe/README.md#实机首命中)

## 开发中（DH 水面反射与折射命中诊断） - 2026-11-16

- 为显式触发的采样帧记录分支的实际第一命中类型、起点、方向、距离、法线和首样本亮度。复用光追队列已读取的48字节记录。
- 5d910实机仍复现，两个采样状态均包含同一岸坡网格。c2a60诊断包已启用，276项JUnit、28份SPIR-V及整包核验通过。环带渲染问题仍待实机取证。

## 开发中（DH 近环带倒影覆盖） - 2026-11-16

- 原生主表面完整时，用至多三分之一现有预算优先选取可见网格，其余按距离选取。真实岸坡两帧均可入选，回放中被换出的网格没有命中这两帧已采到的主表面直射遮挡。
- 276项JUnit、28份SPIR-V及整包核验通过。已启用5d910并禁用保留5f827。 近环带实机倒影与光照待复测。

## 开发中（DH树冠遮挡和移动稳定性） - 2026-11-15

- DH列遮挡保留最高实体段，小幅移动时稳定次级光线用网格的排序和保留范围。三角形与列遮挡预算维持现有限额。
- 275项JUnit、28份SPIR-V与整包核验通过。已启用5f827并禁用保留f3022，沙坡和树冠观感待实机复测。
- 海藻薄片记录到相邻像素混用直视回退和折射位置。倒影底面与薄片问题留在WG-127。

## 开发中（DH远处水面反射和折射） - 2026-11-15

- 原生水面后续射线未命中旧种子时，在其实际屏内投影搜索不透明候选，逐一验证原生面和归属。反射和透射导向共用命中逻辑。
- 同位置静水对照、反射岸坡回放和水下平面折射试算已归档。273项JUnit、238组测试、28份SPIR-V及整包核验通过。已启用f3022，23097禁用保留。实机仍报告倒影底面缺失和藻顶薄片。

## 开发中（DH水底折射漏底） - 2026-11-15

- DH水面第一次透射未命中时，只有同帧可验证不透明水底才启用直视回退。普通导向和排队光照使用相同方向，水面原有反射与水体吸收仍生效。
- 273项JUnit及28份SPIR-V核验通过，23097已启用，1e879禁用保留。用户反馈黑块减轻，85423透射样本全部命中。残留暗纹及远处海藻破碎仍在排查。

## 开发中（DH水藻与水体材质） - 2026-11-15

- DH不透明的水标签按普通实面接入Caustica着色。原生深度附件及光追网格共享水面位移和材质判定，保留透明水面的折射与色值。
- 273项JUnit、28份SPIR-V和完整包核验通过。1e879已启用，508d9旧包保留。用户确认水藻黑柱和透明描边消失，17749验证首层海面仍保留透明材质。新发现的水下细黑条和暗块另记WG-127。

## 未发布（体积云水平条带） - 2026-10-28

- 实机追加：用户认可当前云效果并授权提交；未新增FPS收益结论。

- 修正体积云共享水平采样高度及长区间单点衰减偏差；原创去相关、双密度积分与实际贡献点照明，平面云保留。构建和部署成功：`caustica-0.5-cloud-stratified-quadrature-test.jar`；完整图像回归通过，实际RR和GPU成本待验收，见[记录](weather/cloud-banding-2026-10-28.md)。

## 未发布（可选体积云） - 2026-10-27

- 云形追加：加厚体积云，云底/云顶及局部厚度随位置变化，调整遮光塑形，采样预算不变。构建和部署成功：`caustica-0.5-cloud-depth-variation-test.jar`；画面与性能待实机验收，见[记录](weather/cloud-relief-2026-10-27.md)。

- 新增“云模式：平面云（低消耗）／体积云”，默认保留平面云；覆盖、浓度、层数和速度继续可调。
- 原创三维密度、自遮挡与天气塑形；普通反射/GI复用方向缓存，有限/穿层射线低预算兜底，模式切换不重载材质或区块。最终包校验/部署与实机验收待完成，详见[实现记录](weather/volumetric-clouds-2026-10-27.md)。
- 交付追加：构建和部署成功：`caustica-0.5-volumetric-clouds-test.jar`；默认平面云，原水体包保留，实际画面与性能待验收。

## 未发布（手持光追恢复与UI缩放保护） - 2026-10-24

- 恢复历史已验收的第一人称光追捕获、发光材质/双手隔离及太阳BRDF数值边界修正，保留当前雾气、夕阳、雨和闪电。
- UI目标创建或缩放后重新清空，避免同帧新图像继承旧目标清空状态。
- 构建和部署成功：`caustica-0.5-hand-rt-restore-test.jar`；手持及原小窗口错乱待实机复测，未宣称窗口最终根因已解决。

## 未发布（流动雾团、局部抑雾与夕阳红晕） - 2026-10-24

- 低空层加入可调浓淡、尺度和速度的世界锚定雾团；附近封闭房间抑雾，窗外保留雾，门窗变化后台更新。
- 局部场按连通空气生成连续角点，隔离玻璃/墙两侧；静止复用缓存，保留四次RT遮挡预算。
- 增加夕阳红晕强度设置，增强落日方向近地平线红橙色并保持大气亮度。
- 构建和部署成功：`caustica-0.5-fog-patches-shelter-sunset-test.jar`；观感、运动稳定性与FPS待实机确认。

## 未发布（第一批分层雾） - 2026-10-24

- 远雾与可开关低空层共用解析光学厚度，雾强度/基础浓度同步影响光柱；增加基准能见度及雾层高度/厚度控制。
- 清晨、傍晚、夜间独立设置；雨雾按游戏时间平滑增强和消退，保持最多四次方向光遮挡查询。
- 构建和部署成功：`caustica-0.5-layered-fog-test.jar`；实际雾感、运动稳定性和FPS待验收。

## 研究记录（雾气系统） - 2026-10-24

- 补齐当前雾与ITRP源码对照，区分默认分层/受光设计与可选噪声；记录浓度联动遗漏和分阶段改进建议。
- 仅更新研究与跟踪文档，渲染实现及部署包保持当前状态。详见 [雾气改进建议](research/fog-improvement-options-2026-10-23.md)。

## 未发布（双倍雷暴雨与闪电材质） - 2026-10-23

- 完整雷暴雨丝由额外50%提升到额外100%，普通雨约两倍；原雨群与雪保留。
- 为原版无贴图闪电增加专用顶点色自发光路径，绕过错误图集采样；保留运动数据，提交标记在正常/异常结束后恢复，闪电不遮挡阴影射线。
- 构建和部署成功：`caustica-0.5-storm-lightning-test.jar`；闪电本体颜色、亮度及暴雨性能待实机验收。

## 未发布（雷暴雨量与湿地边界） - 2026-10-23

- 雷暴额外雨群淡入，完整雷暴约多50%雨丝；普通雨、雪和原有雨滴轨迹保留。
- 露天地面优先判湿，消除屋檐/一格高差邻格平均形成的干边；按实际挡雨高度判断，湿地在可通行遮挡边缘内渐退一格，墙、门、玻璃和封闭转角阻断横向延伸。
- 构建和部署成功：`caustica-0.5-storm-wet-shelter-test.jar`；原场景观感、封闭建筑边界及性能待实机验收。

## 未发布（连续雨环与透明雨） - 2026-10-22

- 雨环出生随机覆盖完整周期，消除全区域批次空档；保留已有密度、传播速度及坡度上限。
- 参考ITRP的薄雨混合与环境色设计，独立实现相机前方雨层：保留至少85%背景，颜色随天空/日月照明变化，RR深度和法线仍取背景。
- 雨层只收集背景表面之前的雨，不增加图像或Payload ABI；仍与背景一起经RR，增加一次受限追踪，观感与实际开销待验收。
- 构建和部署成功：`caustica-0.5-continuous-transparent-rain-test.jar`。

## 未发布（雨环与夜间观感） - 2026-10-22

- 雨丝落速由8–10提高至8.8–11格/秒，保留现有数量和匹配的前后帧位移。
- 地面/水面共用雨环的事件密度约提高95%、传播速度约提高31%；水面雨环梯度增强35%，沿用露天裁剪和历史相位，不改普通水波、折射或焦散。
- 月光及夜空环境能量降低35%；仅有天空光的维度在夜晚平滑降低自动曝光上限最多0.5EV，保留白天、手动曝光及用户配置。
- 构建和部署成功：`caustica-0.5-rain-ripples-night-test.jar`。ITRP源码对照已记录；雨丝透明合成另列后续，实机观感与性能待验收。

## 未发布（三维雨丝提速与加密） - 2026-10-21

- 基于用户指定的 `d4d7b6c` 开发，恢复独立三维雨丝、已有远雨和冲击涟漪。
- 雨丝落速由7–10调为8–10格/秒，空间间隔由2.5缩至1.875格，数量增加约33%；同步使用现有逐顶点历史位移。
- 构建和部署成功：`caustica-0.5-rain-streak-speed-density-test.jar`；实机观感与性能待验收。

## 未发布（恢复真实 FG 与 guide 抖动输入） - 2026-10-02

- 实机验收：用户于 2026-10-02 确认修复有效，FG 屏闪 WG-072 标记已解决。
- 用户反馈同图诊断不闪且没有流畅度提升，这是两个显示槽使用同一真实帧的预期结果；本次关闭诊断标记，恢复显示 NGX 生成的插值图。
- 修正 FG 遗漏采样抖动输入：将当帧深度/运动 guide 的采样位移按 render 尺寸转成 clip-space offset，单独传入原生 SDK。无 RR/debug 帧清零；已有相机修复、RR jitter、运动缩放和呈现模式保留。
- 新增原生 jitter setter，保留旧 evaluate ABI，重建并打包 ngxshim.dll；旧 shim 缺少接口时明确提示重建并关闭 FG，不影响 RR。
- 83 项 Java 测试、原生 FFM 参数检查及完整构建通过；核对真实插值标记、原生库/类和全部 22 个 Shader，已部署 caustica-0.5-fg-guide-jitter-test.jar，旧同图诊断包禁用保留。完整 SHA-256 见 PROJECT，用户已确认本次修复。

## 未发布（FG 屏闪对照诊断） - 2026-10-02

- 验证与部署：82 项 Java 测试及完整构建通过，核对诊断标记和当前呈现类/原生库/22 个 Shader，已部署 fg-identical-frame-test.jar，旧启用 0.1.3 禁用保留，SHA-256 见 PROJECT；不同底座的复现情况尚待确认。

- 添加构建参数 fgDuplicatePresent（默认 false），诊断包生成槽显示当前真实帧副本；NGX 计算和双帧呈现保持执行，保留相机修复、RR/FG jitter 与原呈现模式。
- 诊断源选择覆盖生成图、同图副本及缺少插值时回退，并正确使用所选源尺寸；包内诊断标记和启动日志明确说明模式。此包暂不提供实际插帧流畅度，只用于分离生成图像与呈现节奏。
- 源码和 SDK 审计发现等间隔呈现集成缺口，但当前静止/SDR/窗口弱屏闪的根因仍待实测；不将改呈现模式或再次改 jitter 当作已确认修复。

## 未发布（远雨与冲击涟漪） - 2026-10-02

- 验证与部署：79 项 Java 测试、生产 Slang 雨环数值检查、全 Shader/SPIR-V 验证及完整构建通过；已核对新雨区和流体采集类、原生库、资源与 22 个 Shader，部署 rain-distance-ripple-test.jar，旧包禁用保留，完整 SHA-256 见 PROJECT。依赖沿用缓存离线构建，未升级。

- 光追雨区独立扩展至 48 格，保持原版雪范围；仅处理已加载区块及原版降雨类型/屋顶高度。近雨密度提升约 20%，远圈稳定降采样与淡出，补偿亚像素宽度和前帧宽度，保留中灰颜色及风向。
- 积水与真实水面的雨环采用随机落点、向外传播、平滑出生/消散、相邻格累计及远景低通；复用 CPU 天际暴露，屋檐内/停雨时不生成冲击，无新增 GPU 天空射线。
- 水面及积水反射的当前/上一帧雨环相位保持一致，降雨法线使用 payload 空闲字节，不改变 ABI 尺寸；原有折射低通与焦散波谱保持不变。
- 数值雨区样本共 9142 根雨丝，2032 根超过 30 m（视锥剔除前）；生产 Slang 雨环 65536 样本的格边法线跳变 0.004214→0.000094，最大坡度 0.085，干天/遮挡/前帧法线/重基准检查通过。实际观感与帧时待验收。

## 未发布（雨覆盖与外观） - 2026-09-30

- 修正固定交叉雨片导致的顶视条带与顺风方向空缺，改为三维短雨丝；端视会缩成小雨点，不再依赖与视线可能平行的整片载体。
- 按用户确认调为中灰略淡；主风向叠加世界列局部差异和缓慢摆动，采用原创软边轮廓，自行实现，未挪用 ITRP 代码。
- 前后帧逐顶点补偿下落、风摆、相机移动及雨丝朝向变化；完整雨丝足迹按实际网格降雨高度排除屋檐和非雨区域。雪、积水、水花行为保留。
- 几何检查覆盖 36 个世界/相机/时间组合，中央四象限雨滴数最低 11；生产 Slang 遮罩 1048576 样本有限/重复/周期一致，最大有效核宽约 8.2 mm；74 项 Java 测试、全 Shader/SPIR-V 验证及完整构建通过，已核验全部天气类/资源与 22 个 Shader 并部署 rain-volume-test.jar，旧包禁用保留。较旧雨片增加几何成本，自动检查不替代实机观感与帧时验收。

## 未发布（雨丝稳定性） - 2026-09-30

- 雨由逐帧随机半透明命中改为稳定纹理 cutout；支持平面宽度缩小 25%，纵向 UV 密度由 0.45 降至 0.26，使雨丝约长 73%，提高有效轮廓覆盖与受光灰色。
- 修正下落方向，世界空间按列固定相位和 7–10 m/s 速度，新增顺风倾斜及对应 XYZ 纹理特征运动；雨帧也上传位移，雪与水花路径不改。
- 验证与部署：75 项 Java 测试、全 Shader 编译/SPIR-V 验证、完整构建通过；核对天气类、版本/原生库、中英资源和 22 个打包 Shader，已部署 caustica-0.5-rain-streak-test.jar，旧 0.5 JAR 禁用保留。回归覆盖静止下落、900 组时域样本及相位绕回、世界重基准、首帧与时间异常；实机 DLSS 拖影、静止可见度及帧时待验收。

## 0.5 - 2026-09-30

- 文档补充：README 增加完整英文版并优先展示，保留中文版和语言跳转；两版内容与截图一致。
- 发布验证：71 项 Java 测试、完整构建通过，0.5 JAR 已部署至本地测试实例，旧 Caustica 禁用保留；发布包仅含 Windows x64 原生库，Linux 可使用源码构建。
- 发布许可证：保留 ComfyFluffy 原版权和 LGPL，声明 LIWED 修改日期；源码及 JAR 随附本次使用的 NVIDIA SDK 许可文本。
- 版本升级至 0.5，汇总现有水体、雨雪与湿润地表、云影、雾气、体积光、材质凹凸、景深和镜头控制改进。
- 包含 FG 相机输入修正、视频设置分类及船内部紫块修正；FG 全屏抖动和船紫块均获用户实机确认。
- README 保留原作者声明，面向玩家介绍原 Mod 基础上的新增功能，加入 5 张指定游戏截图；发布附件为源码 ZIP 和 caustica-0.5.jar，README 已获用户确认，开发分支已快进合并 main；v0.5 Release 已发布源码 ZIP、Mod JAR 与 SHA256SUMS.txt，远程附件摘要已核验。

## 未发布（船水面遮罩） - 2026-09-30

- 修正旧版无效的纹理路径过滤：MC 26.2 的船内水面遮罩无 Sampler0，改为在实体捕获前排除 RenderTypes.waterMask()，不改变船体、船桨或乘客渲染。仅写深度的光栅遮罩不再成为紫色可见 RT 几何。
- 验证与部署：实际遮罩提交回归在旧实现失败、修正后通过；71 项 Java 测试与完整构建通过。核对实体捕获类、版本/原生库、中英资源和 22 个打包 Shader，部署 `caustica-0.4.4-boat-water-mask-fix-test.jar`，旧遮罩测试包禁用保留；完整 SHA-256 见 PROJECT，游戏内紫块及船舱漏水待复测。

## 未发布（视频设置分类） - 2026-09-30

- 将光线追踪的 44 个控件划分为 8 个同页分组：渲染与性能、材质与光照、曝光与 HDR、景深与缩放、水体、雾气与体积光、云层与云影、调试。使用原版标题与双列控件，组间独立排布，新增中英文组名；不增加二级设置页，不改变参数及保存逻辑。
- 用户确认上一版 FG 相机输入修正后抖动问题已解决（WG-063）。
- 验证与部署：44 个控件完整性/唯一性及 8 组中英文标题检查、70 项现有 Java 测试、完整构建通过；核验版本、原生库、分组类、中英文资源和 22 个打包 Shader，已部署 `caustica-0.4.4-options-groups-test.jar`，SHA-256 `DE13D09CE16EDDE0D77C988A5F667D7EC31017ECA7F67106C89FC19122A2AAAC`；旧 `fg-camera-test.jar` 禁用保留。游戏内布局待查看。

## 未发布（帧生成相机输入） - 2026-09-30

- 根据实机 A/B 将全屏抖动定位到 FG 路径：保留 RR、关闭 FG 后停止，关闭 VSync 仍复现。修正 FG 使用已被当前帧覆盖的历史 VP；改为同 guide 的历史快照及相机位移，补齐 native evaluate 的投影/逆投影输入。FG 使用 render 像素 MV，缩放 1 保持不变。
- 回归覆盖世界点直接投影与前后帧变换、FOV/宽高比变化、相机旋转/平移及首帧/静态；独立复查通过。测试包只修正已确认的输入错误，静态全屏 jitter 尚未实机验收；不将云影修正或自动测试作为本问题已解决的证据。
- 验证与部署：70 项 Java 测试、完整构建通过；校验版本、原生库、新相机类及全部 22 个打包 Shader，已部署 `caustica-0.4.4-fg-camera-test.jar`，SHA-256 `DFB76EAD845B750D76506A527B93B0F73CD9A4CB0BF1CDC48AD9D13FD70C9507`；旧 `cloud-temporal-test.jar` 禁用保留。实机全屏开启 FG 效果待复测。

## 未发布（时域稳定性） - 2026-09-30

- 修正云密度提前退出的错误上界，避免非零密度在粗噪声边界被硬切为零；地面云影用连续的低角度投影替代 4000 格硬钳制，低太阳角渐退细节并软化边缘，每层仍仅一次密度采样。低角度影子位置存在有意的近似偏移；未新增体积步进、时域历史或第三方 shader。新增直接执行生产 Slang 的时域与世界空间不变性回归。
- 核验主射线与 DLSS-RR 的 jitter 符号/单位，补充注释和 render/display 多分辨率、四种轴符号的投影回归；保留现有 `+ray jitter / -NGX projection jitter`。全屏抖动仍记 WG-063 待实机定位。
- 验证与部署：524288 个生产 Slang 晴天静态云样本中，提前退出误差 `0.5209445→0`、60 Hz 单帧透射率最大差 `0.9999162→0.0310704`；世界空间、相机/帧号与 NEE 抖动不变性通过。67 项 Java 测试、全 Shader/SPIR-V 验证、完整构建及独立复查通过。已核对版本/原生库与 22 个打包 Shader，部署 `caustica-0.4.4-cloud-temporal-test.jar`，SHA-256 `43741DA36387BACFAE23A91C5635EA3B1C931AC608189982975F376192C54DA2`，旧 `fog-settings-test` 已禁用保留；实机日出日落、天气变化、全屏 jitter 和帧时待验收。

## 未发布（体积云） - 2026-09-29

- 根据实机降帧与云形反馈，撤回真体积 raymarch 和三层云板，统一改用低积云/高卷云两张解析平面；世界空间覆盖率与云影共用天气驱动密度，视线细节用透视过滤和确定性 3D 扰动。低/中/高质量分别为覆盖单采样、边缘细节加各两次日照/天空探测、更多细节加各三至四次探测；不再沿视线或云影射线做体积积分，也不在空气/水下光束重复采云影。保留原 shader 函数签名及 WorldPush 字段，新增默认开启的 `planar-clouds` 配置键，旧 `volumetric-clouds` 不再生效；测试包 `caustica-0.4.4-planar-cloud-test.jar` 已部署。Shader、完整构建及 65 项 Java 测试通过，游戏内性能和外观待验收。
- 修复体积云遮阳使用玩家位置造成整片地表同步变暗/变亮：改为每个着色点的世界坐标沿太阳方向计算云透射率，并用于地表、粒子及体积光；体积云模式不再用全局云遮挡系数。新增可调 1–3 层及 8–64 次独立视线采样；3D FBM/细胞噪声塑形、低云塔/薄砧、中层碎云、高层卷云、分层风速与缓慢演化，加入吸收、前向散射、银边和云内遮光。65 项 Java 测试、全 Shader 与完整构建通过；`caustica-0.4.4-cloud-shadow-test.jar` 已部署，画面与帧时待实测。
- 修正体积云斜视分层与飞到云层上方俯视地形时漏绘：共享天空/地形首段的有限云介质，云顶随云形变化，远距自适应采样；云下地面直射光不再取决于相机高度。65 项 Java 测试和完整构建通过；`caustica-0.4.4-cloud-fix-test.jar` 已部署，画面与帧时待复测。
- 新增可切换体积云和采样质量、覆盖率、密度、风速设置；体积云沿有厚度的云层积分密度与光照，晴雨变化继续生效，旧平面云保持默认。移动时反射/暗部收敛问题另记 WG-056，留待后续统一优化。65 项 Java 测试及完整构建通过；测试包已部署，游戏内画面和帧时待验证。

## 未发布（资源包 POM 视差） - 2026-09-21

- 2026-09-29 修复日出日落时云影对太阳光的开关式闪烁（由 Reasonix 实施）：用户反馈"日出日落、太阳高度与云层接近时，太阳光遮挡与不遮挡来回切换"。定位为 `cloudSunTransmittance` 的采样位置对太阳高度过度敏感：交点距离 `t = (云层中点高度 − 地面高度) / 太阳高度`，低太阳角下可达数万格，于是 (1) 相邻帧之间 `t` 会滑过约 100 个云团尺度（云特征尺度约 312 格），覆盖完全改变；(2) `t >= CLOUD_FAR`（32768）时该层影被整层跳过，太阳跨过该阈值即"开/关"，而两层云高度不同、各触发一次，看起来是多次闪。现改为**限制水平采样距离**而不是"太远就跳过"：新增 `CLOUD_SHADOW_REACH = 4000`，交点水平偏移超过该半径时按比例收回，`t <= 0` 以外的交点一律参与计算。太阳高度低于约 `0.033`（≈1.9°）时采样点即冻结、不再随太阳滑动，日出全程影连续无开关。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-sunrise-fix-test.jar` 已部署，SHA-256 `EC27123114414C80A0A26A84F028F7C8E7999B83DC9D29B9F93E15A7C4819E96`；画面与帧时待实测。
- 2026-09-29 雾气浓度各因子改为可配置设置（由 Reasonix 实施）：用户要求把空气雾的基础系数与雨天/雷暴/早晨等因子做成设置，免得每次都要改代码。新增 5 项：`AIR_FOG_BASE`（整体倍率，默认 100%，上限 400%）、`AIR_FOG_RAIN`（雨天，默认 150%）、`AIR_FOG_THUNDER`（雷暴，默认 150%）、`AIR_FOG_MORNING`（太阳位于地平线附近，默认 100%）、`AIR_FOG_NOON`（正午，默认 18%）。密度 = `雾强度设置 × AIR_FOG_BASE × (1 + rain × AIR_FOG_RAIN + thunder × AIR_FOG_THUNDER) × lerp(AIR_FOG_NOON, AIR_FOG_MORNING, lowSun)`，`lowSun` 由太阳高度决定。计算移到 Java 侧（那里已同时具备降雨、雷暴与太阳高度），shader 只消费最终密度；体积光需要的"无量纲尺度"经 `cloudTuning.z` 传递（该分量此前为 0，空闲），因此**未改动 WorldPush ABI**。各项取默认值时的结果与上一版数值等价。中英双语各新增 10 条设置名称与说明。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-fog-settings-test.jar` 已部署，SHA-256 `2AEF3AE5598F14EBFAECF7AB59212B6FDE218632CAB49BFB9B5E12520ABB6263`；画面与帧时待实测。
- 2026-09-29 雾气与体积光改为「基础 × 时段 × 天气」模型（由 Reasonix 实施）：用户要求雾浓度设置只作基础值、由时段与天气在其上调制；早晨日出与雨天更重、正午几乎无雾；体积光丁达尔效应随雾增强而更清晰；日出夕阳阳光更暖。改动：(1) `air_volume` 引入时段因子 `lowSun = 1 - smoothstep(0.05, 0.45, sunY)` 与 `timeDensity = lerp(0.18, 1.0, lowSun)`，密度成为 `基础设置 × (1 + rain×1.5 + thunder×1.5) × timeDensity`：晴日正午 512 格透射率 `0.931`（几乎无雾）、日出 `0.670`、雨天日出 `0.368`、雷暴日出 `0.202`。(2) 基础系数由 `0.00035` 提到 `0.0008`（用户反馈调到最高仍不够浓）。(3) 体积光不再有独立密度，改用与雾同一个 `densityScale`；散射份额也由"只受吸收率控制"改为 `2/(1+吸收率) × (0.35 + 0.65 × fogGain)`，雾浓则光柱更亮——正午增益 `0.47`、日出 `1.00`、雷暴日出 `2.30`。(4) 太阳颜色在低角度额外暖化（`warmth` 对 R +35%、G +8%、B −20%），在原有大气透射率之上让日出/夕阳更金黄。用词澄清一处：用户所述"体积光吸收率应与雾浓度正相关"，按代码语义 `absorption` 实际是**压制**散射的项（`scatterShare = 2/(1+absorption)`），照字面联动会让雾浓时光柱更暗，与"雾浓可见光柱"的目标相反；因此实现为「散射份额随雾浓度增强」并保留吸收率滑杆作为上限调节。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-fog-tod-test.jar` 已部署，SHA-256 `BAF3CB687D49971B8AFF72BF768BAA6CE87AD585C881BBFEF283A643F15AABF1`；画面与帧时待实测。
- 2026-09-29 加强雨天的空气雾气（由 Reasonix 实施）：用户确认"雷暴雾气又没了"指的是受"空气雾气"开关控制的空气雾，并明确要"雨天湿浊感、不要定向光束"，因此保留体积光受云影压制的处理，只动空气雾。算过之后确认雾的浓度一直偏低：`baseDensity = 0.00035 × AIR_FOG_STRENGTH × weatherDensity`，旧权重下雷暴的 `weatherDensity` 只有 `2.0`，512 格处透射率 `0.705`（仅损失 30% 对比度，晴天更是 `0.839`），这个量级不足以形成"湿浊"观感，而且它不是被任何一轮改动弄没的——密度参数从头到尾没动过。现把天气权重由 `rain×0.65 + thunder×0.35`（上限 `2.0`）提到 `rain×1.5 + thunder×1.5`（上限 `4.0`）：晴天不变，雨天 `0.749→0.646`、雷暴 `0.705→0.497`。同时把 `weatherColor` 的云色混合上限由 `0.6` 再降到 `0.4`，让雾色更接近雾本身而非云的基色（雷暴下 `CLOUD_COLOR` 偏暗，会把雾一起压暗）。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-fog-weather-test.jar` 已部署，SHA-256 `88A6AEA5A8CBD8171354F99BE7A5126368C9FAF9AD8A9C6DD758EA506381F040`；画面与帧时待实测。
- 2026-09-29 体积光受云影遮挡，并再压暗雨天与雷暴（由 Reasonix 实施）：用户反馈"云影下面体积光莫名很明显，整体像雾气环绕，即使把空气雾气关了也有"。定位为 `air_volume` 的体积光项**完全没有乘云影**——它按完整太阳强度散射（`normalizedLight = clamp(lightRadiance / 21, 0, 4)`），而同一位置的直射光已被云削到几个百分点，于是阴天里直射变暗、体积光不变，相对之下反而比晴天更扎眼；"关掉空气雾气"只关掉了上面那一段解析雾，这些 shafts 照旧运行。现于体积光计算前求 `cloudSunTransmittance` 并乘入 `normalizedLight`（全遮挡时直接提前返回），同时补上 `air_volume` 对 `cloud_volume` 的 import。另按用户要求继续压暗雨天/雷暴：`gloom` 由 `rain×0.25 + thunder×0.30` 提到 `rain×0.40 + thunder×0.35`，环境光倍率变为晴天 `0.70`、雨天 `0.254`、雷暴 `0.10`。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-cloud-shaft-test.jar` 已构建，SHA-256 `B87B9C0446DFE220E8DE01FA3D0D95810DD8C614D482CF9D263B9F72B9039B8B`（部署时客户端正在运行、jar 被占用，已安排其关闭后自动切换）；画面与帧时待实测。
- 2026-09-29 修正雷暴雾消失、天气亮度层次与云影采样平面（由 Reasonix 实施）：用户反馈三点。(1) 雷暴下雾突然消失：`weatherColor` 在 Java 侧由 `lerp(fogColor, cloudColor, rain×0.65 + thunder×0.35)` 得到，而 `air_volume` 直接拿 `weatherColor` 当雾的辐亮度；雷暴时混合系数为 `1`，`weatherColor` 整个变成 Minecraft 的 `CLOUD_COLOR`（雷暴下接近黑），雾随之被染黑。现把混合系数上限压到 `0.6`，保留雾自身颜色的成分。(2) 雨天与雷暴的亮度没有层次：云覆盖率在两者下都已饱和到 `1`，无法区分，只靠覆盖率的暗化对二者几乎一样。现按降雨/雷暴再加一层 `gloom = rain×0.25 + thunder×0.30`，环境光倍率成为晴天 `0.70`、雨天 `0.318`、雷暴 `0.18`，配合云下直射归零形成三档亮度。(3) 云影改用云层**中点平面**求交而非基底平面，与可见的 slab 一致，也避免天气驱动的云层高度变化时影子滑动；随之失去用途的 `cloudPlaneHit` 已删除。云影移动"一顿一顿"的问题本轮未定位，待实测确认（见 WG-062）。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-cloud-weather-test.jar` 已部署，SHA-256 `1319475B59A44B4A3B34FB162EB139D380CA201DF002E0994DF03D8A4ED274E4`；画面与帧时待实测。
- 2026-09-29 修正阴天的直射与漫射衰减（由 Reasonix 实施）：用户反馈"还是太亮，云下面没有被太阳直射就应该几乎没有影子；即使覆盖 200% 看不到天空也还是亮，没有阴天的感觉"。核对后确认两处独立的量级错误。其一，云影此前沿用"视觉不透明度的那套光学厚度"（`od ≈ 1.65`），地面直射仍剩 `19%`；由于本项目的太阳辐亮度是 `21` 量级，`19%` 就是 `4` 上下，比环境项高一个数量级，所以物体影子依旧清晰、画面也不显暗。现改用独立的云影光学厚度 `CLOUD_SHADOW_OPTICAL_DEPTH = 12.0`（真实对流云的垂直光学厚度是 `10–50`；视觉上 `od ≈ 1.6` 已足够"看着不透"，两者本就不该共用一个值）：云中心透射率 `0.0003`、典型采样点 `0.051`、云隙 `0.41` —— 云下直射基本归零、物体影子随之消失，云隙处仍保留阳光。其二，漫射光完全没随云覆盖变化：`weatherColor` 在 Java 侧只由降雨/雷暴混合（`rain × 0.65 + thunder × 0.35`）得到，不看云覆盖率，因此把覆盖率调到 200% 时云仍在用晴天雾色当辐亮度。现于云自身辐亮度上乘 `overcast = 1 - 0.60 × cover`，全覆盖时环境光约为晴天的 `40%`（云底 `0.40` 与 overcast `0.40` 共同作用，合计 `0.116` vs 晴天 `0.290`）。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-cloud-overcast-test.jar` 已部署，SHA-256 `DBDE81C3CDE644E3A0323010D6860D0DDE4139EDC2AFBE4D31CD7363C65D83EB`；画面与帧时待实测。
- 2026-09-29 修正云影强度与云底亮度（由 Reasonix 实施）：用户反馈"云影没有效果，即使把太阳遮住亮度也没什么变化"（物体轮廓仍在属正常，那是光追的几何阴影）。核对后确认两个叠加的问题。其一，云影此前被 `CLOUD_SHADOW_STRENGTH`（当时 `0.55`）打了折，而该折扣是照"云中心密度 `0.74`"调的；但地面阴影测试只取太阳方向与云层的**单个交点**，50% 覆盖率下该点通常落在 mask 过渡带上（密度约 `0.33`），平均削减因此只有约 `23%`，被环境光一稀释就看不出来。现改为直接使用云层自身的完整光学厚度（`CLOUD_SHADOW_STRENGTH = 1.0`）：典型点削减 `45%`、云中心 `74%`、低太阳角 `75%`。其二，环境光完全没有被削弱——路径追踪里地面接收的漫射光就是射向天空的那些射线，命中云时返回云的辐亮度，而此前云底系数 `underside` 只有 `0.66`，几乎等于天空亮度。现改为 `0.40`（真实积云底部处于自身阴影中，远暗于它所遮住的天空），云下环境光降到原来的 `0.61`。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-cloud-shadow-test.jar` 已部署，SHA-256 `30885B50C6EDA5C89F3AD6303CBEB306B47ED43BAF225307451FEEDCCAB6408D`；画面与帧时待实测。
- 2026-09-29 云层改为沿视线步进并加入抖动（由 Reasonix 实施）：用户反馈"远处的云能看出水平条纹"。检索后确认两点。其一，条纹来自"按高度等间距切片"的几何性质：切片位置 `t = (高度 - 相机高度) / dir.y`，`dir.y` 越小（越接近平视、越远）切片在屏幕上散得越开，这正是千层糕的来源，与浓度无关。其二，业界对"低性能真体积云"的共识是"少步数 + 每像素抖动起点 + 时域滤波"：Toft/Bowles/Zimmermann 2016 用约 1/16 的步数取得接近效果（GTX 1080、1080p 实测半分辨率 8 步 2.3ms，加抖动与 TAA 后 7.5ms），Kronnect、Godot、three.js 均把抖动列为条纹的标准解法。据此把步进参数由高度改为沿视线距离：新增 `cloudSlabIntersect` 求视线与云层上下界的交点，在 `[enterT, exitT]` 内等距离步进（屏幕采样密度不再随视角变化），起点做逐射线 + 逐帧抖动，两层用不同相位去相关；步数 4/6/8/10 跟随既有的"云光照采样预算"档位。原先按固定高度堆叠的切片与 `CLOUD_MIN_ELEVATION` 平视衰减一并被取代——仰角的影响已由路径长度自然体现，只保留 `lerp(0.85, 1.0, …)` 的轻微修剪。抖动噪声交由下游的 DLSS-RR 时域滤波消解。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-cloud-march-test.jar` 已部署，SHA-256 `0B8C55475FB7BFFB88FBAA3B3043ACDA16783C185473AFE4E60994CEB1529819`；画面与帧时待实测。
- 2026-09-29 云层加入垂直切片结构（由 Reasonix 实施）：用户反馈"云就是一片纸，没有体积"。确认这是结构问题而非浓度问题——每层云只有一次平面求交加一个 2D 噪声场，垂直方向没有任何结构，再浓也只是贴了花纹的纸。现将每层改为短栈水平切片，从同一个 3D 噪声场按高度取样：切片之间有视差、每片轮廓不同，因而出现立体感；粗形状仍留在 2D 场上，让地面云影（按层厚中点取一个代表高度）继续与看得见的云对应。新增 `CLOUD_LOW_THICKNESS = 46`、`CLOUD_HIGH_THICKNESS = 18`（随降雨与雷暴增长）与 `CLOUD_VERTICAL_SCALE = 0.052`；切片数跟随既有的"云光照采样预算"档位（`≥40` 四片、`≥20` 三片、否则两片，最低画质保持单片），不新增设置项。detail 八度改由 3D 噪声提供，权重 `0.19→0.30`、fine `0.07→0.09`。切片按射线入射侧排序合成，总光学厚度按片数均分（N 片各 depth/N 的总透射率与单片 depth 一致）。数值核对：固定世界 xz 处各切片高度的 detail octave 为 `0.520/0.193/0.170/0.167/0.405`，偏移约 ±0.1 而 mask 过渡带仅 `0.16` 宽，轮廓确有变化。代价是晴天低层 3 片加高层 1 片约 4 次解析求交与噪声采样（原为 2 次），仍非体积步进。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-cloud-depth-test.jar` 已部署，SHA-256 `07025D254EA25092F97BDB0E621E57923A52A3327940F8D005B32597138A69BC`；画面与帧时待实测。
- 2026-09-29 云层平视可见度修正与再加浓（由 Reasonix 实施）：用户反馈上一版"有点淡了，形状够用，云影没看出来"。复查发现漏了一项：`elevation` 会把低仰角视线的厚度乘以下限 `CLOUD_MIN_ELEVATION = 0.22`，而看天空大部分时间接近平视，云恰好在占画面最多的方向上被削到五分之一。本轮把该下限提到 `0.50`，晴天覆盖率 `0.46→0.50`、低层厚度 `0.52→0.60`（高层 `0.30→0.34`）、`ambient` 系数 `0.42+0.38×sky→0.50+0.45×sky`、云影强度 `0.45→0.55`；近地平线视线的低层不透明度由 `0.255` 升到 `0.456`、平地平线由 `0.190` 升到 `0.421`。同时把云影的 `1/sin(太阳高度)` 路径拉伸下限由 `0.22` 提到 `0.35`：加厚后低太阳角会把晴天地面透射率压到 `0.091`，观感像日落时世界熄灯，现为 `0.181`（与原行为相当），而正午云影由 `0.588` 降到 `0.473`、更明显。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-cloud-horizon-test.jar` 已部署，SHA-256 `82AC359B49ABC488FC213F4C3A448396B4B59643905A332C2605A1A61FF2E56B`；画面与帧时待实测。
- 2026-09-29 云层可见度按 SEUS 风格重调（由 Reasonix 实施）：用户反馈"体积云跟没有似的，看不出来"。核对为纯参数问题：晴天低层云覆盖率 `0.24`、厚度 `0.12`，代入 `opacity = 1 - exp(-2.45 × depth × density)` 只有 `0.20`，读起来是薄雾而不是云；同时 `direct` 系数 `0.012`、`ambient` 系数 `0.16` 让云几乎不反光。本轮提高晴天覆盖率（`0.24→0.46`，雨天 `0.80→0.96`）、大幅提高厚度（低层 `0.12→0.52`、高层 `0.08→0.30`），晴天低层不透明度 `0.20→0.61`、高层 `0.12→0.39`；`ambient` 系数提到 `0.42+0.38×sky`、`direct` 提到 `0.030`，让云顶接近受光白色；云的自阴影从 `exp(-0.28×…)` 加强到 `exp(-0.45×…)`。另新增 `CLOUD_SHADOW_STRENGTH = 0.45`：视觉不透明度必须拉高，但同一厚度直接进地面云影会把晴天日照压到三分之一（云影是单次平面求交、没有云隙平均），因此阴影单独用较弱系数，晴天高日照下地表透射率 `0.762→0.588`。云形（噪声构成）本轮未动。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-cloud-density-test.jar` 已部署，SHA-256 `AFFA96BBA2C90B157B61359BE9A6E1B1A0B55DE07A88F839B4492D588967907C`；画面与帧时待实测。
- 2026-09-29 景深时间累积改用运动矢量并加入邻域钳制（由 Reasonix 实施）：用户报告"拖影没那么严重了但仍不能正常游玩，夜晚尤其差"。参照 ITRP 的架构（它的 DOF 不自行累积，而由下游自研 TAA 统一累积整幅画面，因而天然拥有含物体运动的运动矢量、邻域颜色钳制与深度拒绝），补齐我们能补的两项。其一，重投影不再用"矩阵 + 深度重建"，改用 `gMotion`——它与 DLSS-RR 消费的是同一张图（RR 已按 `MVLowRes` 声明），由世界着色器从真实主命中点生成，因此带物体运动、不含透视除法误差，并与 RR 重建出的显示分辨率画面天然对齐；push constant 由 192 字节缩回 56 字节（去掉两个矩阵与相机位移，改为 render→display 的运动矢量缩放），描述符增至 8 个绑定。其二，加入 TAA 综述所述的邻域颜色钳制：用清晰输入的 5 点范围夹住历史颜色，抑制"每帧固定偏差被累积成条带"的效应。同时把混合权重由 `0.1` 提到 `0.2`（有效窗口约 5 帧），在拖影与降噪之间偏向可用性。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-dof-motion-temporal-test.jar` 已部署，SHA-256 `2D6E7D258523AF603869387836FECAAA43CBF29323CC398EEEB81BCA4EA493C4`；移动、夜晚、远景微缩与帧时待实测。
- 2026-09-29 修复景深时间累积的平移拖影（由 Reasonix 实施）：用户报告"移动时严重拖影、静止转动视角正常"。二分定位到重投影的数学：反投影得到的是齐次点 `h = inv(curViewProj)·clip`，真实相机相对位置是 `h.xyz / h.w`；先前把相机位移直接加到齐次点上再乘上一帧 view-projection，等于把位移项乘了 `1/h.w`。`h.w` 就是 1/距离，因此 2 格处历史采样错位约 `38` 像素、20 格约 `72` 像素、100 格约 `75` 像素，再以 `0.9` 的历史权重累积即成片涂抹；1 格处 `h.w = 1` 恰好抵消，纯旋转时位移项为 0，所以只有平移会暴露它。修复为在 shader 内分两步：反投影 → 透视除法 → 加相机位移 → 乘上一帧 view-projection；push constant 改为传 `inverseViewProjection` 与 `previousViewProjection` 两个矩阵加 `cameraDelta`，由 128 字节增至 192 字节，Java 直接复用已有的 `frameInvViewProj` 与 `mvPushMatrix`。解析验证显示修正后该误差精确为 `0.0000` 像素。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-dof-reproject-fix-test.jar` 已部署，SHA-256 `7F9A1513CC7C8CEC510E7B717D7DCAAD9A5051D6FF986879D3495DFBE76E54F9`；画面、鬼影与帧时待实测。
- 2026-09-29 景深加入时间累积（由 Reasonix 实施）：此前景深的采样误差没有任何时域平均——该 pass 运行在 DLSS-RR 之后，RR 无法清理它新引入的噪声，而固定采样核又让这份噪声冻结在画面上。现在采样核按帧旋转（黄金比与 R2 两条低差异序列），结果与上一帧重投影后的历史按 `0.1` 权重混合；重投影沿用世界着色器生成运动矢量的同一构造（上一帧 view-projection 乘当前 clip 位置，再叠加相机位移项），历史只在重投影越界、落到相机之后、或逆距离相对差超过 `0.08`（说明换到了别的表面）时丢弃。历史是两张显示分辨率 `RGBA16F` 乒乓图（rgb=颜色，a=解析时用的中心深度），display.comp 读一张写另一张，`RtComposite` 每帧交换并刷新绑定；`RtDisplayPipeline` 的 push constant 由 40 字节扩到 128 字节，描述符由 5 个绑定扩到 7 个。0.5 倍渲染分辨率的合成场景测得帧间差平均 `0.0140→0.0043`，重投影历史接受率 `99.3%`（深度拒绝对轮廓不过度激进，这正是双线性中心深度的功劳）；同一像素 8 帧内的核旋转铺满 `0.85` 区间，确认抖动逐帧去相关。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-dof-temporal-test.jar` 已构建，SHA-256 `AB7DECBAC1A9AD016FD2E756109E1BC6048BBBEF8160C7D2EF773D2F674F344C`（部署时客户端正在运行、jar 被占用，已安排其关闭后自动完成切换）；画面、鬼影与帧时待实测。
- 2026-09-29 景深轮廓内"薄膜"与分割线修复（由 Reasonix 实施）：gather 的中心深度由最近纹素改为双线性读取（`sceneDepthLinear`）。DLSS-RR 开启时深度 guide 是渲染分辨率，一个纹素覆盖多个显示像素；用最近纹素时，近景失焦轮廓内会有连续一段像素继承到背景纹素深度、被判为合焦而不做模糊，于是出现"轮廓内一层薄膜"、"与外侧噪点轮廓之间的硬分割线"以及随镜头移动的闪烁。在 0.5 倍渲染分辨率的合成场景里测得帧间差平均 `0.0121→0.0033`、极端 `0.2476→0.0791`。扩散搜索继续用单纹素读取（它只用于取最大弥散圆）；实测扩散搜索的采样方式与密度（单纹素 32 次 / 双线性 8、16、32 次）对帧间差没有影响，瓶颈在主盘 gather，因此未改动。另外试验的"扩散半径连续化"公式对闪烁无改善，未采用。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-dof-center-bilinear-test.jar` 已部署，SHA-256 `EFF54BB4857BDD3E92EF44FF2D8D95BF3029A393A5F488CD4B6FD89CE41C73BF`；画面与帧时待实测。
- 2026-09-29 景深扩散搜索与远景微缩尺度修正（由 Reasonix 实施）：扩散搜索改用最近深度纹素单次读取（`sceneDepthNearest`），在相同开销下把扩散档位从 `4/8/16/24/64/120` 加密到 `16/32/64/96/256/480` 次，中英双语档位文本同步。残余闪烁的主因是薄几何漏检：叶片与草丛只占搜索圆盘面积约 2%，双线性稀疏搜索经常完全采不到它，模糊半径于是在亚像素下限与最大半径之间逐帧跳变；合成场景按每帧 1/8 像素平移测得极端帧间差 `0.0882→0.0460`、p90 `0.0270→0.0202`、平均 `0.0085→0.0079`。同时修正"远景微缩"的弥散圆上限：原先硬编码 `12/24` 像素与显示分辨率无关，换分辨率或窗口尺寸会单纯改变微缩强度，现按显示短边缩放（`12 px @ 1080p`，近处为 2 倍），1080p 行为不变，2560×1440 下由 `12/24` 变为 `16/32`。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-dof-spread-fix-test.jar` 已部署，SHA-256 `4BB405488AEC7C1168AEB31F66B3D4C729B107414792059EA5896AE9C466C0D6`；画面与帧时待实测。
- 2026-09-29 景深采样与权重对齐 ITRP（由 Reasonix 实施）：去掉"最近邻整数环采样 + 深度差阈值"路径。颜色与反向深度改为逐样本手写双线性（storage image 无采样器），不再把偏移量化到整数环；新增 ITRP 的亚像素弥散圆下限 `0.564` 像素，替换 `radius < 0.8` 硬切造成的焦点附近椒盐；模糊盘半径改由"能覆盖本像素的最近失焦物弥散圆"驱动，权重改用相对弥散圆的平方双边权重与自采样能量补偿，删除原来 `min(0.75, …)` 的前景混合，失焦轮廓由硬边改为按弥散圆宽度渐隐；采样核改为逐像素哈希的黄金角螺旋并按面积分层，消除全屏共用固定方向造成的相干环纹。该 pass 位于 DLSS-RR 之后且没有时间累积，因此核保持时间固定、不加抖动，边缘过渡区的空间颗粒只能靠提高采样档压低。Java 侧、push constant 与全部设置项语义未变。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-dof-gather-test.jar` 已部署，SHA-256 `69A0B2721CFDCE9C41E35E9BFD578E15439020EF309FBFEDA88A90FD4C531DA9`；画面与帧时待实测。
- 2026-09-29 为排查移动时反射/透明拖影与暗处收敛，在视频设置增加 DLSS 光线重建和帧生成开关；前者关闭时改用原生分辨率、未经降噪的光追画面，便于同场景对照。修正“每像素采样数”说明：它增加首次命中后的路径采样，不增加主视线/运动 Guide 采样。65 项 Java 测试、Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-motion-diagnostic-test.jar` 已部署，SHA-256 `41ADD2B87A651734858FCCAAEA27879729047AA0DE491EC9DAB275D9A171541F`。画质问题尚未修复，待实测定位。
- 2026-09-29 移除与 C 缩放切换重复的 X 恢复键；雨柱半宽进一步缩到 `0.12` 格。自动景深改用准星附近五点深度中值，减少近处雨丝引发的瞬间跳焦；远景微缩固定焦距不受影响。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-rain-focus-test.jar` 已部署，SHA-256 `63C2F9DF9C9B90DFC48634488252E3469F3747F6843985A3252CC886A4462A8F`，画面待实测。
- 2026-09-29 两项景深采样质量都增加最高 `120` 次实验档，默认质量不变；C 缩放改为切换，新增可绑定的 X 恢复正常视角键。雨柱收窄、原版雨纹理纵向重复更密，形成更细更短的雨丝；雪花不变。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过。`caustica-0.4.4-dof120-toggle-rain-test.jar` 已部署，SHA-256 `9FD68C73D9073F34B1D785ECB3E042202D58D229753699033358BF5D48E70D95`；画面和性能待实测。
- 2026-09-28 远景微缩背景失焦改为有上限的逆距离响应，减少远处树林和天空的过度模糊；新增独立的“前景弥散圆扩散质量”`4/8/16/24` 次采样，让失焦近景更平滑地延伸过轮廓。启用远景微缩时，按住缩放键＋Shift＋滚轮调整对焦距离；普通缩放滚轮不变。65 项 Java 测试、Shader 编译与 SPIR-V 验证通过；`caustica-0.4.4-dof-foreground-focus-test.jar` 已部署，SHA-256 `60899DAFD0CAD887FC2148C3D2A62F2245409650C43F7FD1269D8B9C98D48068`。实机画面和帧时待验证。
- 2026-09-28 景深边缘改用固定对称采样和双向深度筛选，减少远景微缩模式中轮廓混色与闪烁；采样档位改为 `8/16/32/48`。新增可重绑定的按住缩放键（默认 C），倍率 `1–8×` 可在视频设置或按住时用滚轮调整；世界相机视角变化，HUD 与手持物品不变。65 项 Java 测试、全 Shader 编译及打包核对通过；`caustica-0.4.4-dof-zoom-test.jar` 已部署，SHA-256 `271E288178586C1C80ED0A85A68A552BD1FB083709178A282057E4F608C52B5F`。实机效果与帧时待验证。
- 2026-09-28 景深新增“远景微缩”模式：固定 `8–512` 格对焦距离，使用相机投影参数计算远近失焦；继续使用已有 `0–200%` 景深强度与低/中/高采样质量。默认仍关闭，准星自动对焦模式保持原算法；65 项 Java 测试、全 Shader 编译及打包核对通过。`caustica-0.4.4-telephoto-dof-test.jar` 已部署，SHA-256 `ACA5D46495DA70AFE387D39DB49FC1E73B2A5CB3FB952425370F84EE95FD2206`；实机效果待验证。
- 2026-09-28 新增默认关闭的景深：准星自动对焦、`0–200%` 模糊强度及 `8/16/24` 次采样质量；在 HDR 映射前处理世界画面，HUD 保持清晰。露天侧面新增降雨时向下移动的细雨痕，停雨后保留原湿膜干燥过程。65 项 Java 测试、完整构建和打包 Shader 核对通过；`caustica-0.4.4-dof-runoff-test.jar` 已部署，SHA-256 `78B2ACD06693AF4DFE3DFB2EDCF661B72EE057433CCE72D2DA5E348246CD2223`，画面与帧时待复测。
- 2026-09-28 雨天侧面与连接纹理：露天实体侧面按外侧天空可见性形成较薄湿膜，仍只有顶面产生积水；实体块上的 CUTOUT 连接纹理跟随底材变湿，越过源方块的纹理按相邻列取露天值，植物和玻璃仍排除。65 项 Java 测试、完整构建与打包 Shader 核对通过；`caustica-0.4.4-rain-sides-ctm-test.jar` 已部署，SHA-256 `EF9F85E3274899CD3E3961989831620B196CA14031EFE700672A7A1CB4A34BC0`，画面待验证。
- 2026-09-28 雨天地面干湿边界改为共享角点露天程度插值：湿膜、积水和涟漪沿遮挡边缘连续过渡，保留室内干燥条件，不新增逐像素射线。64 项 Java 测试、完整构建和打包 Shader 核对通过；`caustica-0.4.4-rain-transition-test.jar` 已部署，SHA-256 `CC35ED8EB225FAC2627CBDF2B63E29BE207DCE512DD04840CD83E37693228D43`；用户反馈过渡效果可接受。
- 2026-09-28 ESC 错乱缓解尝试：重建输出图像时强制刷新显示、曝光和 HDR 管线描述符，并在 HDR 菜单图像替换前等待 GPU 空闲。62 项 Java 测试及完整构建通过，`caustica-0.4.4-pause-descriptor-fix-test.jar` 曾部署；17:14 实机仍复现，缩放窗口恢复，WG-047 保持未解决。
- 2026-09-28 水体与焦散调校：参考 ITRP 的多尺度弯曲波纹与 AKA 的分色吸收思路，增大水波独立摆动和焦散细节变形，浅水聚焦对比提高、深水降低。基础吸收由 `(0.118,0.052,0.058)` 调至 `(0.170,0.060,0.032)`，散射色改为低饱和青绿/青蓝；透明度、雾强度及射线采样数不变。61 项 Java 测试、全 Shader 编译和打包通过；`caustica-0.4.4-water-caustics-test.jar` 已部署，SHA-256 `19B252419E57F4AC0C9EC5C534DA8DBCA4CB7BF8A4F377D9C515061C2A2283BD`。实机画面与性能待测。
- 2026-09-28 雪天方向与外观修正：雪的 UV 改回与原版相同的下降方向，雪片宽度缩小 20%、纵向纹理密度提高 20%，颜色调为更中性的灰并降低随机可见率；雨天不变。61 项 Java 测试、Shader 编译与打包核对通过；`caustica-0.4.4-snow-fall-fix-test.jar` 已部署，SHA-256 `F009DAE439ED3A5EDECC5A1392F351B92C29D99AA1000D21F81AD7C0DBCBCF51`，实机观感待验证。
- 2026-09-28 雪天改进：雪柱从固定平面改为最多三段连续弯曲的 X/Z 漂移，各列使用稳定随机相位并补充逐顶点运动信息；雪片沿用原纹理透明轮廓，颜色改为受光照影响的淡灰蓝。雨柱和其他粒子保持原状。60 项 Java 测试、Shader 编译与打包核对通过；`caustica-0.4.4-snow-drift-test.jar` 已部署，SHA-256 `6DABBB64D4371DB53B5392C1B656513E52C888A8808F867D1AC805F8ECEFE40A`。游戏内画面/帧时待验证。
- 2026-09-27 新增独立“体积光吸收率”滑杆 `0–200%`（默认 `100%`）：同时控制空气与水下光束的传播衰减和散射份额，调低可增强光束；不改大气雾强度、水雾强度、直达水体透光率、采样次数或 `WorldPush` ABI。中英文说明与持久化配置已接入；58 项 Java 测试、全 Shader 编译及打包核对通过。`caustica-0.4.4-volumetric-absorption-test.jar` 已部署，SHA-256 `8DAEE89C3195B09C2469CB6B3BB68E2F4EFD8148C6D75B61D4AD912E127CAFE0`，游戏内效果待验证。
- 2026-09-27 体积光调校：空气体积光不再依赖大气雾开关，原四次遮挡采样改为集中在相机附近 96 格，以捕捉树叶和窗缝光束；增强空气及水下定向散射，采样次数、渲染目标与 ABI 不变。58 项 Java 测试、全 Shader 编译及打包核对通过；`caustica-0.4.4-volumetric-light-test.jar` 已部署，SHA-256 `BEA38567213EE221FE45BDB36947C6432C0EA1581AC27196628DEBE7A27B950A`，游戏内效果和帧时待验证。
- 2026-09-27 积水回归修正：下雨初期恢复少量可见积水，后续仍随湿润度扩展至全覆盖；客户端时间回拨不再清零累计湿润度。保留中性灰水花与云层遮日。58 项 Java 测试、全 Shader 编译和实际打包 SPIR-V 核对通过；`caustica-0.4.4-rain-puddle-regression-test.jar` 已部署，SHA-256 `CB9FACCF867B0D469E073DF730271F12183619D9CAB7CFF63C2B9C2CAA9CE239`，实机画面待复测。
- 2026-09-27 雨天落地溅射：识别原版雨天水滴/水花粒子，保留 `rain/splash` 贴图轮廓但忽略蓝色 RGB，改用中性灰与随机透明度；仅降雨时生效，其他粒子保持原样。57 项 Java 测试及全 Shader 编译通过；`caustica-0.4.4-rain-splash-test.jar` 已部署，SHA-256 `EFE773D7FF20BEBBF0563AA82A78A628308DBB1E4463E3B48D846A2778757F43`，实机水花观感待验证。
- 2026-09-27 雨天湿地与云遮日：新增按世界游戏时间累积的地表湿润度，持续大雨约 75 秒全湿、停雨约 120 秒变干，切换地图重置；露天实体地面先整体变暗并平滑，再让积水逐渐扩展到全表面并提供更清晰的环境反射。太阳/月亮圆盘按视线方向云层光学厚度衰减，云隙保留透光。参考本地 itrp 的湿膜/积水分层与云遮蔽方式，未增加 closest-hit 遮挡查询。57 项 Java 测试与全 Shader 编译通过；测试包 `caustica-0.4.4-rain-wet-cloud-test.jar` 已部署，SHA-256 `7BA32517DF850A01233ABE1929064878CEE73B02A422B12A23379BCE9BD79D0E`；实机效果待验收。
- 2026-09-27 雨天改进：雨柱采用原版雨纹理透明度，改为中性灰且更细、更疏；降雨生物群系的露天地面按世界坐标产生浅积水、反射和轻微涟漪。首版实机连续触发 Vulkan 设备丢失，已停用；移除 closest-hit 向上光追查询，屋檐改用地形构建时的天空可见性判定。修复测试包 `caustica-0.4.4-rain-puddle-sky-test.jar` 已部署（SHA-256 `2BECD3753B6D2F007BCF51E14459EC2A4C3BAA3CCE582845A3210CB7167C9075`）；55 项 Java 测试和全 Shader 编译通过，实机稳定性、画面与帧时待复测。
- 2026-09-27 排查 DLSS/窗口切换低帧：10 张渲染图像的初始化改为一次提交与等待，减少切换时的重复 GPU 同步；记录 Reflex 等待和 FG 插帧、获取交换链图像、提交画面的耗时，用于定位持续低帧。55 项 Java 测试与 `assemble` 通过；测试包 `caustica-0.4.4-fps-diagnostics-test.jar` 已部署，旧版已禁用。画质及渲染分辨率策略不变；持续低帧待实机复测。
- 修正窗口重建复用相同 Vulkan 句柄时 Reflex 跳过新交换链配置的问题；重建渲染图像前先释放旧 DLSS-RR/FG 特性，降低峰值显存占用。修正版已通过编译、55 项 Java 测试与 `assemble`；前版测试包 `caustica-0.4.4-fps-fix-test.jar` 已禁用保留。
- 两轮进程专用显存采样显示：DLAA 切回质量后短暂保留约 300–600 MiB，帧率随显存下降而恢复；低帧时 GPU 仍接近满载。新增输出重建前后 VMA 堆快照，用于下一轮区分活跃分配与驱动/NGX 驻留；尚不能确认最终根因。
- 显存诊断包 `caustica-0.4.4-fps-memory-test.jar` 已编译并部署过，SHA-256 `E85FEE4443E71843165EB4637939B9D997E36215A753FA6E05C189F78A0BB72F`；55 项 Java 测试和离线 `assemble` 通过，现已禁用保留。
- 2026-09-27 修正缝隙侧壁像薄片堆叠：追踪步数按高度纹素跨度自适应（上限 `128`，交点细化 `5` 次），并由命中处高度梯度计算侧壁法线，使凹槽参与正常的直射与间接光照；保留原贴图、材质和射线 ABI。
- 新增陡壁/斜坡法线、镜像/旋转 UV 与高分辨率步数检查；生产 Slang `35/35`、全 Shader 编译、材质聚焦 JUnit 和 `assemble` 通过。`caustica-0.4.4-pom-relief-test.jar` 已部署，游戏画面与性能待复测。
- 2026-09-27 修正视差画面：高度所在的材质页改用线性过滤，减少最近邻高度跳变；命中点新增沿太阳/月亮方向的高度图自阴影与有界深缝遮蔽，保留颜色贴图采样和现有材质/射线 ABI。
- 新增遮挡、背光方向及低太阳角度的生产 Slang 数值检查；自动编译通过，实机运动稳定性与性能仍待复测。
- 本地测试包 `caustica-0.4.4-pom-shadow-test.jar` 已部署到 `caustica_test/mods`，旧 POM 包已禁用保留；当前未做正式发布。
- 接入 LabPBR 高度通道的视差遮蔽映射：不透明实体方块采用自适应步进及交点细化，同步偏移颜色和所有材质通道。
- 新增持久化视差开关、`0–200%` 深度滑杆与中英文说明；默认开启，深度 `100%`。
- 添加远处/掠射角渐退、退化三角形回退、纹理内循环与三线性过滤边界保护；复用材质页和 WorldPush 标志，不增加几何、射线或 ABI 大小。
- 增加直接执行生产 Slang 的 CPU 数值测试，以及深度标志编码和高度 mip 回归测试。2026-09-22 收尾：`23` 项 Slang 检查、`29` 项材质/POM JUnit、Java/全 Shader 编译和独立复查通过；全量 JUnit `75` 项中 `11` 项为既有焦散缺失 API/冻结候选失败，未宣称全量构建通过。
- 保留原有未完成焦散测试及生产水体 Shader；版本仍为 `0.4.4`。2026-09-22 已按用户要求通过 `assemble` 打包为 `caustica-0.4.4-pom-test.jar` 并部署到 `caustica_test/mods`，旧 `caustica-0.4.4.jar` 已禁用；游戏画面、重建稳定性和性能待验证，未发布正式版本。

## 未发布（独立水体透明度） - 2026-08-11

### WG-031

- 新增持久化 Water Transparency `0–200%` 滑杆，默认 `100%`，并补齐中英文名称、透明度说明及 Water Fog 散射职责说明。
- 通过既有 `WorldPush.waterTuning.y` 发布透明度；水体直达消光使用最大 `0.14` 的独立映射，Pass A、Pass B 与 Transmission Guide 共享真实段距离。Water Fog Strength 仅控制 `0.018` 散射、翠绿/青蓝雾气和丁达尔光束。
- 契约完成 RED→GREEN，覆盖配置、UI、持久化、双语文本、ABI、三条传播路径、非水分支、单调性和 `5m/10m` 锚点；聚焦水体 JUnit、两份源码契约与强制真实 Shader 编译通过，ABI/射线调用拓扑保持不变。
- 未修改构建版本；完整游戏内透明度/深度/水雾矩阵与 GPU 帧时仍待验证。

## 0.4.4（实验预发布） - 2026-08-11

### 修复

- WG-029：使用钳制后的太阳昼夜因子调制水下焦散相对中性值的偏离；夜间返回中性焦散，不改变月光辐亮度、可见性或完整 NEE 项。
- WG-030：Water Fog 开启且介质为水时，将 `WATER_SCATTERING_COEFFICIENT × clamp(strength, 0..2)` 加入有效消光；Pass A、Pass B 与 Transmission Guide 使用相同结果。

### 配置语义与验证

- Water Fog Strength 仍保持 `0–200%`；清水基础吸收不变，但散射消光会随强度提高并降低深水有效透射。
- 两份源码契约、完整 JUnit `51/0/0/0`、强制 Shader 编译和完整离线构建通过；WorldPush ABI 与全局射线/可见性调用数保持契约值。
- 发布候选 `caustica-0.4.4.jar` 为 `21,092,688` 字节，SHA-256 `1ADB0984DE035E87CDE3FC8B07496CED51F238F2875D0F5999A8175F2CFBB7D2`，内嵌版本为 `0.4.4`；昼夜、水雾 `0/100/200%`、运动、生物群系、画面和 GPU 帧时仍待游戏内验证。

## 0.4.3（开发中） - 2026-08-09

### 水色与消光语义

- 基础吸收调整为 `(0.118, 0.052, 0.058)`，使十格与二十格深水保留翠绿至青蓝透射层次。
- Water Fog Strength 保持直接 Beer-Lambert 基础吸收不变，并缩放翠绿/青蓝散射；0.4.3 的有效消光尚未消费该强度，深水透射语义由 0.4.4 修复。

### 密集焦散

- 新增六层仅供焦散使用的短波细节谱、解析二维 warp 及完整链式梯度；不改变水面十二层波和折射八层波。
- 基础与细节梯度在统一增益和坡度限制前合并；Jacobian 差分尺度 `0.06` 与 LOD 区间 `0.06..0.28` 独立。
- 新增固定 CPU 数值回归，约束峰值密度、方向分布、空间相关、脊线宽度、峰间距、能量、确定性、连续性和世界重基准不变性。

### 验证状态

- 两份源码契约、50 项 JUnit、强制 Shader 编译和完整离线构建通过；本地构建产物 `caustica-0.4.3.jar` 为 `21,089,743` 字节，SHA-256 `B62EAAA522520DEFEAC594DC7699086FEDB7386FD1092484B88C40042FBCE8C9`，内嵌版本为 `0.4.3`，但 JAR 不纳入源码分支。
- 参考图水色/焦散验收、Water Fog `0/100/200%` 截图不变性、时序连续性、生物群系检查及 GPU 中位帧时增幅 `<=5%` 仍须游戏内测量。

## 0.4.2 - 2026-08-08

### 深水层次与水波幅度

- 深水基础吸收更新为 `(0.120, 0.095, 0.105)`，保留生物群系吸收 `0.035` 与中性浑浊消光接口。
- 视频设置新增持久化“水波幅度” `0–200%` 滑杆，默认 `100%`；运行时通过 `WorldPush.waterTuning.x` 每帧发布，并保持 ABI 字段顺序。
- 水面/反射使用十二层波，折射使用低频有界八层波，物理焦散使用十二层波；三者分别按独立 gain 与坡度上限消费幅度。`0%` 回退到几何法线并输出中性焦散。

### 折射与焦散稳定性

- Pass A、Pass B 和 Transmission Guide 复用同一 `waterRefractionNormal`；上一帧仅全反射时采用保守 motion 回退，不新增射线。
- Transmission Guide 在有限命中后按真实距离推进 ray cone，并分别以当前/上一帧方向计算折射 footprint，避免后续光学界面的水波 LOD 与 radiance 路径不一致。
- 近岸焦散使用独立 Jacobian 坡度限制和幅度响应；Fresnel、介质栈和玻璃路径未修改。

### 验证

- wavefront water/glass 与 atmospheric volume/weather 源码契约通过；后者同步到 0.4.2 版本和已批准的深水基础吸收基线，未放宽其他断言。
- 本地离线 Gradle `generateShaderRecords compileJava test compileShaders build` 通过；JUnit `45 tests, 0 failures, 0 errors, 0 skipped`，并生成 `build/libs/caustica-0.4.2.jar`。
- 未部署、未复制 JAR，游戏内画面和 GPU 帧时仍待验证。

## 0.4.1 - 2026-08-02

### 大气与体积光

- 视频设置新增独立的大气雾、体积光开关，以及 `0–200%` 大气雾强度。
- 空气段新增解析指数高度雾；仅首个相机空气段执行固定四层太阳/月亮遮挡采样，形成不会随 SPP 或反弹数倍增的体积光。
- 水体和玻璃介质不参与空气雾积分，材质重建 Guide 不写入雾色。

### 天气与云层

- 新增世界锚定、时间平移的动态厚云片；晴天稀疏，雨天高覆盖，雷暴进一步暗化，真实且尊重隐藏选项的闪电信号短时提亮云底与大气。
- 天气与局部云透射同步影响天空、太阳/月亮、星空及 CPU 直射光采样。
- RT 接管世界绘制时保留可被场景遮挡的雨雪几何，并镜像 vanilla 的逐柱距离透明度和雨雪系数。

### 水体

- 基础吸收提高到 `(0.105, 0.034, 0.043)`，浑浊消光提高到 `(0.018)`；环境/方向散射系数调整为 `0.026/0.105`，降低深水可见度并提高水下光束对比。

### 验证

- Atmospheric volume/weather 与 wavefront water/glass 契约、完整 JUnit（45 tests）、Java、Shader 和完整 Gradle 构建通过；最终只读审查无 Critical/Important。
- `caustica-0.4.1.jar` 已部署到测试实例，0.4.0 已禁用且源/部署 SHA-256 一致；游戏内视觉与性能验证待执行。

## 0.4.1 Task 5 - 2026-08-02

### 新增

- 新增不可变 `RtWeatherSnapshot`，防御复制 vanilla 雨雪柱、强度、半径与帧号，并提供可单测的重基准交叉 quad 转换。
- 新增 rain/snow standalone bindless 纹理注册和 primary-only 动态天气 BLAS。

### 修复

- RT 取消 vanilla 世界渲染时不再丢失降雨/降雪；天气使用 any-hit 随机 alpha，并由同一 TLAS 中的地形、建筑和水面正确遮挡。
- 天气捕获不依赖实体或粒子选项，关闭 RT 粒子不会让雨雪消失。
- 雨雪柱恢复 vanilla 约一方块宽度，并按相机距离、天气半径及 rain `1.0`/snow `0.8` 系数计算逐柱 alpha；零半径安全退化为远端 alpha。

### 验证

- Focused JUnit、Atmospheric volume/weather 契约、`compileJava` 和 `compileShaders` 通过；未部署，游戏内验证待执行。

## 0.4.1 Task 3 - 2026-08-02

### 新增

- 增加世界锚定、时间平移的三 octave 非规则厚云片；晴天保持稀疏薄云，雨与雷提高覆盖和厚度。
- 增加 CPU/Slang 共用的天气直射光透射常量与公式。

### 修改

- 天气衰减同步作用于 active sun/moon radiance、天空大气、天体圆盘、星空和云底辐射；CPU 额外镜像当前视点至 active 天体的局部云透射。
- `weather.z` 改为通过 `ClientLevel.getSkyFlashTime()` invoker 获取的真实闪电脉冲，遵守 `hideLightningFlash`；云高按 terrain Y 重基准后传入 Shader。
- 新增独立全值 `cloudAnchor`，消除复用取模水波锚点造成的边界跳变；极远坐标仍受 float 精度限制。
- 云层在近水平线和最大交点距离前连续淡出，避免方向阈值硬切。

### 验证

- Atmospheric volume/weather 与 wavefront 契约、ABI 生成、Java 主代码和 Shader 编译通过；JUnit 因离线缓存缺少 5.12.2 未执行，完整构建及游戏内视觉验证待执行。

## 0.4.0 - 2026-08-02

### 修复

- 删除会生成多个错位遮挡轮廓的三点整段平均，改为 8 层、最大 48 方块的逐段单次散射积分。
- 每层分别计算相机透射、太阳/月亮几何可见性和采样点至水面的 Beer-Lambert 光程，使遮挡沿视线延伸为光束。
- 分层位置随帧抖动并由现有时间重建收敛，避免 48 方块长水段留下固定的 6 方块阶梯轮廓。
- 方向散射线性使用主光实际 RGB 与强度；仅新增浑浊消光参与散射，不再把基础吸收误当作悬浮粒子散射。

### 水色与可见度

- 基础吸收调整为红通道最强、蓝通道略强于绿通道，使深水保留克制的翠绿色而不是单调亮蓝。
- 浅水散射使用琥珀色，随光学深度平滑过渡到低饱和翠绿蓝青。
- 水雾强度同时增加近中性的浑浊消光；`0%` 保留基础水体吸收，`100–200%` 逐步降低远处水底可见度并增强丁达尔效应。
- Pass A、Pass B 和 Transmission Guide 统一使用同一有效消光。

### 验证

- 失败契约先确认 0.3.9 无法满足新积分要求；实现后水体/玻璃契约、完整 Shader 编译、Java/JUnit 与完整 Gradle 构建通过。
- 独立代码审查的两轮 Important 问题均已修正；最终 JAR 已部署到测试实例，0.3.9 已禁用。
- 每个有效水段最多新增 8 条主光遮挡射线；运行时帧时和最终视觉仍需游戏内验证。

## 0.3.9 - 2026-08-01

### 修复

- 将水段中央的一次二值太阳/月亮遮挡查询改为 `1/4`、`1/2`、`3/4` 三点分层平均，避免陆地树木等遮挡物被整体复制成水下硬剪影。
- Pass A 与 Pass B 共用同一遮挡积分函数，保持潜水首段、反射与折射分支的一致性。
- SPP≥3 时把完整的三点组分摊到路径样本；余数样本仍执行完整三点平均，因此所有 SPP 都严格等权且避免无意义的三倍重复查询。

### 新增与调整

- 视频设置新增 `0–200%` 水雾强度滑杆，默认 `100%`；同时缩放环境水雾与方向丁达尔效应，`0%` 时跳过额外遮挡光线。
- 水雾总开关继续保留；Beer-Lambert 深度吸收不受开关或强度滑杆影响。
- 轻微降低绿色通道吸收并提高深水散射的绿色分量，使深水由纯蓝更自然地偏向蓝绿色，浅水保持克制。

### 验证

- 水体/玻璃契约测试、Shader 编译、Java/JUnit 与完整 Gradle 构建通过；最终 JAR 已部署，游戏内视觉验证待执行。

## 0.3.8 - 2026-08-01

### 新增

- 视频设置新增默认开启的“水体雾气”，可在游戏运行中即时开关。
- 水段散射新增 Henyey-Greenstein 式有界前向相函数，并在最长 `64m` 的水段中点向当前太阳/月亮执行一次遮挡查询，形成可被建筑和地形截断的水下丁达尔光束。
- Pass A 将相机至首个水面/玻璃界面的水段散射写为单次像素前缀，Pass B 在分支平均后再合并，避免潜水视角漏算或反射/折射双算。

### 行为与兼容

- 关闭水体雾气仅跳过环境雾和丁达尔散射；Beer-Lambert 深度吸收、水色、焦散、反射、折射和 Transmission Guide 保持工作。
- 水体雾只在当前路径介质为水时计算；后续空气高度雾/体积光将使用独立空气介质路径，不重复积分同一段距离。
- 开启选项时，每个有效水段最多新增一次遮挡射线；无主光或极短水段跳过查询。

### 验证

- 水体/玻璃契约测试、Shader 编译、Java/JUnit 与完整 Gradle 构建通过；JAR 已部署，游戏内视觉验证待执行。

## 0.3.7 - 2026-08-01

### 修复

- 将浅水焦散有限差分范围从 `0.22m` 降至 `0.08m`，恢复短波在近岸水底的聚焦细节。
- 对一至三格浅水中相对中性值的物理聚焦增加有限对比，保留原有亮度上下限和深水过滤。
- 水体吸收改为红强、绿中、蓝弱的光谱基线，生物群系颜色仅保留较低权重。
- Pass B 新增被吸收能量约束的轻量环境散射，由浅水琥珀平滑过渡到低饱和蓝青。
- 散射复用既有光学状态，不增加第二次指数运算；无主光时不凭空增加散射辐亮度。

### 性能与范围

- 不增加光线、纹理采样、波谱层数或路径队列大小；Fresnel、反射、几何折射和玻璃路径保持不变。

### 验证

- 水体/玻璃契约测试与 Shader 编译通过；游戏内色彩和近岸焦散待验证。

## 0.3.6 - 2026-08-01

### 修复

- 删除宏观波与微观涟漪的规则方向族以及 `1.5` 倍等比波长序列。
- 改用统一的 12 层非谐波解析频谱，每层具有独立方向、相位、能量和陡峭度。
- 为每层波加入不同尺度和速度的二维波峰弯曲，并完整传播空间与时间解析导数。
- 水面法线、时间重投影和物理 Jacobian 焦散继续共享同一频谱，不增加人工焦散贴图。
- 当帧间隔超过 `0.05` 秒时精确计算上一帧波形，避免短波的一阶回推在卡顿后产生错误运动向量。

### 未修改

- Fresnel、反射强度、稳定几何折射、深水吸收颜色和玻璃路径保持不变。

### 验证

- 自然频谱、完整时间导数及长帧间隔回退契约通过；游戏内动态网格消除效果待验证。

## 0.3.5 - 2026-07-31

### 修复

- 将四组宏观波改为两组近风向与两组交叉涌浪，打散物理焦散中的平行弯曲亮带。
- 保持微观涟漪、焦散算法、反射、折射和深水颜色不变。

### 验证

- 契约测试确认新方向集合存在，旧的近风向集中公式已移除。
- 游戏内视觉效果待验证。

## 0.3.4 - 2026-07-31

### 修复

- 删除 0.3.3 造成明显规则网格的三层正弦艺术化焦散。
- 恢复以双层水波 Jacobian 为唯一图案来源的物理焦散。
- 使用 `0.72` 幂曲线柔化物理聚焦，并将输出限制为 `0.45–3.2`。

### 未包含

- 本版尚未调整水面反射可见度和深水蓝绿色层次。

## 0.3.3 - 2026-07-31

### 新增

- 新增三层世界固定艺术化焦散亮纹，并与现有物理 Jacobian 聚焦混合。
- 新增焦散稳定光源方向、深度淡出和能量边界契约测试。

### 修改

- 焦散使用未抖动的太阳/月亮主方向，软阴影随机方向仅控制可见性。
- 物理焦散有限差分范围随水深增大，使深水亮纹逐渐柔化。
- 焦散在深水和低光源角度下趋于中性，并限制在 `0.35–4.0`。
- 前后表面路径先从抖动阴影射线恢复垂直水深，再使用稳定主光方向重建焦散位置。
- 构建版本由上游默认 `0.1.0` 调整为项目版本 `0.3.3`。

### 验证

- 水体/玻璃契约测试、焦散 mutation 检查、Shader 编译、JUnit 和完整 Gradle 构建通过。
- 独立复审未发现剩余高/中严重度问题。

## 水体美化 Task 1 - 2026-07-31

### 新增

- 将水面波谱拆分为 4 层宏观波浪和 6 层交叉微观涟漪。
- 为双层波形职责增加 Shader 源码契约测试。

### 修改

- 宏观波保留长波、主风向与波峰 meander，负责反射轮廓。
- 微观涟漪降低斜率并采用两组交叉方向，负责高光细节。
- 两层波继续共用世界锚点、footprint LOD 和解析时间导数。
- 水体折射仍使用几何法线，未改变 Wavefront ABI。

## 第一阶段 - 2026-07-30

### 新增

- 基于官方 Wavefront 上游快照建立独立移植底座。
- 新增水体/玻璃 Shader 行为契约测试。

### 修改

- Pass B 在命中/未命中分支前统一计算传播距离并应用当前介质吸收。
- Transmission Guide 按每段传播距离应用体积吸收。
- 水体折射改用几何法线，动画法线继续用于 Fresnel 与反射。
- 折射失败时将 Fresnel 权重设为全反射。
- 将 Pass B 的零距离有效命中与负值 miss 哨兵分开处理。

### 修复

- 修复深水和透过玻璃观察时缺少连续体积吸收的问题。
- 修复玻璃 Guide 同时执行体积吸收和界面 tint 导致的重复染色。
- 缓解水面动画法线造成的高频折射抖动与时间重建涂抹。
- 加固契约测试的函数范围和语义顺序检查，避免跨函数匹配假阳性。

### 未包含

- 未移植 `minecraft:light` 专用点光源功能。
- 未移植离线累积功能。
