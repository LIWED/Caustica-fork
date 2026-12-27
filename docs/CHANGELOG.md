# 更新日志

- 2026-12-27 [0.6.3](https://github.com/LIWED/Caustica-fork/releases/tag/v0.6.3) 发布双平台 JAR，包含 Gemini 光追优化、干场景水体优化和可选 FG Lite。保留 HPWater、HanPi Volume Cloud 署名和两份许可。[版本对照与已知限制](performance/2026-12-27-gemini-sync.md)

- 2026-12-27 固定 DH 原生着色器测试资源的原始字节，消除 Windows 和 Linux 检出差异。

- 2026-12-27 修复 Windows CI 的 Vulkan 头文件获取步骤。打包任务从 Modrinth 获取指定版本的 Sodium、Distant Horizons 并校验 SHA-256，DLSS SDK 对齐 Gemini 合并包的 310.9.16。

- 2026-12-27 `0.6.2+mc26.3.gemini1` 合并 Gemini 至 `8fa829e8`，引入光追队列压缩、反弹与天空专用管线、干场景焦散休眠、PSR 景深及运动模糊处理和默认关闭的 FG Lite。保留可选 Sodium、Wall1、HP 云水与 Reflex 等待保护。[验证和限制](performance/2026-12-27-gemini-sync.md)

- 2026-12-27 [0.6.2](https://github.com/LIWED/Caustica-fork/releases/tag/v0.6.2) 汇总可选 Sodium 适配、FG 呈现等待修复、墙面修复、水体和体积云更新。发布包新增 HPWater 署名及 MPL 2.0 全文，保留 HanPi Volume Cloud 署名、许可和对应源码链接。

- 2026-12-27 `0.6.1+mc26.3.wall1.sodium6` 复用区段快照中未受编辑影响的挡雨高度，增加扫描与复用列数统计。保留原有 Sodium 可选路径，方块状态仍使用 RT 自身的只读缓存。[第五阶段对照及限制](performance/2026-12-27-sodium-snapshots.md)

- 2026-12-27 `0.6.1+mc26.3.wall1.sodium5` 按 RT 地形、流体、实体和手持物引用激活动画贴图，保留镜头外的反射与透射来源。无 Sodium 可运行，全量标记可通过 JVM 参数恢复。[第四阶段实测](performance/2026-12-27-sodium-animations.md)

- 2026-12-27 `0.6.1+mc26.3.wall1.sodium4.fg1` 在 Reflex 生效时检测持续的 FG 真实帧呈现阻塞，必要时恢复帧首等待。保留节拍平顺、插帧顺序、Sodium 可选路径与用户配置。[JFR 对照及限制](performance/2026-12-27-fg-present.md)

- 2026-12-27 `0.6.1+mc26.3.wall1.sodium4` 合并重叠区段通知，恢复被打断的相邻更新。方块实体排序前过滤当前没有渲染器的对象，保留画质、实体上限、Wall1 与第二阶段上传预算。新增[压力地图分析与复测结果](performance/2026-12-27-ihou.md)。

- 2026-12-27 合入 Wall1 `57719315`，保留可选 Sodium 兼容与 UI9。第二阶段优先派发编辑、玩家所在列和光照更新，跳过纯空气任务，提前取消过期构建。地形上传默认每轮 2048 KiB，单个超大区段可独占一轮。新增帧统计和[对照说明](performance/2026-12-27-terrain-streaming.md)。

- 2026-12-27 完成 sodium2 独占复测及本地部署。保留 Sodium 0.9.4 启用、SGVK 禁用及既有配置。无 Sodium 与带 Sodium 均通过光追开关和资源重载验证。[测试记录](performance/2026-12-27-sodium-terrain.md)

- 2026-12-27 `0.6.1+mc26.3.ui9.sodium2` 在 `cc99eb30` 上减少光追期间 Sodium 0.9.4 的重复地形构网和上传。保留方块实体区段，回退时重新调度缺失网格。无 Sodium 或版本不匹配时不加载地形优化。可用 `-Dcaustica.sodium.skipRaster=false` 单独关闭该优化。
- 2026-12-27 修复光追重新启用与资源重载同时发生时，材质和地形互相等待、实体帧列表沿用旧 GPU 时间线值的问题。

- 2026-12-27 Wall1 改进间接漫反射棋盘格加速。近处无直射光时完整追踪首次反弹，足迹较小或直射光充足时保留加速。新增中英文提示和 Novigrad 墙面亮度回归脚本。

- 2026-12-27 从 `64a41bde` 移植 Sodium 可选配置入口与测试，连接 UI9 分栏菜单。保留原版视频设置入口。UI9 原有类、75 个着色器和 3 个原生 DLL 与上一包逐字节一致。

- 2026-12-27 UI9 将 163 项设置整理到 10 个主题。左栏切换主题，右栏折叠分组，支持搜索名称或配置路径、水面模式筛选和相关设置跳转。底部全局重置和分组重置均需按住 Shift 左键点击，显示操作结果并保存。

- 2026-12-27 README 新增中英文第三方技术致谢，列出 HPWater 的 MPL 2.0 来源、v0.6 与 v0.6.1 源码，以及 HanPi Volume Cloud 的独立实现和附加署名许可。

- 2026-12-27 HPC7 增加七项云层 GPU 计时与分析脚本。屏幕低云采用编译期专用路径，环境云图以双采样循环复用密度代码。严格匹配时复用四张世界空间图，保留原积分、阴影与时域精度。[性能和画质对照](weather/hpc7.md)

- 2026-12-27 HPC6 修复中心射线漏采云边时的距离与风向重投影，更新质量档位说明。部署与回放默认使用独立的 26.3-caustica-gpt 实例，回放从该版本读取游戏、Fabric Loader 与 Mixin。[HPC6](weather/hpc6.md)

- 2026-12-27 HPC5 增加雨后平行光柱。基于分层云影生成局部透光图，在空气中沿日光方向投出受地形遮挡的光柱。新增独立开关，可切回原来的向阳增强。[实机与回归](weather/hpc5.md)

- 2026-12-26 HPC4 新增「HP 层积云」「HP 中高云」「分层天气演变」，默认开启。低云形成相连云团，中层出现弯曲云排，高层混合卷云和冰晶斑块。停雨后低层优先露出缺口，保留用户指定的层数和消散时间。[实现与对照](weather/hpc4.md)

- 2026-12-26 HPC3 新增「云形与细节 → HP 云型轮廓」，默认开启。自主生成 128 × 128 云型表，低云按高度、对流和云核位置混合三种轮廓，调整云缘侵蚀，改善穿云稳定性。可关闭以恢复 HPC2 轮廓。[说明与对照](weather/hpc3.md)

- 2026-12-26 HPC2 增加「HP 云层边界受光」。使用天气图云顶坡度、局部云高和同层遮挡调制低云日光漫射，保留原算法与 HPC1。新增坡向、缓存边缘和体素云塔跳过回归。[三档对照](weather/hpc2.md)

- 2026-12-26 HPC1 新增「云光与云影 → HP 体积云漫射」，按 HanPi Volume Cloud 的 phi_fwd 推导计算低云内部日光。默认开启，复用「云内漫射」强度，可切回原算法。增加漫射、月光与透射率回归，随包附署名和许可。[实现与对照](weather/hpc1.md)

- 2026-12-26 HPWater 新增「波高缓存」，默认开启。使用 GPU 共享相机附近三维水面的当前和前帧顶点高度，保留远景回退和原有光子焦散。新增 waterHeights 计时与边界回归。[港口对照](weather/water14.md)

- 2026-12-26 新增可选「水面间接光」采样档位，默认完整，均衡和性能档仅减少水面分裂后部分漫反射续追。原有曝光、日照和全局反弹默认值保持不变。[实测](weather/water13.md)

- 2026-12-26 HPWater 光子焦散与当前波面、雨纹和物理波联动，抑制孤立亮点。无扰动的静水停止模拟与光子派发，新增 waveGrid 和 waterPhotons 两项 GPU 计时。[港口复测](weather/water-focus12.md)

## Gemini 分支 8fa829e8

- 2026-12-27 `wavefront-compact-p3-fglite` 基于 Phase 2.1 实机 Nsight GPU Trace `java_2026_12_27_14_48_17.ngfx-gputrace`（验证干场景焦散成功关停，整帧 `22.917 → 17.503 ms` / `+30.9% FPS`，Caustica Core `14.902 → 9.485 ms` / `-36.4%`）实施 **Phase 3 无损光追核心优化** 与 **DLSS 帧生成轻量模式（FG Lite）实时开关**：① `sharc_resolve.comp.slang` 将 `key == 0u` 早出前置到 `accum`/`visAccum`/`indAccum` 读取之前，跳过约 85% 空槽位显存读取（寄存器 `37 → 36`）；② `lighting_ris.slang` 合并 `risInitialWithBudgetAndContext` 重复评估尾部，配合 `world_direct.comp.slang` 收缩 `sharcCfg` 作用域并移除存活 `sharcVisAccumAddr`，使 `world_direct_near.comp` / `world_direct_near_volume.comp` SASS 分别缩减 `8.3 KB` / `6.7 KB`；③ `shadow_query.slang` 延迟 `visibilityInline` 中 `CandidateTriangleBarycentrics`/`CandidateTriangleRayT` 至实际使用分支并为辅助内联 `RayQuery` 补齐 `RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES`；④ `world_indirect_bounce.rgen.slang` 压缩跨 `TraceRay` 存活态（`packedPix`、`pathState` 位标志、`prevRisCtx` 10-bit 符号扩展 + FP16 打包）并仅外提极冷的 `underwaterSolarModifierBounce`/`shadeBackSssSolarBounce`（保持 `stepDielectricBounce` 内联），使 `world_bounce_near_ser` 与 `world_bounce_near_volume_ser` 的 `rgenStack` 由 `160 B` 降至 **`128 B`（−20.0%）**；⑤ `world.rchit.slang` 增加 `pageFeatures != 0u` 与晴干早出守卫；⑥ `segment.slang`、`world_primary.rgen.slang`、`RtDisplayPipeline.java`、`RtComposite.java` 与 `RtCompactionLayoutTest.java` 复用 `COMPACT_HEADER_BYTES` 尾部 `48..63` 偏移实现干场景 `waterHighlights` 零写入与 `water_glint.comp` 零工作组间接分发（出入水首帧零延迟清零/唤醒）；⑦ 新增 **DLSS FG Lite**（`native/ngx_shim/ngx_shim.cpp`、`NgxLibrary.java`、`CausticaConfig.java`、`RtDlssFg.java`、`RtComposite.java`、`RtVideoOptions.java`、`en_us.json`、`zh_cn.json`）：通过官方 NGX SDK `310.9.16.0` 参数 `DLSSG.LiteCandidateBlendingEnabled`、`DLSSG.UserInterfaceRecompositionEnabled` 与 `DLSSG.ResourceNeverProvidedFlags` 实现可实时热切的轻量帧生成（默认关闭，开启后省略 HUDless 拷贝与 UI 重合成以降低 FG 开销），重编 `ngxshim.dll`（导出 `ngxshim_create_dlssg_ex`）。JUnit 406/406（86 类）、11 项 Python 回归（不含早先已存在夹具失配的 `test_light_presample.py` 与 `test_solar_brdf_finite.py`）、SPIR-V 83/83 及 RTX 4060 无头 250 轮像素逐位一致压测全通过。

- 2026-12-27 `wavefront-compact-p21` 基于 Phase 2 实机 Nsight GPU Trace `java_2026_12_27_13_47_35.ngfx-gputrace`（验证 Pass B1 `world_direct` 寄存器 `96 → 80`、占用率 `28.6% → 38.5%`、`sharcSegmentClearInline` 减半 `-53.8%`，Pass A+B1+B2 合计 `8.267 → 7.613 ms` / `-0.654 ms`，同时定位水面 1 像素布尔门控被街景远景水缝与粗糙高光误唤醒，在 `hpWaterCausticLookupAddr = 0` 采样时仍空跑 `1.510 ms` 焦散）实施精确像素计数门控修正：① `hpwater_types.slang`、`world_primary.rgen.slang`、`world.rgen.slang` 移除水面命中处 1 像素布尔标记（恢复 Pass A 零额外开销），改为仅在 `world.rgen.slang` 阳光水底焦散查表且 `showCelestial && rayConeSpread < 0.02` 时调用 `hpWaterMarkCausticVisible()` 做上限 `256` 原子像素计数；② `RtHpWater.java` 增设 `CAUSTIC_VIS_PIXEL_THRESHOLD = 48`（约 7×7 像素 / 0.004% 屏）及 `isCausticVisibilityTriggered()`（同步扩充 `RtHpWaterTest`）；③ `hpwater_caustic.comp.slang` 为 `rq1`/`mrq`/`rq2` 补齐 `RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES`。JUnit 406/406（86 类）、5 项 Python 回归、SPIR-V 83/83（0 违规）及 RTX 4060 无头 250 轮 VVL/像素一致性压测全通过。

- 2026-12-27 `wavefront-compact-p2` 基于 Phase 1.5 实机 Nsight GPU Trace（`java_2026_12_27_12_49_55.ngfx-gputrace`，验证整帧已由 `22.917 → 18.859 ms` / `+21.5% FPS`、Caustica Core `14.902 → 10.855 ms` / `-27.2%`、Pass B2 `7.790 → 3.407 ms` / `-56.3%`）实施 Phase 2 三大零画质损失性能优化：① **干场景 HPWater 光学可见性门控**（`hpwater_types.slang`、`hpwater.slang`、`world_primary.rgen.slang`、`world.rgen.slang`、`RtHpWater.java`、`RtComposite.java`、`RtHpWaterTest.java`）：`HpWaterConfig` 扩展至 `224 B`（`WorldPushData` 保持 `1744 B`），新增 `HPWATER_FLAG_CAUSTICS_FALLBACK`（`16u`）、`hpWaterMarkVisible()` 与 4 槽 `64 B` 主机可见标志环 `visibilityBuf`（附带 `RAY_TRACING_SHADER → HOST_READ` 屏障），仅在主射线水面、光学链（`showCelestial`）镜面/玻璃内水体或水下焦散及 CPU 潜水态下唤醒（屏蔽翻越屋顶的不可见漫反射弹射），具备 6 帧加载/传送预热与 12 帧防抖迟滞；干场景下跳过光子焦散三 Pass（`-1.39 ms`）与全干 `64×64` 盒波动方程，同时在不可见漫反射或急转入水首帧无缝启用 `hpWaterFarFieldCaustic` 解析 RGB 色散焦散（零黑闪）；② **Pass B1 SHaRC 防漏光射线阈值校准与权重剪枝**（`shadow_query.slang`）：`sharcTapNeedsClearance` 相对阈值由 `0.015` 提至 `0.14`（保留 `+ 1.0e-5` 暗室封严底限），增加 `w10/w01 > 0.005`、`w11 > 0.01` 邻域探针/射线剪枝，并为 `visibilityInline` / `sharcSegmentClearInline` 添加 `RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES`；③ **Pass A / `world.rchit` 与 `srgbToLinear` 热点提速**（`world.rchit.slang`、`math.slang`）：标准水体（无 LabPBR `_s`/`_n`）早出跳过 `uv0..uv2`、`HitTriangleVertexPosition(0..2)`、`GetDimensions` 与 LOD 计算（逐位等价）；`rayConeTextureLod` 改用平方边长消除 6 次 `sqrt()` SFU；`srgbToLinear` 改为最大误差 `1.7e-5` 的 `t²`-加权 `sqrt(t)` 三次多项式。JUnit 406/406（86 类，含新增 6 场景门控单测）、5 项 Python 回归、SPIR-V 83/83（0 违规）及 RTX 4060 无头 250 轮 VVL/像素一致性压测全通过。

- 2026-12-27 `wavefront-compact-p15`（已实机 Nsight `124955` 验收：整帧 `22.917 → 18.859 ms` / `+21.5% FPS`，Pass B2 `7.790 → 3.407 ms` / `-56.3%`）基于 Phase 1 实机 Nsight GPU Trace（`114720`/`114734` vs `184802`，确认 Pass B2 已降 `-3.07 ms / -39.4%` 并零崩溃运行 4,000+ 帧）与 RTX 4060 `VK_KHR_pipeline_executable_properties` 实施 Phase 1.5 无损编译与 L1 I-cache 优化：① `build.gradle`、`world_direct.comp.slang` 与 `shadow_query.slang` 移除全部 4 份 `world_direct*.comp` 的 `-DCAUSTICA_OUTLINE_RAYGEN=1` 以及热函数 `visibilityInline` / `sharcReadIndirectIrradBilinearGuarded` 的 `[noinline]`（NVIDIA Ada 驱动指标从 `128 regs / 272 B lmem / 12,544 B smem` 恢复至 `96 regs / 32 B lmem / 9,984 B smem`，消除 Phase 1 Pass B1 `+2.25 ms` 回归与 9.1× `Branch Resolving` 停顿）；② `sharc.slang` 恢复 `sharcDepositSplit` 内联（同时保留 HPWater/水体/体积云/空气雾/雨纹/SSS/动态光等全部冷路径 `[noinline]`）；③ `world_indirect_bounce.rgen.slang` 将循环内双追踪点重构为单 SER 调用点 `traceRadianceReordered` + 循环外不可达 `worldPush.maxBounces == 0xFFFFFFFFu` `traceRadiance` 守卫，消除造成 `44.6% Stalled on No Instructions` 的双续体 L1 I-cache 抖动并将 `group0Stack` 从 `192 B` 降至 `160 B`（基线 `896 B`）；④ `RtWorldShaderVariantTest` 新增 4 份 `world_direct*.comp.spv` 零 `DontInline` 回归护栏。JUnit 405/405（86 类）、5 项 Python 回归、SPIR-V 83/83（0 违规）及 RTX 4060 无头 250 轮 VVL/像素一致性压测全通过。

- 2026-12-27 `wavefront-compact-p1-fix` 修复 `wavefront-compact-p1` 在 NVIDIA 驱动 `621.24`（RTX 4060 / Ada）进世界触发 `VK_ERROR_DEVICE_LOST`（`IP_INVALID` / `Shader Instruction Error` @ `world_indirect_bounce.rgen.slang:213`）的编译器代码生成崩溃：① 通过 NVIDIA Aftermath 厂商故障转储解码与本地 RTX 4060 14 组无头 Vulkan 对照矩阵证实：当 `RayGenerationKHR` 模块在循环内调用 `OpReorderThreadWithHitObjectEXT` + `OpHitObjectExecuteShaderEXT` 且模块内零 `OpTraceRayKHR`（唯独 `world_bounce_near_ser` 与 `world_bounce_near_volume_ser` 两份）时，第 2 次弹射续体恢复必现 `IP_INVALID`；② `shaders/world/world_indirect_bounce.rgen.slang` 改为 `bounce == 1` 使用 `traceRadianceReordered`（保留主间接弹射 SER 收益）、`bounce >= 2` 稀疏尾段走 `traceRadiance`（`OpTraceRayKHR`），兼顾性能与零重入安全，并补齐 `RisGridContext prevRisCtx = risGridContextEmpty()` 消除循环头 `OpUndef` Phi；③ `RtWorldShaderVariantTest` 新增 SPIR-V 操作码护栏（断言所有 SER 弹射变体同时具备 `OpTraceRayKHR` + SER 指令）。RTX 4060 无头验证（VVL 0 报错 + 100 轮多弹射水体/动态光压测零崩溃 + 非 SER 像素逐位一致且 `1.433 ms` 优于非 SER `1.496 ms`）、JUnit 405/405（86 类）、5 项 Python 回归、SPIR-V 83/83（0 违规）全通过。

- 2026-12-26 `wavefront-compact-p1` 基于 Nsight GPU Trace `java_2026_12_26_18_48_02.ngfx-gputrace` 实施光线追踪框架 Phase 1 零画质损失性能优化（Pass B2 流压实三轨道精简间接管线 + 全局冷路径 `[noinline]` 外提）：① `RtDeviceBringup` 启用 `rayTracingPipelineTraceRaysIndirect` 与计算着色器 `VK_SUBGROUP_FEATURE_BALLOT_BIT` 能力校验（支持 `-Dcaustica.rt.disableIndirectCompaction` 一键回退传统 2D 路径）；② `segment.slang` 与 `RtComposite` 在 `primaryHitBuffer` 64 B 对齐尾部零结构体膨胀追加 3 组间接命令头与 3 条像素工作列表（复用 `lightGridDims.w` bit 30 `COMPACT_INDIRECT_FLAG`，`WorldPushData` 保持 `1744 B`）；③ `world_direct.comp.slang` 新增 Warp 级子群投票压实 `compactAppendWave()`，将全屏像素互斥切分为 `DONE`（Pass B2 0 线程）、`BOUNCE`（存活不透明弹射像素）、`SKY`（纯空气天空未命中）与 `COMPLEX`（镜面/水体/玻璃/粒子/DH 原生表面/水下）；④ 新建超精简弹射着色器 `world_indirect_bounce.rgen.slang`（8 份变体，编译期剥离 PSR/FG/Guide/Bounce-0/粒子/诊断，`%main` 仅 `8,998` 指令，较原 `40,979` 降 78.0%）与 32 行天空着色器 `world_sky.rgen.slang`（2 份变体，`%main` 仅 `139` 指令、`cullMask = 0` 直达 `world.rmiss`），并通过 `PAYLOAD_CAMERA_CLOUD_PIX`、`visibilityAt()`/`visibilityHandLightAt()` 与 `startPix` 保证 1D 压实分发下的屏幕坐标 100% 等价；⑤ `RtPipeline` 新增独立精简 `bouncePrograms[4]` 管线缓存与 `traceBounceIndirect()`/`traceIndirect()`，`RtComposite` 接入 `vkCmdUpdateBuffer` 命令头复位、`DRAW_INDIRECT | RAY_TRACING_SHADER | COMPUTE_SHADER` 屏障与三段 `vkCmdTraceRaysIndirectKHR`；⑥ `hpwater.slang` 新增 `*Addr(uint64_t configAddr, ...)` `[noinline]` 封装（规避 208 B 结构体按值 ABI 拷贝），外提 `rainRipple`、`hpWaterWaveCrestGlow` 与 `shadeDynamicLightsInline` 并在 `build.gradle` 为 4 份 `world_direct*.comp` 启用 `-DCAUSTICA_OUTLINE_RAYGEN=1`，使 Pass B1 `%main` 由 `20,273` 降至 `7,568`（−62.7%）、Pass B2 复杂轨道由 `40,979` 降至 `25,522`（−37.7%）、Pass A 由 `83,153` 降至 `67,798`（−18.5%）。扩充 `RtWorldShaderVariantTest` 并新建 `RtCompactionLayoutTest`，JUnit 405/405（86 测试类）、`test_rr_guide_math.py` 29/29、PSR 230/230、`test_primary_hit.py` 1024/1024、`test_air_density.py` 100%、`test_lod_rt_shader.py` 246/246、SPIR-V 83/83（0 处 `DontInline->OpTraceRayKHR` 违规）全通过。

- 2026-12-26 `psr-dof-motion-blur` 适配动态模糊、景深与全部 PSR（镜面/玻璃/TIR/历史遮罩及 SDR 2× 帧生成）无冲突同开：① `RtOpticalGuideStatus` 解除 `dof`/`blur` 对 PSR 光学 Guide、`psrVariant()` 与 `fgMirrorMotionAllowed()` 的互斥拦截，同步更新中英文设置提示；② `RtComposite` 在 PSR 开关或选项变化时同步重置 `dofHistoryValid` 与 `fgReset`，并将 `gDisocclusionMask`（`R8_UNORM`，零额外显存）绑定至 `RtDisplayPipeline` 的 `binding 10`（`PUSH_BYTES` 保持 `72 B`）；③ `shaders/display/display.comp` 新增 `sanitizeMotion()`、`opticalDisocclusion()` 与深度+速度双边运动采样 `motionBilateral()`，在 `applyMotionBlur()` 中加入 `gDisocclusionMask` 保护与采样点速度一致性过滤（防镜框/玻璃边/同深度反方向 TIR 接缝串色与假速度拖影），在 `resolveTemporal()` 中加入 `gDisocclusionMask` 历史拒绝与 `NaN/Inf` 守卫。更新 `RtOpticalGuideStatusTest` 与 `RtWorldShaderVariantTest`，JUnit 402/402（85 测试类）、`test_rr_guide_math.py` 29/29、PSR 230/230、`test_primary_hit.py` 1024/1024、`test_air_density.py` 100%、`test_lod_rt_shader.py` 246/246、SPIR-V 73/73 全通过。

## 2026-12-26

- 2026-12-26 在「水面与波浪」新增「0.5 轻量」，支持独立开关 HPWater 交互波并在关闭、HPWater 光子和 0.5 解析焦散间切换。原有经典频谱与 HPWater 配置值保持不变。[设置与实测](weather/water05.md)

- 2026-12-26 0.6.1 修复楼梯和拼接双台阶内部重复散射，保留外露踏面、贴图和雨水遮挡。包含自 0.6 以来的天气、分级设置、独立亮度调节、浮船和贴面透光修复。

- 2026-12-26 合入 Gemini 的贴面光照与浮船修复（`1e760812`、`a587a322`）。修复地毯、台阶和楼梯紧贴光源时的透光，浮船船舱遮水并改善木桨的波面交界。保留四项亮度及干旱区湿润设置。

- 2026-12-26 Caustica 视频设置集中到一个入口，按 3 组 16 页组织。新增 0–300% 的环境光、直接光、间接光和发光方块与实体亮度。露天沙漠和恶地地表湿润跟随「干旱区降雨」。[设置与验证](weather/video8.md)

- 2026-12-26 增加干旱区降雨、动态云量、雨云消散计时、雨后云隙光柱、雷暴云闪、晴日直射对比、太阳辉光和云层受光。保留原版隐藏闪电设置。[说明与对照](weather/weather7.md)

- 2026-12-26 区域天气驱动混合多云塔，按距离过渡到程序云。新增 0–200% 云层柔和度，默认 100%。增加低仰角薄云采样并改进时域重建。[实机对比](weather/nubis6.md)

- 2026-12-26 新增「体素云形」，可选混合、原型、层积云、积云塔和砧状风暴云。构建时烘焙三种新模型和各自的保守距离场，运行时按区域取样。[实机与剖面](weather/nubis5.md)

- 2026-12-26 修复旧存档云层移动停顿和整点跳变，加入「多云塔调度」和「云塔距离场跳空」。首塔仍在启用位置西侧，周边塔共享模型和保守距离场。[验证和限制](weather/nubis4.md)

- 2026-12-26 体积云新增「大范围云群」和「局部体素云塔」两个独立开关。天气带和低云主体变宽。云塔带有东西向通道和悬挑，随风移动，局部替换低云。关闭两项可恢复第二阶段。[实测](weather/nubis3-stage3.md)

- 2026-12-26 新增「云边翻滚与丝缕」开关，默认开启。构建阶段生成独立的周期三维纹理，低云和中云按位置改变细节。关闭时恢复第一阶段侵蚀。保留原天气、卷云和远景曲线。[第二阶段](weather/nubis2.md)

- 2026-12-25 体积云新增「远云增强」和「同层云遮光」，默认开启，可独立关闭。低云沿日光方向补算近距离探针外的遮挡。保留平面云、现有程序云和晨昏设置。[对照与限制](weather/nubis1.md)

- 2026-12-25 新增离线检查 `test_cloud_banding.py --survey-light-depth`，对照两档云量、三个太阳仰角下同层云的远距离遮光。[实验数据](weather/nubis3.md)

- 2026-12-25 晨昏测试版稳定低角度体积云影，降低日落时方块直射，加入环周地平线、分层金黄至橙红的余晖与高空气溶胶散射。背日侧先退色，夜间自动曝光增益进一步受限。[时间轴与实机对照](weather/sunset-20261225.md)

- 2026-12-24 **0.6** 整合体积云、云影、HPWater、泛光、次表面散射、动态光源及玻璃反射与帧生成改进。统一运行包文件名和 Fabric 版本号。下载时选择 `caustica-0.6.jar`。

- 2026-12-24 合并 P45 与 Gemini 的 `sss-smooth-room-seal` 工作区快照。体积云和共享云影与 HPWater、双层碎光、泛光、次表面散射、动态灯、玻璃引导、帧节拍、显存和雨水遮挡更新共存。统一 1680 字节帧数据并更新回归测试。[合并验证](weather/gemini-p45-20261224.md)

- 2026-12-24 P45 新增分层云影图，地面、水面、空气雾共享透射率。新增上层云遮光和云隙光束增强。视频设置提供缓存开关和三项强度控制，保留无缓存回退。[设置与测试](weather/cloud-shadows-p45.md)

- 2026-12-23 P44.5 增加低中云内部漫射、分层日月照度、逆光银边、晨昏暖色和随太阳高度、天气变化的晴空蓝度。增加四个中英文滑块及光照、月相、帧布局与透射率回归。[设置与实机对照](weather/cloud-lighting-p445.md)

- 2026-12-22 新增基于 P44 的[云光照离线实验](research/cloud-lighting-2026-12-22.md)，比较四组光照在正午、日出后和两个落日角度下的变化。只涉及实验和文档。

- 2026-12-21 P44 增加独立云层显示距离、整体高度偏移、自动混合与四种低云形态，以及云塔、云底碎云、风切变、底高起伏、中层和卷云浓度设置。调整长视线与云内采样，新增视距、裁剪、设置读写和云种回归。[设置与对照](weather/cloud-types-p44.md)

- 2026-12-21 P43 引入 512² 低云天气图，分开控制区域云带、云底高度、对流和厚度。主视线、云影及反射共享同一分布。加入天气图边界、坐标重定位、晴雨与四区域采样验证。[回放](weather/cloud-banks-p43.md)

- 2026-12-21 增加低云分布对照脚本、[可拖动剖面的离线交互图](research/cloud-morphology-2026-12-21.html)和[原始资料及指标说明](research/cloud-morphology-2026-12-21.md)。仅研究用途。

- 2026-12-21 P42 改善云底分层线和逆光颗粒。连续调整斜视步距，分开半段采样，统一光照和历史投影位置，限制局部异常亮点。增加步数临界点、逐帧波动和孤立亮点测试。[复测](weather/cloud-stability-p42.md)

- 2026-12-20 P41 在 P40 基础上调整低云云底起伏、云塔和中层云团，新增可选第三层卷云。三层共用基础采样预算，重投影按各层风速与可见贡献混合。增加垂直密度分布、三层预算和设置读写测试。[截图与验证](weather/cloud-decks-p41.md)

- 2026-12-20 P40 增加主天空交错采样、云体距离重投影和局部自阴影，保留有限距离及透明光路。增加云层 GPU 计时与重建回归测试。[实测](weather/cloud-view-p40.md)

- 2026-12-20 `p39-cumulus3` 在上午水面修复 v2 上重做体积云形状和噪声。分开控制低层云团、高层薄云、轮廓与近景云絮。纹理仍为 1 MiB。更新中英文云采样提示，增加旋流和密度场回归测试。[实现及复测](weather/cloud-shape-p39.md)

- 2026-12-20 新增[三个光影包的云层源码分析](research/cloud-renderers-2026-12-20.md)，列出形状噪声、实际层数、采样与重建成本。没有改动运行代码或实例配置。

- 2026-12-23 `sss-smooth-room-seal` 修复体积 SSS 无自然过渡硬截断以及封闭房间边缘漏光、POM 亮纹与偶发闪烁（零额外显存、零结构体膨胀）：① `sss.slang` 与 `shadow_query.slang` 升级厚实体 SSS 为蓝噪声 IGN 56°–72° 散射锥随机游走探测 `sssDiffusedProbeDir()`（替代单条直穿激光射线，柔化块边/墙角与透射树影硬阶跃），严格要求 `exitHasSss` 出射并乘以真实入射余弦辐照 `pow(dot(outwardN, remDir), 0.75)`，新增 $C^1$ 平滑归零边界窗 `sssRangeWindow = (1 - (d/max)^2)^2` 同时包覆 3D 体积透射与正面 Burley 阴影渗光，将厚实体光密与多散射相函数校准至 1 格=1 米真实尺度（`density ≈ 4.6..6.8`、`g = 0.24`、`baseGain = 0.48`）消除 1 格厚雪墙霓虹过曝与截断硬线；② `world_common.slang`、`segment.slang` 与 `world.rchit.slang` 在 `Payload.iorTransmission` 与 `PackedPrimaryHit.surf1.w` 零膨胀编码 14:14 偶数尺度八面体真实几何法线 `geoN`（低 3 位 `7u` 与 `0u` 及 `fgMirrorPlaneKey` `1..6` 互斥，全 6 主轴零量化误差）；③ `world_direct.comp.slang`、`world.rgen.slang` 与 `lighting.slang` 将全部直接/局部/动态/SSS/间接射线起点改为沿 `geoN` 偏置并对正面光照与漫反射/光泽弹射实施 `geoN` 半球硬约束，消除陡峭 POM 凸起侧壁 `dot(n, geoN)·SURF_BIAS < RAY_TMIN` 穿墙漏光与 SHaRC 体素突亮闪烁；④ `shadow_query.slang` 新增表面平行硬件 `RayQuery` 墙面阻断检测的 `sharcReadIndirectIrradBilinearGuarded()`，并将 SHaRC 插槽读写统一改用 `geoN`（陡峭 POM 侧壁 `dot(n, geoN) < 0.70` 不污染平面体素），根治封闭暗室四边 0.25 格线性漏光带。JUnit 366/366（77 测试类）、`test_primary_hit.py` 1024/1024、`test_air_density.py` 100%、PSR 230/230、SPIR-V 68/68 全通过。

- 2026-12-23 `sss-volumetric` 新增完整硬件光追三维次表面散射（SSS）系统（原版纹理与 LabPBR 资源包均开箱生效，零新增显存与零结构体膨胀）：① 新增 `RtSssMaterials.java`，升级 `RtBlockMaterials.java`（检测 LabPBR `_s` 显式 SSS 标记 `FEATURE_SSS_AUTHORED`）与 `RtMaterialRegistry.java`（新增 `FEATURE_SSS_THIN` 并将回退强度/穿透半径/4 类色散谱打包入 `MaterialHeader.extensionOffset`，额外预置玩家/活体皮肤、史莱姆与薄织物实体回退表头）；② 升级 `world_common.slang`、`world_core.slang` 与 `world.rchit.slang`，在 `payload.emissionSss.y` 零膨胀编码 `(sss, isThin, tintMode)` 并解除原 `allowSss = nonSolid` 限制，使实心雪块/蓝冰/蜂蜜/蜡烛/珊瑚/蘑菇/紫水晶/石英/羊毛与生物皮肤同步启用 SSS；③ 新建 `shaders/world/sss.slang`（4 套色散吸收谱、双瓣归一化 HG 相函数、跨 `ndl = 0` 平滑包裹、IGN 蓝噪声 Burley 切面阴影边缘渗光与能量守恒薄叶间接背面透射）并在 `shadow_query.slang` 新增 OMM 兼容的薄叶多冠层穿透 `visibilitySssCanopyInline` 与厚实体 3D 出射测厚防漏光 `visibilitySssSolidInline`；④ 同步接入 `world_direct.comp.slang`（Pass B1）、`world.rgen.slang`（Pass B2，含水面反射/水下焦散/玻璃视角）与 `lighting_ris.slang`（RIS 区域光及手持/掉落物动态光源 3D 厚度穿透）；⑤ 复用 `fogExposureOrigin.w` / `fogExposureDims.w` 传递实时设置，在 `CausticaConfig`、`RtVideoOptions`（光线追踪 → 材质与光照）及 `zh_cn.json`/`en_us.json` 新增 `次表面散射（SSS）`开关、`强度（0%–200%）`与`质量（低/中/高）`三项设置，新建 `RtSssMaterialsTest`。JUnit 366/366（77 测试类）、`test_air_density.py` 100%、PSR 230/230、SPIR-V 68/68 全通过。

- 2026-12-23 `bloom-glints-waves` 参考 `Ray-0.1.0a0-75b70ab-nightly` 新增能量守恒多尺度 HDR 泛光（Bloom）、重做双层水面波光粼粼并新增水波纹数量与波浪起伏幅度实时设置：① 新增 `shaders/display/bloom_down.comp`、`shaders/display/bloom_up.comp` 与 `RtBloom.java`，升级 `display.comp`、`RtDisplayPipeline.java`（binding 9 `bloomTex` + `PUSH_BYTES 64→72` + 高档 4-tap 双三次 B 样条终采）、`RtComposite.java` 与 `RtFrameStats.java`（`frame.bloom`），实现无 Karis 压暗的多尺度 HDR 泛光金字塔（低 4 级 / 中 6 级 / 高 7 级，`LEVEL_DECAY = 0.78` 精确归一化能量守恒，曝光后于 AgX/PQ 色调映射前线性混合，关闭开关时零显存分配）；② `water_glint.slang` 保留原 `waterGlintResponse()` 零改动并新增 `waterSparkleResponse()`（接入 `world_primary.rgen.slang`），以「微毛细风阵 Beckmann 波峰丝滑液面高光 + 4096 周期 2×2 无缝世界锁定双相位长尾针尖星芒」替代旧版密集硬边贴图白点圆斑，配合 HDR Bloom 呈现日间奶油高光丝带与夜间柔和星辉；③ 零膨胀复用 `WorldPush` 偏移 `1044` 填充槽新增 `waterWaveShape`（`WorldPushData.BYTE_SIZE` 保持 `1568 B`），同步在 `hpwater.slang`、`water_packets.slang`、`world_primary.rgen.slang`、`world.rgen.slang`、`guides.slang` 与 `hpwater_caustic.comp.slang` 落地「水波纹数量」（`0%–200%`，默认 `100%` 与 `v5` 逐位一致，超 `100%` 解锁 0.75 m 第 7 档细波并联动焦散细纹与星芒密度）和「波浪起伏幅度」（`0%–250%`，`0%` 跳过 3D 网格步进、`250%` 支持 ±0.355 格涌浪）；④ 在 `CausticaConfig`、`RtVideoOptions` 与 `zh_cn.json`/`en_us.json` 新增 5 项实时视频选项与中英文提示，新建 `RtBloomTest` 并扩展 `RtLightPresamplerTest`。JUnit 363/363（76 测试类）、`test_air_density.py` 100%、PSR 230/230、SPIR-V 68/68 全通过。

- 2026-12-23 `hpwater-lacy-grazing-v5`（实机验收通过）优化 HPWater 低仰角掠射水面倒影清晰度与水底焦散丝网聚焦表现（原经典频谱水面零改动）：① `hpwater.slang` 新增视角自适应掠射滤波 `hpWaterViewSurfaceGrad` 并同步接入 `world_primary.rgen.slang`、`world.rgen.slang` 与 `guides.slang`，以真实掠射透视足迹 `rayConeWidth / max(cosTheta, 0.04)` 消除高频毛细波亚纹素混叠，沿水平视线正交分解斜率并做各向异性衰减与 $C^1$ 物理 Smith 地平线 `tanh` 软压缩（背向斜率严格收束在 `0.86 * cos / (1 + sin)` 内），将掠射倒影触发 `waterReflectionNormal` 断续地平线夹紧/跳变的比例由 `10.65%` 降至 `0.00%`，同时完整保留俯视/陡角 6 档 3D 波纹与双帧连续运动向量；② `hpwater.slang`、`hpwater_caustic.comp.slang`、`hpwater_caustic_filter.comp.slang` 与 `RtHpWater.java` 全面升级焦散聚焦与对比度：采用专用高通 3D 傅里叶焦散波谱 `hpWaterCausticSurfaceGrad`（剔除 8–22 m 大涌浪云块斑，聚焦 `0.92 m` + `0.54 m` 多边形丝网并保留交互波纹/雨滴涟漪）、深度稳焦切平面投影（`0.6–16+ m` 持续紧焦）、收紧色散差 `dEta = 0.015` 保持白金亮丝核心与精致彩虹边缘、升级 À-trous 为暗槽高斯平滑/亮丝锐化自适应核（`luminanceWeight = 4.2`）、引入零漂移窄亮丝整形曲线 `hpWaterShapeCaustic`（峰至 `6.8×`）与 `< 4.5 m` Mip 0 保真，同时收紧 Cascade 0 前移至 `+4 m` + 纯 C0 半径 `r0 < 0.38` 并将 Cascade 1 提密至 `64×64 m @ 6.25 cm/纹素`。JUnit 361/361（75 测试类）、`test_air_density.py` 100%、PSR 230/230、SPIR-V 66/66 全通过。

- 2026-12-22 `hpwater-fourier3d-v4` 修复实机反馈的出水残帧、高空白色大正方形、泡沫方格贴图感、波纹单调/丢失 3D 起伏与深水焦散混沌/衰减距离问题：① 对齐 `world_primary.rgen.slang` 与 `RtComposite.waterLight` 条件并在 `RtComposite` 监测 `lastCameraInWater` 切换触发 `fgReset` 与 `waterShaftHistoryValid = false`，彻底消除关动态水面出水后旧 `waterGlints` 水下散射残留与 FG 插帧残影；② `RtHpWater.computeShoreDistanceField` 对高空全干盒返回 `16.0`（`hpwater.slang` 同步增加四点全干守卫）消除高空 64×64 白色大正方形，将泡沫重写为双旋转域扭曲梯度噪声、极轻柔 `0.32 m` 水线微沫并新增实时选项 `composite.hpwater-foam`（`0%–200%`，默认 `25%`）；③ `water_packets.slang` 仅在顶部新增只读 `waterFieldSample()` 访问器（零改动经典函数），`hpwater.slang` 弃用 6 层解析正弦波，全面回归 `waves.bin` 3D 傅里叶周期波场（完整保留 `1.0×` 整体 3D 上下起伏、波峰压缩与沿视线半格三角求交）并在同一 3D FFT 体积上追加第 6 档自然频散细波（`1.35 m`）与 Band-3 局部高度起伏及自然有机 `0.62×` 浅滩折射；④ `hpwater_caustic.comp.slang` 对接收面切平面加入深度收敛焦距投影（`effT` / `effDispT`）收敛深水焦散宽度与混沌并限制深水 Mip 上限 `1.75`，同时新增实时选项 `composite.hpwater-caustic-depth`（`12–96` 格，默认 `48` 格）并将 `ray2.TMax` 动态扩展至最高 `120 m`；⑤ 补齐 `air_volume_test.slang` HPWater 桩并扩充 `RtHpWaterTest` 高空全干断言。JUnit 361/361（75 测试类）、`test_air_density.py` 100%、PSR 230/230、SPIR-V 66/66 全通过。

- 2026-12-22 `hpwater-tropical-hd1024` 按「清澈热带浅海风 + 高清 1024 双级联 + 柔和岸边浅水泡沫/水纹」重构 HPWater 动态水面与焦散系统（原经典频谱水面仍保持零改动）：① `hpwater.slang` 新增 6 层不可公度域扭曲 Trochoid 尖峰热带短波谱（波长 `0.44–2.35 m`，深水/毛细物理频散，放宽俯视/高空 LOD）与温和 `0.52×` 宏观涌浪融合，并升级 `hpWaterRefractionGrad`（`filteredFootprint ≥ 0.08`、`0.85×` 短波 + `0.75×` 交互波纹、斜率上限 `0.24`），显著增强正上方俯视浅滩的水波与沙底折射可读性；② `hpwater_types.slang`、`hpwater_caustic.comp.slang`、`hpwater_caustic_filter.comp.slang` 与 `RtHpWater.java` 将焦散双级联升级为 `1024×1024`（`2048×1024` 图集，Cascade 0 `32×32 m @ 3.125 cm/纹素`，Cascade 1 `96×96 m @ 9.375 cm/纹素`），统一双级联与远景解析焦散的高频短波足迹，收紧 À-trous 保边滤波（中心 `8/20`、底噪 `0.06`、`luminanceWeight = 2.6`）并用 `pow(raw, 1.12)` + `< 1.5 m` Mip 0 保真 + `dEta = 0.036` 打造纤细高清彩虹焦散丝网；③ `RtHpWater` 在 `fillObstacleMap` 中计算 2-pass Chamfer 2D 岸线/障碍距离场并以 `packHalf2(waterY, shoreDist)` 零额外显存打包进 `obstacleBuf`（同步更新 `hpwater_wave.comp.slang` 解包），`hpwater.slang` + `world_primary.rgen.slang` 结合 Pass A 已求得的水下命中深度实现柔和有机蕾丝岸边白沫、浅滩拍岸细纹与强尾波微沫（仅泡沫像素采样真实日照/云影/建筑阴影，开阔水面零额外射线）。更新 `RtHpWaterTest` Mip 偏移断言并新增 `shorelineDistanceFieldAndHalf2PackingPreserveExactSubBlockDistances`，JUnit 361/361（75 测试类）、PSR 230/230、SPIR-V 66/66 全通过。

- 2026-12-22 `hpwater-fixes-v2` 修复 HPWater 首轮实机反馈的四项问题：① `RtHpWater` 为三缓冲波场环维护独立世界纹素原点 `bufOriginX/Z[3]`（新增 `planSubstepShifts`），`hpwater_wave.comp.slang` 对新进入边界的纹素锁定零初速（`uPrev = uCurr`），彻底消除连续水平飞行时 `prev` 滞后引起的 64×64 矩形内指数棋盘爆波与半格尖刺，同时将 `fillObstacleMap` 垂直搜索带扩展至 `±64` 格内持续跟踪水面；② `RtHpWater` 将焦散双级联锚定在真实水面高度 `waterAnchorY` 并结合水平视线前移（Cascade 0 `36×36 m` 前移 `+8 m`，Cascade 1 `108×108 m` 前移 `+22 m`，射线起点升至 `96 m`），`hpwater.slang` 改用圆形径向宽过渡（`r0 ∈ [0.26, 0.47]`、`r1 ∈ [0.30, 0.48]`）并在外围无缝衔接远景解析 RGB 色散焦散 `hpWaterFarFieldCaustic`，`hpwater_caustic.comp.slang` 对齐两级联尺度与透镜增益，彻底消除矩形焦散硬边与双层割裂；③ 解耦 `RtHpWater.frameCaustics`、`world.rgen.slang`、`world_primary.rgen.slang` 与 `RtComposite.waterLight` 对「动态水面」总开关的强绑定，关闭环境动态水面后实体/船/雨滴交互波纹仍保留 3D 波面位移、碎光与真实 RGB 焦散；④ `hpwater.slang` 恢复完整 `1.0×` Caustica 全局傅里叶波浪基底并移除额外毛细波，消除近远海浪观感割裂。新增 `RtHpWaterTest.horizontalFlightWaveRingStaysWorldLockedAndEnergyStable`，JUnit 360/360（75 测试类）、PSR 230/230、SPIR-V 66/66 全通过。

- 2026-12-22 `hpwater-system` 在完整保留原有经典频谱水面系统（`water.slang` / `water_packets.slang` 零删改，切回经典频谱零额外 GPU 开销）的基础上，参考 [AshenOneArt/HPWater](https://github.com/AshenOneArt/HPWater) 新增面向 Vulkan 光追管线的独立 **HPWater 流体水面系统**（含交互波纹、硬件光追焦散、物理/快速双模式色散与 Rayleigh+Mie 水下光学）：① 新增纯 BDA 类型模块 `hpwater_types.slang`（`208 B` `HpWaterConfig` + `prevSimOrigin`）、统一光学模块 `hpwater.slang` 以及 4 份计算着色器 `hpwater_wave.comp.slang`、`hpwater_caustic.comp.slang`、`hpwater_caustic_filter.comp.slang`、`hpwater_caustic_mip.comp.slang`（复用 `WorldPush.hpWaterConfigAddr` 空闲填充槽，`WorldPushData.BYTE_SIZE` 仍为 `1568 B`）；② `RtHpWater` 实现 `256×256`（`64×64` 格）玩家移窗实时二维波动方程（`1/60 s` 固定步长 CFL 稳定，分离 `shift`/`prevShift` 保障 2 子步移动零伪波，支持玩家/生物/船/掉落物与雨滴激发、岸线与含水栅栏/石柱/半砖子格障碍 Neumann 反射、10% 二次海绵吸波边带以及与 DLSS-RR/FG 精确匹配的 `prevSimOrigin` 垂直运动向量）；③ `RtPipeline.dispatchHpWaterCaustics` + `RtHpWater` 实现 2 级联（`28×28 m` + `72×72 m`）纹素对齐太阳光硬件 `RayQuery` 光子泼溅焦散，提供物理 RGB 三波长色散与快速单通道法线色散双模式、分通道平面折射消零（平水阴影边零彩边）、3D 水下接收面切平面落点、2×2 双线性 `InterlockedAdd`、16×16 LDS 3×3 亮度保边 À-trous 滤波及 4 级级联隔离 Mip 深度模糊；④ 在 `world_primary.rgen.slang`、`guides.slang`、`world.rgen.slang` 与 `water_volume.slang` 接入 HPWater 3D 波面位移、双帧法线/折射梯度、双级联焦散查表、Rayleigh(5%)+Mie(95%) 散射相函数与波峰逆光透射；⑤ 新增 `composite.water-system`（`0` 经典频谱 / `1` HPWater 流体，默认 `1`）、`composite.hpwater-caustic-mode`、`composite.hpwater-ripple-strength`、`composite.hpwater-caustic-strength`、`composite.hpwater-dispersion` 及视频设置「水体」中英文选项。新增 4 项 `RtHpWaterTest` 并扩充 `RtLightPresamplerTest`，JUnit 359/359（75 测试类）、PSR 230/230、SPIR-V 66/66 全通过。

- 2026-12-22 `rain-narrow-blocks-fix`（实机验收通过）修复雨天木栅栏、铁围栏（铁栏杆）、石头柱子（圆石/石砖墙等）及顶部灯笼/锁链/玻璃板等非整格方块正下方地面保持干燥的问题，并将多层玻璃光线/玻璃后 FG 残余问题归档留存（见 `BUGS.md`）：① `RtRainExposure` 新增基于 XZ 水平投影的 `coversHorizontal(VoxelShape)`（复用 `RtFogExposureField.coversProjection(..., 1)` 并提供 O(1) 零分配快路径）、`blocksRain()` 与 `columnRainHeight()`，从 `MOTION_BLOCKING` 起向下穿透栅栏、铁栏杆、石墙、灯笼、玻璃板、门与打开活板门等窄体方块，同时完整保留实心方块、半砖、楼梯、闭合活板门、树叶、玻璃屋顶与水/岩浆的挡雨遮蔽；② `RtRainExposure.clearEdge()` 升级为 `{0.5, 0.125, 0.875}` 三通道侧向探测，消除屋檐下孤立廊柱造成的干燥方格并继续用实心墙/关门/连续玻璃板/连续石墙阻断室内侧向渗雨；③ `RtSectionSnapshots` 在渲染线程维护每区块不可变 `16×16` 有效雨高表缓存（随 `invalidate`/`clear` 失效，消除工作线程直读 `LevelChunk`），`RtRainField` 同步采用 `columnRainHeight()` 避免高杆下方雨丝中断。新增 4 项 `RtRainExposureTest`，JUnit 355/355（74 测试类）、SPIR-V 62/62 全通过。

- 2026-12-21 `fg-behind-glass-fix`（实机改善一般，代码暂保留并归入 `BUGS.md` 留档）修复开启 DLSS-FG 透过前景染色玻璃观察铁块、草丛后方水体/玻璃及次级玻璃侧面时的补帧滞后与抖动（零额外显存）：① `fg_mirror_motion.slang` 新增 `fgGlassBehindMirrorAt()` 与 `fgGlassBehindMirrorInterior()`（`±2 px` 连续平面检查），`guides.slang` + `world_primary.rgen.slang` 复用 `PackedPrimaryHit.surf1.y` 记录玻璃后方镜面与掠射次级玻璃平面键并捕获实体折射表面作为 FG 回退，`world.rgen.slang` 仅在通过 `±2 px` 平面内部检查时提升反射虚像给 FG，彻底消除带纹路/窄高光铁块与窄掠射玻璃侧边的像素级深度/运动跳变（不影响 DLSS-RR 反射清晰度）；② `guides.slang` 在穿过前景玻璃后命中水体（草隙间湖面）或进入未成功求解深层 PSR 的次级玻璃（如次级玻璃侧面 TIR）时立即通过 `directGlassGeometryEx()` 捕获折射后的水面/次级玻璃入口深度与运动，杜绝被 `gv_fgTransExplicit = true` 弹回近距前景玻璃物理墙；③ `resolveSingleTirGuide()` 在 TIR 命中水体/玻璃（`PSR_ENDPOINT_NONOPAQUE`）时同步保留展开后的 FG 虚拟几何。新增 3 项 `scripts/test_psr_actual.py` 回归，230/230、JUnit 351/351（74 测试类）、SPIR-V 62/62 全通过。

- 2026-12-21 `glass-multitir-grazing-floor-split` 针对实机 7 张截图完成四项零栈数组、零额外显存的玻璃/镜面清晰度与动态稳定性修复：① `psr_actual.slang` 新增 `PSR_MAX_GLASS_THICKNESS = 16.0`、`psrGlassDominantMode()`、`psrDirectGlassEligible()`、`psrGlassSlabShiftEx(..., allowEmbedded)` 与 `composePsrChain()`；② `psr_glass.slang` 与 `guides.slang`（`resolveSingleTirGuide`、`resolveTransmittedMirrorGuide`、`resolveTransmissionGuide`）将单跳 TIR 升级为寄存器内 1–4 跳正交内部全反射循环（修复图 1 顶左角部双 TIR 与长玻璃墙多跳反射），支持贴合实心底面/墙面（原版剔除出口面）的精确单界面斯涅尔虚像折射（修复图 6 玻璃柱底部），放宽直视玻璃透射引导至 `F < 0.70`（`~86°`，修复图 2/3 跨 `74.5°` 清晰/模糊突变）并在镜中/二次玻璃消除 `0.25 < F < 0.75` 及 `filter <= 2*F` 死区（能量主导透射/反射无缝切换，修复图 1 顶右面 `75.5°` 与图 4/5 斜角染色玻璃）；③ `world_primary.rgen.slang` 同步接入 `psrDirectGlassEligible(F)`；④ `world.rgen.slang` 复用空闲 `splitRecord` 实现镜面→玻璃首层介质确定性分裂，彻底消除镜中斜角玻璃 1-SPP 菲涅耳随机跳变噪点与移动波动。新增 8 项 `scripts/test_psr_actual.py` 光学测试，227/227、JUnit 351/351（74 测试类）、SPIR-V 62/62 全通过。

- 2026-12-21 `dropped-item-lights` 实现发光方块与发光物品掉落物作为无噪点解析环境光源：① `world_common.slang` 在 `WorldPush` 末尾新增 16 槽 `DynamicLight` 数组与 `dynamicLightCount`（`WorldPushData.BYTE_SIZE = 1568`，设备常量缓存直读，零局部栈数组分配）；② `RtHandLight` 新增 `sampleDroppedLights()` 与 `isEmissiveStack()`，复用 `RtMaterialRegistry` LabPBR 发光解析与缓存采集相机 48 格内可见发光 `ItemEntity`（全部发光方块与 12 种非方块发光物品），支持堆叠数温和增亮、0.45 格同堆聚光（亮度上限 `2.2×` 防爆光）与按 `lum / (d² + 4)` 重要性裁剪至 16 槽；③ `RtEntities` 对发光掉落物清除 `MASK_HAND_SHADOW` 位消除自身几何遮挡同时完整保留主射线、镜面/玻璃反射与日照/RIS 阴影；④ `world_direct.comp.slang`（Pass B1）与 `world.rgen.slang`（Pass B2 `bounce <= 1 || (showCelestial && bounce <= 4)` 与粒子）统一采用手持光+掉落物动态光单阴影射线加权 RIS（单源零方差直算、多源单射线且权重上限 `4.0`、无动态光零额外开销），保留 `PAYLOAD_ENTITY_EMITTER` 漫反射抑制防 firefly。新增 3 项 `RtHandLightTest` 并更新 `RtLightPresamplerTest`，JUnit 351/351（74 测试类）、PSR 219/219、SPIR-V 62/62 全通过。

- 2026-12-20 回退阶段 2 `psr-unified-optical-chain-v2` 实验，恢复阶段 1 `fg-glass-leaves-wedge` 为工作树与本地测试基线：实机 `latest.log`（`1485×818 → 2560×1411`）证实 `PsrOpticalEvent[16]` 动态索引局部数组引发全屏线程 Local Memory 栈溢出（`stage=primary = 4.1–4.3 ms`、`stage=indirect = 11.9–14.8 ms`，整帧退化 ~5 ms），且深层玻璃/角部受限于第 2..N 层 1-SPP 随机菲涅耳方差与 `0.25 < F < 0.75` / 吸光早拒，实机清晰度无改善。工作树已还原至阶段 1，`scripts/test_psr_actual.py` 219/219 通过，本地实例已恢复启用 `caustica-0.5-mc26.3-fg-glass-leaves-wedge-20261220-204444.jar`。

- 2026-12-20 `psr-unified-optical-chain-v2`（阶段 2 修复版，已回退）修复阶段 2 首包因 `DontInline` 函数内调用 `OpTraceRayKHR` 引起的 NVIDIA Vulkan RT 续体栈全屏花屏与 `stage=primary` 退化：移除 `resolvePsrGlass` / `resolveTransmittedMirrorGuide` / `resolveTransmittedOpticalChain` 上的 `[noinline]`，改为仅对纯数学的 `solvePsrOpticalChain`（`trace=False`）加 `[noinline]` 并采用 `inout PsrOpticalChain` 引用传参，同时将 `guides.slang` 内 3 处 `resolveTransmittedOpticalChain` 合并为 1 处共享调用点。全部 18 份 PSR `.rgen.spv` 静态扫描确认 `DontInline + TraceRay` 违规为 `0`，`scripts/test_psr_actual.py` 226/226、JUnit 348/348（74 测试类）、SPIR-V 62/62 全通过。

- 2026-12-20 `psr-unified-optical-chain`（阶段 2）实现统一平面光学事件链求解器与纯镜面/玻璃前缀弹射预算解耦，突破 2–3 层组合上限与正侧面折射/多次全反射限制：① `psr_actual.slang` 新增通用 16 事件 `PsrOpticalChain`、`opticalChainForward()`、`opticalChainInverse()`（2D 切空间 Newton 反向求解，静止/纯旋转零迭代快速路径，天空齐次方向精确映射）与 `solvePsrOpticalChain()`；② `psr_glass.slang`（`resolvePsrGlass`，冷路径 `[noinline]`）与 `guides.slang`（`resolveTransmittedMirrorGuide` + 新增 `resolveTransmittedOpticalChain`，冷路径 `[noinline]`）保留 4 层内平行板/单 TIR 闭式快速路径，遇到非终端 90° 正侧面楔形折射、2–4 次角部内部 TIR、TIR 后侧面折射或超过 4 层玻璃时无缝切入统一事件链求解，并补齐前景玻璃 90° 楔形→镜子/二次玻璃与前景玻璃多次角部 TIR / TIR→镜子/玻璃三条交接路径；③ `world.rgen.slang` 新增 `LOOP_SPEC_PREFIX` 与最高 `+16` 额外纯镜面/平滑介质前缀弹射预算（`maxBounces >= 2` 时最高支持 24 步且穿出后保留完整漫反射 GI，普通漫反射与室内路径 0 额外光线）。`scripts/test_psr_actual.py` 226/226（新增 7 项）、JUnit 348/348（74 测试类）、SPIR-V 62/62 全通过。

- 2026-12-20 `fg-glass-leaves-wedge`（阶段 1，实机验收通过）修复透过玻璃观察多孔方块（树叶）及玻璃正面进侧面出（楔形折射/内部 TIR）移动时的 DLSS-FG 补帧不稳定与拉扯：① `world.rgen.slang` + `guides.slang` 移除玻璃 FG 对 1-SPP 原始噪声亮度（`reflLum > transLum * 1.15`）的逐像素乱切，改为零噪声确定性光学主导切换（高菲涅耳掠射 `F >= 0.50` 或暗吸光玻璃斜角才切反射，常规角度稳定锁定透射虚像，保留水体反射切换与 `F >= 0.05` 下限）；② `guides.slang` 新增专用 FG 光学透射捕获 `captureFgVirtualProjection()`，在楔形折射（含 `PSR_WEDGE_VISIBILITY` 叶片边缘/新显露区）、内部 TIR（含 `PSR_TIR_PREVIOUS_PATH` 与 `PSR_TIR_PREVIOUS_VISIBILITY`，根治虚像深度配物理运动失配）及斜角平行板（`0.25 < F < 0.50`）上输出严格配对的虚像深度与运动向量，并在离线回退无有效虚像投影时显式阻止向 FG 灌入离轴 `interfacePos` 误投影；③ `fg_mirror_motion.slang` + `world_primary.rgen.slang` 复用 `PackedPrimaryHit.surf0` 与 `surf1.w`（零额外显存，不干扰 `surf1.z` 镜面键）实现玻璃 1 像素物理轮廓/90° 折线边界保护（`writeFgGlassMotionWithDepth`）。`scripts/test_psr_actual.py` 219/219（新增 6 项）、JUnit 348/348（74 测试类）、SPIR-V 62/62 全通过。

- 2026-12-20 `psr-multiglass-multimirror` 升级多层染色玻璃与多级镜面反射的稳定性与清晰度：① `world.rgen.slang` 沿纯镜面/平滑介质前缀（`showCelestial && rayConeSpread < 0.008`）推迟俄罗斯轮盘，消除透过 2–4 块染色玻璃及玻璃后多级镜面时的黑点丢帧与放大噪点（零漫反射/室内开销）；② `psr_actual.slang` 新增寄存器内 `PsrSlabStack`（支持 4 层任意轴平行板并自动合并同轴连续板）与 `appendPsrTirPlane()`；③ `psr_glass.slang`（`resolvePsrGlass`）与 `guides.slang`（`resolveTransmittedMirrorGuide` + `resolveTransmissionGuide` `allowStartGlass` 交接）升级为迭代交错光学链，完整支持 `Glass 1..K → Opaque/Sky`、`Mirror 1 → Glass 1 → Mirror 2 → Glass 2`、`Glass 1 → Glass 2 → Mirror 1 → Glass 3` 等任意多反射/多透射组合。`scripts/test_psr_actual.py` 213/213、JUnit 348/348（74 测试类）、SPIR-V 62/62 全通过。

- 2026-12-20 `psr-mirror-glass-tir-wedge`（单次反射/透过实机验收通过）补齐镜面内染色玻璃侧面与「透过玻璃看镜中染色玻璃」两类 PSR 光学引导：① 将 `glassProjectionEye`、`WedgePath`、`wedgeForward/Residual/Inverse/SkyInverse` 及 `writeVirtualPsrGuides()` 抽入 `psr_actual.slang` 共享；② `psr_glass.slang` 的 `resolvePsrGlass()` 新增镜面链后的**单次内部全反射（TIR）**与 **90° 楔形折射**求解并同步写入 `fgReflectionMotion`，消除镜中染色玻璃柱侧面模糊；③ `guides.slang` 的 `resolveTransmittedMirrorGuide()` 新增 `Glass 1 → 1..N Mirrors → Glass 2`（掠射反射、平行板、单次 TIR、90° 楔形）解析，消除透过前景玻璃观察镜中染色玻璃时的模糊。`scripts/test_psr_actual.py` 210/210（含新增 5 项测试）、JUnit 348/348（74 测试类）、SPIR-V 62/62 全通过。

- 2026-12-20 `glass-water-rain-fix`（实机验收通过）修复水面玻璃背后水体消失与雨天浅水底出现水滩两项视觉问题：① `RtFluidMesher` 不再对普通透明玻璃等非遮挡非半透明（`!canOcclude() && !BakedQuad.FLAG_TRANSLUCENT`）镂空方块剔除相邻水面，并在共面接触时施加 `FLUID_CUTOUT_INSET = 2e-4` 防边框 Z-fighting；② `RtTerrainMesher` 为 `TRANSLUCENT` 介质面记录外侧水介质高度/群系水色或空气标记（`TERRAIN_PRIM_OUTSIDE_WATER` / `TERRAIN_PRIM_OUTSIDE_AIR`），经 `world.rchit.slang` 结合垂直面局部 Y 精确判定水位上下并传入 `medium.slang`、`world_primary.rgen.slang`、`guides.slang`、`world.rgen.slang` 与 `psr_glass.slang`，修复水面层玻璃与水下窗 `空气→玻璃→水` / `水→玻璃→空气` 介质错位；③ `RtSectionSnapshots` + `RtRainExposure` + `RtTerrainMesher` 对上方含流体或浸没在含水方块内的表面归零雨露暴露，消除雨天 1 格浅水底水滩同时保留水面雨滴涟漪。新增 `RtGlassWaterBoundaryTest` 及 2 项 `RtRainExposureTest`，JUnit 348/348（74 测试类）、SPIR-V 62/62 全通过。

- 2026-12-20 `fg-pacer-present-queue`（路线 A v3，实机验收通过）修复实机发现的 `RtPresentPacer` 帧率腰斩与高显存占用下放大触发 `DLSS-RR` 降级：① `RtDeviceBringup.reservePresentQueue()` 预留 Graphics 族独立硬件队列（RTX 4060 `family=0 index=1`），`RtPresentPacer.resolvePresentQueue()` 接管全部 `vkQueuePresentKHR` 彻底解耦 `graphicsQueue` GPFIFO 通道串行化，交换链升至 `5` 图，并在节拍平顺激活时于 `RtReflex.sleep()` 自动让出睡眠以实现 100% 硬件并行；② `RtComposite.ensureOutput()` 在 `[old released]` 显存低谷（分配 `+289 MiB` 全屏 RT 目标之前）预创建 `DLSS-RR`，避免 8 GiB 显存满载放大时 WDDM 将新 `DLSS-RR` 落入系统内存。实机同机位对照确认 `pacing=true` 与 `pacing=false` 帧率一致（`41.5–42.9 real FPS / 83.0–85.7 FG FPS`，`actualHoldMs` 精度 `±0.01 ms`，`bpSkips = 0`）、画面丝滑、多次缩窗放大 `rr = 6.5–6.9 ms` 未再暴跌；并最终确认开启 G-SYNC 下的全屏频闪为未认证面板 VRR 极性反转硬件特性。JUnit 344/344（73 测试类）、SPIR-V 62/62 全通过。

- 2026-12-20 `fg-semaphore-pacer`（路线 A v2）根据实机与 `latest.log` 确认 NVIDIA Windows 驱动下 `VK_EXT_present_timing` 与 G-SYNC/VRR Independent Flip 冲突（导致 `vkLatencySleepNV` 50–200 ms 卡顿与真实帧率腰斩），彻底移除 `VK_EXT_present_timing` 并改用驱动无关的独立队列 Timeline 信号量平顺方案：① `RtDeviceBringup.reservePacerQueue()` 预留独立空闲硬件队列（优先 Transfer/Compute）；② 新增 `RtPresentPacer`，在 `graphicsQueue` 尾部打点 `gpuReadyTimeline`，`gen[0]` 立即呈现，`real`（及 MFG 其余生成帧）经 `pacerQueue` 0-cmdbuf `vkQueueSubmit2KHR` 桥接至 `pacedRealSemaphores`，后台线程按物理 GPU 完成间隔 + `RtFrameCadence` 精准延迟放行并支持下一帧提前完成即时唤醒；③ 在 `VulkanGpuSurfaceMixin.destroySwapchain`/`close` 及 `RtContext.waitIdle`/`RtDlssFg`/`RtDlssRr` 全路径接入 `releaseAllPending`/`releaseAndWaitPacerQueue`/`destroySwapchainSemaphores` 防死锁与 `OUT_OF_DATE` 保护；④ `[FG present-rate]` 新增 `avgRealPresentMs`、`actualHoldMs`、`earlyRel`。JUnit 344/344（73 测试类）、SPIR-V 62/62 全通过。

- 2026-12-20 `fg-present-pacing`（路线 A）在 4 图交换链与 WDDM 显存优先级修复基础上实现可实时切换的 DLSS-FG 50/50 呈现节拍平顺：① `VulkanInstanceMixin` 启用 `VK_KHR_get_surface_capabilities2`，`RtDeviceBringup` 启用 `VK_EXT_present_timing`、`VK_KHR_present_id2` 与 `VK_KHR_calibrated_timestamps` 及 `presentTiming`/`presentAtRelativeTime` 特性并在 `probe()` 核验入口点；② 新增 `RtPresentTiming`，基于 `VK_TIME_DOMAIN_PRESENT_STAGE_LOCAL_EXT` 与 `IMAGE_FIRST_PIXEL_OUT` 阶段对 FIFO/FIFO_RELAXED 交换链施加相对呈现间隔，通过 `vkGetSwapchainTimingPropertiesEXT` 自动区分 FRR（带 `NEAREST_REFRESH_CYCLE` 吸附最近垂直同步）与 VRR（精确连续相对时间），保留 Reflex `VkPresentIdKHR` 链；③ 新增防顿挫 `RtFrameCadence`（5 帧中位数 + 快升帧追踪 + 非对称 EMA + `94%` 裕度 + 满刷直通 + `25 ms` 上限 + `vkAcquireNextImageKHR` 拥堵闭环自愈），强制要求 4 图交换链且 RT 启用时提前为 FG 预留 4 图池；④ 新增 `frame-generation.frame-pacing`（默认开）与视频设置「帧生成节拍平顺」实时开关及 `[FG present-rate]` 节拍诊断日志。JUnit 344/344（73 测试类，含新建 9 项 `RtFrameCadenceTest`）、SPIR-V 62/62 全通过。

- 2026-12-20 `vram-priority-resize-fix` 针对 8 GiB 显存放大窗口暴跌至 ~4 FPS（WDDM 降级）及呈现审计隐患落地系统性修复：① `RtDeviceBringup` + `RtContext` 启用 `VK_EXT_memory_budget`、`VK_EXT_memory_priority` 与 `VK_EXT_pageable_device_local_memory`，VMA 大堆块降至 `64 MiB` 并统一 `AUTO_PREFER_DEVICE`；② 热 RT 全屏/渲染目标、`primaryHitBuffer`、`continuationQueue` 与 FG 图像改为 `DEDICATED` + `priority = 1.0`，SHaRC 缓存 `priority = 0.85`，`RtMaterialPageTexture`（1,280 MiB）逐页 `DEDICATED` + `priority = 0.15`（低于 NGX 默认 `0.5`），`ensureOutput()` 在 `waitIdle()` 后立即冲刷退役 GPU 队列，`RtLodScene` 接入 90% 真实 OS 显存预算背压；③ 修复 `RtReflex.suspendUncappedPacing` 传 `null` 空指针异常、`RtComposite.fgInterpolate` 过期 `RtUiOverlay` 注入与前置屏障/切屏 `fgReset`、`fgHudless`/`fgInterp`/`RtWorldOverlay` resize `waitIdle()` 保护以及 FG 4 图交换链扩容。同时通过 `nvapi64.dll` 与录屏/失焦对照定位远古全屏频闪为外接 `HKC G24H2`（48–180 Hz）开启 G-SYNC Compatible / LFC 引起的面板极性反转。JUnit 335/335（72 测试类）、SPIR-V 62/62 全部通过。

- 2026-12-20 `p38-fg-optical-motion` 优化 2× FG 下镜子、玻璃反射与水下倒映水底近距横移补帧滞后与不连续：① `fg_mirror_motion.slang` 解除近距 `|reflected - physical| > 64` 与大范围 `±offset` 回退，改按 `reflectedMotion` 限幅并保留 2 px 窄条边界；② `world.rgen.slang` 补齐镜中发光体、多级镜面、镜中玻璃及非 PSR 反射终端（水/冰/混合玻璃等）的配对虚像深度与运动写入；③ `guides.slang` + `world_primary.rgen.slang` + `world.rgen.slang` 为水下全反射水底倒影、玻璃反射/透射及水上反射接入零额外显存的平面虚像/主导层 FG 深度与运动补偿（`PATH_FG_DIELECTRIC`）。回归通过 JUnit 332/332、SPIR-V 62/62、Python/Slang 9/9。

- 2026-12-20 `p38-water-fixes-v2` 针对实机反馈二轮优化水下体积光束：`water_volume.slang` 升级为 `6/12/24` 采样档位与 `0.45*u + 0.55*u^2` 温和二次拉伸（消除 43 m 单段尾差）并沿用解析 Beer-Lambert 分段积分；`world_primary.rgen.slang` 改用 Jimenez 跨帧 2D 坐标偏移非周期 IGN 蓝噪声替代 4×4 周期 Bayer，静止时域混合降至 `0.0625`；`water_glint.comp` 改用连续双线性参考深度与 `[-2..3]` 对称圆形四次归零核（`r < 2.8`），同步更新 `test_air_density.py` 与中英文提示。回归通过 JUnit 332/332、SPIR-V 62/62、Python/Slang 8/8。

- 2026-12-19 `p38-water-fixes` 修复三项水面与水下视觉细节：① Pass A 对 `waterMeshOffset` 增加纯硬件不透明 `RayQuery` 夹紧，消除岸边水面交界水平黑缝；② `water_volume.slang` 升级为连续指数光学深度分层解析积分，配合 4×4 Bayer 黄金分割旋转、3D 重投影时域累积（`WATER_GLINT_HISTORY_BINDING = 19`）与 `water_glint.comp` 双线性中心 5×5 高斯双边滤波，消除水下阴影与体积光束分层锯齿（保留 1/2/4 射线档位）；③ 水下仰视出射（Snell 窗）统一折射、TIR 与 Fresnel 频谱波法线并增加 `waterClampExitDirection` 防穿面保护，使圆弧自然随水波起伏融合。回归通过 JUnit 332/332、SPIR-V 62/62、Python/Slang 8/8。

- 2026-12-19 `p38-stage4rb` 从本地快照 `997536a` 合入性能分支。接入直接光计算、RayQuery 阴影、SHaRC 间接光、手持光、异常亮点抑制、天空查找表、DH 优化和 RR 预设切换。保留本分支的水雾质量档、日月、频谱水面、FG 与 PSR 路径。重编 NGX 接口库并核对两份供应商 DLL。[复测](performance/stage4rb-sync.md)

- 2026-12-19 将 `waves.bin` 标为二进制。复核生成器、Git 对象、Windows 检出和已部署 JAR 中的 4 MiB 波场数据一致。未改动运行代码。

- 2026-12-19 `p37-spectrum2` 引入独立生成的周期三维波场、半格水面三角形求交及垂直运动重投影。平水全反射按虚像提供重建引导，水下体积光分层采样后单独过滤。增加关闭 SER 的诊断参数。[波场与实测](weather/water-spectrum.md)

- 2026-12-17 `p36-swell3` 参考 Ray 的分层水面，在基础波上叠加五组主波和交叉波，增加移动风区、弯曲波峰和局部压缩。同步倒影、碎光和上一帧法线。保留原折射和焦散。[波面复测](weather/water-swell-2026-12-17.md)

- 2026-12-17 `p35-glints4` 水面碎光随波面和视角变化。将遮挡后的碎光在 RR 后、测光前合成。关闭水波或幅度为零时保留普通倒影。

- 2026-12-16 `p34-sundown2` 调整西侧日落的自动曝光、环境天光与体积光，分开处理细弧地平线和近太阳圆形余晖。降低斜射阳光下墙面、树叶的亮度。新增固定机位正午对比、背向太阳高光和光束色彩测试。水面碎光留到下一阶段。[参考与实测](weather/sundown-2026-12-15.md)

- 2026-12-14 `p33-horizon3` 限制远处移动雾团，调整空气与水雾重建引导，扩大高空侧向散射。落日加入沿地平线延伸的红色渐变，夜间底光独立。日月采用圆盘，月相驱动发光；新增星光闪烁、月晕强度和水面碎光设置。[天空和水面回放](weather/horizon-2026-12-14.md)

- 2026-12-13 重写高空薄霾、低层雾、随风移动的雾带和分层散射。云影逐样本影响光束，正午取消额外暖染，日出与西侧落日余晖独立。水下直射光按入水路径衰减，相机光束每像素最多 1、2 或 4 条阴影射线。新增中英设置、数值测试与截图检查。[实测和设置](weather/twilight-water-2026-12-13.md)

- 2026-12-12 记录 `p31-fg-stable` 实机反馈，屏幕边缘残影仍待处理，本次不改动 FG。

- 2026-12-12 `p31-fg-stable` 在静止时保留虚像深度，视口外采样限制到可见边界。按内部分辨率放宽高速横移范围，较长路径增加遮挡采样。高速回放增加逐帧 FG 深度与运动读回，生产版不读回。

- 2026-12-12 新增 `--fast` 街景回放与全屏误差分析。复制原材质包，在副本清空镜前视线，记录斜侧全景、两档快速往返、急停和静止中间机位。保留原慢速路径，未改渲染包。

- 2026-12-12 `p31-fg-pair` 为可信单镜面内的天空、实体和薄叶同时写入 FG 虚像运动与深度。窄条反射面和不可信路径保留物理输入。增加窗口回放、静止中间机位与全区域误差检查。

- 2026-12-12 P3.1 实机候选为静态单面镜的生成帧补入虚像运动。镜面边缘、非镜面材质和复杂路径使用物理首界面运动。专用 Shader 与 RG16F 资源只在兼容的镜面 FG 路径使用。

- 2026-12-12 修正镜面回放的场景构成，隔离染色玻璃及第二面镜子。加入实际提交位姿对照和生成帧局部位置估计，分别统计横移和转向。

- 2026-12-12 记录用户对染色玻璃折射滞后修复的实机验收。新增隔离的实际街景镜面帧对照，用于追踪 FG 动态重影。

- 2026-12-12 P3.1 实机候选修正 FG 的颜色资源尺寸。全屏交换链与源画面宽度有差异时，NGX 按源纹理尺寸创建特性并处理颜色、无 HUD 和 UI 输入，交换链尺寸用于最后的裁剪呈现。

- 2026-12-11 实机候选在 SDR 2× 帧生成时允许 RR 光学 Guide。同步更新中英文状态和提示。JAR 采用常规 Fabric 构建，适用于现有 26.3 实例。

- 2026-12-11 增加 P3.1b 高样本端点和中间位姿对照，覆盖快速横移、转向及近遮挡。逐图匹配相机实际位姿后计算玻璃和遮挡边缘的亚像素位置误差。

- 2026-12-11 增加 P3.1a 隔离兼容候选及实际 SDR 生成帧对照，支持同场景手动比较原版与候选。生产兼容判定保持 P3.0b。

- 2026-12-11 分离 FG 使用的物理首界面 R32F 深度与 RG16F 运动。资源按 FG 需求分配，逐帧绑定及按图形完成点回收。新增 RR 输入、续段和 FG 尺寸重建回放摘要。

- 2026-12-11 增加 RR 单独等待、特性重建及跨轮哈希对照，审核实际特性创建代次。

- 2026-12-11 增加 P3.0 RR 屏障独立对照、分段重置复测及实际 NGX 重置位审计。测试采集保存纹理哈希和复核摘要。

- 2026-12-10 在研究分支拆分物理端点投影与 RR 虚拟投影，新增续段、整帧 RR 输入、同包复测和调用前读回对照。

- 2026-12-07 增加双平板虚拟 Guide 隔离候选、逐面历史验证和普通 MV／深度 RR 对照。按实拍结果留档，单列地形半透明面内收边角几何问题，开始整理 P3.0 属性归属。

- 2026-12-07 增加双层玻璃短距求交的 BVH 三角形回放和闭合平板参照，区分合法侧面与超出内收轮廓的命中。

- 2026-12-07 增加双层平行玻璃的 BVH 隔离回放、近遮挡对照及 CPU 光学投影核验。

- 2026-12-06 记录 P2.4 入口面 MV 往返与停驻对照，候选留档。为 P2.5 增加两块空气分隔的平行玻璃透射参考和回归。

- 2026-12-06 修正法线贴图玻璃的反射与透射半空间，选择一致的光学法线计算 Fresnel，保留合法起点及原有射线裁剪范围。入口面 MV 仍为独立诊断。

- 2026-12-06 增加 P2.4e 亚像素同终点历史验证及入口面普通 MV 对照，原辐射与其他 Guide 一致。

- 2026-12-06 增加 P2.4d 已选反射的几何方向和选择性起点修正对照，按每组自己的无 RR 参考评价画质。

- 2026-12-06 增加 P2.4c 四组隔离对照，分辨真实面偏移和折射半空间的影响，量化合法近命中的保留。

- 2026-12-06 P2.4b 增加出口 UV、LOD、法线和第二段命中的隔离读回。逐项验证首段编码、出口舍入及回撞裁剪分歧。

- 2026-12-06 增加 P2.4a 隔离法线贴图基线。区分物理折射、射线偏移、出口法线与 RR 历史变化，记录实际渲染及高样本参考。

- 2026-12-05 P2.3c 合入非平行玻璃出口位舍入和受限首段对齐。验证混合玻璃、e-15 与近面裁剪，保留原虚拟深度近似和设置，转入 P2.4。

- 2026-12-05 加入出射法线实测、明确 FP16 位舍入及首段方向的隔离对照。闭合斜体的两种开关组合原有有限终点失配均消失。

- 2026-12-05 记录非平行玻璃 Guide 的用户试玩反馈，斜体玻璃后的棋盘边缘在启用时更稳定。

- 2026-12-05 增加 P2.3b 法线精度对照和斜面玻璃交互试玩。隔离 FP16 候选未通过有限终点归属测试，试玩沿用已验证的非平行 Guide。

- 2026-12-05 增加 P2.3a 非平行出口隔离回放。校验 BVH 面法线、Pass B 透射与有限面归属，记录 RR 三组画质、逆解和代理深度误差。沿用生产 Shader 和用户选项。

- 2026-12-05 P2.2 从统一的 PSR 条件生成 Shader 开关和视频设置状态。RR 后端只在 NGX 成功评估且实际传入遮罩时报告提交成功。重排候选、实验和诊断分组，更新中英文说明并按 e-15 实测纠正历史拒绝遮罩用途。

- 2026-12-05 视频设置新增只读的光学 Guide 状态，显示最近一帧 RR 的提交结果和当前阻塞原因。中英文界面使用既有选项名称，Shader 与持久化配置保持原样。

- 2026-12-02 将 e-11 至 e-15 的 TIR Guide 改动同步至 P1 local-pool，接入 P1 的 WorldPush UBO 和现有光线重建输入。

- 2026-12-02 e-15 为现有玻璃局部历史拒绝遮罩加入有限 TIR Guide 回退处理，保持辐射采样与射线调用点数量。

- 2026-12-01 P2.1e-12 复用有效眼点和折射终点完全相同的历史几何求解。

- 2026-11-30 P2.1e-11 仅对接近原距离下限的历史首段，复用偏移入口、续段方向、次级掩码与距离下限。已有的旧求交规则继续用于较远侧面。

## 26.3 Stage 4-R B 步：Pass B1 全内联回收 + SHaRC 配置复用降原子争用 + 4 项残余 Firefly 根治 - 2026-12-19

- **Stage 4-R A 步实机 Nsight CT 与 Boost 日志验收**：
  - [stage4r.ngfx-gputrace](file:///E:/NVIDIA%20Nsight%20Graphics/documents/stage4r.ngfx-gputrace)（`1920/8163 MHz`，`1485×835`）证实 `PASS_B2` I-Cache 墙已彻底击穿：**耗时 `6.820 → 4.957 ms`（`-1.863 ms / -27.3%`）**、`Stalled on No Instructions` 暴降 **`5.59 (11.64%) → 1.71 (3.56%)`（`-69.4%`）**、`Active Threads/Warp` `53.1% → 65.4%`、`RTCORE` `13.29% → 19.57%`；正常 Boost 日志（`2026-12-19-7.log.gz`, `1485×818`, `n=85`）`indirect` p50 从 `5.842` 降至 **`4.598 ms`（`-1.244 ms`）**。
  - 同步定位两项待解问题：(1) 全局 `[noinline]` 误伤 `PASS_B1`（Boost `direct` `1.682 → 2.694 ms / +1.012 ms`、Nsight `2.098 → 3.330 ms`，`Branch Resolving` `5.0×`、发射指令 `+40.5%`，`lighting_ris.slang:421 return r;` 单行占 `7.76%`）；(2) `PASS_B2` 新 #1 热点为 `sharc.slang:309`（`3.08%`，重复读 `SharcConfig` + `1/4` 原子写入）；(3) 残余零星 Firefly 源自 `sharpMirrorRay < 0.04` 放过 `rough ≈ 0.075` 普通光滑方块、Bounce 0 RIS 无上限与 `ndl` 未约去、Bounce ≥ 1 太阳 NEE 漏钳位及手持光抖动方向驱动点光源 GGX（详见 [BUGS.md](BUGS.md) 与 [2026-12-16 全管线 Nsight CT 报告 §10](performance/2026-12-16-full-pipeline-nsight-ct.md#10-stage-4-r-a-步实机-nsight-ct-验收与-stage-4-r-b-步2026-12-19)）。
- **Stage 4-R B 步核心改动**：
  - **Raygen 专属 `[noinline]` + Pass B1 全内联恢复 + 冷粒子分支外提**：[build.gradle](../build.gradle) 仅为 `world.rgen` / `world_primary.rgen` 传入 `-DCAUSTICA_OUTLINE_RAYGEN=1`；[shadow_query.slang](../shaders/world/shadow_query.slang)、[cloud_volume.slang](../shaders/world/cloud_volume.slang)、[cloud_nubis.slang](../shaders/world/cloud_nubis.slang) 与 [sharc.slang](../shaders/world/sharc.slang) 按宏门控 `[noinline]`；取消 [lighting_ris.slang](../shaders/world/lighting_ris.slang) `risInitialWithBudgetAndContext` 的 `[noinline]`，改为把 [world.rgen.slang](../shaders/world/world.rgen.slang) 极冷的 `MATERIAL_PARTICLE` 分支整体外提为 `[noinline] shadeParticleVertex`。实测 `world_direct_near.comp.spv` 恢复 **`funcs = 1, calls = 0, rq = 3`**，`world_near_ser.rgen.spv` 在内联单点 RIS 后 `main` 反降 **`-300` ops（`14,223 → 13,940`、`calls 19 → 15`）**。
  - **消除 `SharcConfig` 重复加载与降频已收敛原子写入**：[sharc.slang](../shaders/world/sharc.slang) 新增 `sharcLoadConfig`、`sharc*Cfg` 与 `sharcRecord*VisAddr` 重载，[world_direct.comp.slang](../shaders/world/world_direct.comp.slang) 与 [world.rgen.slang](../shaders/world/world.rgen.slang) 每顶点仅读 1 次 `SharcConfig` 且不跨 `TraceRay` 驻留，仅保留 `visAccumAddr`（8 B）供阴影后原子写入；已收敛体素（`conf >= 64 && visProb >= 1.0`）可见率刷新由 `1/4` 降至 `1/16`（冷/裁剪体素维持 `100%` 实时快攻）。
  - **4 项残余 Firefly 根治**：(1) [world.rgen.slang](../shaders/world/world.rgen.slang) 与 [world.rmiss.slang](../shaders/world/world.rmiss.slang) 将 `sharpMirrorRay` / 星星 / 实体衰减门限从 `0.04` 收紧至 **`0.008`**（实体衰减 `smoothstep(0.004, 0.012)`），仅对真镜面/水/玻璃/雨洼放行；(2) [lighting_ris.slang](../shaders/world/lighting_ris.slang) `evalAcceptedSample` 改为 `ndl` 解析约去 + `halfLen2 > 0` + `!isDeltaAlpha`（同步补齐 [light_presample_test.slang](../src/test/slang/light_presample_test.slang) `isDeltaAlpha` 桩），Pass B1/B2 对 Bounce 0 RIS 增加 `2.0×` 护栏；(3) [world.rgen.slang](../shaders/world/world.rgen.slang) 为全部 `bounce > 0` 太阳/月亮 NEE 补齐 `clampIndirectContribution` 并加入渐进 `S→S` 粗糙度正则化（`rayConeSpread >= 0.008 || (bounce >= 2 && !exactSpecular)` 设 `rough >= 0.25`，完全保留纯镜面与 PSR 链）；(4) 手持光源保留 `±0.08 m` 球抖动专供软阴影射线（附切平面兜底），高光改用未抖动球心方向 + Karis 球面粗糙度展宽 `saturate(rough + R / max(2d, 0.1))`，Bounce 0 上限收敛至 `1.5×`。
- **验证与部署**：
  - `gradle compileShaders test jar`（耗时 **`5m 43s`**）：JUnit **`325/325`**（70 类，0 失败/错误/跳过），`spirv-val --target-env vulkan1.2` **`55/55`**，**8/8** Python/Slang 回归全通过（含 `test_light_presample.py` `3072+512` `max_rel=1.49e-08`、`test_psr_actual.py` `171/171`），JAR（`38,629,311 B`）含 `55` SPV、`fabric.mod.json` 与 3 份 Windows DLL。
  - 原子部署 **`caustica-0.5-mc26.3-stage4rb-b1inline-sharc-firefly-20261219-161844.jar`**（SHA-256 `2453229d1c43e234519b813fca9822e41707adf9603e1be407c879888ca3ef89`），旧 Stage 4-R A 包已禁用为 `.jar.disabled`。

## 26.3 Stage 4-R A 步：回退 1D 压缩 + 手持光高光护栏 + 阴影转 `[noinline]` `RayQuery` 击穿 Pass B2 I-Cache 墙 - 2026-12-19

- **Stage 4 实机与 Nsight CT 结论（回退）**：`stage3v6.ngfx-gputrace` vs `stage4.ngfx-gputrace`（`1920/8163 MHz`）及稳态日志（`lights > 40,000`，`1485×835 → 2560×1440`）证实 1D 流压缩虽削减 `33.0%` 发射 Warp（`2,091 → 1,401`），但 `indirect` p50 从 `6.413` 退至 `6.958 ms`、`No Instructions` 停顿恶化至 `13.00%`（占驻留 Warp `47.7%`），且 1D `DispatchRaysIndex().xy` 破坏 `world.rahit` / `world_shadow.rahit` / `world.rmiss` 随机哈希引发零星 Firefly（详见 [BUGS.md](BUGS.md) 与 [2026-12-16 全管线 Nsight CT 报告 §9](performance/2026-12-16-full-pipeline-nsight-ct.md#9-stage-3-v6-vs-stage-4-nsight-ct-对照与-stage-4-r-a-步2026-12-19)）。
- **Stage 4-R A 步改动**：
  - **完整回退 Stage 4 1D 流压缩**：清理 [RtDeviceBringup.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtDeviceBringup.java)、[CausticaConfig.java](../src/main/java/dev/comfyfluffy/caustica/CausticaConfig.java)、[world_common.slang](../shaders/world/world_common.slang)（`WorldPushData.BYTE_SIZE` 恢复 **`976`**）、[world_core.slang](../shaders/world/world_core.slang)、[native_surface.slang](../shaders/world/native_surface.slang)、[trace.slang](../shaders/world/trace.slang)、[RtComposite.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java)、[RtPipeline.java](../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtPipeline.java) 与 [RtLightPresamplerTest.java](../src/test/java/dev/comfyfluffy/caustica/rt/pipeline/RtLightPresamplerTest.java) 的间接派发与 2D 解包代码，保留无偏零吞吐（`<= 1.0e-5`）提前终止。
  - **Bounce 0 手持光高光防 Firefly 护栏**：在 [world_direct.comp.slang](../shaders/world/world_direct.comp.slang) 与 [world.rgen.slang](../shaders/world/world.rgen.slang) 分别为 Bounce 0 手持光添加 `2.5 × directFireflyLimit` / `2.5 × indirectContribLimit` 温和上限。
  - **消灭阴影 `OpTraceRayKHR` 续体分割 + `[noinline]` 外提冷/重复函数**：[shadow_query.slang](../shaders/world/shadow_query.slang) 添加 `[noinline]` 与 `CAUSTICA_NEAR_ONLY` LOD 裁剪；[trace.slang](../shaders/world/trace.slang) 在非 `CAUSTICA_LIGHTING_PROBE` 下把 `visibility()` 与 `visibilityHandLight()` 切至内联 `visibilityInline`；外提 `cloudSunTransmittanceSlow`（[cloud_volume.slang](../shaders/world/cloud_volume.slang) / [cloud_nubis.slang](../shaders/world/cloud_nubis.slang)）、`integrateIndirectAirFogSlow`（[air_volume.slang](../shaders/world/air_volume.slang)）、`waterCaustic` / `applyWaterWaves` / `waterRefractionNormal`（[water.slang](../shaders/world/water.slang)）、`integrateWaterSingleScatter`（[water_volume.slang](../shaders/world/water_volume.slang)）、`risInitialWithBudgetAndContext`（[lighting_ris.slang](../shaders/world/lighting_ris.slang)）、`sharcDepositSplit`（[sharc.slang](../shaders/world/sharc.slang)）与 `shadeHandLightRay`（[world.rgen.slang](../shaders/world/world.rgen.slang)）。
  - **描述符阶段与 `NEAR_ONLY` Pass B1**：[RtPipeline.java](../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtPipeline.java) 为 `blockAlbedoAtlas` 与 `entityAlbedoTex[]` 补齐 `VK_SHADER_STAGE_RAYGEN_BIT_KHR`；[build.gradle](../build.gradle) 新增 `world_direct_near.comp.spv` 与 `world_direct_near_volume.comp.spv`（总计 `55` SPV）；[RtWorldShaderVariantTest.java](../src/test/java/dev/comfyfluffy/caustica/rt/pipeline/RtWorldShaderVariantTest.java) 更新 4 变体 `world_direct` 与生产 raygen 无 `ShadowPayload` 断言。
- **SPIR-V 审计、验证与部署**：
  - `world_near_ser.rgen.spv`：`1,223 → 1,152 KB`、`ops 13,015 → 11,890 (-8.6%)`、`OpPhi 875 → 769`、**`OpTraceRayKHR 9 → 1 (-89%)`**、`RQ = 1`、`Fn = 12 / Calls = 22`；`world_direct_near.comp.spv`：**`564 KB / 5,831 ops / RQ = 1 / FnVars = 10`**（比 Stage 4 B1 `-19.7%`）。
  - `gradle compileShaders test jar`（耗时 **`11m 6s`**，比 Stage 4 `16m 49s` 快 `-34%`）：JUnit **`325/325`**（70 类，0 失败/错误/跳过），`spirv-val --target-env vulkan1.2` **`55/55`**，**8/8** Python/Slang 回归全通过，JAR（`38,530,526 B`）含 `55` SPV、`fabric.mod.json` 与 3 份 Windows DLL。
  - 原子部署 **`caustica-0.5-mc26.3-stage4r-rq-icache-20261219-143717.jar`**（SHA-256 `46369e420fc2a8343cfc1c3993bdc79b6c2c7025e77c4d3323054b069141ef37`），旧 Stage 4 JAR 已禁用为 `.jar.disabled`。

## 26.3 Stage 4 Pass B2 8×8 Tile 2-Bucket 流压缩（`vkCmdTraceRaysIndirectKHR`） - 2026-12-19

- **Stage 3-v6 实机验收**：用户确认手持动态光源与光照稳定性良好；`latest.log`（`1485×818 → 2560×1411`, `rrQuality=1`, `lights=48739`, `bounces=8`）基线计时：`primary` `1.781–1.879 ms`、`direct (B1)` `1.832–2.070 ms`、`indirect (B2)` **`6.221–7.118 ms`**、`rr` `6.075–6.122 ms`、`tlas` `0.210–0.214 ms`、`exposure/display/copy` `0.093 / 0.086 / 0.048 ms`。
- **Stage 4 实现（零额外 Compute Pass / 零额外描述符集，硬件不支持或关开关自动回退 2D `vkCmdTraceRaysKHR`）**：
  - [RtDeviceBringup.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtDeviceBringup.java) / [CausticaConfig.java](../src/main/java/dev/comfyfluffy/caustica/CausticaConfig.java)：在共用 `VkPhysicalDeviceRayTracingPipelineFeaturesKHR` 上探测并按需启用可选 `rayTracingPipelineTraceRaysIndirect` 及 `vkCmdTraceRaysIndirectKHR` 入口；新增开关 `lights.compact-indirect`（`caustica.rt.compactIndirect`，默认 `true`）。
  - [world_common.slang](../shaders/world/world_common.slang)：`WorldPush` 尾部追加 `compactPixelAddr`（偏移 `976`）与 `indirectDispatchAddr`（偏移 `984`），`WorldPushData.BYTE_SIZE` 由 `976` 增至 **`992`**（16 B 对齐零填充）。
  - [world_core.slang](../shaders/world/world_core.slang) / [native_surface.slang](../shaders/world/native_surface.slang) / [trace.slang](../shaders/world/trace.slang)：新增私有静态 `gLogicalDispatchPixel` / `gLogicalDispatchDims` 及 `logicalDispatchIndex()` / `logicalDispatchDimensions()`（仅由 `world.rgen.slang` 写入，`world_primary.rgen.slang` 保持未写/零值折叠），防止 Pass B2 1D 间接派发下 `nativeSeed` 与 `firstPersonPixel` 误读 1D 坐标，同时规避 Pass A 与 Pass B1 共用 `worldPush` 时早读未初始化压缩缓冲。
  - [world_direct.comp.slang](../shaders/world/world_direct.comp.slang)：提取 `shadePrimaryDirect()` 消除所有非统一早退以保证边缘 Tile 全 64 线程统一到达 `GroupMemoryBarrierWithGroupSync()`，跳过既有 `PATH_DONE` 像素，补充无偏零吞吐提前终止（`max(nextThroughput) <= 1.0e-5`），并实现 `8×8` Tile 内 Bounce-1 漫反射（Bucket 0）在前、其它活跃像素（高光/天空/折射/水体/DH，Bucket 1）在后的 2-Bucket 流压缩。
  - [world.rgen.slang](../shaders/world/world.rgen.slang)：`tracePath` 接收 `uint2 startPix`，使用 `outImage.GetDimensions` 替代 `DispatchRaysDimensions()` 获取真实渲染宽高及 `psrSize`，在 `compactPixelAddr != 0` 时从压缩缓冲解包 `(x16 | y16<<16)`，并在 `!psrContinue` 分支补充无偏零吞吐 `break;`。
  - [RtPipeline.java](../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtPipeline.java) / [RtComposite.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java)：新增 `traceIndirect(...)`；管理 `compactPixelBuffer`（`W×H×4 B`）与 `indirectDispatchBuffer`（16 B 对齐，`INDIRECT | STORAGE | TRANSFER_DST`）；在 Pass B1 前执行 `vkCmdUpdateBuffer(0, 1, 1)`，并在 `TRANSFER` / `DRAW_INDIRECT` / `COMPUTE` / `RAY_TRACING` 阶段之间插入显式内存屏障；仅在 `runDirectCompute && traceRaysIndirectEnabled && COMPACT_INDIRECT && LIGHTING_FLAG == 0` 时启用。
- **验证与部署**：
  - [RtLightPresamplerTest.java](../src/test/java/dev/comfyfluffy/caustica/rt/pipeline/RtLightPresamplerTest.java) 更新为 `BYTE_SIZE == 992` 与偏移 `976` / `984` 断言；`verify_compaction.py` 在 `1485×818` 5 场景（随机混合、全空、全漫反射、全其它、仅边缘）通过 2-Bucket 双射校验（0 碰撞、0 越界）。
  - `spirv-dis` 复核确认 `world_direct.comp.spv` 的 `Workgroup` 共享计数器、`OpControlBarrier` 与 `OpAtomicIAdd` 正确，`world_primary.rgen.spv` 未读 `compactPixelAddr` 且保持 `gLogicalDispatch*` 零值折叠，`world.rgen.spv` 使用 `OpImageQuerySize`。
  - `gradle compileShaders test jar`（含 `DLSSG_SDK`，`16m 49s`）通过：JUnit **`325/325`**（`70` 类，0 失败/错误/跳过），`spirv-val` **`53/53`**，**8/8** Python/Slang 回归通过（`test_air_density`、`test_light_presample`、`test_cloud_temporal`、`test_dh_lod_emission`、`test_half_normal_brdf`、`test_primary_hit`、`test_psr_actual` `171/171`、`test_first_person_trace`），JAR（`38,394,470 B`）含 `53` SPV、`fabric.mod.json` 与 3 份 Windows DLL。
  - 原子部署 **`caustica-0.5-mc26.3-stage4-compact-b2-20261219-121706.jar`**（SHA-256 `f2e28d2e459642a7ce36699e6ecd76e3a787671dcc499c0b5666c320a3113bbd`），旧 Stage 3-v6 JAR 已禁用为 `.jar.disabled`。

## 26.3 Stage 3-v6 真正的解析 NEE 动态手持光源（零 Firefly、带真实阴影、支持双持与 F5） - 2026-12-19

- **Stage 3-v5 实机反馈**：Firefly 大幅缓解，但抑制 `PAYLOAD_ENTITY_EMITTER` 次级随机采集后手持发光方块不再照亮环境（详见 [BUGS.md](BUGS.md)）。
- **新增零 Firefly 解析 NEE 动态手持光源（保留 Stage 3-v5 抑制逻辑）**：
  - [world_common.slang](../shaders/world/world_common.slang)：`WorldPush` 尾部追加 `handLightPos`（偏移 `944`）与 `handLightColor`（偏移 `960`），`WorldPushData.BYTE_SIZE` 由 `944` 增至 `976`（16 B 对齐零填充）。
  - [trace.slang](../shaders/world/trace.slang) / [shadow_query.slang](../shaders/world/shadow_query.slang) / [RtAccel.java](../src/main/java/dev/comfyfluffy/caustica/rt/accel/RtAccel.java) / [RtEntities.java](../src/main/java/dev/comfyfluffy/caustica/rt/entity/RtEntities.java)：新增手持光专用阴影位 `0x40`（`CULL_HAND_SHADOW` / `SHADOW_CULL_HAND` / `MASK_HAND_SHADOW`），涵盖地形、其他实体与方块实体，排除玩家自身躯体、第一人称视图模型、粒子、雨丝与 DH LOD，实现零自遮挡与零穿墙漏光。
  - [CausticaConfig.java](../src/main/java/dev/comfyfluffy/caustica/CausticaConfig.java) / [RtHandLight.java](../src/main/java/dev/comfyfluffy/caustica/rt/entity/RtHandLight.java) / [RtComposite.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java)：新增开关 `lights.handheld-light`（`caustica.rt.handheldLight`，默认 `true`）；主副手双持合成，兼容第一人称与第三人称 F5；按 `(BlockState, materialEpoch)` 缓存真实线性发光颜色/强度/射程（`6 + 16 × L/15` m），内置岩浆桶/下界之星/末影水晶/烈焰棒/发光浆果/萤石粉/荧光墨囊等非方块发光物品表，并用 `level.clip` 防光源穿墙。
  - [world_direct.comp.slang](../shaders/world/world_direct.comp.slang) / [world.rgen.slang](../shaders/world/world.rgen.slang)：Pass B1（Bounce 0）与 Pass B2（Bounce ≤ 1 + 粒子双面漫反射）接入平滑距离窗 + `0.08m` 软阴影球抖动的解析球光源 NEE（漫反射 + GGX 高光 + 薄层 SSS）；未手持时 `handLightPos.w <= 0` 零成本早退，且不写入 SHaRC 以防移动拖影。
- **验证与部署**：新增 [RtHandLightTest.java](../src/test/java/dev/comfyfluffy/caustica/rt/entity/RtHandLightTest.java) 并更新 [RtLightPresamplerTest.java](../src/test/java/dev/comfyfluffy/caustica/rt/pipeline/RtLightPresamplerTest.java)（`BYTE_SIZE = 976` 及偏移 `944..975` 断言）；`gradle compileShaders test jar` 通过，JUnit **`325/325`**（`70` 类，0 失败/错误/跳过），`spirv-val` **`53/53`**，**8/8** Python/Slang 回归全通过（`test_air_density`、`test_light_presample`、`test_cloud_temporal`、`test_dh_lod_emission`、`test_half_normal_brdf`、`test_primary_hit`、`test_psr_actual`、`test_first_person_trace`），JAR 含 `53` SPV、`fabric.mod.json` 与 3 份 Windows DLL。原子部署 **`caustica-0.5-mc26.3-stage3v6-handlight-20261219-112821.jar`**（SHA-256 `aea8f1e0aa3094ac45b1398c34527f1f00db1a100ae99765446f6c9390a7f5e6`）。

## 26.3 Stage 3-v5 手持发光方块及场景残余 Firefly 综合治理（7 项着色器优化） - 2026-12-18

- **Stage 3-v4 实机验收（`latest.log` `n=472`，`1485×818 → 2560×1411` Balanced）**：
  - 用户确认彩虹斑块与 `0.5m` 方格彻底消失，墙面/建筑干净平滑；实测 `primary p50 = 1.890 ms`、`direct (B1) p50 = 1.595 ms`、`indirect (B2) p50 = 5.926 ms`（`p10 = 4.689 ms`）、`rr p50 = 6.271 ms`，整帧 GPU p50 **`~16.19 ms`（`61.8 FPS` 原生 / `~123 FPS` FG）**。但手持海晶灯等发光方块时夜晚场景出现明显 Firefly，空手亦存少量残余 Firefly。
- **7 项零额外显存/零额外结构开销的 Firefly 根治优化（详见 [BUGS.md](BUGS.md)）**：
  1. **手持/实体非 MIS 微光源次级抑制**：[world_common.slang](../shaders/world/world_common.slang) 新增 `PAYLOAD_ENTITY_EMITTER`（bit 30），[world.rchit.slang](../shaders/world/world.rchit.slang) 标记全部非闪电发光实体，[world.rgen.slang](../shaders/world/world.rgen.slang) 保留主射线与锐利镜面/水面/玻璃反射（`rayConeSpread <= 0.015`）100% 全亮度，对漫反射及粗糙高光次级反弹（`rayConeSpread >= 0.05`）衰减归零，根除第三人称玩家手持海晶灯/火把等引起的全屏 Firefly 风暴与 SHaRC 污染。
  2. **修复漫反射穿玻璃/水体二次计数焦散**：[world.rgen.slang](../shaders/world/world.rgen.slang) 移除 `MATERIAL_WATER || MATERIAL_DIELECTRIC` 分支对 `LOOP_SHOW_CELESTIAL` 的无条件置位（保留原路径状态），杜绝漫反射穿窗击中室内灯具或太阳圆盘的二次计数 Firefly，同时保留直视/镜面透过玻璃与水体的完整可见性。
  3. **收紧 Visibility-RR 门限并钳位 `1/p` 尖峰**：[sharc.slang](../shaders/world/sharc.slang) 将 `sharcShadowProbabilities` 触发门限由 `< 0.08` 收紧至 `< 0.015`（保持纯黑室内阴影裁剪不变，恢复室外夜间 `emitterMisActive`），[world_direct.comp.slang](../shaders/world/world_direct.comp.slang) 与 [world.rgen.slang](../shaders/world/world.rgen.slang) 对 `sunVisProb < 1.0` / `risVisProb < 1.0` 放大项施加昼夜限幅。
  4. **无偏视角相关 Fresnel 波瓣选择概率**：[math.slang](../shaders/world/math.slang) 新增 `bsdfLobeProbability(diffAlb, F0, ndv, exactSpecular)` 并在 Pass B1/B2 同步启用，将掠射角 `F/ps` 从 `6–10×` 压降至 `<= ~1.8×`（完全无偏，与 Veach MIS 精确一致）。
  5. **漫反射→光滑路径空间正则化**：[world.rgen.slang](../shaders/world/world.rgen.slang) 在 `bounce > 0 && !showCelestial` 施加 `rough = max(rough, 0.35); exactSpecular = false`，消除 `D→S→L` 焦散 Firefly 且不模糊主反射/镜面/水面/玻璃。
  6. **星星锥角门控**：[world.rmiss.slang](../shaders/world/world.rmiss.slang) 将 `stars()` 移入 `if (showCelestial)` 且门控 `unpackHalf2(payload.rayCone).y < 0.04`，消除漫反射与粗糙高光中的 `100×` 星点尖峰，同时保留夜空及水面/镜面清晰倒影。
  7. **昼夜自适应间接钳位**：将静态 `20.0` 升级为 `lerp(4.5, 20.0, day)`（锐利镜面首弹维持 `20.0`，白昼不变，夜间上限降 `4.4×`），并对稀疏非 RIS 地形自发光（`< 25%` 填充率）设 `lerp(1.5, 6.0, day)`、补齐粗糙/漫反射次级天空 Miss 与 SHaRC 沉积钳位。
- **验证与部署**：`spirv-val` **`53/53`**、JUnit **`321/321`**（`69` 类，0 失败/错误/跳过）、8 项 Python/Slang 回归通过（`test_air_density`、`test_light_presample`、`test_cloud_temporal`、`test_dh_lod_emission`、`test_half_normal_brdf`、`test_primary_hit`、`test_psr_actual` 171/171、`test_first_person_trace`；已知历史夹具失败 1 项：`scripts/test_solar_brdf_finite.py` 未声明 P1-B 起新增的 `sunVisProb/solarDiffuseIrrad` 文本提取符号）及 JAR 完整性校验（`53` SPV、`fabric.mod.json`、3 个 Windows DLL）通过。原子部署 **`caustica-0.5-mc26.3-stage3v5-firefly-opt-20261218-220935.jar`**（SHA-256 `f6841eec9d614a953c224a51b3868384254882d0d6fc3558b86eba9cc1f22e19`），旧 Stage 3-v4 包已禁用为 `.jar.disabled`。

## 26.3 Stage 3-v4 根治 `packRgb9e5` 负数转 `uint` UB 彩虹斑块 + `indResolvedBuf` 升格全精度 `float3` - 2026-12-18

- **全引擎级底层 Bug 根治（[radiance_pack.slang](../shaders/world/radiance_pack.slang)）**：
  - 定位 Stage 3-v3 室内天花板与夜晚室外白墙满屏彩虹斑块根因：`packRgb9e5` 第 8 行 `uint(floor(log2(maxChannel))) + 16u` 在 `maxChannel < 1.0` 时发射 `OpConvertFToU` 转换负浮点，被 NVIDIA GPU 钳位为 `0u`，令指数死锁在 `16`（步长 `1/256`），将暗部中性灰量化成 1-bit 纯红/绿/蓝/品红/青/黄并在 EMA 中永久锁死（离线 100 帧复现 `100%` 色度偏差，详见 [BUGS.md](BUGS.md)）。
  - 修正为 `uint(max(int(floor(log2(maxChannel))) + 16, 0))`，`spirv-dis` 验证发射 `OpConvertFToS`，全动态范围 `[2⁻¹⁶..65408]` 误差 `0.096%`，同时全面修复暗部 `packed.throughput`、`prevSharcDirectBits` 与 `currentExtinction` 精度，并全仓审计确认无其他负浮点转 `uint` 隐患。
- **纯间接 SHaRC `indResolvedBuf` 升格为全精度 `float3`（`uint4`，8 MiB）**：
  - [world_common.slang](../shaders/world/world_common.slang)、[sharc.slang](../shaders/world/sharc.slang)、[sharc_resolve.comp.slang](../shaders/world/sharc_resolve.comp.slang) 与 [RtRadianceCache.java](../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtRadianceCache.java)：保持 `SharcConfig` 96 B ABI 不变，将 `indResolvedBuf` 升格为与主 `resolvedBuf` 相同的 `uint4`（`asuint(float3)` + `.w = count | (frame << 16)`），实现 24-bit 精度、零微光 EMA 量化粘滞、零 `pack/unpack` 算术开销，并将 `sharcReadIndirectIrradBilinear` 每次 4 点双线性查表的缓存行读取从 `8` 路减半至 `4` 路。
- **验证与部署**：`spirv-val` **`53/53`**、JUnit **`321/321`**（0 失败/错误/跳过）、`test_air_density.py`、`test_light_presample.py`、`test_cloud_temporal.py` 与 JAR 完整性校验全通过。原子部署 **`caustica-0.5-mc26.3-stage3v4-rgb9e5fix-f32sharc-20261218-212252.jar`**（SHA-256 `5a5eb7371d1dc0ebaf99f06a9f43b5bab6b705835c0a3524509876861210402a`），旧 Stage 3-v3 包已禁用为 `.jar.disabled`。

## 26.3 Stage 3-v3 切平面 4 点双线性纯间接 SHaRC 棋盘格 GI（回退 v2 噪点克隆并消除 `0.5m` 方格） - 2026-12-17

- **Stage 3-v2 实机复核与回退结论**：实机确认屏幕空间 `±1 px` 填充消除了 `0.5m` 方格，但把 1-spp 原始 MC 萤火虫克隆成 3–5 像素亮点簇击穿 DLSS-RR 异常值剔除（白天/夜晚平滑路面出现飞舞白点且稳定性下降），且因高 `ps` 跳过受限及额外填充 Pass 使 `stage=indirect` p50 升至 `7.073 ms`（详见 [BUGS.md](BUGS.md)）。已完整移除 `world_gi_fill.comp.slang` 及 `PATH_DIFFUSE_BOUNCE1 / PATH_CHECKERBOARD_FILL / dispatchGiFill`。
- **Stage 3-v3：切平面 4 点双线性纯间接 SHaRC（兼顾零方格、零白点与 `-2.1 ms` 加速）**：
  - [sharc.slang](../shaders/world/sharc.slang)：将 `SHARC_MIN_INDIRECT_SAMPLES` 由 `8` 提至 `24`，新增 `sharcQuerySlotDirect` 与 `sharcReadIndirectIrradBilinear`——复用 Pass B1 既有 `curSharcSlot` 作为中心点，沿表面法线对应的 2 个切平面轴追加 3 次整数哈希探测，按体素中心距做严格 $C^0$ 连续双线性插值（离线 5 级 LOD 验证跨体素边界跳变 `< 4.4e-5`、Rebase 误差 `3.77e-15`）；空/冷/墙内体素权重归零并重归一化，防跨墙与跨台阶漏光。
  - [sharc_resolve.comp.slang](../shaders/world/sharc_resolve.comp.slang)：将低流量衰减系数由 `0.95` 调至 `0.985`，使掠射/角落体素有效累积样本提升约 `3×`（压平相邻体素色差），同时保留日夜切换清空与过时驱逐。
  - [world_direct.comp.slang](../shaders/world/world_direct.comp.slang)：漫反射棋盘格分支直接调用 `sharcReadIndirectIrradBilinear`（移除 `hasCoplanarOrthogonalNeighbor` 4 组纹理读），高光/镜面/冷体素与 100% `sharcUpdatePath` 训练路径保持全追踪。
- **验证与部署**：`spirv-val` **`53/53`**、JUnit **`321/321`**（0 失败/错误/跳过）、`test_air_density.py`、`test_light_presample.py`、`test_cloud_temporal.py` 及 JAR 完整性校验（`53` SPV、3 DLL）全通过。原子部署 **`caustica-0.5-mc26.3-stage3v3-bilinear-sharc-gi-20261217-233731.jar`**（SHA-256 `06c61c1bb66e994c695fa1ec870a75fbdcdc1eff3e4e23fbbce1e4f77a1772a8`），旧 Stage 3-v2 包已禁用为 `.jar.disabled`。

## 26.3 Stage 3-v2 屏幕空间 1 像素双边棋盘格间接 GI（根治 `0.5m` 方格与不均匀色块） - 2026-12-17

- **Stage 3-v1 实机验收与根因定位（`latest.log` 159 帧窗口）**：
  - 首次获得 Pass B1 / B2 独立 GPU 计时：**`stage=direct`（Pass B1）p50 仅 `1.538 ms`**；同室内机位开启棋盘格后 **`stage=indirect`（Pass B2）由 `8.04 ms` 降至 `5.95 ms`（`-2.09 ms / -26%`）**，开阔场景整帧 GPU 最低降至 **`13.46 ms`（`74.3 FPS` 原生）**。
  - 用户截图反馈墙面/地面/楼梯下出现明显 `0.5 × 0.5` 格方格与黄/灰不均匀色块：根因为 Bounce 0 直接读取无抖动最近邻 `0.5m` 世界空间 SHaRC 体素导致硬边界与色块被 DLSS-RR 锁死（详见 [BUGS.md](BUGS.md)）。
- **Stage 3-v2 屏幕空间 1 像素双边重建（零体素方格、零额外显存）**：
  - [segment.slang](../shaders/world/segment.slang)：新增 `PATH_DIFFUSE_BOUNCE1`（bit 16）与 `PATH_CHECKERBOARD_FILL`（bit 17）。
  - [world_direct.comp.slang](../shaders/world/world_direct.comp.slang)：棋盘格跳过不再查询 `0.5m` SHaRC，改为要求 `ps < 0.5` 且 `gNormal/gDepth` 4 个 `±1 px` 正交邻域存在同平面表面（保护 1 像素薄边/树叶/栅栏），将 `nextRo`、法线、波瓣权重写入既有 `pathQueue` 槽位并置 `PATH_DONE | PATH_CHECKERBOARD_FILL`；活跃漫反射像素置 `PATH_DIFFUSE_BOUNCE1`。
  - [world.rgen.slang](../shaders/world/world.rgen.slang)：活跃漫反射像素在 `tracePath` 返回后将去反照率的纯间接辐照度与有效通道掩码写入既有空闲槽 `primaryHitBuffer[pixelIndex].surf1.zw`（零额外显存、零额外跨射线活跃寄存器）。
  - 新增 [world_gi_fill.comp.slang](../shaders/world/world_gi_fill.comp.slang)（`world_gi_fill.comp.spv`，仅绑定 Set 0 `outImage`/`gNormal`/`worldPush`）：按世界空间点到平面距离（`planeDist < max(0.06, 0.003*dist)`）、3D 间距与法线夹角（`dot > 0.65`）从 4 个紧邻 `±1 px` 本帧已追踪正交邻居逐通道双边重建间接漫反射 GI（附 4 个骑士步相反奇偶邻域与 `<0.1%` 孤立像素兜底）。
  - [RtPipeline.java](../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtPipeline.java) 扩展 Guide 绑定阶段掩码含 `COMPUTE_BIT` 并新增 `dispatchGiFill()`；[RtComposite.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java) 在 `stage=indirect` 内于 Pass B2 后接屏障并仅在开启棋盘格时调度 Pass B3；同步补充 [RtWorldShaderVariantTest.java](../src/test/java/dev/comfyfluffy/caustica/rt/pipeline/RtWorldShaderVariantTest.java) `world_gi_fill.comp.spv` 断言及中英文设置说明。
- **验证与部署**：`spirv-val` **`54/54`**、JUnit **`321/321`**（0 失败/错误/跳过）、`test_air_density.py`、`test_light_presample.py`、`test_cloud_temporal.py` 与 JAR 完整性校验（`54` SPV、3 DLL）全通过。原子部署 **`caustica-0.5-mc26.3-stage3v2-bilateral-cb-gi-20261217-230434.jar`**（SHA-256 `667cb6b726dcf81ed63d89dab344404ef703d9cf1faabbd9e6f5fe50e83bf68b`），旧 Stage 3-v1 包已禁用为 `.jar.disabled`。

## 26.3 Stage 3 棋盘格纯间接 SHaRC 漫反射 GI 与 Pass B1/B2 独立 GPU 计时 - 2026-12-17

- **纯间接 SHaRC 辐照度通道（防 Bounce-0 直达光重复计数与体素阴影漏光）**：
  - [world_common.slang](../shaders/world/world_common.slang) 将 `SharcConfig` 扩展至 **`96 B`**（8 个 64-bit BDA 指针置于头部满足 `16 B` 对齐，新增偏移 `48` `indAccumAddr` 与偏移 `56` `indResolvedAddr`，`worldOrigin.w` bit 16 承载 `SHARC_FLAG_CHECKERBOARD_GI`）；`spirv-dis` 实测 `SharcConfig_std430` `ArrayStride 96`（偏移 `0/8/16/24/32/40/48/56/64/80`，零隐藏填充）。
  - [sharc.slang](../shaders/world/sharc.slang) 引入 `radiance_pack`，新增 `sharcCheckerboardEnabled`、`sharcReadIndirectIrrad`（要求 `count >= max(minQuerySamples, 8)` 方可启用，冷体素或遮挡解除自动回退全反弹追踪）与 `sharcDepositSplit`；[world.rgen.slang](../shaders/world/world.rgen.slang) 全部 3 处沉积点（天空 Miss、热缓存命中、冷缓存命中）切换至 `sharcDepositSplit`，原 `accumBuf` 维持 `direct + indirect` 总辐照度以支撑多反弹传播，`indAccumBuf`（8 MiB）仅累计 `Bounce >= 1` 纯间接辐照度（天然包含 Veach MIS 互补项且不含 Bounce-0 直达太阳/火把光）。
  - [sharc_resolve.comp.slang](../shaders/world/sharc_resolve.comp.slang) 使用与 `resolvedBuf` 相同的 `prevW / curW / ageDecay` 解析并压缩纯间接辐照度至 `indResolvedBuf`（2 MiB，`rgb9e5` 精度低至 `5.96e-8` 兼顾暗室与 HDR），并在过时体素驱逐时同步清零。
  - [RtRadianceCache.java](../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtRadianceCache.java) 分配/清空/销毁 `indAccumBuf + indResolvedBuf`（合计 `+10 MiB` VRAM），升级 `prepare()` 上传 `96 B` 配置头与棋盘格标志，并补全 `resolve()` 前后内存屏障中的 `VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT` 确保 Pass B1 与 `sharc_resolve` 严格同步。
- **Stage 3：Pass B1 棋盘格间接漫反射 GI 早退与实时开关**：
  - [world_direct.comp.slang](../shaders/world/world_direct.comp.slang) 仅在漫反射分支（`rndf >= ps`）、非金属非镜面非第一人称且热体素命中时，对时间交错棋盘格奇偶像素（`((tid.x ^ tid.y ^ frameIndex) & 1u) != 0u`）直接按无偏波瓣权重 `throughput * diffAlb / (1 - ps) * cachedIndIrrad`（亮度钳位 `20.0`）合入 `outImage` 并写 `PATH_DONE` 跳过 Pass B2；高光/镜面/水/玻璃与冷体素 100% 保留全分辨率追踪，且棋盘格奇偶与 Pass B2 `sharcUpdatePath`（`((3x + 5y + frameIndex) & 7u) == 0u`）严格互补，保证 **100% 训练路径存活**。
  - [CausticaConfig.java](../src/main/java/dev/comfyfluffy/caustica/CausticaConfig.java) 新增 `Rt.Lights.CHECKERBOARD_DIFFUSE_GI`（`-Dcaustica.rt.checkerboardDiffuseGi` / `lights.checkerboard-diffuse-gi`，默认 `true` 便于首轮实测，`spp > 1 / PSR / debugView / diag` 自动关闭），在 [RtVideoOptions.java](../src/main/java/dev/comfyfluffy/caustica/client/RtVideoOptions.java) 与 [en_us.json](../src/main/resources/assets/caustica/lang/en_us.json) / [zh_cn.json](../src/main/resources/assets/caustica/lang/zh_cn.json) 暴露可热切换选项“间接漫反射棋盘格加速 / Checkerboard Diffuse GI”（无需重建管线，支持局内即时 A/B 对照）。
- **Pass B1 / Pass B2 独立 GPU 阶段计时**：
  - [RtGpuTimingOptions.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtGpuTimingOptions.java) 将 `STAGE_COUNT` 升至 `12`，[RtGpuFrameTimings.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtGpuFrameTimings.java) 新增 `DIRECT_STAGE = 11`（`stage=direct`）并将查询槽位扩至 `48`；[RtComposite.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java) 独立包裹 `dispatchDirect`（`stage=direct`）与 `active.trace(..., 1)`（`stage=indirect`），实机日志直接区分 Pass B1 与 Pass B2 毫秒耗时。
- **验证与部署**：`spirv-val` **`53/53`**、JUnit **`321/321`**（0 失败/错误/跳过）、`test_air_density.py`（`1091+20`）、`test_light_presample.py`（`3072+512`）、`test_cloud_temporal.py`（`524,288` 样本 `0.0000000` 误差）及 JAR 完整性校验（`53` SPV、`fabric.mod.json`、3 个 Windows DLL）全部通过。原子部署 **`caustica-0.5-mc26.3-stage3-checkerboard-gi-b1b2timing-20261217-223429.jar`**（SHA-256 `ebfe31f9dab989ab9b60bd4bf878c9b76d02b0549d99f1777166046a1dabc6a9`），旧 Stage 2 包已禁用为 `.jar.disabled`。

## 26.3 Stage 1 实机验收与 Stage 2 Wavefront 直接光照计算管线 + Pass B2 瘦身 - 2026-12-17

- **Stage 1 实机验收（`1485×818 → 2560×1411`，DLSS-RR Balanced，PCL `latest.log` 252 帧窗口）**：
  - 用户确认画面无异常（天空 LUT、1 射线体积光柱、POM 自阴影均正常）；`Pass A (primary)` 中位耗时由 **`3.41 ms` 降至 `2.231 ms`（`-1.18 ms / -34.6%`）**。
  - 实测 DLSS-RR 四档预设耗时几乎持平：`Preset F (RR2) = 6.136 ms`、`Auto = 6.251 ms`、`Preset D (RR1) = 6.345 ms`、`Preset E (DoF) = 6.362 ms`（差距约 1 FPS），确认 `Auto/Preset F` 已为最优档。
- **Stage 2：拆解 2.11 MB Pass B Mega-Kernel（Wavefront Pass B1 Compute + Inline `RayQuery` + Pass B2 深度瘦身）**：
  - **SPIR-V 源码膨胀审计**：反汇编实测原 `world_near_ser.rgen.spv` 含 `13,506` 条可执行指令（`world_ser` `21,427` 条），其中 `water.slang`（`2,291`，焦散 6 份展开）、`air_*`（`2,356`，次级反弹仍拖入 3D 稀疏砖块 DDA 与噪声）与 `cloud_volume`（`1,844`，三份内联含死 `viewDetail`）三项合计占 **`48.1%`**，且包含 `3` 个独立 `HitObject/ReorderThread` 续体拆分点。
  - **Pass B1 独立计算着色器 + 内联 `VK_KHR_ray_query` 阴影**：新增 [shadow_query.slang](../shaders/world/shadow_query.slang)（完整复刻 `world_shadow.rahit` 的不透明硬件直断、OMM、Cutout、染色玻璃、水体、实体与 LOD 语义，验证生成 `OpRayQueryGetIntersectionInstanceCustomIndexKHR`）、拆分可复用 [lighting_ris.slang](../shaders/world/lighting_ris.slang)（[lighting.slang](../shaders/world/lighting.slang) `__exported import` 保持兼容），并新增 [world_direct.comp.slang](../shaders/world/world_direct.comp.slang)（编译为 `world_direct.comp.spv` `4,606` ops 与 `world_direct_volume.comp.spv` `4,296` ops，`OpPhi = 291`，`RayQueryInit = 2`，`TraceRay = 0`，`Reorder = 0`，比原 Pass B 小 `3×–4.7×`）。
  - **零额外显存交接与零额外描述符集**：[segment.slang](../shaders/world/segment.slang) 新增 `PATH_BOUNCE1_HANDOFF` / `PATH_DONE` 与 `Bounce1Handoff` 复用既有 48 B/px `primaryHitBuffer`；[RtPipeline.java](../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtPipeline.java) 扩展 Set 0/1 与 PushConstant 阶段掩码含 `COMPUTE_BIT` 并共享同一 `pipelineLayout` 调度 `dispatchDirect()`；[RtComposite.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java) 在 Pass A 与 Pass B2 之间自动调度 Pass B1（支持 `-Dcaustica.rt.directCompute=false` 同包 A/B 对照，并在 `spp>1 / PSR / debugView / diag` 时无损回退），同步在 [RtFrameStats.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtFrameStats.java) 注册 `"frame.traceDirect"`。
  - **Pass B2 瘦身与续体收敛**：[world.rgen.slang](../shaders/world/world.rgen.slang) 消费 `PATH_DONE` 零开销早退及 `PATH_BOUNCE1_HANDOFF` 直跳 Bounce 1+，将 `3` 处 `traceRadianceReordered` 收敛为 **`1`** 处（`HitObj 3→1`、`Reorder 3→1`），次级反弹空气雾切至 [air_volume.slang](../shaders/world/air_volume.slang) 纯解析 `integrateIndirectAirFog`（剔除 3D 砖块 DDA 与噪声），[water.slang](../shaders/world/water.slang) 加 `[loop]` 并将 `waterCaustic` 三点改循环，[cloud_volume.slang](../shaders/world/cloud_volume.slang) 提取无 `viewDetail` 的 `cloudShadowLayerDensity`。`world_near_ser.rgen.spv` 降至 `9,961` ops（`-26.2%`），`world_ser.rgen.spv` 降至 `17,878` ops（`-16.6%`）。
- **验证与部署**：`spirv-val` **`53/53`**（含 `world_direct.comp.spv` / `world_direct_volume.comp.spv`）、JUnit **`321/321`**（含 [RtWorldShaderVariantTest.java](../src/test/java/dev/comfyfluffy/caustica/rt/pipeline/RtWorldShaderVariantTest.java) 新增的 Pass B1 描述符绑定断言）、`test_air_density.py`（`1091+20`）、`test_light_presample.py`（`3072+512`，同步指向 `lighting_ris.slang`）及 `test_cloud_temporal.py`（`524,288` 样本密度误差 `0.0000000`）全部通过。原子部署 **`caustica-0.5-mc26.3-stage2-wavefront-direct-rq-debloat-20261217-213148.jar`**（SHA-256 `1da59cb6eacb7334e583a75251fa69c2f799e361a6d784551efc49c750b200b1`），旧 Stage 1 包已禁用为 `.jar.disabled`。

## 26.3 全管线 Nsight 硬件 CT 体检与 Stage 1 四项快赢优化 - 2026-12-16

- **全管线 Nsight GPU Trace 硬件 CT 与 2× 帧率路线图**：对 P1-B 实机 Trace（`室内 (1)` `29.89 ms`、`室外 (1)` `26.00 ms`，`0 MiB VRAM Demoted`，Nsight 强制锁基频 `1920 MHz` 约放大 `1.305×`）完成全管线微架构定位，完整分析见 [2026-12-16 全管线 Nsight CT 报告](performance/2026-12-16-full-pipeline-nsight-ct.md)。锁定四大瓶颈：(1) Pass B `2.11 MB` 单体 Mega-Kernel 导致 **`Stalled on No Instructions = 13.0–15.1%`**（半数活跃 Warp 僵死等取指）、`Register Limited = 43.7–44.3%`、`Coherence = 49%`；(2) Pass A 每像素暗藏 4 条体积光柱阴影射线（`10.0–10.4%`）与 16 步 POM 自阴影（`8.85%`）；(3) 室外 `world.rmiss` 每条天空射线执行 `16×8` 嵌套 `exp()` 大气积分（`5.85%`）；(4) DLSS 4.5 RR 占固定 `6.14 ms`（`29.1%` 整帧）。
- **Stage 1 四项低风险快赢落地**：
  - **1A（体积光柱 `4 → 1` 重要性采样随机射线）**：[air_volume.slang](../shaders/world/air_volume.slang) 先解析计算全部 4 个二次分层权重，室内或低光学深度时 `0` 射线早退，否则按各层散射能量比例重要性采样 1 条无偏 `visibility()` 阴影射线（数学期望与原 4 射线完全等价，交由 DLSS-RR 时域重建）；同步更新 [test_air_density.py](../scripts/test_air_density.py)（`1091` 光学深度 + `16` 门控 + `4` 单遍变体全通过，最大阴影射线数 `4 → 1`）。
  - **1B（POM 次级反弹跳过与自阴影步数自适应）**：[world_common.slang](../shaders/world/world_common.slang) 新增输入提示位 `PAYLOAD_SKIP_PARALLAX`（bit 29），[trace.slang](../shaders/world/trace.slang) 与 [trace_ser.slang](../shaders/world/trace_ser.slang) 对次级漫反射/粗糙反弹（`CULL_SECONDARY && !showCelestial`）置位，[world.rchit.slang](../shaders/world/world.rchit.slang) 跳过次级反弹 POM（保留主射线与镜面反射完整 POM）；同时将 `parallaxSelfShadow` 从固定 16 步改为按 `lightRay` 跨越纹素数自适应 `4–8` 步并增加 `cameraFade / hitDepth / lightCrossed` 早退，[test_parallax.py](../scripts/test_parallax.py) `35/35` 全通过。
  - **1C（`256×96` 每帧预计算 Sky-View LUT 替代 `world.rmiss` 大气 Raymarch）**：拆出公共大气模块 [sky_atmosphere.slang](../shaders/world/sky_atmosphere.slang)，新增计算着色器 [sky_lut.comp.slang](../shaders/world/sky_lut.comp.slang) 与管线管理类 [RtSkyLut.java](../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtSkyLut.java)（仅 `sunDir` 变化时分发 `16×6` 工作组，约 `0.015 ms`，静止太阳 `0.000 ms`），经 [RtPipeline.java](../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtPipeline.java) Set 0 `binding 13`（`SKY_LUT_BINDING`）与 [RtComposite.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java) 绑定，将 [world.rmiss.slang](../shaders/world/world.rmiss.slang) 的 `16×8` 嵌套 `exp()` 积分替换为单次 `SampleLevel` 查表（非均匀 `sqrt(y)` 俯仰加密地平线 + `REPEAT` 方位无缝衔接）；离线 Slang/C++ 全半球 5 时段 770 方向验证正午至日落最大相对误差 `0.25%–0.84%`、天顶/接缝零 `NaN`；同步补充 [RtWorldShaderVariantTest.java](../src/test/java/dev/comfyfluffy/caustica/rt/pipeline/RtWorldShaderVariantTest.java) `binding 13` 校验。
  - **1D（视频设置暴露 DLSS-RR 模型预设与 `ngx_shim` 重置 Bug 修复）**：[RtVideoOptions.java](../src/main/java/dev/comfyfluffy/caustica/client/RtVideoOptions.java) 与 [en_us.json](../src/main/resources/assets/caustica/lang/en_us.json) / [zh_cn.json](../src/main/resources/assets/caustica/lang/zh_cn.json) 新增可热切换的 `DLSS-RR 模型预设`（`自动 / 预设 D (RR1) / 预设 E (景深) / 预设 F (RR2)`）；修复 [ngx_shim.cpp](../native/ngx_shim/ngx_shim.cpp) 切回 `Auto (0)` 时未清空共享 `g_capabilityParams` 导致前次预设粘滞的 Bug（详见 [BUGS.md](BUGS.md)），并重编 MSVC Release `ngxshim.dll`。
- **验证与部署**：`spirv-val` **`51/51`**（含 `sky_lut.comp.spv`）、JUnit **`321/321`**（0 失败/错误/跳过）、`test_air_density.py`（`1091+20`）、`test_parallax.py`（`35/35`）、`test_light_presample.py`（`3072+512`）及 Sky-View LUT 770 方向数值检验全通过。原子部署 **`caustica-0.5-mc26.3-stage1-air1-pom-skylut-rrpreset-20261216-233145.jar`**（SHA-256 `0ce5dd019f9b19abb47e376a0dee97883e632a276f7f81381e323b3a3ca524b3`，内含 `51` SPV 与 3 个 Windows DLL），旧包 `p1b` 已禁用为 `.jar.disabled`，待实机验收 Stage 1 收益与 Preset D/E/F 对比，随后推进 Stage 2（拆解 2.11 MB Pass B Mega-Kernel）。

## 26.3 室内性能与低照度稳定性深度调查（P0-1/P0-2）及 SHaRC + 可见性阴影裁剪优化（P1-A/P1-B） - 2026-12-14

- 完整实机数据、消融表、Nsight 拆解与回退记录见 [2026-12-14 室内性能与低照度稳定性研究报告](performance/2026-12-14-indoor-perf-and-lowlight-stability.md)。
- **热重载诊断与数据采集框架（P0-1 / P0-2）**：新增 [RtIndoorDiag.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtIndoorDiag.java)、[run_p0_indoor_sweep.py](../scripts/run_p0_indoor_sweep.py) 与 [analyze_p0_results.py](../scripts/analyze_p0_results.py)，支持同机位 4 Hz 热切换反弹/RIS/太阳/空气云/SHaRC/MIS/RR/SPP/定曝光，输出 64-uint 逐反弹硬件路径遥测及 `pre_rr` / `post_rr` / 全套 Guide Buffers 线性二进制读回。同步修复 `SharcConfig` `std430` 8 字节对齐越界崩溃（`0x49300000000`）与抓图 staging 提前释放 Bug（详见 [BUGS.md](BUGS.md)）。
- **P0-1 / P0-2 核心定位结论**：
  - 无光源暗室（`dark_window_room` / `dim_window_room`）Pass B `40.91–43.12 ms` 中 **`90.5%` 耗在 100% 撞墙的无效阴影射线**（全城 `45.9K` 光源触发 `24.3–25.7 ms` RIS 阴影 + `12.7–14.1 ms` 太阳阴影，纯 8 反弹追踪仅 `~3.9 ms`）；室内 `90–96%` LabPBR 光滑墙面（`rough_p50 = 0.075`）被旧 SHaRC `rough >= 0.35` 门限拒绝（`84.7%` 拒率）。
  - 运动彩色暗纹源自极低透光室 `pre_rr` `99.5%` 纯黑 + `0.5%` 高饱和孤点在失去时间历史后经 DLSS-RR 大半径插值产生；SHaRC 覆盖光滑漫反射后 `pre_rr` 纯黑率降至 `17.5%`，运动暗纹基本消失且 Pass B 直接腰斩至 `20.23–20.79 ms`。
- **P1-A：SHaRC 高精度无偏微光缓存与光滑非金属漫反射全覆盖（实机验收通过）**：
  - [sharc.slang](../shaders/world/sharc.slang)、[sharc_resolve.comp.slang](../shaders/world/sharc_resolve.comp.slang)、[world.rgen.slang](../shaders/world/world.rgen.slang)、[RtRadianceCache.java](../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtRadianceCache.java)：定点精度 `1024 -> 32768` + 无偏随机舍入；放开非金属非纯镜面漫反射反弹（`!showCelestial`）的 SHaRC 覆盖同时保持镜面/水/玻璃反射锐利；`12.5%` 训练路径贯穿全反弹。
  - 部署包 `caustica-0.5-mc26.3-p1a-sharc-smooth-stoch-20261214-222556.jar`（`50/50` SPIR-V、`321/321` JUnit PASS）实机确认：运动暗纹与染色玻璃边缘亮纹消失，室外 Pass B 降至 `8.03–9.15 ms`、室内降至 `17.53–17.94 ms`（`2.3×` 提速）。
- **P1-B：世界空间体素可见率驱动的无偏阴影轮盘赌（Visibility-Guided Shadow RR）与夜晚防残留防护**：
  - 扩展 `SharcConfig` 至 80 B（零隐藏 padding），新增 `visAccumBuf`（8 MiB）与 `visResolvedBuf`（2 MiB）记录每体素太阳/RIS 可见率；对高置信全遮挡体素（`conf >= 32 && vis < 0.08`）按无偏概率（`bounce 0` 最低 `12.5%`、`bounce >= 1` 最低 `6.25%`）裁剪太阳与 RIS（含 `risInitial`），对任意非遮挡探针实行 1 帧快攻唤醒。
  - 针对夜晚变亮反馈加入三项防护：`MAX_ACCUM_SAMPLES` 收敛至 `512` + 低流量体素每帧 `0.95^age` 衰减、日夜切换清空 SHaRC 与太阳移动 `> 5.7°` 刷新可见率、`sharcDeposit` 传播反射率上限 `0.88`。
  - **校验与部署**：`spirv-dis` 实测 `SharcConfig_std430` `ArrayStride 80`（偏移 `0/8/16/24/32/40/48/64` 零隐藏 padding）、`spirv-val` `50/50`、`JUnit` `321/321`、`test_light_presample.py` PASS；原子部署 `caustica-0.5-mc26.3-p1b-sharc-visrr-20261214-230025.jar`（SHA-256 `21b175d9d932835bf172370567f365489094faa197b38c54b5c774c9973df350`），待实机复测验收。

## 26.3 DLSS 4.5 RR 升级、光源闪烁根治、Reflex 设置与室内瓶颈初查 - 2026-12-13

- **DLSS 4.5 RR + 310.7.0 FG 混合打包**：[build.gradle](../build.gradle) 支持 `DLSS_SDK`（`nvngx_dlssd.dll` `310.9.16.0`）与 `DLSSG_SDK`（`nvngx_dlssg.dll` `310.7.0.0`）混合打包，修复 [RtFramePresenter.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtFramePresenter.java) 后缓冲尺寸匹配，恢复顺滑帧生成。
- **光源稳定化与 Reflex UI**：在 [lighting.slang](../shaders/world/lighting.slang) / [world.rgen.slang](../shaders/world/world.rgen.slang) 引入 NEE↔BSDF Veach MIS 与 `MAX_INDIRECT_CONTRIB_LUM = 20.0`；[RtLightGrid.java](../src/main/java/dev/comfyfluffy/caustica/rt/terrain/RtLightGrid.java) 升级为 `1/d⁴` 局部权重（本区占比 `11.8% -> 56.3%`）并默认关闭 `presample-pool`；[cloud_nubis.slang](../shaders/world/cloud_nubis.slang) 新增 `segmentMayCrossClouds` 高度早退（室内省 `~0.44 ms`）；视频设置新增热切换 NVIDIA Reflex（`关闭 / 开启 / 开启 + 增强`）。
- **已验证并回退的探索方案**：屏幕空间 ReSTIR DI（与 DLSS-RR 相关冲突引发满墙萤火虫）、首弹双 RIS（`+3.61–4.70 ms`、I-Cache 恶化）与视口边缘动态多 SPP（运动时帧率暴降与 FG 瞬移）均已完整移除。
- **SHaRC 原型与 Nsight 室内/室外拆解**：实现零描述符 BDA 512K 世界空间 SHaRC 缓存（[sharc.slang](../shaders/world/sharc.slang)、[sharc_resolve.comp.slang](../shaders/world/sharc_resolve.comp.slang)、[RtRadianceCache.java](../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtRadianceCache.java)）；Nsight 实测确认室内 Pass B 比室外慢 `+8.365 ms`（`29.313` vs `20.948 ms`），随后转入 P0-1/P0-2 精细量化定位。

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
