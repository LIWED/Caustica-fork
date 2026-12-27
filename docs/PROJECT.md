# Caustica 项目状态

## 2026-12-27 当前版本和后续顺序

PR #2 的 CI 使用 Khronos Vulkan-Headers 1.4.350.0 与 NVIDIA DLSS v310.9.16。Sodium 0.9.4、Distant Horizons 3.3.2 只作为构建依赖，由打包任务下载并校验。远端检查见 [PR #2](https://github.com/LIWED/Caustica-fork/pull/2/checks)。

DH 地形着色器测试直接校验官方 JAR 中的原始字节。`src/test/resources/fixtures/dh-native` 的两份着色器由 `.gitattributes` 禁止自动换行转换。

1. [0.6.3](https://github.com/LIWED/Caustica-fork/releases/tag/v0.6.3) 基于 [PR #2](https://github.com/LIWED/Caustica-fork/pull/2) 的 main 合并提交 `cb24343c`。Windows 和 Linux x64 共用一个 JAR，已在 `26.3-caustica-gpt` 安装，保留 gemini1 备份和原配置。447 项 Java 测试通过。515 个 Java 类、85 个 SPIR-V 和 3 个 Windows DLL 与实测包一致。[Linux 原生库的构建记录](https://github.com/LIWED/Caustica-fork/actions/runs/52097973062)和 [HP 技术声明](../THIRD_PARTY_NOTICES.md)。
2. 接下来处理复杂地图。保留 [ihou 机位和开关对照](performance/2026-12-27-ihou.md)，优先分析间接光路径和实体提交。第三阶段改善了批量编辑，静止及移动帧率没有稳定提升。诊断用的降画质参数不作为默认值。

## 版本记录

- 2026-12-27 `26.3-caustica-gpt` 已启用 `0.6.2+mc26.3.gemini1`，保留 0.6.2 禁用备份。合并 Gemini 至 `8fa829e8`，保留 Sodium 五阶段和 FG 等待保护，FG Lite 默认关闭。447 项 Java 测试、14 项脚本与 85 个 SPIR-V 通过。ihou 关云固定日照一轮静止平均 29.05 → 32.93 FPS，移动 26.36 → 27.60 FPS。[实测与限制](performance/2026-12-27-gemini-sync.md)

- 2026-12-27 [0.6.2 发布包](https://github.com/LIWED/Caustica-fork/releases/tag/v0.6.2) 已安装到 `26.3-caustica-gpt`，sodium6 禁用备份，配置不变。441 项 Java 测试通过。514 个 Java 类、75 个着色器及 3 个 DLL 与实测包相同。JAR 内含 HPWater 和 HanPi Volume Cloud 的[第三方声明](../THIRD_PARTY_NOTICES.md)及两份许可。

- 2026-12-27 已在 `26.3-caustica-gpt` 安装 `0.6.1+mc26.3.wall1.sodium6`，备份 sodium5，配置不变。第五阶段保留独立方块状态缓存，局部刷新挡雨高度。ihou 800 帧快照派发累计 103.07 → 69.83 ms，未确认稳定提帧。带与不带 Sodium 共核对 1,744,896 个高度值，差异 0。441 项 Java 测试和 13 项缓存检查通过。[对照及限制](performance/2026-12-27-sodium-snapshots.md)

- 2026-12-27 已在 `26.3-caustica-gpt` 安装 `0.6.1+mc26.3.wall1.sodium5`，备份 fg1，配置哈希不变。第四阶段按 RT 材质引用激活动画，ihou 图集绘制调用减少约 78%，未观察到稳定帧率提升。镜面、玻璃、手持、重载和无 Sodium 回放通过。437 项 Java 测试和 13 项缓存检查通过。[实测及限制](performance/2026-12-27-sodium-animations.md)

- 2026-12-27 `0.6.1+mc26.3.wall1.sodium4.fg1` 开启 Reflex 与 FG 平顺时，ihou 固定机位真实帧呈现中位数 38.95 → 0.21 ms。关闭 Reflex 时仍有约 11 ms 等待。433 项 Java 测试通过。[对照与限制](performance/2026-12-27-fg-present.md)

- 2026-12-27 `26.3-caustica-gpt` 已安装 `0.6.1+mc26.3.wall1.sodium4`，禁用备份 sodium3，保留画质及 FG 配置。ihou 批量编辑平均 25.95 → 27.31 FPS，静止和移动没有稳定提升。GPU 间接光开销最高，隔离回放还观察到 FG 呈现等待。430 项 Java 测试和 13 项覆盖缓存检查通过。[实测和限制](performance/2026-12-27-ihou.md)

- 2026-12-27 在 `26.3-caustica-gpt` 启用 `0.6.1+mc26.3.wall1.sodium3`，禁用备份 sodium2，保留配置。合入 Wall1 后，Novigrad 墙面最大局部变暗 9.3/255，超限 0。第二阶段默认 2 MiB，最终移动对照的快照任务 10016 → 2791，单轮上传峰值 4.87 → 2.00 MiB。425 项 Java 测试、13 项覆盖缓存检查通过。带与不带 Sodium 均完成独占实测。[数据、参数和限制](performance/2026-12-27-terrain-streaming.md)

- 2026-12-27 已在 `26.3-caustica-gpt` 启用 `0.6.1+mc26.3.ui9.sodium2`，保留 Wall1 禁用备份，配置哈希不变。此包基于 `cc99eb30`，不含 Wall1 墙面修复。420 项 Java 测试通过，75 个 SPIR-V 与 UI9 逐字节一致。带和不带 Sodium 均实测可玩。相同包传送 256 格后，开启优化使 Sodium 额外构网从 233 次降至 0。主菜单偶发原生退出仍待定位。[调度机制与独占复测](performance/2026-12-27-sodium-terrain.md)

- 2026-12-27 Wall1 已安装至 `26.3-caustica-gpt`，禁用备份 UI9 Sodium。配置哈希未变。418 项测试通过，Novigrad 走廊两套配置共六轮复测，最大局部变暗 6.96 级。阴影区域间接光开销增加。[复测说明](performance/2026-12-27-wall.md)

- 2026-12-27 `26.3-caustica-gpt` 已启用 UI9 Sodium 兼容包和 Sodium 0.9.4，备份旧 sodium1，保持现有配置。418 项测试通过。独立客户端分别从 Sodium 和原版视频菜单进入 10 个主题并返回，Sodium 待应用的改动保留。仅验证菜单，未测本版性能。构建时设置 `CAUSTICA_SODIUM_JAR` 或使用[本地依赖路径](performance/2026-12-26-sodium.md#入口与构建)。

- 2026-12-27 已在 `26.3-caustica-gpt` 安装 UI9 并禁用备份 HPC7，原配置哈希不变。416 项测试通过。独立 26.3 客户端在视频设置中验证了 10 个主题、163 个控件、搜索、折叠、三种水面模式及 Shift 左键保护。全局重置后 208 个注册值与默认值一致，关闭菜单前已写入 TOML。75 个着色器与 HPC7 逐字节一致。

- 2026-12-27 已在 [README](../README.md#第三方技术与致谢) 的中英文部分补充 AshenOneArt 的 HPWater 和 HanPi Volume Cloud 署名、使用范围、许可与对应源码入口。仅更新本地文档。

- 2026-12-27 已在 `26.3-caustica-gpt` 安装 HPC7，禁用备份 HPC6，保留 HPC5 安装时画质。十组固定风场对照的云专用均值 5.14 → 4.29 ms，整帧均值 25.66 → 24.16 ms。动态风场旧版复跑遇到两次 Vulkan 设备丢失，无法给出匹配的动态提速比例。[七项 GPU 计时与画面对照](weather/hpc7.md)

- 2026-12-27 GPT 试玩和回放改用 `E:\Minecraft\.minecraft\versions\26.3-caustica-gpt`，原 `26.3-Fabric 0.19.5` 留给 Gemini。已迁入 9 个世界，保留新实例原世界，材质包按原顺序启动。启用 HPC6 并备份 HPC5，使用 HPC5 安装时画质（107% 云量、200% 雨后光柱）。[实例与验证](weather/hpc6.md)

- 2026-12-27 已启用 HPC5，禁用备份 HPC4。按要求启用体积光和空气雾，保留两层云、107% 云量和 200% 雨后光柱。新增「天气与日月 → 雨后平行光柱」，默认开启。海岛 17 组对照完成。[HPC5 记录](weather/hpc5.md)

- 2026-12-26 已启用 HPC4，禁用备份 HPC3，保留两层云与原设置。新增 HP 层积云、HP 中高云和分层天气演变。14 组海岛实机对照覆盖两层、三层、雷暴和雨后 120 秒。[HPC4 数据与截图](weather/hpc4.md)

- 2026-12-26 用户退出游戏后启用 HPC3，备份禁用 HPC2，保留原配置。新增「云形与细节 → HP 云型轮廓」，可独立切换原云形。完成海岛十组实机对照与穿云采样修正。后续 HPC4 侧重高空云和天气变化。[HPC3 记录](weather/hpc3.md)

- 2026-12-26 已安装 HPC2，禁用备份 HPC1，原配置不变。新增默认开启的「HP 云层边界受光」，可单独关闭以回到 HPC1。海岛同包三档、八组实机对照完成。下一阶段按原计划处理云型 LUT 和侵蚀。[HPC2 实机与回归](weather/hpc2.md)

- 2026-12-26 已启用 HPC1，禁用备份 wavefront-compact-p1，常用实例配置未改。新增默认开启的「HP 体积云漫射」，以 W14 云形为基线，只替换低云日光漫射。已完成海岛 8 组对照。下一阶段处理云顶边界受光和云底层次。[HPC1 记录](weather/hpc1.md)

- 2026-12-26 已安装 W14，禁用备份 wavefront-compact-p1，W13 保持禁用，原配置不变。新增「波高缓存」，默认开启，HPWater 主射线共享当前及上一帧的波面顶点高度。Novigrad 四轮交替测试中整帧中位数 23.26 → 23.97 FPS。[W14 数据](weather/water14.md)

- 2026-12-26 已安装 `w13`，禁用备份 P45 shadow2，原配置不变。白天亮度变化主要与晴日直射增强和后期设置有关。新增可选水面间接光采样，默认完整。港口性能档三轮中位数 24.42 FPS，完整 23.47 FPS。[白天排查](weather/daylight13.md) · [水面复测](weather/water13.md)

- 2026-12-26 已安装 `focus12b`，禁用备份 `lite05hp`，保留现有设置。HPWater 焦散改用当前波面，静水无波源时停止模拟与光子派发。Novigrad 同机位交替复测，常用配置 21.75 FPS，起伏 0% 为 24.87 FPS，关风浪为 28.04 FPS。[实机数据和对照](weather/water-focus12.md)

## Gemini 分支 8fa829e8

- 2026-12-27 `wavefront-compact-p3-fglite`（`caustica-0.6.1-mc26.3-wavefront-compact-p3-fglite-20261227-171238.jar`，SHA-256 `d6b9921f91471006e9f785fa4dd5a36c41b8c9bc13a7e2fa4da219d1a86fca12`）完成 **Phase 3 零画质损失光追核心微调优化** 与 **DLSS 帧生成轻量模式（FG Lite）实时选项**，并已部署至本地 26.3 实例（前版 `caustica-0.6.1-mc26.3-wavefront-compact-p21-20261227-143717.jar` 已实机 Nsight `java_2026_12_27_14_48_17.ngfx-gputrace` 复测确认干场景焦散成功关停、Caustica Core 由 `14.902 → 9.485 ms` / `-36.4%`、整帧 `22.917 → 17.503 ms` / `+30.9% FPS`，已禁用保留，`caustica.toml` 中 `heavy-crash-diagnostics = false` 未改动，未推送）。改动要点：① **Phase 3 无损着色器与 Pass 提速**：(a) `sharc_resolve.comp.slang` 将 `if (key == 0u) return;` 前置到 `accum`/`visAccum`/`indAccum` 读取之前，跳过约 85% 空槽位显存读取并将寄存器降至 `36`；(b) `lighting_ris.slang` 合并 `risInitialWithBudgetAndContext` 重复的 pooled/non-pooled 评估尾部，配合 `world_direct.comp.slang` 收缩 `sharcCfg` 作用域与去活 `sharcVisAccumAddr`，使 `world_direct_near.comp.spv` SASS 体积缩减 `8.3 KB`（`463,488 → 455,168 B`）、`world_direct_near_volume.comp.spv` 缩减 `6.7 KB`（`592,512 → 585,856 B`）；(c) `shadow_query.slang` 在 `visibilityInline` 内将 `CandidateTriangleBarycentrics`/`CandidateTriangleRayT` 延迟到实际使用分支（`BUCKET_TRANSLUCENT` 全跳、`BUCKET_WATER` 跳重心）并为辅助内联 `RayQuery` 补齐 `RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES`；(d) `world_indirect_bounce.rgen.slang` 压缩循环存活态（`packedPix`、循环不变标志并入 `pathState`、`prevRisCtx` 10-bit 符号扩展+FP16 打包）并仅外提极冷的 `underwaterSolarModifierBounce`/`shadeBackSssSolarBounce`（保持 `stepDielectricBounce` 内联避免 22 参 ABI 开销），使 `world_bounce_near_ser.rgen.spv` 与 `world_bounce_near_volume_ser.rgen.spv` 的 `rgenStack` 从 **`160 B` 降至 `128 B`（−20.0%）**、`world_bounce_near.rgen.spv` 从 `192 B` 降至 `160 B`；(e) `world.rchit.slang` 在 `pageFeatures == 0u` 时跳过材质页 UV/LOD 计算并对晴天干地早出跳过雨湿/水洼评估；(f) 干场景 `waterHighlights` + `water_glint.comp` 零显存 GPU 间接分发（`segment.slang` 复用 `COMPACT_HEADER_BYTES` 尾部 `48..63` 偏移、`world_primary.rgen.slang` 按帧戳+Warp 投票更新、`RtDisplayPipeline.compositeWaterGlintsIndirect` + `RtComposite` 接入），干态连续帧免写 `waterHighlights`（省 `9.7 MB/帧`）并以 `0` 工作组跳过 `water_glint.comp`，出入水切换首帧零延迟清零/唤醒；② **DLSS 帧生成轻量模式（FG Lite，默认关闭）**（`native/ngx_shim/ngx_shim.cpp`、`NgxLibrary.java`、`CausticaConfig.java`、`RtDlssFg.java`、`RtComposite.java`、`RtVideoOptions.java`、`en_us.json`、`zh_cn.json`）：基于官方 NGX SDK `310.9.16.0` 新增 `ngxshim_create_dlssg_ex(..., int liteMode)`（向后兼容 6 参 `ngxshim_create_dlssg`），每次创建显式设置 `DLSSG.LiteCandidateBlendingEnabled`、`DLSSG.UserInterfaceRecompositionEnabled` 与 `DLSSG.ResourceNeverProvidedFlags`（开启后省略每帧 HUDless 拷贝与 UI/HUDless 绑定以降低 FG 开销、提高有效补帧倍率，关闭时保持原高质量 UI 重合成）；新增实时热切配置 `frame-generation.lite-mode` 与视频设置「帧生成轻量模式」（位于「帧生成节拍平顺」旁，重编 `ngxshim.dll` `86,528 B` 并随 JAR 打包校验）。校验通过：JUnit **86 测试类 / 406/406**（含 `RtCompactionLayoutTest` 48 偏移断言与 `RtVideoOptionsTest` 校验）、11 项 Python 着色器回归通过（`test_rr_guide_math` **29/29**、`test_psr_actual` **230/230**、`test_primary_hit` **1024/1024**、`test_air_density`、`test_lod_rt_shader`、`test_half_normal_brdf`、`test_cutout_coverage`、`test_cloud_banding`、`test_cloud_resolve`、`test_cloud_shape`、`test_cloud_temporal`；注：仓库已有陈旧脚本 `test_light_presample.py` 与 `test_solar_brdf_finite.py` 因早先 SSS/阴影重构已存在夹具签名失配，本次未改动亦未声称通过）、SPIR-V **83/83**（0 违规）、RTX 4060 无头 250 轮实测最终 `.spv`（0 崩溃、0 NaN/Inf、`rgenStack = 128 B`，混合与全命中水体+手持光均与 Phase 2.1 `meanRGB` 逐位一致）、`ngxshim.dll` 20 项导出符号（含 `ngxshim_create_dlssg_ex`）、`WorldPushData = 1744 B`、`waves.bin` 4 MiB 与三份 Windows DLL SHA-256 核验通过，待实机复测。

- 2026-12-27 `wavefront-compact-p21`（`caustica-0.6.1-mc26.3-wavefront-compact-p21-20261227-143717.jar`，SHA-256 `20f276b3c165946bf48b0b5c73e6e77a404e4516b20447e40cbb1b5eee68bfbf`）已实机 Nsight `144817` 验收（干场景焦散成功关停，整帧 `22.917 → 17.503 ms` / `+30.9% FPS`，Caustica Core `14.902 → 9.485 ms` / `-36.4%`）并禁用保留。完成 **Phase 2.1 HPWater 焦散精确像素计数门控修正**，并已部署至本地 26.3 实例（前版 `caustica-0.6.1-mc26.3-wavefront-compact-p2-20261227-132922.jar` 已实机 Nsight `java_2026_12_27_13_47_35.ngfx-gputrace` 复测确认 Pass B1 寄存器由 `96 → 80`、占用率 `28.6% → 38.5%`、`sharcSegmentClearInline` 减半 `-53.8%`、Pass A+B1+B2 合计 `8.267 → 7.613 ms` / `-0.654 ms`，但暴露 1 像素 `isWater` 布尔门控被街景隐藏水池/粗糙高光误唤醒导致 `1.510 ms` 焦散未关闭，已禁用保留，未推送）。修正要点：① **以水底日照焦散实际像素计数替代水面 1 像素布尔标志**（`hpwater_types.slang`、`world_primary.rgen.slang`、`world.rgen.slang`、`RtHpWater.java`、`RtHpWaterTest.java`）：移除 `world_primary`（恢复 Pass A 与 Phase 1.5 一致的零额外开销体积）与 `world.rgen` 水面命中处标记；改为仅在 `world.rgen.slang` 真正执行阳光水底焦散查表 `hpWaterCausticLookupAddr` 且满足 `showCelestial && rayConeSpread < 0.02`（覆盖直视水底、透过玻璃、镜面/水洼清晰反射，彻底排除粗糙高光与漫反射弹射）时调用 `hpWaterMarkCausticVisible()` 做上限 `256` 的原子像素计数（超过即 L1 只读零原子），`RtHpWater` 设置 `CAUSTIC_VIS_PIXEL_THRESHOLD = 48` 像素阈值（占屏 `0.004%`，约 7×7 像素；零星远景水缝保持解析 RGB 回落并跳过 `1.51 ms` 光子三 Pass，真实水池/湖泊/海滩及潜水态瞬间全开完整 `1024×1024` 双级联光子焦散）；② **湿场景焦散加速**（`hpwater_caustic.comp.slang`）：为 `rq1`/`mrq`/`rq2` 补齐 `RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES`。校验通过：JUnit **86 测试类 / 406/406**（新增 `isCausticVisibilityTriggered` 阈值边界断言）、5 项 Python 回归（`test_rr_guide_math` **29/29**、`test_psr_actual` **230/230**、`test_primary_hit` **1024/1024**、`test_air_density` **100%**、`test_lod_rt_shader` **通过**）、SPIR-V **83/83**（0 违规）、RTX 4060 无头 250 轮 VVL 0 报错/像素逐位一致验证、`WorldPushData = 1744 B`、`waves.bin` 4 MiB 与三份 Windows DLL 核验通过，待实机复测与新抓帧验收。

- 2026-12-27 `wavefront-compact-p2`（`caustica-0.6.1-mc26.3-wavefront-compact-p2-20261227-132922.jar`，SHA-256 `91ab422c71956d812c4c79d5b5bbb47e4bbf492619201f8e2d338e2b935eecad`）已实机 Nsight `134735` 验证 Pass B1+B2 合计净降 `-0.654 ms`（`8.267 → 7.613 ms`，`world_direct` 寄存器 `96 → 80`、占用率 `28.6% → 38.5%`）并禁用保留（因水面 1 像素布尔门控未在街景关掉 `1.51 ms` 焦散，已由 `wavefront-compact-p21` 修正）。完成 **Phase 2 零画质损失光线追踪性能优化**（前版 `caustica-0.6.1-mc26.3-wavefront-compact-p15-20261227-123843.jar` 已实机 Nsight `java_2026_12_27_12_49_55.ngfx-gputrace` 验收通过——整帧 `22.917 ms → 18.859 ms` / `-4.058 ms / +21.5% FPS`，Caustica Core `14.902 → 10.855 ms` / `-27.2%`，Pass B2 `7.790 → 3.407 ms` / `-56.3% / 2.29×`，已禁用保留，未推送）。围绕 `124955` 剩余三大无损热点实施优化：① **干场景 HPWater 光学可见性门控**（`hpwater_types.slang`、`hpwater.slang`、`world_primary.rgen.slang`、`world.rgen.slang`、`RtHpWater.java`、`RtComposite.java`）：`HpWaterConfig` 扩展至 `224 B`（`WorldPushData` 保持 `1744 B`），新增 4 槽位 `64 B` 主机可见标志环 `visibilityBuf` 与 `HPWATER_FLAG_CAUSTICS_FALLBACK`（`16u`）；仅从直接主射线水面（`world_primary`）、光学链（`showCelestial == true`）镜面/玻璃内水体或水下焦散（`world.rgen`）及 CPU 潜水标志（`submerged`）标记可见（不计入翻越屋顶的不可见漫反射间接弹射），配以世界加载/传送 6 帧预热与 12 帧防抖迟滞；干场景下彻底跳过 `prepareCaustics` / `dispatchHpWaterCaustics` / `filterAndBuildMips`（实测 `124955` 为 `1.391 ms`）及全干 `64×64` 盒的 2D 波动方程，同时在不可见漫反射弹射或 180° 急转入水首帧无缝回落至 `hpWaterFarFieldCaustic` 解析 RGB 色散焦散（零黑闪/零跳变），并附带 `VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR → VK_PIPELINE_STAGE_HOST_BIT` 规范同步屏障；② **Pass B1 SHaRC 防漏光射线阈值校准与权重剪枝**（`shadow_query.slang`）：`sharcTapNeedsClearance` 相对对比度阈值由过于敏感的 `0.015`（1.5%，导致平街 1-SPP 噪声空耗 Pass B1 `9.74%`）提高至 `0.14`（14%）同时严格保留 `+ 1.0e-5` 绝对底限（封闭暗室 100% 封严防漏光），对 `s10`/`s01`（`w > 0.005`）与 `s11`（`w > 0.01`）增加双线性权重剪枝，并为 `visibilityInline` 与 `sharcSegmentClearInline` 添加 `RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES`；③ **Pass A / `world.rchit` 与 `srgbToLinear` 通用热点提速**（`world.rchit.slang`、`math.slang`）：为无 LabPBR `_s`/`_n` 的标准水体新增 100% 逐位等价早出路径（跳过 `uv0..uv2` 加载、`HitTriangleVertexPosition(0..2)` MIO 读取、`blockAlbedoAtlas.GetDimensions` 与 `rayConeTextureLod`）；`rayConeTextureLod` 改用平方边长 `edgeTexelsPerWorldSq` + `0.5 * log2(footprintSq)`（消除每次命中 6 次 `sqrt()` SFU 且数学恒等）；`srgbToLinear` 以精确 `t²`-加权 `sqrt(t)` 三次逼近多项式（最大误差 `1.7e-5`，在 `0.0`/`1.0` 精确）替代 6 次 SFU `LG2/EX2`。校验通过：JUnit **86 测试类 / 406/406**（新增 `RtHpWaterTest.drySceneCausticGatingWarmsUpShutsDownCleanlyAndWakesImmediatelyOnWater` 覆盖 6 类干湿/潜水/预热/迟滞场景）、5 项 Python 回归（`test_rr_guide_math` **29/29**、`test_psr_actual` **230/230**、`test_primary_hit` **1024/1024**、`test_air_density` **100%**、`test_lod_rt_shader` **通过**）、SPIR-V **83/83**（0 处违规、4 份 `world_direct*.comp` 0 处 `DontInline`、HPWater 纯 BDA 0 描述符集）、RTX 4060 无头实测最终 JAR 内 `.spv` 250 轮（VVL 0 报错、`group0Stack = 160 B`、SER 与非 SER 像素逐位一致）、`WorldPushData = 1744 B`、`waves.bin` 4 MiB 与三份 Windows DLL 核验通过。

- 2026-12-27 `wavefront-compact-p15`（`caustica-0.6.1-mc26.3-wavefront-compact-p15-20261227-123843.jar`，SHA-256 `979906886df33346c623091ae9a14311d86785e617c65ca748ebf698d9989004`）已通过实机 Nsight GPU Trace（`java_2026_12_27_12_49_55.ngfx-gputrace`，同机位白天街道，整帧 `22.917 → 18.859 ms` / `+21.5% FPS`，Caustica Core `14.902 → 10.855 ms` / `-27.2%`，Pass B2 `7.790 → 3.407 ms` / `-56.3%`，`No Instructions` 停顿由 `44.6%` 骤降至 `10.2%`，Pass A `1.780 → 1.650 ms`，Pass B1 无干扰恢复至 `2.59–2.64 ms`）验收并禁用保留（代码已包含在最新 `wavefront-compact-p2` 部署包中）。完成 **Phase 1.5 无损编译/指令缓存根治优化**（前版 `caustica-0.6.1-mc26.3-wavefront-compact-p1-fix-20261227-113922.jar` 已禁用保留，未推送）。基于实机 4,000+ 帧零崩溃下抓取的两份新 Nsight GPU Trace（`java_2026_12_27_11_47_20.ngfx-gputrace` 黄昏与 `java_2026_12_27_11_47_34.ngfx-gputrace` 白天同机位，确认 Pass B2 已由 `7.790 ms` 大降至 `4.721 ms` / `-39.4%`、VRAM Write `-67.5%`，但同步暴露两项瓶颈）及 RTX 4060 `VK_KHR_pipeline_executable_properties` 实测：① **根治 Pass B1（`world_direct.comp`）`2.007 ms → 4.258 ms` 回归**（`build.gradle`、`world_direct.comp.slang`、`shadow_query.slang`）：移除全部 4 份 `world_direct*.comp` 的 `-DCAUSTICA_OUTLINE_RAYGEN=1` 与热路径 `[noinline]`（驱动编译器指标实测由 `128 regs / 272 B lmem / 12,544 B smem` 恢复至 `96 regs / 32 B lmem / 9,984 B smem`，消除 9.1× `Branch Resolving`、6.2× `No Instructions` 与 +18% L2 溢出，并在 `RtWorldShaderVariantTest` 新增 `dontInlineFunctionCount == 0` 回归护栏）；② **根治 Pass B2 `world_bounce` `44.6% Stalled on No Instructions` L1 I-cache 抖动**（`world_indirect_bounce.rgen.slang`、`shadow_query.slang`、`sharc.slang`）：取消热函数 `visibilityInline` / `sharcReadIndirectIrradBilinearGuarded` / `sharcDepositSplit` 的 `[noinline]`（保留全部冷路径 HPWater/水体/体积云/空气雾/雨纹/SSS/动态光外提），并将 `world_indirect_bounce` 的循环内双追踪点（`bounce == 1` SER + `bounce >= 2` `TraceRay`）统一为**循环内单 SER 调用点 + 循环外不可达 `worldPush.maxBounces == 0xFFFFFFFFu` `TraceRay` 守卫**，在 100% 避开 NVIDIA 621.24 驱动 `IP_INVALID` 缺陷的同时消除双份循环续体复制，使 `group0Stack` 由 `192 B` 降至 `160 B`（相对基线 `896 B` `-82.1%`）。校验通过：JUnit **86 测试类 / 405/405**、5 项 Python 回归（`test_rr_guide_math` **29/29**、`test_psr_actual` **230/230**、`test_primary_hit` **1024/1024**、`test_air_density` **100%**、`test_lod_rt_shader` **通过**）、SPIR-V **83/83**（0 处 `DontInline->OpTraceRayKHR`、0 处无 `OpTraceRayKHR` 的 SER、4 份 `world_direct*.comp` 0 处 `DontInline`、HPWater 纯 BDA 0 描述符集）、RTX 4060 无头实测最终 JAR 内 `.spv` 250 轮（含 VVL 0 报错、`world_bounce_near_ser` 与 `world_bounce_near` 像素逐位一致、`world_bounce_near_volume_ser` 0 崩溃）、`WorldPushData = 1744 B`、`waves.bin` 4 MiB 与三份 Windows DLL 核验通过。

- 2026-12-27 `wavefront-compact-p1-fix`（`caustica-0.6.1-mc26.3-wavefront-compact-p1-fix-20261227-113922.jar`，SHA-256 `2688765766a3e7360df5ffef4f5381a0709878799de38546abcf6f334613ce45`）已实机验证连续 4,000+ 帧零崩溃并禁用保留（代码已包含并由 `wavefront-compact-p15` 进一步优化）。修复首版 `wavefront-compact-p1` 实机进世界触发的 `VK_ERROR_DEVICE_LOST`（`IP_INVALID` / `Shader Instruction Error`），并已部署至本地 26.3 实例（首版 `caustica-0.6.1-mc26.3-wavefront-compact-p1-20261226-220221.jar` 已禁用保留，`caustica.toml` 中临时诊断开关 `heavy-crash-diagnostics` 已恢复为 `false`，未推送）。通过 `nv-aftermath-format` 解码厂商故障转储并在本机 RTX 4060（`AD107-B`、驱动 `621.24`）运行 14 组无头 Vulkan 对照矩阵，精准定位根因为 NVIDIA 光追编译器在 `world_bounce_near_ser` / `world_bounce_near_volume_ser` 仅含循环内 SER（`OpReorderThreadWithHitObjectEXT` + `OpHitObjectExecuteShaderEXT`）而模块内零 `OpTraceRayKHR` 时，第 2 次弹射续体恢复触发 `IP_INVALID` 代码生成错误。修复将 `world_indirect_bounce.rgen.slang` 改为满载发散的 `bounce == 1` 走 `traceRadianceReordered`（保留 SER 主收益）、稀疏尾段 `bounce >= 2` 走 `traceRadiance`（`OpTraceRayKHR`），同步显式初始化 `prevRisCtx = risGridContextEmpty()` 消除两处循环头 `OpUndef` Phi，并在 `RtWorldShaderVariantTest` 新增 SPIR-V 操作码回归护栏。校验通过：RTX 4060 无头实测正式编译产物 `world_bounce_near_ser.rgen.spv`（`VK_LAYER_KHRONOS_validation` 0 报错、混合+全命中水体/动态光 4 弹射共 103 轮 100% 零崩溃、与非 SER 输出像素逐位一致且 GPU 平均 `1.433 ms` 优于非 SER `1.496 ms`）、JUnit **86 测试类 / 405/405**、`scripts/test_rr_guide_math.py` **29/29**、`scripts/test_psr_actual.py` **230/230**、`scripts/test_primary_hit.py` **1024/1024**、`scripts/test_air_density.py` **100%**、`scripts/test_lod_rt_shader.py` **246/246**、SPIR-V **83/83**（0 违规）、`WorldPushData = 1744 B`、`waves.bin` 4 MiB 与三份 Windows DLL 核验通过。

- 2026-12-26 `wavefront-compact-p1`（`caustica-0.6.1-mc26.3-wavefront-compact-p1-20261226-220221.jar`，SHA-256 `ac18bbb72b8166b902d099bcfb959b76f5d5428ae3878f5c42cd50f8df42e9cb`）基于 `e689e46d`（按要求暂不同步 `84b78f8e`）针对 Nsight GPU Trace `java_2026_12_26_18_48_02.ngfx-gputrace`（RTX 4060 Laptop，整帧 `22.917 ms` = DLSS-RR `8.015 ms` + Caustica RT `14.902 ms`，其中 Pass B2 `7.790 ms`、`248,596` 次 `LDL/STL` 局部内存溢出、`25.8%` 占用率、`~65%` 死线程，Pass B1 `2.007 ms` 零外提，Pass A `1.780 ms`）完成 **Phase 1 零画质损失光线追踪框架重构**，并已部署至本地 26.3 实例（原启用包 `caustica-0.6.1+mc26.3.w13.jar` 已禁用保留，未推送）。改动要点：① **Wavefront Pass B2 流压实 + 三轨道精简间接追踪**（`RtDeviceBringup.java`、`segment.slang`、`world_direct.comp.slang`、`world_indirect_bounce.rgen.slang`、`world_sky.rgen.slang`、`world_common.slang`、`world.rmiss.slang`、`trace.slang`、`trace_ser.slang`、`lighting.slang`、`world.rgen.slang`、`build.gradle`、`RtPipeline.java`、`RtComposite.java`）：开启 `rayTracingPipelineTraceRaysIndirect` 与计算着色器 `VK_SUBGROUP_FEATURE_BALLOT_BIT`（保留 `-Dcaustica.rt.disableIndirectCompaction` 及传统 2D 回退，零修改 `WorldPushData = 1744 B` 与描述符集布局），在 `primaryHitBuffer` 64 B 对齐尾部追加 3 组间接命令头与 3 条像素工作列表（`COMPACT_INDIRECT_FLAG = 1 << 30` 复用 `lightGridDims.w`）；Pass B1 通过 `WaveActiveCountBits` 每 Warp 单次原子将全屏像素互斥切分为 4 类——`DONE`（Pass B2 零线程）、`BOUNCE`（存活不透明弹射像素 → 独立精简 `VkPipeline` 的 `world_bounce*.rgen.spv`，编译期彻底剔除 PSR/FG/Guide/Bounce-0/粒子/诊断代码，`%main` 指令数较旧 `world_near_volume_psr_fg_ser.rgen` 从 **`40,979` 骤降至 `8,998`（−78.0%）**）、`SKY`（纯空气天空未命中 → `world_sky*.rgen.spv`，`%main` 仅 **`139` 指令**、`cullMask = 0` 直达 `world.rmiss`，并通过 `PAYLOAD_CAMERA_CLOUD_PIX` 精确传递 1D 屏幕像素坐标给 `cloudCamera`）、`COMPLEX`（镜面/水体/玻璃/粒子/DH 原生表面/水下相机 → 压实 1D 模式的 `world.rgen`），并补齐 `vkCmdUpdateBuffer` + `DRAW_INDIRECT | RAY_TRACING_SHADER | COMPUTE_SHADER` 显式同步屏障；② **全局冷路径 `[noinline]` 外提（严格保持零 `DontInline -> OpTraceRayKHR`）**（`hpwater.slang`、`rain_surface.slang`、`world_primary.rgen.slang`、`guides.slang`、`world.rgen.slang`、`world_direct.comp.slang`、`build.gradle`）：为 HPWater 引入 `uint64_t configAddr` 外提封装 `*Addr(...)` 规避 208 B 结构体按值 ABI 拷贝，外提 `rainRipple` 与 `shadeDynamicLightsInline` 并为全部 4 份 `world_direct*.comp` 启用 `-DCAUSTICA_OUTLINE_RAYGEN=1`，使 `world_direct_near_volume.comp` `%main` 从 **`20,273` 降至 `7,568`（−62.7%）**、`world_near_volume_psr_fg_ser.rgen` `%main` 从 **`40,979` 降至 `25,522`（−37.7%）**、`world_near_volume_psr_fg_primary.rgen` `%main` 从 **`83,153` 降至 `67,798`（−18.5%）**。校验通过：JUnit **86 测试类 / 405/405**（扩充 `RtWorldShaderVariantTest` 覆盖全部 10 份精简间接/天空变体，新建 `RtCompactionLayoutTest`）、`scripts/test_rr_guide_math.py` **29/29**、`scripts/test_psr_actual.py` **230/230**、`scripts/test_primary_hit.py` **1024/1024**、`scripts/test_air_density.py` **100%**、`scripts/test_lod_rt_shader.py` **246/246**、SPIR-V **83/83**（`spirv-val --target-env vulkan1.2` 0 失败、传递闭包 `DontInline->OpTraceRayKHR` 违规 = 0、HPWater 纯 BDA 零描述符集）、`WorldPushData = 1744 B`、`waves.bin` 4 MiB 与三份 Windows DLL 核验通过，实机性能收益与画质一致性待实机复测。

- 2026-12-26 `psr-dof-motion-blur`（`caustica-0.6.1-mc26.3-psr-dof-motion-blur-20261226-180454.jar`，SHA-256 `6cb73c28fcd0c6cdd24d5e90412bd82cfe8ff233152f0c6dd2cc8ccd8c8e1a3d`）基于 `8916265a` 完成动态模糊、景深与全部 PSR（镜面/多级镜面/自发光/镜中玻璃/直视玻璃/玻璃后镜面/TIR/楔形折射/历史拒绝遮罩及 SDR 2× FG 组合）的兼容适配与显示后处理加固，并已部署至本地 26.3 实例（原启用包 `caustica-0.6.1+mc26.3.focus12b.jar` 已禁用保留，未推送）。改动要点：① **解除 PSR 与景深/动态模糊互斥**（`RtOpticalGuideStatus.java`、`zh_cn.json`、`en_us.json`）：`blocker()` 仅保留 RR、非 SDR 2× FG 与 DH 限制，景深和动态模糊开启（含两者同开及搭配 SDR 2× FG）时全部 PSR 光学 Guide、`psrVariant()` 与 `fgMirrorMotionAllowed()` 均保持允许生效，同步更新中英文提示文案；② **历史重置与零额外显存遮罩直连**（`RtComposite.java`、`RtDisplayPipeline.java`）：PSR 开关或选项位变化时同步置 `dofHistoryValid = false` 与 `fgReset = true`（避免切换瞬间混入物理/虚像错配历史），并将 Pass A 已每帧覆写的渲染分辨率 `gDisocclusionMask`（`R8_UNORM`）接入显示管线 `binding 10`（`PUSH_BYTES` 保持 `72 B` 零膨胀）；③ **显示后处理 PSR 光学边界与防串色加固**（`shaders/display/display.comp`）：以 `sanitizeMotion()` 与基于最近渲染纹素参考深度+速度一致性的双边运动采样 `motionBilateral()` 替换无保护双线性 `motionLinear()`，彻底消除镜框、玻璃边缘与 TIR 缝处混合假速度导致的运动模糊异常拖影及景深时域边缘重影；`applyMotionBlur()` 新增 `gDisocclusionMask` 边缘跳过与采样点速度一致性权重（阻断同深度反方向镜面/TIR 接缝跨界串色）；`resolveTemporal()` 接入 `gDisocclusionMask` 历史即时拒绝与非有限值守卫；景深对焦与弥散圆保持读取展开后的光学虚拟深度 `gDepth`，使镜中与玻璃后景物遵循真实镜头光学对焦。校验通过：JUnit **85 测试类 / 402/402**（更新 `RtOpticalGuideStatusTest` 与 `RtWorldShaderVariantTest` 含 `display.comp.spv` binding 10 校验）、`scripts/test_rr_guide_math.py` **29/29**、`scripts/test_psr_actual.py` **230/230**、`scripts/test_primary_hit.py` **1024/1024**、`scripts/test_air_density.py` **100%**、`scripts/test_lod_rt_shader.py` **246/246**、SPIR-V **73/73**（`spirv-val` 0 失败、传递闭包 `DontInline->OpTraceRayKHR` 违规 = 0、HPWater 纯 BDA 零描述符集）、`WorldPushData = 1744 B`、`waves.bin` 4 MiB 与三份 Windows DLL 核验通过，实机画面与动态观感待实机复测。

## 2026-12-26

- 2026-12-26 本地安装 `lite05hp`，保留 0.6.1 禁用备份及常用配置。新增可选 0.5 解析波面，支持 HPWater 物理波与光子焦散。海岸关闭 FG，三轮中位数为轻量 30.97 FPS、HPWater 25.94 FPS。[设置、限制与实测](weather/water05.md)

- 2026-12-26 已构建并安装 `0.6.1`，保留 fix9 禁用备份。修复拼接双台阶和楼梯在半格处重复透光。399 项 Java 测试、73 个 SPIR-V 验证通过。独立场景覆盖上下光源、倒置楼梯、整块、单台阶、地毯和三档散射质量。

- 2026-12-26 已安装 `fix9`，禁用备份 `fg-pacer-present-queue`，配置文件未改。396 项 Java 测试、73 个着色器验证通过。隔离存档中对照 HPWater 和经典模式的浮船舱底，以及海晶灯紧贴地毯、台阶、楼梯和羊毛的透光。发光亮度在 0% 与 100% 间切换生效。

- 2026-12-26 合并目标为 Gemini `a587a322`，仅带入 `1e760812` 贴面光照和 `a587a322` 船体遮水。未合入 `ce8f1383` 水面性能优化和后续实验。沿用 menu8 的设置、光照系数、干旱地区降雨和云层。

- 2026-12-26 已安装 `menu8`，旧版 `weather7c` 已禁用备份。干旱区降雨开关联动地表湿润。视频设置只保留一个 Caustica 入口，152 项按 16 页组织，光照亮度分四项独立可调。[实机与说明](weather/video8.md)

- 2026-12-26 已安装 `weather7c`，旧版 `nubis6b` 禁用备份。修复干旱区雨丝，加入动态晴雨云量、雨后消散与云隙光柱、雷暴云闪和白天直射增强。保留常用实例 107% 云量及光追实体关闭状态。[设置与实机对照](weather/weather7.md)

- 2026-12-26 已安装 `nubis6b`，新增区域天气和云层柔和度，缓解缩放还原后的碎云颗粒。原 water-perf-r2-nsight 包已禁用备份。[回放、对照和开销](weather/nubis6.md)

- 2026-12-26 已安装第五阶段 `nubis5b`，原 `nubis4b` 禁用备份。新增层积云、积云塔和砧状风暴云，默认混合，保留第四阶段原型和原有配置。[实机与验证](weather/nubis5.md) · [离线剖面](weather/cloud-library.html)

- 2026-12-26 已安装 `nubis4b`，修复旧世界云层停顿，增加多塔调度和保守距离场。实机连续 720 帧云塔位置未停住或倒退。距离场减少局部采样，整帧提速未确认。[回放与开销](weather/nubis4.md)

- 2026-12-26 已安装第三阶段 `nubis3`。新增大范围云群与一座可穿行的局部云塔，独立开关，保留原三层云设置。原水面性能测试包已禁用备份。[回放和数据](weather/nubis3-stage3.md) · [云群调研](weather/cloud-clusters-research.md) · [交互剖面](weather/cloud-tower.html)

- 2026-12-26 已安装 `nubis2`，低云和中云增加可关闭的翻滚与丝缕细节。常用实例仍为三层、层云、59% 云量、6465 格。水面性能包已禁用备份，未合入 P46。[实机与限制](weather/nubis2.md)

- 2026-12-25 已安装 `nubis1b`，保留现有程序云，新增远云增强和低云同层遮光。常用实例 6465 格、59% 云量、两层，配置未改。另一分支 water-perf-lossless 已禁用备份。[六阶段计划](superpowers/plans/2026-12-25-nubis3.md) · [第一阶段实测](weather/nubis1.md)

- 2026-12-25 [Nubis³ 调研与同层云影对照](weather/nubis3.md)完成。先验证低云远段遮光，再评估局部体素云形。此次仅新增离线实验和文档，运行时未变。

- 2026-12-25 安装 `sun-horizon5`，平滑日出日落的云影和测光交接，降低方块夕照与深夜自动曝光。基于 0.6，原船体水线测试包已禁用备份，保留实例配置。未合入 P46 与船体分支。[实机与时间轴](weather/sunset-20261225.md)

- 2026-12-24 发布版本 0.6 基于合并提交 `7d15339`，面向 Minecraft 26.3、Fabric Loader 0.19.5 和 Java 25。运行包 `caustica-0.6.jar` 与实测合并包逐项核对，仅版本元数据变化。[实机验证](weather/gemini-p45-20261224.md)

- 2026-12-24 已安装 `p45-gemini`，合并 P45 和 Gemini 工作区快照 `83bef2c`。配置文件保持不变，原 P45 禁用备份。374 项 Java 测试和 72 份着色器校验通过。首次切到平面云有约 52 秒停顿。[实机记录与回退点](weather/gemini-p45-20261224.md)

- 2026-12-24 已安装 P45 `p45-shadow2`，备份禁用 `sss-smooth-room-seal`。新增共享云影、跨层遮光和云隙光增强。三层云回放真实帧率中位数 39.2 → 41.5 FPS。常用实例保留原配置，两层、59% 云量、5495 格视距。[设置、实机对比与限制](weather/cloud-shadows-p45.md)

- 2026-12-23 已安装 `p445-light3`，HPWater Fourier3D v4 禁用备份，常用配置未改。体积云支持独立漫射、逆光银边、分层日月照度和晨昏暖色，晴空蓝度随时间和天气变化。海岸至雨天实机真实 FPS 39.8 → 36.5，近云仍有浅横纹。P45 前需关注间接光成本。[实机图和测试](weather/cloud-lighting-p445.md)

- 2026-12-22 完成 [P45 前云层光照调研](research/cloud-lighting-2026-12-22.md) 与[离线对照](research/cloud-lighting-2026-12-22.html)。仅补漫射会压低厚云明暗对比，建议同时独立计算云高日照、保留侧光。未更改运行包，常用实例检查时启用另一分支的 `fg-behind-glass-fix`。

- 2026-12-21 已安装 `p44-cloud-types3`，P43 禁用保留。新增独立云层显示距离、五种低云选项、云塔、碎云、风切变等控制。默认 10240 格和自动混合，保留原有三层、59% 云量。单轮对照真实 FPS 中位数 41.9 → 39.3。[设置、截图与限制](weather/cloud-types-p44.md)

- 2026-12-21 已安装 `p43-weather2`，保留三层、83% 云量与原配置，P42 已禁用备份。四个区域的厚云平均连续长度从 123 格增至 187 格。仍有部分厚云底偏暗及高空侧视浅纹。[实现与实机对照](weather/cloud-banks-p43.md)

- 2026-12-21 完成[低云形态调研与离线试验](research/cloud-morphology-2026-12-21.md)。建议先验证区域云带和共享云底。四样区最厚 30% 的平均连续长度从 123 格增至 242 格，实机画质与耗时待测。未更改运行包。

- 2026-12-21 已安装 `p42-cloud-stability`，P41 禁用保留，三层体积云和 83% 云量不变。相似机位的逆光分层和雨云亮区颗粒减轻，雨中穿云仍有波动。[实机对照与回归](weather/cloud-stability-p42.md)

- 2026-12-20 已安装 `p41-cirrus2`，保留 P40 水面 v2 和实例 83% 云量，启用第三层卷云。独立回放真实帧率中位数 41.5 → 40.6。截图中的横线与噪点已记录，仍待针对性复测。[形状、截图和测试](weather/cloud-decks-p41.md)

- 2026-12-20 已安装 `p40-cloudview3`。沿用 P39 的水面 v2，保留实例 86% 云量与其他配置。主天空改用独立的半宽半高云层通道与时域重建，近云毛刺减少。晴雨回放真实 FPS 各下降约 4.6%。[对照图与限制](weather/cloud-view-p40.md)

- 2026-12-20 按用户选择安装 `p39-cumulus3`，基于上午水面修复 v2，未合入下午的 FG 节拍和显存改动。旧包禁用保留，仅打开云层总开关。两层体积云、中档、24 基础段、覆盖度 53%。同配置副本真实帧率中位数 35.0 → 32.5。近云仍偏软，部分边缘有毛刺。[截图和测试条件](weather/cloud-shape-p39.md)

- 2026-12-20 完成 [iTRP、Eclipse、Ray 体积云对照](research/cloud-renderers-2026-12-20.md)。建议优先试低层积云、薄高云与共享云影，保留次级天空缓存和抗条带积分。当前仅调研，性能待同场景实测。

- 2026-12-23 `sss-smooth-room-seal`（`caustica-0.5-mc26.3-sss-smooth-room-seal-20261223-232143.jar`，SHA-256 `9b43978fc9860933c0defa7409b49b10e700b87794bbfd4ba5c1f0129521f5d0`）已部署至本地 26.3 实例（前版 `sss-volumetric` 已禁用保留，其代码已全部包含在最新包中）。针对实机 3 张截图完成两项系统根治：① **体积次表面散射（SSS）自然平滑扩散与零硬截断重做**（`sss.slang`、`shadow_query.slang`、`world_direct.comp.slang`、`world.rgen.slang`）：以 IGN 蓝噪声 56°–72° 散射锥 `sssDiffusedProbeDir()` 取代厚实体内直来直去的单条激光测厚射线（自然柔化雪块柱边、墙角与树影透射锯齿）、在出射面严格校验 `exitHasSss` 并按真实入射余弦辐照 `pow(dot(outwardN, remDir), 0.75)` 加权、引入 $C^1$ 边界平滑归零窗 `sssRangeWindow = (1 - (d/maxPen)^2)^2` 同时覆盖 3D 体积透射与正面 Burley 阴影边缘渗光（彻底消除 `tExit == maxPenetration` 与 `r == maxR` 处的明暗硬阶跃），并将厚实体体密度校准至 1 格=1 米物理光学尺度（雪/冰 `density ≈ 5.5`、近各向同性多散射 `g = 0.24`、`baseGain = 0.48`，1 米厚雪墙不再亮成霓虹灯管而薄边/墙角保持奶油冰蓝柔光）；② **封闭暗室四边 0.25 格漏光、POM 亮纹与偶发闪烁根治**（`world_common.slang`、`segment.slang`、`world.rchit.slang`、`shadow_query.slang`、`sharc.slang`、`lighting.slang`、`world_direct.comp.slang`、`world.rgen.slang`）：零膨胀复用 `Payload.iorTransmission` 与 `PackedPrimaryHit.surf1.w`（低 3 位固定 `7u`，与 `0u` 及 `fgMirrorPlaneKey` `1..6` 数学互斥，`Payload` 保持 `48 B`、`PackedPrimaryHit` 保持 `48 B`）向全管线无损传递真实三角几何法线 `geoN`；将日照/RIS/动态光/SSS/间接弹射射线起点统一改为沿 `geoN` 偏置并对正面光照与漫反射/光泽弹射施加 `geoN` 半球硬约束（彻底杜绝陡峭 POM 凸起侧壁 `dot(n, geoN) · SURF_BIAS < RAY_TMIN` 穿墙漏入天光并触发 SHaRC 体素突亮闪烁）；SHaRC 哈希插槽与查询统一改用 `geoN`（陡峭 POM 侧壁 `dot(n, geoN) < 0.70` 退出体素读写保留锐利凹槽 AO），并新增带表面平行硬件 `RayQuery` 墙面阻断检测的 `sharcReadIndirectIrradBilinearGuarded()`，彻底封堵 `±0.5` 格切面双线性采样跨垂直墙/地板/天花板/门扉渗入封闭暗室造成的 0.25 格边缘亮带。校验通过：JUnit **77 测试类 / 366/366**、`scripts/test_primary_hit.py` **1024/1024**、`scripts/test_air_density.py` **100%**、`scripts/test_psr_actual.py` **230/230**、SPIR-V **68/68**（`DontInline+TraceRay` 违规 = 0，3 份纯 BDA Pass 零描述符集）、`waves.bin` 4 MiB 与三份 Windows DLL SHA-256 核验通过（注：老历史脚本 `scripts/test_lod_rt_shader.py` 仍断言 SHaRC/HPWater 之前的旧 `WorldPush` 尾字段，未改动 `WorldPush` 布局），待实机复测。

- 2026-12-23 `sss-volumetric`（`caustica-0.5-mc26.3-sss-volumetric-20261223-223038.jar`，SHA-256 `9d51168851f3e818b47c95b94265d795774016d827c04bfc89f78e9b441d7aa3`）已禁用保留（首轮实机暴露雪块 1 格墙体过亮及 `maxPenetration` 处无自然过渡硬截断，并同步排查出封闭房间四边漏光与偶发闪烁，均已由 `sss-smooth-room-seal` 修复）。全面实现面向原版纹理与 LabPBR 资源包的**硬件光追三维次表面散射（SSS）系统**（零新增显存、`MaterialHeader` 保持 `80 B`、`Payload` 保持 `48 B`、`WorldPushData` 保持 `1568 B`）：① **内置物理材质分类与 LabPBR 协同**（新建 `RtSssMaterials.java`，升级 `RtBlockMaterials.java`、`RtMaterialRegistry.java`、`world.rchit.slang`）：解除旧版禁止实体方块使用 SSS 的 `allowSss = nonSolid` 限制，保留 LabPBR `_s`（`b ≥ 65`）逐纹素控制权，同时为原版及未绘 SSS 的材质包内置完整物理分类（树叶/花草/农作物/藤蔓/海草、雪块/细雪/蓝冰/浮冰、蜂蜜/蜡烛/蛋糕、史莱姆、活珊瑚、蘑菇/菌柄、苔藓/南瓜/西瓜、紫水晶/石英/方解石、羊毛/旗帜/地毯、沙子微边以及玩家与生物皮肤，并严格排除石材/木材/金属/盔甲/箱子/骨骼）；② **硬件光追三维光学厚度 + 四色散吸收谱 + Burley 阴影边缘渗光**（新建 `shaders/world/sss.slang`，扩展 `shadow_query.slang`、`lighting_ris.slang`、`world_direct.comp.slang`、`world.rgen.slang`）：薄型树冠/植被采用兼容 OMM 的单步 `visibilitySssCanopyInline` 逐层累计 1–5 层叶冠厚度（实木树干与远树仍投射锐利阴影）；厚实体方块与生物皮肤采用 `visibilitySssSolidInline` 实测体内到最近外向 SSS 出射面的真实 3D 距离并阻断穿墙漏光，叠加 4 套物理色散吸收谱（叶绿素/自色、血红蛋白暖红皮下、冰川青蓝雪冰、暖蜜琥珀蜡质）、双瓣归一化 HG 相函数、零额外射线正面掠射包裹与带表面防穿墙探测的 IGN 蓝噪声 Burley 阴影边缘渗光；同步接入 RIS 区域光源/手持与掉落物动态光源 3D 穿透及能量严格守恒的薄叶间接天光/灯光背面透射弹射；③ 新增视频设置（光线追踪 → 材质与光照）：`次表面散射（SSS）`开关、`次表面散射强度`（`0%–200%`）与`次表面散射质量`（`低 / 中 / 高`）。校验通过：JUnit **77 测试类 / 366/366**（新增 3 项 `RtSssMaterialsTest`）、`scripts/test_air_density.py` **100%**、`scripts/test_psr_actual.py` **230/230**、SPIR-V **68/68**（`DontInline+TraceRay` 违规 = 0，3 份纯 BDA Pass 零描述符集）、`waves.bin` 4 MiB 与三份 Windows DLL SHA-256 核验通过，待实机复测。

- 2026-12-23 `bloom-glints-waves`（`caustica-0.5-mc26.3-bloom-glints-waves-20261223-214031.jar`，SHA-256 `df5b3beed07f61a31f1b5b7ed3753e9c40039b25b91c14ba557605ac70c6d78b`）已禁用保留（代码已包含在最新 `sss-volumetric` 部署包中；前版 `hpwater-lacy-grazing-v5` 实机验收通过并已禁用保留）。参考 `Ray-0.1.0a0-75b70ab-nightly` 完成四项核心画质与可调性升级：① **能量守恒多尺度 HDR 泛光（Bloom）**（新建 `bloom_down.comp`、`bloom_up.comp`、`RtBloom.java`，升级 `display.comp`、`RtDisplayPipeline.java`、`RtComposite.java`、`RtFrameStats.java`）：在 `exposure` 后、AgX/PQ 色调映射前执行无 Karis 压暗的 Jimenez 13 点下采样 + 几何级数精确归一化（`decay = 0.78`，权重总和严格为 `1.0`）3×3 帐篷渐进上采样金字塔（最高 7 级 `1/2..1/128`，高档叠加 4-tap 双三次 B 样条终采，关闭时零显存分配仅留 1×1 黑回退图，新增视频设置「泛光（Bloom）」开关、「泛光强度」`0%–200%` 与「泛光质量」`低/中/高` 3 档）；② **双层物理水面波光粼粼（Water Glints）重做**（`water_glint.slang` 新增 `waterSparkleResponse`，原 `waterGlintResponse` 零改动以完整保留单元测试，`world_primary.rgen.slang` 切换调用）：消除旧版硬边密麻贴图点阵圆斑，融合「Layer A：4096 周期风阵调制微毛细 Beckmann 波峰丝滑液面高光带（日间柔和奶油金带、夜间轻柔银泽）」与「Layer B：连续 2 次幂 LOD、2×2 无边缝世界锁定随波漂移、双相位平滑明灭、顺波峰切向微拉长且呈长尾亮度分布的稀疏 HDR 针尖星芒」，配合无 Karis HDR Bloom 自然晕开为大小错落的柔和星辉光斑；③ **水波纹数量设置**（`composite.water-wave-density`，`0%–200%`，默认 `100%`）与 **波浪起伏幅度设置**（`composite.water-wave-heave`，`0%–250%`，默认 `100%`）：零结构体膨胀复用 `WorldPush` 1044 偏移原 std430 填充槽位（`waterWaveShape` 带 bit 31 有效位 + 15/16 位定点编码，`WorldPushData.BYTE_SIZE` 保持 `1568 B`），同步支持 HPWater 与经典频谱水面（100% 时逐位等价 `v5`，调低波纹数自动跳过高频 FFT 采样、调高超 100% 自动解锁第 7 档 `0.75 m` 细波并同步联动焦散细纹与星芒密度；起伏幅度 `0%` 跳过 3D 网格步进、`250%` 扩展至 `±0.355` 格深海涌浪）。校验通过：JUnit **76 测试类 / 363/363**（新增 2 项 `RtBloomTest` 能量守恒与尺寸边界断言、扩充 `RtLightPresamplerTest` 1044 偏移断言）、`scripts/test_air_density.py` **100%**、`scripts/test_psr_actual.py` **230/230**、SPIR-V **68/68**（`DontInline+TraceRay` 违规 = 0，3 份纯 BDA Pass 零描述符集）、`waves.bin` 4 MiB 与三份 Windows DLL SHA-256 核验通过，待实机复测。

- 2026-12-23 `hpwater-lacy-grazing-v5`（`caustica-0.5-mc26.3-hpwater-lacy-grazing-v5-20261223-205409.jar`，SHA-256 `f907670fc86c33fa00f127c0250018cd425d07e1e029b40172edfb1d8fc49df0`）已实机验收通过并禁用保留（代码已包含在最新部署包中；原启用包 `p445-light3` 及前版 `hpwater-fourier3d-v4` 均已禁用保留；经典频谱水面核心代码零改动）。针对用户实机截图完成两项核心光学升级：① **低仰角掠射水面倒影抗破碎/去脏感**（`hpwater.slang` 新增 `hpWaterViewSurfaceGrad`，同步接入 `world_primary.rgen.slang`、`world.rgen.slang` 与 `guides.slang`）：解除 HPWater 表面法线足迹在 `cosTheta = 0.2` 处的硬截断（改用真实掠射透视足迹 `rayConeWidth / max(cosTheta, 0.04)` 叠加 `grazT = smoothstep(0.40, 0.04, cosTheta)` 平滑预滤波，俯视/陡角 `cosTheta ≥ 0.40` 100% 保留全部 6 档 3D 细波），沿视线水平方向正交分解斜率并在掠射角各向异性衰减（纵向斜率 `1 - 0.58 * grazT`、横向斜率 `1 - 0.28 * grazT`）后施加 $C^1$ 连续的物理 Smith 地平线 `tanh` 软压缩（背向斜率严格限制在 `0.86 * cos / (1 + sin)` 内），将掠射区间触发 `waterReflectionNormal` 断续地平线夹紧/跳变的比例从实测 `10.65%` 降至 `0.00%`，并保持 `curGrad`/`prevGrad` 逐帧时空连续以稳定 DLSS-RR/FG 倒影运动向量；② **HPWater 聚焦窄亮丝网焦散**（`hpwater.slang`、`hpwater_caustic.comp.slang`、`hpwater_caustic_filter.comp.slang`、`RtHpWater.java`）：分离专用高通 3D 傅里叶焦散波谱 `hpWaterCausticSurfaceGrad`（剔除制造大面积云块状明暗斑的 8–22 m 长涌浪与亚纹素碎噪，聚焦于 `0.92 m` + `0.54 m` 多边形细胞丝网并完整保留交互波动方程与雨滴涟漪）、引入深度稳焦投影（`effDepth = 1.15d / (1 + 0.30d) + 0.35 min(d, 1)`，从 `0.6 m` 浅滩到 `16 m+` 深水均锁定焦散焦面）、将色散差 `dEta` 从 `0.036` 精调至 `0.015`（白金高亮丝心重合且边缘呈精致彩虹镶边，不再散成宽彩雾）、升级 À-trous 滤波为**暗槽平滑（中心 `0.25` 去光子摩尔纹）/ 亮丝锐化（中心 `0.72`、`luminanceWeight = 4.2`）自适应核**、引入零漂移（`raw == 1.0 → 1.0`）窄亮丝网整形曲线 `hpWaterShapeCaustic`（压低宽肩部、亮丝峰提至最高 `6.8×`）并将 Mip 0 保真延至 `4.5 m`（深水上限 `1.25`），同时收紧 Cascade 0 前移至 `+4 m` + 纯 C0 半径扩至 `r0 < 0.38`、Cascade 1 缩至 `64×64 m @ 6.25 cm/纹素`（密度 `2.25×`）并对齐远景解析续接。校验通过：JUnit **75 测试类 / 361/361**、`scripts/test_air_density.py` **100%**、`scripts/test_psr_actual.py` **230/230**、SPIR-V **66/66**（`DontInline+TraceRay` 违规 = 0，3 份纯 BDA Pass 零描述符集）、三份 Windows DLL SHA-256 核验通过，待实机复测。

- 2026-12-22 `hpwater-fourier3d-v4`（`caustica-0.5-mc26.3-hpwater-fourier3d-v4-20261222-234646.jar`，SHA-256 `170e81373c6fc8e2875ff8348e9533217d47a81cd85d7dd97ca6ba7d422f9729`）已禁用保留（实机复测确认出水残帧、高空大白块与 3D 滚浪已恢复，但暴露低仰角掠射倒影破碎偏脏与水底焦散亮纹偏宽偏混沌，已由 `hpwater-lacy-grazing-v5` 修复）。针对用户实机截图与反馈完成五项根治与体验升级：① **修复出水残留一帧青色水下画面**：对齐 `world_primary.rgen.slang` 与 `RtComposite.waterLight` 条件，关闭「动态水面」时退出水体必定覆写 `waterHighlights` 避免旧帧水下体积散射叠加到空气画面，同时在 `RtComposite` 跟踪 `lastCameraInWater` 于出入水瞬间触发 `fgReset` + `waterShaftHistoryValid = false`；② **消除高空白色 64×64 大正方形与方格贴图感泡沫**：`RtHpWater.computeShoreDistanceField` 在全干/高空失跟盒写入 `16.0`（不再写 `0.0`），`hpwater.slang` 同步增加全干四点守卫、替换为双旋转域扭曲梯度噪声（彻底去轴对齐方格感）、收窄为 `0.0–0.32 m` 柔和有机水线微沫，并新增视频设置滑块 `HPWater 岸边泡沫`（`composite.hpwater-foam`，`0%–200%`，默认 `25%`）；③ **移除单调解析正弦波，回归 Caustica 原生 3D 傅里叶波场并增强浅滩立体感**：`water_packets.slang` 暴露只读 `waterFieldSample()`（零改经典波场函数），`hpwater.slang` 全面回归 `waves.bin` 三维周期傅里叶波场（完整保留 `1.0×` 整体 3D 上下起伏、波峰压缩与沿视线半格三角求交），在同一 3D FFT 体积上追加第 6 档自然频散细波（`1.35 m`）与 Band-3 局部高度起伏，并将 `hpWaterRefractionGrad` 升级为自然有机 `0.62×` 傅里叶折射（`footprint ≥ 0.14`），兼顾整体滚浪与浅滩清晰立体波纹；④ **收敛深水焦散宽度与波速 + 新增衰减距离设置**：回归自然傅里叶波速消除深水快速混沌感，在 `hpwater_caustic.comp.slang` 加入接收面切平面深度收敛焦距投影（`effT` / `effDispT`，浅水 `≤ 2.2 m` 100% 物理精确、深水防过焦交叉糊宽）并将深水 Mip 上限温和收敛至 `1.75`，同时利用 `HpWaterConfig` 原空闲槽位（仍保持 `208 B` / `WorldPushData 1568 B`）新增实时滑块 `HPWater 焦散衰减距离`（`composite.hpwater-caustic-depth`，`12–96` 格，默认 `48` 格，`ray2.TMax` 同步拓展至 `1.8×` 最高 `120 m`）。校验通过：JUnit **75 测试类 / 361/361**（补充高空全干 `shoreDist == 16.0` 回归断言）、`scripts/test_air_density.py` **100% 通过**（补齐 `air_volume_test.slang` HPWater 桩，4096 组经典 3D 位移求交全过）、`scripts/test_psr_actual.py` **230/230**、SPIR-V **66/66**（`DontInline+TraceRay` 违规 = 0）、三份 Windows DLL SHA-256 核验通过。

- 2026-12-22 `hpwater-tropical-hd1024`（`caustica-0.5-mc26.3-hpwater-tropical-hd1024-20261222-225849.jar`，SHA-256 `f6952265255c4096d748caebade1bb5a863654067ae1d3c7cca94e26431e178e`）已禁用保留（实机暴露解析正弦波单调且丢 3D 起伏、泡沫方格感与高空大白块、出水残帧及深水焦散偏宽/过快，已由 `hpwater-fourier3d-v4` 全部修复）。按用户选定方向完成「清澈热带浅海风 + 高清 1024 双级联 + 柔和岸边浅水泡沫/水纹」重构：① **HPWater 专属 6 层热带短波谱与浅滩清晰折射**（`hpwater.slang`）：温和融合 `0.52×` 宏观大洋涌浪与 6 层不可公度 Trochoid 尖峰短波（波长 `0.44–2.35 m`，遵循深水/毛细频散并带域扭曲防平铺，放宽俯视/高空 LOD），同时解放 `hpWaterRefractionGrad`（`filteredFootprint ≥ 0.08`、`0.85×` 短波 + `0.75×` 交互涟漪、上限 `0.24`），解决正上方俯视浅滩波纹不明显与水底无折射感的问题；② **高清 `1024×1024` 双级联纤细丝网焦散**（`hpwater_types.slang`、`hpwater_caustic.comp.slang`、`hpwater_caustic_filter.comp.slang`、`RtHpWater.java`）：单级联升至 `1024×1024`（`2048×1024` 图集，Cascade 0 `32×32 m @ 3.125 cm/纹素`，Cascade 1 `96×96 m @ 9.375 cm/纹素`，总按需显存约 `55.8 MiB`），双级联统一以高细波足迹（`0.04 / 0.10`）驱动并对齐远景解析 RGB 焦散，消除“仅中心一圈密集”的落差；收紧 À-trous 保边核（中心权重 `8/20`、模糊底噪 `0.06`、`luminanceWeight = 2.6`）、改用 `pow(raw, 1.12)` 锐化纤细亮丝与 `dEta = 0.036` 精致彩虹色散并保留 `< 1.5 m` 浅水全高清 Mip 0；③ **零额外显存 2D 岸线距离场 + 柔和有机浅水泡沫/拍岸细纹**（`RtHpWater.computeShoreDistanceField` + `packHalf2(waterY, shoreDist)` 复用 `256 KiB` `obstacleBuf` + `hpWaterShoreFoam` + `world_primary.rgen.slang`）：复用 Pass A 已求得的水下命中深度与各向同性 2D 岸线距离场，在海滩岸边、木栈道桩柱、石墙与船体边缘生成有机镂空蕾丝白沫、浅滩柔和拍岸水纹及强交互尾波微沫，且仅对 `foamAlpha > 0.005` 像素评估真实日照/云影/建筑阴影光照（开阔水面 0 额外射线）。校验通过：JUnit **75 测试类 / 361/361**（更新 2048×1024 Mip 布局断言并新增 `shorelineDistanceFieldAndHalf2PackingPreserveExactSubBlockDistances`）、`scripts/test_psr_actual.py` **230/230**、SPIR-V **66/66**（`DontInline+TraceRay` 违规 = 0，3 份纯 BDA Pass 零描述符集）、三份 Windows DLL SHA-256 核验通过。

- 2026-12-22 `hpwater-fixes-v2`（`caustica-0.5-mc26.3-hpwater-fixes-v2-20261222-215447.jar`，SHA-256 `18d0c4b176f02a40a609052162046c4309e4657247a11bbac1507e04795dc2b3`）已禁用保留（实机截图确认已消除 64×64 爆波与矩形焦散硬边，现由 `hpwater-tropical-hd1024` 进一步升级波谱与焦散清晰度）。针对用户首轮实机反馈的四项问题完成逐项根治：① **根治水平飞行时 64×64 矩形内剧烈爆波与高空失联**：`RtHpWater` 为三缓冲环每个槽位独立记录世界纹素原点 `bufOriginX/Z[3]`（每次子步按 `simTexel - bufOrigin[curr]` 与 `simTexel - bufOrigin[prev]` 分别移位，消除连续水平移动时 `prev` 滞后引发的显式平流 CFL 指数爆波与半格三角尖刺），`hpwater_wave.comp.slang` 对新进入边界的纹素锁定零初速（`uPrev = uCurr`），同时扩展 `fillObstacleMap` 垂直搜索带至距离上次水面 `±64` 格内持续追踪，高空飞行不再中断水波仿真；② **消除双层矩形焦散硬边与高空漂移**：`RtHpWater` 将双级联锚点固定在真实水面高度 `waterAnchorY`（不再随浮空 `camY` 沿 `sunUp` 漂移 14 m）并沿视线前移（Cascade 0 扩至 `36×36 m` 前移 `+8 m`，Cascade 1 扩至 `108×108 m` 前移 `+22 m`，起点抬至 `96 m`），`hpwater.slang` 改用圆形径向平滑过渡（`r0 ∈ [0.26, 0.47]`、`r1 ∈ [0.30, 0.48]`）并在 Cascade 1 外围无缝衔接远景解析 RGB 色散焦散（`hpWaterFarFieldCaustic`）；③ **解耦 HPWater 物理波纹/焦散与「动态水面」总开关**：关闭「动态水面」后环境海浪归零，但玩家/船/生物/掉落物/雨滴激发的 HPWater 二维波纹仍保留 3D 波面位移、碎光与真实 RGB 光子焦散；④ **统一近远海浪观感**：`hpwater.slang` 采用完整 `1.0×` Caustica 傅里叶海浪作为全球统一基底（移除造成近远差异与级联锯齿的额外毛细波与 `0.78×` 缩放），仅在交互波盒内叠加 HPWater 二维波动方程扰动。校验通过：JUnit **75 测试类 / 360/360**（新增 `horizontalFlightWaveRingStaysWorldLockedAndEnergyStable` 120 帧水平飞行稳定性测试）、`scripts/test_psr_actual.py` **230/230**、SPIR-V **66/66**、三份 Windows DLL SHA-256 核验通过。

- 2026-12-22 `hpwater-system`（`caustica-0.5-mc26.3-hpwater-system-20261222-210840.jar`，SHA-256 `74c00b945e7d1fb68b3175e99e87d26ae8edf82ab68ea83ea3e55953b1a0fe5a`）已禁用保留（首轮实机测出水平飞行波场爆波、焦散矩形分层与关动态水面无焦散问题，已由 `hpwater-fixes-v2` 修复）。完整保留原有经典频谱水面（`water.slang` / `water_packets.slang` 零删改，切回经典频谱 `hpWaterConfigAddr == 0` 时零额外 GPU 调度），新增参考 [AshenOneArt/HPWater](https://github.com/AshenOneArt/HPWater) 并深度适配 Vulkan 光追的独立 **HPWater 流体水面系统**（视频设置 → 光线追踪 → 水体 → 「水面系统」支持实时无损切换 `HPWater 流体 / 经典频谱`，默认启用 `HPWater 流体`）：① **交互式二维波动方程波纹**（`hpwater_wave.comp.slang` + `RtHpWater`，玩家中心 `256×256` @ `0.25 格/纹素` = `64×64` 格实时移窗，双 `shift/prevShift` 与 `prevSimOrigin` 精确对齐多子步及移动时 DLSS-RR/FG 水面运动向量，支持玩家游泳/落水/行进 V 形尾波、附近生物/船/掉落物与雨滴激发、岸线与含水栅栏/石柱/台阶 Neumann 反射边界及外缘 10% 二次海绵吸波层，叠加细腻风驱毛细波并同步驱动 3D `hpWaterMeshOffset`）；② **双级联硬件光追 RGB 光子泼溅焦散 + 色散**（`hpwater_caustic.comp.slang` + `hpwater_caustic_filter.comp.slang` + `hpwater_caustic_mip.comp.slang`，沿太阳方向纹素对齐 2 级联 `1024×512`：`28×28 m @ 5.47 cm` 与 `72×72 m @ 14.06 cm`，基于 `topLevelAS` 硬件 `RayQuery` 追踪真实树影/建筑阴影遮挡与水下 3D 接收面切平面，支持「物理 RGB 三波长色散」与「快速单通道法线色散」双模式、分通道平面折射消零防阴影边彩边、2×2 双线性 `InterlockedAdd` 能量守恒泼溅、16×16 LDS 亮度保边 3×3 À-trous 降噪及 4 级独立级联深度/散射 Mip 模糊）；③ **HPWater 体积光学与波峰背光透射**（`water_volume.slang` 接入 5% Rayleigh `1/λ⁴` + 95% Mie HG 散射相函数与多散射各向同性过渡，`world_primary.rgen.slang` 接入 `hpWaterWaveCrestGlow` 波峰逆光透射）；④ 新增 5 项实时配置与中英文视频设置（`composite.water-system`、`composite.hpwater-caustic-mode`、`composite.hpwater-ripple-strength`、`composite.hpwater-caustic-strength`、`composite.hpwater-dispersion`），`WorldPushData.BYTE_SIZE` 保持 `1568 B` 不变，HPWater GPU 显存（约 `14.3 MiB`）按需延迟分配。校验通过：JUnit **75 测试类 / 359/359**（新增 4 项 `RtHpWaterTest` 并扩充 `RtLightPresamplerTest` 偏移断言）、`scripts/test_psr_actual.py` **230/230**、SPIR-V **66/66**（`spirv-val` 全通过，38 份核心 Shader 扫描 `DontInline+TraceRay` 违规 = 0，3 份纯 BDA Pass 零描述符集）、三份 Windows DLL SHA-256 核验通过。

- 2026-12-22 `rain-narrow-blocks-fix`（`caustica-0.5-mc26.3-rain-narrow-blocks-fix-20261222-201222.jar`，SHA-256 `ae74badecc21110c5977178072e7f10e50e6bf1a672fcbb094f2f8b9010cff40`）已实机验收通过并禁用保留（代码已包含在最新部署包中；`fg-behind-glass-fix` 已禁用保留；用户实测 `fg-behind-glass-fix` 与 `glass-multitir-grazing-floor-split` 效果一般，暂保留代码并将多层玻璃光线与玻璃后 FG 深层问题记入 [BUGS.md](BUGS.md) 暂缓）。本轮修复雨天木栅栏（含顶部灯笼）、铁栏杆（铁围栏）、圆石/石砖墙柱子、玻璃板、锁链、避雷针等非整格立柱正下方方块保持不自然干燥的问题：① `RtRainExposure` 新增几何水平投影判据 `coversHorizontal(VoxelShape)`（复用 `RtFogExposureField.coversProjection(..., 1)`，带空/整格/XZ 包围盒/单盒 O(1) 零分配快路径）、`blocksRain()`（仅流体与完整覆盖 `1×1` 水平面的实心块/半砖/楼梯/闭合活板门/树叶/玻璃屋顶挡雨）与 `columnRainHeight()`（从 `MOTION_BLOCKING` 起向下穿透窄体方块并 O(1) 跳过全空气段，99% 常规列首块命中）；② `RtRainExposure.clearEdge()` 扩展为 `{0.5, 0.125, 0.875}` 三通道侧向探测，使屋檐下孤立廊柱（木栅栏/铁栏杆/石柱）不再抠出干燥方格，同时实心墙、关门、连续玻璃板与连续石墙仍严格阻断侧向渗雨；③ `RtSectionSnapshots` 在渲染线程按区块列缓存不可变 `16×16` 有效雨高表（随 `invalidate`/`clear` 失效，工作线程 O(1) 数组直读且零跨线程 `LevelChunk` 访问），`RtRainField` 同步切换至 `columnRainHeight()` 使高铁栏杆/灯笼下方雨丝连续下落。校验通过：JUnit **74 测试类 / 355/355**（新增 4 项 `RtRainExposureTest`）、SPIR-V 62/62、三份 Windows DLL SHA-256 核验通过。

- 2026-12-21 `fg-behind-glass-fix`（`caustica-0.5-mc26.3-fg-behind-glass-fix-20261221-234839.jar`，SHA-256 `b557948051a3c6aad91240655ea065b50c2f5f698930b1f3d5fab0c41aa7f302`）已禁用保留（代码暂保留在最新包中；用户实测改善一般，已将多层玻璃光线与玻璃后 FG 残余滞后/抖动记入 `BUGS.md` 暂缓）。修复开启 2× DLSS-FG 透过前景染色玻璃观察「铁块 / 草丛缝隙后方水体与次级玻璃 / 玻璃后方玻璃侧面」时补帧滞后与抖动（关闭 FG 即正常，源自阶段 1）：① **玻璃后方反光金属（铁块）与窄掠射玻璃侧面 `±2 px` 平面保护**：`guides.slang` + `world_primary.rgen.slang` + `fg_mirror_motion.slang` + `world.rgen.slang` 复用 `PackedPrimaryHit.surf1.y`（0 额外显存，不触碰 `surf1.z` / `surf1.w`）记录玻璃后方镜面/掠射玻璃平面键，在 `fgGlassBehindMirrorInterior()` 未通过 `±2 px` 连续平面检查时（如带条纹法线/窄金属条的铁块或窄玻璃侧边）将 DLSS-FG 稳妥锚定在经前景玻璃折射后的实体表面深度与运动向量上（DLSS-RR 仍保持完整反射引导清晰度）；② **消除「草隙水体」与「次级玻璃回退」弹回近距前景玻璃物理墙**：`guides.slang` 在 `crossing == 1` 穿过前景玻璃命中水体或进入次级玻璃却未命中深层 PSR 时，立即通过 `directGlassGeometryEx()` 捕获经前景玻璃折射后的真实水面/次级玻璃入口深度与运动向量写入 FG，不再被 `gv_fgTransExplicit = true` 弹回 1 米近的前景玻璃物理墙；③ `resolveSingleTirGuide` 在 TIR 命中水体/次级玻璃（`PSR_ENDPOINT_NONOPAQUE`）时同步输出展开后的虚拟几何给 FG。校验通过：`scripts/test_psr_actual.py` **230/230**（新增 3 项）、JUnit **74 测试类 / 351/351**、SPIR-V 62/62（34 份 `.rgen`/`world_direct` 扫描 `DontInline+TraceRay` 违规 = 0）、三份 Windows DLL SHA-256 核验通过。

- 2026-12-21 `glass-multitir-grazing-floor-split`（`caustica-0.5-mc26.3-glass-multitir-grazing-floor-split-20261221-230717.jar`，SHA-256 `1ae3b9115d56e5bcee75a32949dbf1501f2b56cfefdb52dd12a88c6d21be0f02`）已禁用保留（其代码已包含在最新部署包中，用户实测画质提升一般但暂保留）。基于用户提供的 7 张实机截图逐项定位并根治四类玻璃/镜面模糊与动态波动根因（全部纯寄存器实现，0 局部栈数组、0 额外显存）：① **寄存器内多跳正交 TIR（1–4 次）+ 长玻璃墙厚度上限 16 格**：针对 `IOR = 1.52 > √2` 方块内撞击任意垂直侧面必全反射的几何不变量，在 `psr_glass.slang` 与 `guides.slang` 用现有 `PsrMirrorChain` 展开 1–4 次正交内部全反射（修复图 1 顶左角部 2-bounce TIR 与长玻璃墙多跳反射）；② **消除 `0.25 < F < 0.75` 及 `filter <= 2*F` 角度死区**：直视玻璃（`world_primary.rgen.slang` + `guides.slang`）因 Pass A 已双路分离反射（`gSpecMotion`）与透射（`gMotion`），透射 PSR 放宽至 `F < 0.70`（`~86°`，修复图 2/3 侧面跨 `74.5°` 陡变）；镜中/二次玻璃（`psr_glass.slang` + `resolveTransmittedMirrorGuide`）改用零死区能量主导选择 `psrGlassDominantMode()`（`F < 0.50` 且 `transLum >= F` 走透射，否则无缝切入反射 PSR，修复图 1 顶右面 `75.5°` 与图 4/5 斜角染色玻璃柱）；③ **嵌入玻璃内部的实心底面/墙面精确单界面折射**：原版方块剔除与实心块贴合的玻璃底/侧面导致光线在玻璃内直接命中不透明地板（图 6）被拒为 `PSR_GLASS_EXIT`，现通过 `psrGlassSlabShiftEx(..., allowEmbedded=true)` 在 0–4 次 TIR 后对接触地板/墙面输出精确单界面斯涅尔虚像深度与运动向量；④ **镜面→玻璃首层介质确定性分裂**：`world.rgen.slang` 复用 Pass A 已分配但空闲的 `splitRecord` 槽位（0 额外显存、非镜面像素 0 开销），彻底消除镜中玻璃在斜角 `0.01 < F < 0.99` 下的 1-SPP 菲涅耳随机跳变噪点与移动波动。校验通过：`scripts/test_psr_actual.py` **227/227**（新增 8 项）、JUnit **74 测试类 / 351/351**、SPIR-V 62/62（34 份 `.rgen`/`world_direct` 扫描 0 处 `DontInline+TraceRay`、`world_near_psr_fg_primary` 仅 `+126 KB`、`ser` 仅 `+49 KB`）、三份 Windows DLL SHA-256 核验通过，待用户实机验收。

- 2026-12-21 `dropped-item-lights`（`caustica-0.5-mc26.3-dropped-item-lights-20261221-211315.jar`，SHA-256 `92dae363121e8a5ad08322a74de17646809d77095bd76a584d12e263e6471ba2`）已禁用保留（其代码已包含在最新部署包中）。在阶段 1 稳定基线之上实现发光方块/发光物品掉落物作为真实无噪点环境光源：① `world_common.slang` 在 `WorldPush` 尾部新增 `DynamicLight`（32 B）与 `dynamicLightCount` + `dynamicLights[16]`（`WorldPushData.BYTE_SIZE = 1568`，由 `ConstPtr<WorldPush>` 常量缓存直读，0 局部栈数组开销）；② `RtHandLight` 复用已编译材质发光解析与缓存新增 `sampleDroppedLights()` 与 `isEmissiveStack()`，扫描相机 48 格内可见发光 `ItemEntity`（所有发光方块 + 12 类非方块发光物品），按掉落物尺寸缩放强度/射程并对同堆掉落物在 0.45 格内做亮度加权聚类与 `2.2×` 亮度上限防爆光，按视觉重要性排序取前 16 个；③ `RtEntities` 对发光掉落物清除 `MASK_HAND_SHADOW` 位消除自阴影同时保持主射线/镜面/玻璃/日照阴影 100% 完整；④ `world_direct.comp.slang`（Pass B1）与 `world.rgen.slang`（Pass B2 `bounce <= 1 || (showCelestial && bounce <= 4)` 与粒子）升级为手持光+掉落物动态光统一单阴影射线加权 RIS（单光源零方差直算、多光源单射线重要性采样且 `risWeight <= 4.0`、无动态光零额外开销），同时保留 `PAYLOAD_ENTITY_EMITTER` 漫反射抑制杜绝重复计光与 firefly。回归通过：`scripts/test_psr_actual.py` 219/219、JUnit 74 测试类 351/351（含新增 3 项掉落物聚光与排序测试 + `WorldPushData` 1568 B 布局断言）、SPIR-V 62/62、34 份 `.rgen`/`world_direct` 静态扫描 0 处 `DontInline+TraceRay` 违规与 0 局部栈数组、三份 Windows DLL SHA-256 全核验通过，待用户实机验收后进入多层玻璃/镜面模糊深挖。

- 2026-12-20 已回退阶段 2（`psr-unified-optical-chain-v2` 实机验收未通过，已禁用保留），恢复经实机验收的阶段 1 稳定包 `fg-glass-leaves-wedge`（`caustica-0.5-mc26.3-fg-glass-leaves-wedge-20261220-204444.jar`，SHA-256 `e08074e8444d304edcc9edd1e5abc0667014b15e6f4913ebbc12ac792882228e`）为本地 26.3 实例当前启用包，工作树同步回退至阶段 1 洁净状态（`scripts/test_psr_actual.py` 219/219 通过）。阶段 2 实机复测（`latest.log` `22:37–22:38`，`1485×818 → 2560×1411`）证实两项硬性缺陷：① 在 `world_primary.rgen` / `world.rgen` 主函数引入动态索引 `PsrOpticalEvent[16]` 局部数组迫使全屏 121 万线程分配 Local Memory 溢出栈帧，叠加最高 24 弹射纯镜面预算导致 `stage=primary` 涨至 `4.1–4.3 ms`（`+1.6–2.0 ms`）、`stage=indirect` 涨至 `11.9–14.8 ms`（`+3–4 ms`），整帧损失 ~5 ms；② 多层玻璃与角部/侧面折射清晰度未见提升——根因在于第 2..N 层玻璃仍走 1-SPP 随机菲涅耳分支（`rndf(seed) < F`）以及掠射/暗色吸光区间（`0.25 < F < 0.75` 或 `dot(filter) <= 2*F`）被早拒，瓶颈在 1-SPP 路径方差而非引导深度。

- 2026-12-20 `psr-unified-optical-chain-v2`（`caustica-0.5-mc26.3-psr-unified-optical-chain-v2-20261220-223153.jar`，SHA-256 `b823764236183127af2858e01ed5e16b962d2e44b38854a2ae15c2f1412811dd`）已禁用保留（实机花屏已修复但性能退化 ~5 ms 且深层画质无收益，按验收标准不合入）。

- 2026-12-20 `psr-unified-optical-chain`（`caustica-0.5-mc26.3-psr-unified-optical-chain-20261220-215435.jar`，SHA-256 `2f89b5e07e0d54645e1d931cd602adacde96c88ab5ecb8bf1aa1aa1b475524e`）已禁用保留（因 `DontInline + TraceRay` 续体栈花屏，已由 `v2` 替代）。阶段 2 完成两项核心升级：① `psr_actual.slang` + `psr_glass.slang` + `guides.slang` 落地统一 16 事件平面光学事件链求解器（`PsrOpticalChain` + 2D 切空间 Newton 反向求解，冷路径 `[noinline]` 保寄存器占用），通吃任意层数（高达 16 光学事件 + 8 前置镜面 = 24 界面）的镜子、玻璃正面/上下左右侧面 90° 楔形折射、单/多次角部内部 TIR 与多层嵌套组合；② `world.rgen.slang` 解耦纯镜面/玻璃前缀弹射预算（`LOOP_SPEC_PREFIX` 最高 `+16` 额外弹射，零漫反射/室内 GI 性能开销），解决多层玻璃耗尽 `max-bounces = 8` 变黑截断问题。`scripts/test_psr_actual.py` 226/226、JUnit 348/348（74 测试类）、SPIR-V 62/62、三份 Windows 原生 DLL 核验全通过，待实机复测。

- 2026-12-20 `fg-glass-leaves-wedge`（`caustica-0.5-mc26.3-fg-glass-leaves-wedge-20261220-204444.jar`，SHA-256 `e08074e8444d304edcc9edd1e5abc0667014b15e6f4913ebbc12ac792882228e`）已禁用保留，阶段 1 实机验收通过。① 玻璃 FG 放弃 1-SPP 噪声亮度切换，改用零噪声确定性光学主导策略；② `guides.slang` 为楔形折射（含 `PSR_WEDGE_VISIBILITY`）、内部 TIR（含 `PSR_TIR_PREVIOUS_PATH/VISIBILITY`）与斜角平行板（`0.25 < F < 0.50`）独立捕获严格配对的 FG 虚像深度+运动向量，并彻底阻断离轴 `interfacePos` 误投影回退；③ `fg_mirror_motion.slang` 通过 `PackedPrimaryHit.surf1.w` 提供零额外显存的玻璃 1 px 轮廓/折线保护。`scripts/test_psr_actual.py` 219/219、JUnit 348/348（74 测试类）、SPIR-V 62/62、三份 Windows 原生 DLL 核验全通过，待实机验收后推进阶段 2（统一平面光学事件链 + 解耦纯镜面/玻璃层数预算）。

- 2026-12-20 `psr-multiglass-multimirror`（`caustica-0.5-mc26.3-psr-multiglass-multimirror-20261220-194838.jar`，SHA-256 `f75c02b78c3f8e64592e05998fa7581d9218f7b17c330f8072a33a025a579aba`）已禁用保留。上轮确认一次反射和单层透过已清晰；本轮针对「多次反射和透过多个染色玻璃仍糊」完成两项根治：① `world.rgen.slang` 沿纯镜面/平滑介质前缀推迟俄罗斯轮盘，消除多层玻璃与多级反射中的黑像素丢帧与过冲噪点；② `psr_actual.slang` + `psr_glass.slang` + `guides.slang` 引入 `PsrSlabStack` 迭代光学链，统一支持多层染色玻璃、多级镜面、内部 TIR 与终端楔形的任意交错组合。`scripts/test_psr_actual.py` 213/213、JUnit 348/348（74 测试类）、SPIR-V 62/62、三份 Windows 原生 DLL 核验全通过，待实机复测。

- 2026-12-20 `psr-mirror-glass-tir-wedge`（`caustica-0.5-mc26.3-psr-mirror-glass-tir-wedge-20261220-191104.jar`，SHA-256 `bb5a19b856d4271b31bec3333425179c2166a8385c008dd19eb7910ed68dcc66`）已禁用保留，一次反射与单层透过实机验收通过。上轮 `glass-water-rain-fix` 实机验收通过；本轮补齐 ① 镜面内染色玻璃的**单次内部全反射（TIR）**与 **90° 楔形折射** PSR 引导（`psr_glass.slang` + `psr_actual.slang`），解决镜中玻璃柱侧面模糊；② `Glass 1 → 1..N Mirrors → Glass 2` 透射镜面链中的二次玻璃 PSR 引导（`guides.slang`），解决透过染色玻璃看镜中染色玻璃模糊。同步记录了 `18:42:30` 高显存 F11 切全屏 `stage=rr = 33–37 ms` 复现遥测与发光方块掉落物未作为环境光源的待办项。`scripts/test_psr_actual.py` 210/210、JUnit 348/348（74 测试类）、SPIR-V 62/62、三份 Windows 原生 DLL 核验全通过，待实机复测。

- 2026-12-20 `glass-water-rain-fix`（`caustica-0.5-mc26.3-glass-water-rain-fix-20261220-182351.jar`，SHA-256 `c1c5f35468c02115c224eb4ddc91d7ecb9e4caebd711140da1b3b7e29f0fcc6d`）已禁用保留，实机验收通过。修复两项实机视觉问题：① 水面同层普通玻璃（保留微缩水面防镂空缺水与边框 Z-fighting）与染色玻璃/冰等半透明块（按外侧水介质高度+群系色/空气精准切换出口介质，同步修复水下窗 `空气→玻璃→水` 与 `水→玻璃→空气`）背后水体不渲染问题；② 雨天 1 格深浅水底误借 1 格邻列雨露导致水下出现水滩的问题（保留水面涟漪与干岸水滩）。JUnit 348/348（74 测试类）、SPIR-V 62/62、三份 Windows 原生 DLL 核验全通过，待实机复测。

- 2026-12-20 `fg-pacer-present-queue`（`caustica-0.5-mc26.3-fg-pacer-present-queue-20261220-162507.jar`，SHA-256 `eca915432c6d6dab2c55dd26ff447adcb50e56873f4a3a5b3a8760c6b831eafc`）已部署并完成实机验收（`latest.log` `17:23–17:26`），`caustica-0.5-mc26.3-fg-semaphore-pacer-20261220-143552.jar` 已禁用保留。① 实机同机位开关对照：`pacing=true` 下 `realFps = 41.5–42.9`、`totalPresentFps = 83.0–85.7`、`actualHoldMs` 贴合 `targetSpacingMs`（`10.85–11.56 ms`，误差 `≤ 0.01 ms`）、`avgAcquireMs = 0.0 ms`、`avgRealPresentMs = 0.0–0.1 ms`、`earlyRel = 0`、`bpSkips = 0`，与 `pacing=false`（`41.6–42.9` / `83.2–85.7`）零帧率损耗，用户确认画面很丝滑；② 连续多次缩窗/放大回 `2560×1411` 均先于 `[old released]` 显存低谷创建 `DLSS-RR`，`stage=rr` 稳定 `6.5–6.9 ms`，未复现帧率暴降；③ 在 80–87 Hz 极稳节拍下开 G-SYNC 仍可触发全屏频闪，彻底确认为未认证 G-SYNC Compatible 面板（`HKC G24H2`）Fast-IPS VRR 极性反转硬件特性，推荐对 `javaw.exe` 单独设为固定刷新 + V-Sync + 帧生成节拍平顺。JUnit 344/344（73 测试类）、SPIR-V 62/62、三份 Windows 原生 DLL 核验全通过。

- 2026-12-20 `fg-semaphore-pacer`（`caustica-0.5-mc26.3-fg-semaphore-pacer-20261220-143552.jar`，SHA-256 `7f66327e6bc73ae38741b31c157a80e93192fe82e161a4f39fdeabc1b838785d`）已禁用保留。实机证实其信号量定时精度达 `±0.01 ms` 且消除了 120 ms 驱动卡死，但因共用 `graphicsQueue` 硬件通道导致真实帧率减半，已由 `fg-pacer-present-queue` 替代。

- 2026-12-20 `fg-present-pacing`（`caustica-0.5-mc26.3-fg-present-pacing-20261220-140228.jar`，SHA-256 `813a8afbe7bfe9c563884150b44a7307e6dc49eeaf6cab6eece54bede65e4f18`）已禁用保留。实机证实其在关 VRR 固定 180 Hz 下稳跑 `44–47 real FPS`，但在 G-SYNC/VRR 开启并进入 Independent Flip 时因 NVIDIA 驱动 `VK_EXT_present_timing` 冲突出现 100–200 ms 卡顿，已由 `fg-semaphore-pacer` 替代。

- 2026-12-20 `vram-priority-resize-fix`（`caustica-0.5-mc26.3-vram-priority-resize-fix-20261220-133140.jar`，SHA-256 `1aeb295b435fcd7ffca85c78acc075d80e31cef90c6dd117c0c05d9d853311c4`）已禁用保留。① 用户实机验证关闭 NVIDIA G-SYNC 或显示器 FreeSync 任一后远古全屏频闪立即消失；② 实录 `2560×1411` 下 VMA 空洞降至 `63 MiB`、显存余量 `~1.29 GiB`，放大窗口未再复现 4 FPS 掉帧。

- 2026-12-20 `p38-fg-optical-motion`（`caustica-0.5-mc26.3-p38-fg-optical-motion-20261220-121225.jar`，SHA-256 `81b54529cfe1f2462327167f1f5e20ad1335484a086a1d9bfd8f725987e2b566`）已部署至本地 26.3 实例，`caustica-0.5-mc26.3-p38-water-fixes-v2-20261220-111909.jar` 已禁用保留。实机确认水下光束二轮优化改善明显；本轮修复 2× FG 下近距镜子、玻璃反射/透射及水下倒映水底横移补帧滞后与不连续问题。JUnit 332/332、SPIR-V 62/62、Python/Slang 9/9 全通过，待实机复测。

- 2026-12-20 `p38-water-fixes-v2`（`caustica-0.5-mc26.3-p38-water-fixes-v2-20261220-111909.jar`，SHA-256 `49547abd817f6219fdbc73554fedde67afeafc692ea6427cc08d1fcfc8529e6b`）已部署至本地 26.3 实例，`caustica-0.5-mc26.3-p38-water-fixes-20261219-232601.jar` 已禁用保留。实机确认岸边黑缝与水下 Snell 窗已修复；本轮二阶段优化水下体积光束（`6/12/24` 采样 + 温和二次拉伸 + 非周期时域 IGN + 对称圆形归零滤波），消除 43 m 尾段、4×4 网格点阵与层次感。JUnit 332/332、SPIR-V 62/62、Python/Slang 8/8 全通过，待实机复测。

- 2026-12-19 `p38-water-fixes`（`caustica-0.5-mc26.3-p38-water-fixes-20261219-232601.jar`，SHA-256 `39a72894e1833d74551a0a8695a1470485674c768576b91339813f3a2de9d568`）已部署至本地 26.3 实例，`caustica-0.5+mc26.3.p38-stage4rb.jar` 已禁用保留。修复岸边水面波高位移穿入实心块黑缝、水下阴影/光束离散深度分层以及水下 Snell 窗固定圆弧未随水波融合问题。JUnit 332/332、SPIR-V 62/62、Python/Slang 8/8 全部通过，待用户实机验收。

- 2026-12-19 `p38-stage4rb` 已在常用 26.3 实例启用，配置保持不变，旧包已禁用保留。合入 Gemini 性能与光照优化，同时保留频谱水面、暮色、水下全反射、镜面 FG 与玻璃引导。两轮真实帧率中位数分别提升 13.4% 与 3.7%。[整合范围、实测和截图](performance/stage4rb-sync.md)

- 2026-12-19 按用户选择从 `stage4rb-b1inline-sharc-firefly` 切回 `p37-spectrum2`，性能包保留为禁用文件。备份常用实例配置，开启动态水面，水波幅度与碎光均为 100%，水雾保持关闭。[复测](weather/water-spectrum.md)

- 2026-12-19 `p37-spectrum2` 已在常用 26.3 实例启用。近景主射线与频谱水面三角形求交，调整水下全反射引导与体积光。偏黄和树影重影在本轮回放中消退，用户原机位的倒影模糊仍需验收。另一分支 `stage3v5-firefly-opt` 已禁用保留，未合入本版。[原图与测试记录](weather/water-spectrum.md)

- 2026-12-17 `p36-swell3` 已安装至常用 26.3 实例。动态水面已开启，水波与碎光均为 100%。新波面采用五组不同尺度的弯曲波峰和缓慢移动的风区。独立分支的 `stage1-air1-pom-skylut-rrpreset` 包已禁用保留，未合并。[水面前后对比及复测](weather/water-swell-2026-12-17.md)

- 2026-12-17 `p35-glints4` 接入水波法线和独立 HDR 碎光合成。常用实例开启动态水面及碎光。用户仍觉得水波单调，继续参考 Ray 的多尺度波面。[复测](weather/water-glints-2026-12-16.md)

- 2026-12-16 `p34-sundown2` 已在 26.3 常用实例启用，保留现有配置。晴天固定机位 12500 刻全图亮度从 117.5 降到 75.7，背向太阳的高亮像素占比从 3.71% 降到 0.365%。[日落时间轴与截图](weather/sundown-2026-12-15.md)。下一阶段先参考 Ray 和 iTRP，处理水面碎光与波面联动。

- 2026-12-15 `p33-horizon3` 已部署至 26.3 常用实例，保留原设置和已禁用的另一分支诊断包。完成天空与水下回放，固定机位全反射闪点显著减少。高空光束、彩边及运动中倒影仍需动态验收。下一阶段为体积云和光线系统，透明光路运动与偶发全屏闪烁另见 [BUGS](BUGS.md)。[天空和水面回放](weather/horizon-2026-12-14.md)

- 2026-12-13 26.3 本地试用版 `p32-tide2` 更新空气雾、晨昏光束和水雾。空气与水下各有三档质量，默认均衡。落日余晖范围默认 68%。沿用原云形和 FG，镜面边缘残影仍待后续处理。[实测和设置](weather/twilight-water-2026-12-13.md)

- 2026-12-12 用户实机确认 `p31-fg-stable` 明显更稳定，屏幕边缘仍有重影，保留候选并暂缓镜面调优。

- 2026-12-12 `p31-fg-stable` 修正可信单镜面在高速、视口边缘和静止时的 FG 输入切换。高速回放的起步、反向与匀速误差下降，仍需用户动态验收。[对照图与复测方法](research/FG_MIRROR_HANDOFF_20261212.md)

- 2026-12-12 用户实机确认 `p31-fg-pair` 仍无明显改善，高速时重影位置会变化。已改用 15×7 红色下界砖镜面、4 倍和 6 倍横移、全屏分块检查。画质验收未通过。[复测入口](research/FG_MIRROR_HANDOFF_20261212.md)

- 2026-12-12 P3.1 单镜面 FG 已在原街景副本复现反向横移重影。新候选 `p31-fg-pair` 同步补偿虚像深度与运动，固定中间机位对照改善。仍需用户按原速度横移、转头和停驻验收。[复测记录](research/FG_MIRROR_HANDOFF_20261212.md)

- 2026-12-12 P3.1 单镜面 FG 补偿候选已实机复验，横移时镜中近叶仍有重影。下轮使用镜前无遮挡的单镜面，按用户原轨迹比较真实帧和生成帧。[交接](research/FG_MIRROR_HANDOFF_20261212.md)

- 画质变更的验收由用户在原复现场景、常用窗口尺寸与正常画质设置下实机确认。动态问题在横移、转头及停驻时验收。自动回放和日志用于定位、保护回归及准备试用包，用户确认后再标记画质验收通过。

- 2026-12-12 清除 P3.1 镜面回放中的混合光路，改用街景原有单镜面和树叶。单镜面横移对照支持将生成帧的局部错位与镜中视差关联。可信镜面内部的 FG 运动补偿进入候选设计。[单镜面回放](research/PSR_EXPERIMENTS.md#p31-单镜面与局部错位2026-12-12)

- 2026-12-12 P3.1 街景复验确认，关闭玻璃边缘物理 Guide 回退后染色玻璃折射滞后消失。镜中近处树叶的纹理重叠仍只在 FG 开启时出现，单独追踪生成帧和真实帧。[街景实测记录](research/PSR_EXPERIMENTS.md#p31-街景实测回归2026-12-12)

- 2026-12-11 P3.1 实机候选分支 `codex/mc26.3-p31-gameplay` 提供常规 26.3 Fabric JAR。限 SDR 2× 帧生成与 RR 光学 Guide 同开。在原世界复验玻璃、遮挡及镜面，性能由 Gemini 使用 Nsight 核验。

- 2026-12-11 P3.1b 完成 FG 中间位姿高样本对照。平滑玻璃加 FG 时仍有 20 帧非零 e-15 遮罩。候选玻璃区中位误差略低，部分法线贴图遮挡边缘略偏大。生产启用待大场景和 Nsight 验收。[P3.1b 数据](research/PSR_EXPERIMENTS.md#p31b-生成帧中间位姿参考2026-12-11)

- 2026-12-11 P3.1a 完成隔离的 FG 与光学 Guide 对照。平滑玻璃候选在真实 FG 回放中提交了 19 帧非零 e-15 遮罩。已采集真实帧与生成帧。画质验收待补中间位姿参考及遮挡对照。[P3.1a 记录](research/PSR_EXPERIMENTS.md#p31a-帧生成与光学-guide-同时运行2026-12-11)

- 2026-12-11 P3.0b 通过首界面 GPU 资源与生命周期验收。FG 消费独立的首界面深度和运动。RR 续段与输入逐位一致，输出在同版本重复对照范围内。真 FG 覆盖切档、缩放和启停，已建立 P3.1 兼容基线。[资源与验收记录](research/PSR_EXPERIMENTS.md#p30b-物理首界面-gpu-资源2026-12-11)

- 2026-12-11 P3.0 完成 RR 设备等待与特性重建对照。三种处理下，本轮两版本各有 68 帧连续同输入历史逐位一致。重建会在同一版本内改变输出，单独等待对全部 192 帧输出无影响。跨轮分歧未稳定绑定着色器版本。[特性重建对照](research/PSR_EXPERIMENTS.md#p30-rr-特性重建对照2026-12-11)

- 2026-12-11 P3.0 完成额外屏障、前置读回和 NGX 实际重置位对照。相同渲染版本的三种提交方式输出一致。普通 RR 历史中，跨版本 62 帧连续同输入样本仍有输出差异，其中 13 帧为实际提交重置的帧。画质验收待定位 RR 求值状态。[回放和重置审计](research/PSR_EXPERIMENTS.md#p30-rr-屏障与提前读回对照2026-12-10)

- 2026-12-10 P3.0 将物理端点投影和 RR 虚拟投影拆到独立字段。完整续段和 Guide 核对通过。普通提交下 RR 输出仍有差异，前置读回对照的 141 帧同输入样本逐位一致。候选留在研究分支，后续验证 RR 提交同步。[验收记录](research/PSR_EXPERIMENTS.md#p30-第一阶段提交拆分2026-12-10)

- 2026-12-07 P2.5b 结项。双平板 Guide 在快横移改善有限终点细节，转向和近遮挡后停驻出现误差增加，隔离候选留档。P3.0 已整理物理光路与 RR 虚拟投影的提交边界，首步做零画质变化的职责拆分。[实验记录](research/PSR_EXPERIMENTS.md#p25b-双层平行玻璃-guide2026-12-07)

- 2026-12-07 双平板短距命中完成逐三角形核对。230 个剩余差异中有 210 个合法侧面出射和 20 个超出内收轮廓的边角命中。另确认先前恢复的 16 个短介电命中属于边角，保留近遮挡和真实近面作为后续验收用例。[逐面证据](research/PSR_EXPERIMENTS.md#p25a-合法近面与边角额外命中2026-12-07)

- 2026-12-07 P2.5a 完成双平板实际 BVH 对照。299,877 个透射样本验证介质顺序，首个空气段 11,752 个近遮挡漏判已在隔离诊断中恢复。下一步做四面有限性和遮挡保护，再测双片虚拟位置与 RR 输出。[实验记录](research/PSR_EXPERIMENTS.md#p25a-两块平行玻璃的实际-bvh-光路2026-12-07)

- 2026-12-06 P2.4 结项。入口面 MV 在三条往返轨迹中改善移动细节，慢速停驻末帧仍有残差增加，保留隔离对照。P2.5 已有两块空气分隔的平行玻璃确定性透射参考，待接入实际 BVH 光路验收。[运动结果与多层参考](research/PSR_EXPERIMENTS.md#入口面-mv-与结项)

- 2026-12-06 P2.4f 合入法线贴图地形玻璃实际光路修正。混合场景的错侧方向归零，未调整光路的 46 个合法近命中全部保留。P2.3c、e-15、平行玻璃、玻璃后镜面及无贴图 Guide 回归通过。入口面 MV 独立验收。性能由 Gemini 用 Nsight 核对。[几何与静态 Shader 数据](research/PSR_EXPERIMENTS.md#p24f-法线贴图玻璃生产验收2026-12-06)

- 2026-12-06 P2.4e 用三个亚像素眼位跟踪同一有限终点，241 条路径通过往返校验。入口面普通 MV 对照将位置误差 P95 从 3.12 降到 0.71 输入 px，受改动区域横移画质略改善。保留隔离候选，待扩大运动、法线幅度和遮挡回归。[历史对照](research/PSR_EXPERIMENTS.md#p24e-同终点历史与入口面运动2026-12-06)

- 2026-12-06 P2.4d 纠正已选反射方向并单测错侧起点。强扰动平板的 409,748 条错侧方向及 17,421 个错侧起点归零，保留 250 个原合法近命中、方向、Fresnel 与已选分支。候选留在隔离版，继续核对前帧法线贴图对应与横移 RR 画质。[反射对照](research/PSR_EXPERIMENTS.md#p24d-已选反射与起点对照2026-12-06)

- 2026-12-06 P2.4c 分离验证真实面偏移和出射半空间。单改偏移掩盖回撞但保留 16,484 条错侧透射。校验折射侧使错侧透射归零并逐位保留 25 个原合法近命中。下阶段验证已选反射分支和纠正路径的偏移，再对照 RR 画质。[几何对照](research/PSR_EXPERIMENTS.md#p24c-几何半空间与起点偏移对照2026-12-06)

- 2026-12-06 P2.4b 定位贴图玻璃出口。首段编码对齐后 UV、LOD 和采样结果一致，显式位舍入对齐出射方向。残余 7,558 条由短距离回撞与第二段 TMin 差异触发，隔离对照全部重归一致。继续验证几何半空间与射线偏移。[定位数据](research/PSR_EXPERIMENTS.md#p24b-定位贴图玻璃出口差异2026-12-06)

- 2026-12-06 P2.4a 完成透明平板的法线贴图基线。三个 RR 对照与两种独立无 RR 参考齐全，贴图会改变真实折射，逐帧重置历史使细节误差上升。定位 7,639 个同出口面但有限终点错配的贴图样本，优先核对 Guide 与 Pass B 的出口法线采样。保留生产算法。[实验数据](research/PSR_EXPERIMENTS.md#p24a-法线贴图玻璃基线2026-12-06)

- 2026-12-05 P2.3c 混合场景通过，合入显式出口法线位舍入与受限首段方向对齐。平行、TIR、玻璃后镜面及近面路径回归一致，793 个 e-15 遮罩像素帧未变化。回放重现的 5 个原终点错配均恢复。单独改虚拟深度收益不稳定，沿用约化距离。性能交 Gemini 用 Nsight 验证。[回归数据](research/PSR_EXPERIMENTS.md#p23c-混合场景回归与虚拟深度2026-12-05)

- 非平行玻璃研究结项，转入 P2.4 法线贴图玻璃。已定位真实面法线只用于介质进入/退出判断，贴图法线又进入了出射偏移，以及前帧复用本帧贴图法线的两个测量入口。[P2.4 起点](research/PSR_EXPERIMENTS.md#p24-法线贴图玻璃起点)

- 2026-12-05 P2.3b 实读确认，前一 FP16 候选的出口法线在运行中未与 Pass B 对齐。隔离版用显式位舍入和首段方向编码对齐恢复双透射边缘的 3／2 个基线错配，三组 44 帧的续段原始辐射一致。候选进入混合平行／非平行模型及近面边界验证。[精度对照](research/PSR_EXPERIMENTS.md#出射法线的实际读回)

- 2026-12-05 用户在前台斜体玻璃试玩中确认，开启非平行折射重投影后，棋盘方格边缘更稳定。已记录这一场景的画质收益。P2.3b 仍在核对遮挡边缘的少量终点错配。[试玩结果](research/PSR_EXPERIMENTS.md#p23b-出口法线精度对照2026-12-05)

- 2026-12-05 P2.3b 隔离出口法线 FP16 对齐候选在同轨迹下仍保留老错配，wedge＋TIR 的有限终点失配由 2 增至 8，淘汰候选。交互版采用已验证的非平行 Guide 与独立斜体场景供试玩。后续读回对照选用法线及实际出射方向。[对照记录](research/PSR_EXPERIMENTS.md#p23b-出口法线精度对照2026-12-05)

- 2026-12-05 P2.3a 在实际 BVH 的 22.5° 闭合玻璃斜体上确认非平行双透射。B 组约 98.7% 合资格像素应用 Guide，有限终点 MV 误差 P95 约 0.205→0.0105 输入 px，运动时远棋盘的 RR 细节误差也降低。进入 P2.3b，先复核已定位的出口法线精度与有限终点归属，再验证深度近似。[对照数据](research/PSR_EXPERIMENTS.md#p23a-非平行出口玻璃2026-12-05)

- 2026-12-05 P2.2 统一 PSR 变体、Shader flags 与菜单状态。设置页区分未启用、已请求、本帧允许、挂起和遮罩提交成功。稳定候选、探索性实验及诊断分组保留原配置键和默认值。10 项 JUnit、262 万组旧新 flags／变体对照、186 项实际 PSR、22 项 Guide 数学及 256 项 RR 诊断状态检查通过。性能验证由 Gemini 负责。

- 26.3 隔离客户端在 RR 平衡档验证了 11 条菜单状态、原生遮罩提交，以及切换直视玻璃 Guide、调试视图和 RR 的即时状态。帧生成、DH、RR 不可用和旧 Shim 以状态矩阵验证。

- 染色玻璃光晕正式结项见 `codex/mc26.3-sss-integration` 的 `687addc`。清理了约 64.45 GiB 原始读回，保留 e-15 与评估汇总。

- 非平行出口研究已核对现有入口。`resolveWedgeGeometry()` 对有限终点求上一帧折射方向并使用约化距离作为深度近似，对天空使用方向投影。`validateWedgePrevious()` 在当前静态几何中逐段确认有限面与终点。第一组对照锁定单块静态玻璃、空气外介质、无 TIR 和两次透射，区别天空与有限终点；记录原因 25、26、32、屏幕位置误差及边缘求交约定。现有测试已覆盖逆解与有限面拒绝，优先比较仅启用非平行 Guide 与同时启用 TIR 时的首段求交差异，再判断位置误差来自求交、逆解还是深度近似。

- 场景边界用默认玻璃 IOR 1.52 验算。玻璃内光线距入射面的内法线及出口面的外法线都必须小于约 41.14°，才可能经过两次透射。两法线夹角超过约 82.28° 时，两组角度范围没有交集。标准方块的 90° 相邻面作为全内反射对照，非平行透射正样本选真实斜面，并验证辐射和 Guide 命中同一有限面。

- 2026-12-05 光学 Guide 状态显示在 `codex/mc26.3-guide-status` 上接入视频设置，基线为 `af9f4ac`。依据已记录并交给帧编码器的 RR 结果报告 10 项状态，包含前置设置、运行阻塞、原生遮罩支持和本帧未提交。110 个状态断言通过，26.3 Vulkan 隔离客户端在 RR 平衡档验证了 10 行及 TIR 状态即时更新。

- e-22 结项见 `codex/mc26.3-sss-integration` 的 `02dd19b`。复杂玻璃开发先复用现有的 `PSR_TIR_UNRESOLVED`、`PSR_TIR_NONPARALLEL` 及楔形可见性回退分类，按多层有限透射、非平行面、外侧介质变化建立确定性覆盖。兼容性前置依赖已核对，RR、远景合成、景深、动态模糊和帧生成共享 `gDepth` 与 `gMotion`，解除互斥的前提是下游使用物理深度与运动，保留 RR 的虚拟 Guide。

- 2026-12-02 在 P1 local-pool `751b7db` 上接入 e-15 玻璃移动修正。四个 PSR 主 Shader 通过校验，整包其余 535 项与原 P1 一致。同条件轻量启动对照通过，集成包已部署至 26.3。[同步记录](research/PSR_EXPERIMENTS.md)

- 2026-12-02 e-15 保留有效的当前有限 TIR Guide，标记解析路径回退的历史失效。原街口移动对照的目标区亮度差 P95 为 0.17169→0.11040。实机画质与 Nsight 待验。[实验记录](research/PSR_EXPERIMENTS.md)

- 2026-12-01 P2.1e-12 消除静止和纯转向时的重复 TIR 光学求解，两帧各自投影。256 组等价对照，运动输入保留两次求解。仅替换四个 PSR 主 Shader，隔离启动正常，已启用 26.3 测试包。

- 2026-11-30 独立 PSR 分支基于 `af9a5f1` 加入 e-11 的 TIR 历史近侧面求交。候选仅替换四个 PSR 主 Shader，沿用现用包中的 RIS 池。街口回放中前帧可见性回退减少，整体拖影还有待复测。

- 2026-12-19 **2× 帧率路线图 Stage 4-R B 步（Pass B1 全内联回收 + SHaRC 配置复用降争用 + 4 项残余 Firefly 根治）已完成部署**：
  - **Stage 4-R A 步实机 Nsight CT 突破与定位**：[stage4r.ngfx-gputrace](file:///E:/NVIDIA%20Nsight%20Graphics/documents/stage4r.ngfx-gputrace)（`1920/8163 MHz`）证实 `PASS_B2` I-Cache 停顿暴降 **`-69.4%`**（`5.59 → 1.71`），耗时 **`6.820 → 4.957 ms`（`-1.863 ms / -27.3%`）**，Boost 稳态 `indirect` **`5.842 → 4.598 ms`（`-1.244 ms`）**；同时锁定全局 `[noinline]` 拖累 `PASS_B1` `+1.01 ms` Boost / `+1.23 ms` Nsight（`Branch Resolving 5×`、`lighting_ris.slang:421 return r;` 占 `7.76%`）、`PASS_B2` 新 #1 热点 `sharc.slang:309`（`3.08%`）及 4 处残余 Firefly 根因（详见 [BUGS.md](BUGS.md) 与 [2026-12-16 全管线 Nsight CT 报告 §10](performance/2026-12-16-full-pipeline-nsight-ct.md#10-stage-4-r-a-步实机-nsight-ct-验收与-stage-4-r-b-步2026-12-19)）。
  - **核心改动**：[build.gradle](../build.gradle) 为 Raygen 独占启用 `-DCAUSTICA_OUTLINE_RAYGEN=1`，`world_direct_near.comp.spv` 恢复全内联单函数（`funcs = 1, calls = 0, rq = 3`）；取消 `risInitialWithBudgetAndContext` 的 `[noinline]` 并外提冷 `shadeParticleVertex`（`world_near_ser.rgen.spv` `main` 反降至 `13,940` ops、`calls 19 → 15`）；[sharc.slang](../shaders/world/sharc.slang) 实现每顶点单次 `SharcConfig` 加载与 `visAccumAddr` 复用并将已收敛体素原子刷新降至 `1/16`；落地 4 项 Firefly 根治（`sharpMirrorRay`/星星/实体门限 `0.04 → 0.008`、`evalAcceptedSample` 安全半程向量与 `ndl` 约去 + Bounce 0 RIS `2.0×` 护栏、Bounce ≥ 1 太阳/月亮 NEE 钳位与渐进 `S→S` 正则化、手持光未抖动球心 + Karis 球面粗糙度展宽）。
  - **校验与部署**：`gradle compileShaders test jar` **`5m 43s`**，JUnit **`325/325`**（70 类，0 失败/错误/跳过），`spirv-val` **`55/55`**，8/8 Python/Slang 回归全通过（含更新 [light_presample_test.slang](../src/test/slang/light_presample_test.slang) `isDeltaAlpha` 桩后 `3072+512` `max_rel=1.49e-08`）；原子部署 **`caustica-0.5-mc26.3-stage4rb-b1inline-sharc-firefly-20261219-161844.jar`**（SHA-256 `2453229d1c43e234519b813fca9822e41707adf9603e1be407c879888ca3ef89`），旧 Stage 4-R A 包已禁用为 `.jar.disabled`。待实机验收 Boost 帧率（预计 `direct` 回落 `~1.6 ms`、`indirect` 再降至 `~4.1–4.3 ms`、总 GPU Balanced `~14.0 ms`）及零星 Firefly 根除效果。

- 2026-12-19 **2× 帧率路线图 Stage 4-R A 步（回退 1D 压缩 + 手持光高光护栏 + 阴影转 `[noinline]` `RayQuery` + `NEAR_ONLY` Pass B1）已完成部署**：
  - **方向调整依据（Nsight CT）**：[stage3v6.ngfx-gputrace](file:///E:/NVIDIA%20Nsight%20Graphics/documents/stage3v6.ngfx-gputrace) vs [stage4.ngfx-gputrace](file:///E:/NVIDIA%20Nsight%20Graphics/documents/stage4.ngfx-gputrace) 证实 Stage 4 1D 流压缩为负收益（稳态 `indirect` `6.413 → 6.958 ms`，`No Instructions` 恶化 `11.64% → 13.00%` 占驻留 Warp `47.7%`）且引发 `rahit`/`rmiss` 1D 哈希 Firefly（详见 [BUGS.md](BUGS.md)）。
  - **核心改动**：完整回退 Stage 4 1D 压缩并保留无偏 `<= 1.0e-5` 零吞吐提前终止（`WorldPushData.BYTE_SIZE = 976`）；Bounce 0 手持光增加 `2.5×` 温和上限；生产 raygen 全部阴影 `OpTraceRayKHR` 切换至共享 `[noinline]` `visibilityInline`（`world_near_ser.rgen.spv` `OpTraceRayKHR 9 → 1`、`RQ = 1`），`[noinline]` 外提云阴影/雾/水体/RIS/SHaRC/手持光重复与冷函数，并新增 `world_direct_near*.comp.spv`（`564 KB / 5,831 ops / RQ = 1 / FnVars = 10`）。
  - **校验与部署**：`gradle compileShaders test jar` **`11m 6s`**（比 Stage 4 `-34%`），JUnit **`325/325`**（70 类，0 失败/错误/跳过），`spirv-val` **`55/55`**，8/8 Python/Slang 回归全通过；原子部署 **`caustica-0.5-mc26.3-stage4r-rq-icache-20261219-143717.jar`**（SHA-256 `46369e420fc2a8343cfc1c3993bdc79b6c2c7025e77c4d3323054b069141ef37`），旧 Stage 4 JAR 已禁用为 `.jar.disabled`。待实机验收 `stage=indirect` / `stage=direct` 耗时与零星 Firefly 消除情况（并可抓新 Nsight 核验 `No Instructions` 降幅）；若仍受 RT 调度限制则进入 **Stage 4-R B 步（纯不透明 Bounce 1+ 续体移入 Compute）**。

- 2026-12-19 **2× 帧率路线图 Stage 4（Pass B2 `8×8` Tile 2-Bucket 流压缩 + `vkCmdTraceRaysIndirectKHR`）已完成部署**：
  - **Stage 3-v6 实机验收**：手持动态光源与光照稳定性已获用户确认通过；基线 `latest.log`（`1485×818 → 2560×1411`）显示 `primary 1.78–1.88 ms`、`direct (B1) 1.83–2.07 ms`、`indirect (B2) 6.22–7.12 ms`、`rr 6.08–6.12 ms`。
  - **实现**：在共用 `VkPhysicalDeviceRayTracingPipelineFeaturesKHR` 启用可选 `rayTracingPipelineTraceRaysIndirect`（不支持自动回退 2D `vkCmdTraceRaysKHR`）；`lights.compact-indirect`（默认 `true`）；`WorldPush` 扩至 `992 B`（`compactPixelAddr @976`、`indirectDispatchAddr @984`）；Pass B1（[world_direct.comp.slang](../shaders/world/world_direct.comp.slang)）在 `shadePrimaryDirect()` 保证全 64 线程统一到达屏障的前提下执行无偏零吞吐（`<= 1.0e-5`）早退与 `8×8` Tile 内 2-Bucket（Bounce-1 漫反射在前、其它活跃像素在后）流压缩；Pass B2（[world.rgen.slang](../shaders/world/world.rgen.slang)）改用 `outImage.GetDimensions` + 解包 2D 坐标 + `gLogicalDispatchPixel/Dims`（保持 `nativeSeed` / `firstPersonPixel` 精确且对 Pass A 零影响）并经 [RtPipeline.java](../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtPipeline.java) `traceIndirect` 派发；[RtComposite.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java) 维护显式 `DRAW_INDIRECT` / `TRANSFER` / `COMPUTE` / `RAY_TRACING` 屏障。
  - **校验与部署**：`verify_compaction.py` 5/5 双射、`spirv-dis` 核验屏障/原子与 Pass A 零值折叠、JUnit **`325/325`**（70 类，0 失败/错误/跳过）、`spirv-val` **`53/53`**、8/8 Python/Slang 回归全通过、JAR（`53` SPV、`fabric.mod.json`、3 DLL）校验通过；原子部署 **`caustica-0.5-mc26.3-stage4-compact-b2-20261219-121706.jar`**（SHA-256 `f2e28d2e459642a7ce36699e6ecd76e3a787671dcc499c0b5666c320a3113bbd`），旧 Stage 3-v6 JAR 已禁用为 `.jar.disabled`。待实机 A/B 对照（默认 vs `-Dcaustica.rt.compactIndirect=false`）确认 `stage=direct`/`stage=indirect` 耗时与画质完全一致。

- 2026-12-19 **2× 帧率路线图 Stage 3-v6（解析 NEE 动态手持光源）已完成部署**：
  - **背景**：Stage 3-v5 实机确认 Firefly 显著缓解，但抑制 `PAYLOAD_ENTITY_EMITTER` 随机次级采集后手持发光方块不再产生动态照明（详见 [BUGS.md](BUGS.md)）。
  - **实现**：保留 Stage 3-v5 防 Firefly 抑制及主视角/锐利反射 100% 亮度，新增零 Firefly **解析球光源 NEE 动态手持光源**（[RtHandLight.java](../src/main/java/dev/comfyfluffy/caustica/rt/entity/RtHandLight.java)、`lights.handheld-light` 默认开、`WorldPush` 新增 `handLightPos/handLightColor` 至 `976 B`、专用阴影掩码 `0x40` 排除自身躯体与 DH LOD 兼顾真实阴影与零自遮挡）：支持主副手双持、1st/3rd 人称、`BlockStateModel` 真实发光色缓存、非方块发光物品表与 `level.clip` 防穿墙；Pass B1 + Pass B2（Bounce ≤ 1 + 粒子）评估漫反射/GGX 高光/薄层 SSS 且不写入 SHaRC 以防移动拖影。
  - **校验与部署**：JUnit **`325/325`**（70 类，0 失败/错误/跳过，含新 [RtHandLightTest.java](../src/test/java/dev/comfyfluffy/caustica/rt/entity/RtHandLightTest.java) 与更新 [RtLightPresamplerTest.java](../src/test/java/dev/comfyfluffy/caustica/rt/pipeline/RtLightPresamplerTest.java)）、`spirv-val` **`53/53`**、8/8 Python/Slang 回归全通过；原子部署 **`caustica-0.5-mc26.3-stage3v6-handlight-20261219-112821.jar`**（SHA-256 `aea8f1e0aa3094ac45b1398c34527f1f00db1a100ae99765446f6c9390a7f5e6`），待实机验证手持照明亮度/阴影/双持与 Firefly 消除效果；验收通过后进入 **Stage 4（Pass B2 流压缩 Stream Compaction）**。

- 2026-12-18 **2× 帧率路线图 Stage 3-v5（手持光源及残余 Firefly 综合治理）已完成部署**：
  - **Stage 3-v4 实机验收（`latest.log` `n=472`，`1485×818 → 2560×1411` Balanced）**：用户确认彩虹色块与 `0.5m` 方格彻底消除，画面干净平滑；`primary p50 = 1.890 ms`、`direct (B1) p50 = 1.595 ms`、`indirect (B2) p50 = 5.926 ms`（`p10 = 4.689 ms`）、`rr p50 = 6.271 ms`，整帧 GPU p50 **`~16.19 ms`（`61.8 FPS` 原生 / `~123 FPS` FG）**；反馈主手拿发光方块时 Firefly 明显，空手仍有少量 Firefly。
  - **Stage 3-v5 七项着色器根治（零额外显存/零 Java 改动，详见 [BUGS.md](BUGS.md)）**：(1) `PAYLOAD_ENTITY_EMITTER` 抑制非闪电发光实体（特别是 `MASK_SECONDARY` 第三人称手持海晶灯/火把）在漫反射与粗糙高光次级反弹中的无 MIS 微光源 Firefly，保留手持主视角与水面/镜面锐利反射 100% 亮度；(2) 修复 `world.rgen` 玻璃/水体界面无条件置位 `LOOP_SHOW_CELESTIAL` 引起的漫反射穿窗二次计数灯具/太阳焦散 Firefly；(3) 收紧 `sharcShadowProbabilities` 门限 `0.08 → 0.015`（保持纯黑室内裁剪，恢复室外夜间 MIS）并对 Pass B1/B2 的 `1/visProb` 放大项限幅；(4) [math.slang](../shaders/world/math.slang) 升级无偏视角相关 Fresnel `bsdfLobeProbability`（全视角 `F/ps <= ~1.8×`）；(5) 漫反射次级反弹路径空间正则化（`rough >= 0.35`）；(6) `world.rmiss` `stars()` 门控至 `showCelestial && rayConeSpread < 0.04`；(7) 昼夜自适应间接钳位 `lerp(4.5, 20.0, day)` + 稀疏非 RIS 地形自发光 `lerp(1.5, 6.0, day)` + 粗糙/漫反射次级天空 Miss 与 SHaRC 沉积限幅。
  - **校验与部署**：`spirv-val` **`53/53`**、JUnit **`321/321`**（0 失败/错误/跳过）、8 项 Python/Slang 回归通过（已知历史文本夹具失败 1 项：`scripts/test_solar_brdf_finite.py`）；原子部署 **`caustica-0.5-mc26.3-stage3v5-firefly-opt-20261218-220935.jar`**（SHA-256 `f6841eec9d614a953c224a51b3868384254882d0d6fc3558b86eba9cc1f22e19`），待实机复核手持光源与夜间 Firefly 消除效果；验收通过后下一步推进 **Pass B2 流压缩（Stream Compaction）**。

- 2026-12-18 **2× 帧率路线图 Stage 3-v4（根治 `packRgb9e5` 负数转 `uint` UB 彩虹斑块 + `indResolvedBuf` 升格全精度 `float3`）已完成部署**：
  - **Stage 3-v3 实机数据与根因锁定**：`latest.log` 显示 Stage 3-v3 性能极佳（`primary = 1.75–1.83 ms`、`direct = 1.69–1.72 ms`、`indirect = 4.63–4.71 ms`、总 GPU **`14.5–14.8 ms` / `~68–70 FPS` 原生**），但室内/夜晚白墙出现红绿蓝紫青彩虹斑块。经 SPIR-V 反汇编锁定既有 [radiance_pack.slang](../shaders/world/radiance_pack.slang#L8) `uint(floor(log2(maxChannel))) + 16u` 在 `< 1.0` 时生成 `OpConvertFToU`（NVIDIA 硬件将负数钳位为 `0u`、指数死锁 `16` → `1/256` 量化 → 1-bit RGBCMY 斑块并在 EMA 中永久锁死，见 [BUGS.md](BUGS.md)）。
  - **Stage 3-v4 双重修复**：(1) 修复 [radiance_pack.slang](../shaders/world/radiance_pack.slang) 为 `uint(max(int(floor(log2(maxChannel))) + 16, 0))`（`OpConvertFToS`，全范围误差 `0.096%`，同时修复全引擎暗部 `throughput`/`prevSharcDirectBits`）；(2) 将 `indResolvedBuf` 升格为全精度 `float3`（`uint4`，8 MiB，`.w` 自带计数），彻底杜绝微光 EMA 量化粘滞并将双线性查表缓存读取减半（`8 → 4` 路）。
  - **校验与部署**：`spirv-val` **`53/53`**、JUnit **`321/321`**、Python 回归全通过；原子部署 **`caustica-0.5-mc26.3-stage3v4-rgb9e5fix-f32sharc-20261218-212252.jar`**（SHA-256 `5a5eb7371d1dc0ebaf99f06a9f43b5bab6b705835c0a3524509876861210402a`），待实机复测室内白墙、楼梯与夜晚室外建筑。

- 2026-12-17 **2× 帧率路线图 Stage 3-v3（切平面 4 点双线性纯间接 SHaRC 棋盘格 GI）已完成部署**：
  - **Stage 3-v2 实机复核与回退**：屏幕空间 1 像素填充消除了 `0.5m` 方格，但在低粗糙度路面将原始 1-spp 萤火虫克隆为 3–5 像素亮点簇击穿 DLSS-RR 剔除（出现全屏飞舞白点且稳定性下降），且 `stage=indirect` p50 退回 `7.073 ms`（见 [BUGS.md](BUGS.md)）。已完整移除 `world_gi_fill` 与 Pass B2 `surf1.zw` 写回。
  - **Stage 3-v3 落地**：回归零萤火虫克隆的纯间接 SHaRC 缓存，在 [sharc.slang](../shaders/world/sharc.slang) 实现 4 点切平面 $C^0$ 双线性插值（`sharcReadIndirectIrradBilinear`，5 级 LOD 边界跳变 `< 4.4e-5`、墙内/台阶外空体素权重归零防漏光），并将热身样本由 `8 → 24`、[sharc_resolve.comp.slang](../shaders/world/sharc_resolve.comp.slang) 衰减由 `0.95 → 0.985` 抹平低流量体素色差，同时拿回 `-2.1 ms` Pass B2 加速。
  - **校验与部署**：`spirv-val` **`53/53`**、JUnit **`321/321`**、Python 回归全通过；原子部署 **`caustica-0.5-mc26.3-stage3v3-bilinear-sharc-gi-20261217-233731.jar`**（SHA-256 `06c61c1bb66e994c695fa1ec870a75fbdcdc1eff3e4e23fbbce1e4f77a1772a8`），待实机复核室内楼梯、昼夜路面稳定度与 B1/B2 耗时。

- 2026-12-17 **2× 帧率路线图 Stage 3-v2（屏幕空间 1 像素双边棋盘格间接 GI，根治 `0.5m` 体素方格）已完成部署**：
  - **Stage 3-v1 实机数据（159 帧窗口）**：首次拆分 B1/B2 计时确认 **`stage=direct`（Pass B1）p50 = `1.538 ms`**；同室内机位棋盘格将 **`stage=indirect`（Pass B2）由 `8.04 → 5.95 ms`（`-2.09 ms / -26%`）**，室外/亮场总 GPU 最低打到 **`13.46 ms`（`74.3 FPS` 原生）**；但主命中直接查 `0.5m` 无抖动 SHaRC 产生明显 `0.5m` 方格与不均匀色块（见 [BUGS.md](BUGS.md)）。
  - **Stage 3-v2 修复**：弃用主命中 SHaRC 查询，改为零额外显存的**屏幕空间 1 像素双边重建**：Pass B1 增加 `ps < 0.5` 与 `±1 px` 同平面邻域护栏；Pass B2 将活跃漫反射像素的去反照率纯间接辐照度写入空闲槽 `primaryHitBuffer[pixelIndex].surf1.zw`；新增轻量计算着色器 [world_gi_fill.comp.slang](../shaders/world/world_gi_fill.comp.slang) 从 4 个相邻 `±1 px` 本帧刚追踪的正交邻居按点到平面距离与法线权重逐通道双边重建，彻底消灭 `0.5m` 方格与色块并保留 1 像素墙角/楼梯接触阴影。
  - **校验与部署**：`spirv-val` **`54/54`**、JUnit **`321/321`**、Python 回归全通过；原子部署 **`caustica-0.5-mc26.3-stage3v2-bilateral-cb-gi-20261217-230434.jar`**（SHA-256 `667cb6b726dcf81ed63d89dab344404ef703d9cf1faabbd9e6f5fe50e83bf68b`），待实机复核画质与 `stage=indirect` 耗时；画质通过后下一步可实施 **Pass B2 流压缩（Stream Compaction）** 进一步吃满半空 Warp。

- 2026-12-17 **2× 帧率路线图 Stage 3（棋盘格纯间接 SHaRC 漫反射 GI + Pass B1/B2 独立 GPU 计时）已完成构建部署**：
  - **纯间接 SHaRC 通道**：将 `SharcConfig` 扩展至 `96 B`（`spirv-dis` 核验 `ArrayStride 96`、偏移 `0..80` 零填充），新增 `indAccumBuf`（8 MiB）与 `indResolvedBuf`（2 MiB `rgb9e5`），在 [world.rgen.slang](../shaders/world/world.rgen.slang) 3 处沉积点切至 `sharcDepositSplit` 将 Bounce-0 直达光与 Bounce ≥ 1 纯间接光严格分离，避免棋盘格直达光双倍计数与体素阴影漏光；同步补全 [RtRadianceCache.java](../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtRadianceCache.java) `resolve()` 对 `COMPUTE_SHADER_BIT` 的屏障。
  - **Pass B1 棋盘格漫反射 GI 与实时开关**：[world_direct.comp.slang](../shaders/world/world_direct.comp.slang) 对漫反射分支中 `((x ^ y ^ frame) & 1) != 0` 且热体素（`count >= 8`）像素按 `throughput * diffAlb / (1 - ps) * cachedIndIrrad` 直接合入 `outImage` 并写 `PATH_DONE` 退出 Pass B2；高光/镜面/水/玻璃、冷体素及 `100%` 的 `sharcUpdatePath` 训练路径保持全追踪。在视频设置新增热开关 `间接漫反射棋盘格加速`（`lights.checkerboard-diffuse-gi`，默认开，可局内即时 A/B 对照）。
  - **B1/B2 独立 GPU 计时**：[RtGpuFrameTimings.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtGpuFrameTimings.java) 新增 `DIRECT_STAGE = 11`（`stage=direct`），[RtComposite.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java) 分别计时 Pass B1 与 Pass B2。
  - **校验与部署**：`spirv-val` **`53/53`**、JUnit **`321/321`**、Python 回归全通过；原子部署 **`caustica-0.5-mc26.3-stage3-checkerboard-gi-b1b2timing-20261217-223429.jar`**（SHA-256 `ebfe31f9dab989ab9b60bd4bf878c9b76d02b0549d99f1777166046a1dabc6a9`），待实机验收 `stage=direct` / `stage=indirect` 分项耗时与室内外画质。

- 2026-12-17 **2× 帧率路线图 Stage 1 & Stage 2 实机验收双双大胜（纯无损 Pass B `-32.3%`、整帧 `+25.9%` FPS）**：
  - **Stage 1 实机结果（`1485×818 → 2560×1411`）**：画面零异常，`Pass A (primary)` p50 **`3.41 → 2.231 ms`（`-34.6%`）**；DLSS-RR 预设实测 `F = 6.136 ms`、`Auto = 6.251 ms`、`D = 6.345 ms`、`E = 6.362 ms`，确认 `Auto/F` 最快。
  - **Stage 2 实机结果（`caustica-0.5-mc26.3-stage2-wavefront-direct-rq-debloat-20261217-213148.jar`，363 窗口）**：独立 `[8×8]` Compute + 内联 `RayQuery` Pass B1（`4,296–4,606` ops，零额外显存/描述符集）叠加 Pass B2 瘦身与 SER 收敛（`HitObj 3→1`）后，画面稳定，`Pass B (B1+B2)` p50 由 **`12.608 → 8.531 ms`（`-4.08 ms / -32.3%`）**、p90 由 **`16.863 → 11.001 ms`（`-5.86 ms / -34.8%`）**，`Pass A` 进一步降至 `2.032 ms`，整帧 GPU p50 降至 **`17.13 ms`（`58.4 FPS` 原生 / `~115 FPS` FG）**。同步在 [BUGS.md](BUGS.md) 记录偶发抽帧线索（`[Reflex pacing] maxSleepMs = 50.3–84.8 ms`）。

- 2026-12-16 **全管线 Nsight 硬件 CT 定位与 2× 帧率路线图 Stage 1 完成部署**：完整分析见 [2026-12-16 全管线 Nsight CT 报告](performance/2026-12-16-full-pipeline-nsight-ct.md)。
  - **P1-B 实机 Nsight CT 复核**：对比 `12-13` 基线，P1-B 将室内 Pass B 由 `29.31` 降至 `18.54 ms`（`-36.7%`）、室外由 `20.95` 降至 `13.72 ms`（`-34.5%`），`VRAM Demoted = 0 MiB`。全管线 CT 锁定四大瓶颈：Pass B `2.11 MB` 单体 Mega-Kernel 导致 **`No Instructions = 13.0–15.1%`**（近半数活跃 Warp 等取指）+ `Register Limited = 44%` + `Coherence = 49%`；Pass A 每像素 `4` 条体积光柱阴影射线（`10.4%`）与 `16` 步 POM 自阴影（`8.85%`）；室外 `world.rmiss` `16×8` 大气积分（`5.85%`）；DLSS 4.5 RR 固定 `6.14 ms`（`29.1%` 整帧）。同步证实 Nsight 帧率更低源于强制锁基频 `1920 MHz`（`1.305×`）与 `70–81 MB/帧` PCIe TX 采样开销。
  - **Stage 1 快赢四件套已构建部署**：(1A) [air_volume.slang](../shaders/world/air_volume.slang) 体积光柱 `4 → 1` 重要性采样无偏阴影射线 + 室内 `0` 射线早退；(1B) [world.rchit.slang](../shaders/world/world.rchit.slang) 次级漫反射/粗糙反弹跳过 POM + `parallaxSelfShadow` 自适应 `4–8` 步；(1C) [sky_atmosphere.slang](../shaders/world/sky_atmosphere.slang) / [sky_lut.comp.slang](../shaders/world/sky_lut.comp.slang) / [RtSkyLut.java](../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtSkyLut.java) `256×96` 每帧预计算 Sky-View LUT 替代 `world.rmiss` `16×8` 大气积分；(1D) [RtVideoOptions.java](../src/main/java/dev/comfyfluffy/caustica/client/RtVideoOptions.java) 暴露 DLSS-RR 模型预设（`Auto / D / E / F`）并修复 [ngx_shim.cpp](../native/ngx_shim/ngx_shim.cpp) 切回 Auto 时共享参数块粘滞 Bug。
  - **校验与部署**：重编 `ngxshim.dll`，`spirv-val` **`51/51`**、JUnit **`321/321`**、`test_air_density.py`、`test_parallax.py`（`35/35`）、`test_light_presample.py` 与 Sky LUT 数值误差验证（`0.25–0.84%`）全通过；已原子部署 **`caustica-0.5-mc26.3-stage1-air1-pom-skylut-rrpreset-20261216-233145.jar`**（SHA-256 `0ce5dd019f9b19abb47e376a0dee97883e632a276f7f81381e323b3a3ca524b3`）。实机验收并测完 Preset D/E/F 差异后进入 **Stage 2（拆解 2.11 MB Pass B Mega-Kernel）**。

- 2026-12-14 **室内性能瓶颈与低照度稳定性专项（P0-1 / P0-2 / P1-A / P1-B 完成）**：完整数据与报告见 [2026-12-14 室内性能与低照度稳定性研究报告](performance/2026-12-14-indoor-perf-and-lowlight-stability.md)。
  - **前期稳定化（12-13）**：完成 DLSS 4.5 RR（`310.9.16.0`）+ DLSS FG（`310.7.0.0`）混合打包与 FG 恢复；引入 NEE↔BSDF Veach MIS、`1/d⁴` LightGrid（本区占比 `56.3%`）、关闭相关 `presample-pool` 根治发光方块闪烁；视频设置新增 NVIDIA Reflex；回退屏幕空间 ReSTIR DI、首弹双 RIS 与边缘动态多 SPP 三项负收益实验。
  - **P0-1 / P0-2 实证定位（12-14）**：修复 `SharcConfig` `std430` 8 B 对齐越界崩溃（`0x49300000000`）后，完成封闭暗室与微光窗室 11 组性能消融 + 静止/运动 HDR & Guide 抓拍：证实无灯室内 Pass B（`40.91–43.12 ms`）中 **`90.5%` 耗在全遮挡 RIS（`24.3–25.7 ms`）+ 太阳（`12.7–14.1 ms`）阴影射线**，且旧 SHaRC `rough >= 0.35` 拒绝了室内 `90–96%` LabPBR 光滑墙面；同时证实运动彩色暗纹源于 `pre_rr` `99.5%` 纯黑 + `0.5%` 高饱和孤点经 DLSS-RR 大半径插值所致。
  - **P1-A 实机验收通过**：部署 `caustica-0.5-mc26.3-p1a-sharc-smooth-stoch-20261214-222556.jar`（`32768×` 随机舍入 + 光滑非金属漫反射 SHaRC 全覆盖 + `12.5%` 全反弹训练链），实机确认运动彩色暗纹与染色玻璃边缘亮纹消除，室外 Pass B `8.03–9.15 ms`、室内 Pass B 从 `40.9–43.1 ms` 降至 **`17.5–17.9 ms`（2.3× 提速）**。
  - **P1-B 已部署待实机验收**：实现基于 SHaRC 体素可见率的无偏阴影轮盘赌（裁剪高置信全遮挡体素的太阳与 RIS 阴影射线 + 1 帧快攻唤醒），并同步合入日夜切换清空缓存、低流量年龄衰减与 `0.88` 反射率上限；通过 `50/50` SPIR-V、`321/321` JUnit 与 `SharcConfig` 80 B 偏移核对，原子部署 `caustica-0.5-mc26.3-p1b-sharc-visrr-20261214-230025.jar`（SHA-256 `21b175d9d932835bf172370567f365489094faa197b38c54b5c774c9973df350`），待实机复测室内耗时与夜晚亮度。

- 2026-12-12 DH 第三阶段 **G1-B（保守多区间背面剔除）实机三组对照与 Nsight 验证通过（优先保留，默认 `g1bMode=multi`）**：审计 `terrain/blaze/vert.vsh` 与 `LodQuadBuilder.putQuad` 确认 DH 法向微偏移恒为 `0`（四顶点严格共面），并确认 RenderPearl `VulkanFeatureSets.MULTI_DRAW_FEATURESET` / `VulkanRenderPass.multiDrawIndexed` 暴露硬件 `VK_EXT_multi_draw`。实现 [DhRenderPassWrapperAccessor.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/mixin/DhRenderPassWrapperAccessor.java)、[DhLodOpaqueBounds.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhLodOpaqueBounds.java) 与 [DhSurfaceTerrainMixin.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/mixin/DhSurfaceTerrainMixin.java)（`-Dcaustica.dh.g1bMode=multi|trim1|multi_split|off`），通过 `gradle cleanTest test build --no-daemon`（JUnit **`321/321`**，`69` 类）、`spirv-val` **`49/49`**、[test_dh_column_reflection.py](../scripts/test_dh_column_reflection.py) `30/30` 与 Py/Slang `34/43`（`1` 未测、`8` 既有失败同 `4adafaa`），部署 **`caustica-0.5-mc26.3-dh-g1b-cull-20261212-131158.jar`**（SHA-256 `b508c91b7af5957acb0d4bef04471d4d87ff2f9e9d5d4b0727a1ba9d89183576`）。同机位 `2560x1411`（`GPC ~1918 MHz / VRAM ~8163 MHz`）实测：`multi`（`multiCmds=197`）稳定削减 **`-34.05%` 索引**（`30.88M -> 20.37M`）与 **`-34.72%` 图元**（`10.49M -> 6.85M`），`zrop_in_px`/`ps_warps` 差异 `<0.015%`（零漏绘），将未受显存降级污染的 **`DH.OPAQUE` 从基线 `6.306 ms` / `trim` `5.578 ms`（稳态中位 `6.035 ms`）降至 `4.367 ms`（稳态中位 `4.809 ms`），净降 `-1.23 ~ -1.94 ms`（`-20% ~ -31%`）**；同步证实单进程下 WDDM 预算 `6.68–6.92 GiB` 内被游戏自身 `6.39–6.67 GiB` 占满仍会随机将 `64–896 MiB` 逐出到系统内存（`off` 逐出 DH 致 `17.16 ms`，`multi` 逐出 DLSS RR 致 `54–68 ms`），建议下一步优先执行 **DH-M1 显存驻留分析**，详见 [2026-12-12 DH-G1-B 报告](performance/2026-12-12-dh-g1b-backface-cull.md)。

- 2026-12-12 DH 第三阶段 **G1-A 实机与离线完整完成（未改绘制调用）**：基于 `4adafaa` 审计 DH 3.3.2（`BlazeDhTerrainRenderer` / `LodQuadBuilder` / `AbstractDhRenderApiDefinition`）与 RenderPearl Vulkan 契约，在 [DhLodOpaqueBounds.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhLodOpaqueBounds.java)、[DhLodMeshCaptureMixin.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/mixin/DhLodMeshCaptureMixin.java) 与 [DhSurfaceTerrainMixin.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/mixin/DhSurfaceTerrainMixin.java) 实现上传期区间校验及渲染线程 `O(segments)` 统计（默认静默，`-Dcaustica.dh.g1aStats=true` 每 5s 输出 `[DH G1-A]`）。离线重放 5 大生态/多高度 `3,915` 个真实 VBO 与实机抓帧 [dh-g1a-stats-20261212-122508.ngfx-gputrace](file:///E:/NVIDIA%20Nsight%20Graphics/documents/dh-g1a-stats-20261212-122508.ngfx-gputrace)（`OSHACRA` `cam=(-27735.5,66.6,36505.6)`/`104.9`）全部记录 `unsafe = 0`、`evalCpuUs = 31–39 us`；实机西北地面视角因 `E(5)` 与 `U(1)` 正向，`trim1` 仅省 **`6.69%`**，而 **`multiCull`（`avgRuns = 2.31`、`max 3`）稳定裁掉 `34.13%`（高点 `44.07%`）**；同帧对比 `12-07 DH_P0P1`（`27.655 -> 42.946 ms`）证实本次抓帧 `DH.OPAQUE`（`6.306 -> 20.759 ms`）受重度 `VRAM demoted` 主导（`pcie__read 1.88 -> 228.13 MiB/帧`、`121.4×`，PS Warp 延迟 `+55.7%`），已同步记录于 [2026-12-12 DH-G1-A 研究报告 §6](performance/2026-12-12-dh-g1a-geometry-study.md#6-实机-dh-g0-基线与-dh-g1-a-验证2026-12-12)。已完成 `gradle cleanTest test build --no-daemon`（JUnit **`317/317`**，`68` 类、`0` 失败/错误/跳过）、`spirv-val` **`49/49`**、Py/Slang `34/43`（`1` 跳过、已知既有失败 `8` 项同前），并原子部署 **`caustica-0.5-mc26.3-dh-g1a-stats-20261212-122508.jar`**（SHA-256 `9d7118c53b1fb9d5cb6babe047301de149c011433dbed930db003b9beef049bb`）及 [LatestLaunch_DH_G1A.bat](file:///E:/Minecraft/PCL/LatestLaunch_DH_G1A.bat)。

- 2026-12-12 终选收敛定稿（**仅保留无损 P0+P1、移除 P2/P3 实验改动**）：根据实机 4 组 A/B 对比决定移除 **P2**（`CAUSTICA_SPECIALIZE_PRIMARY_HIT` / `_ph` 着色器变体与 `distantFastLighting`）及 **P3**（`distantFastMaterial`）及其配置/视频选项/中英文词条，完整保留无损 **P0+P1**（`DhLodBuffers` `hasTransparentDraws` 跳过无透明帧 `OPAQUE_SNAPSHOT` + 懒分配备份 + 深度写屏障、`DhSurfaceShade.allContainersTrusted` + 2-MRT `adaptRtOnly` + `DhSsaoTimingMixin` + `RtDistantTerrainPipeline` 跳过与延迟释放）与 `9589f72` `resolveShaders()` 防递归及回退锁修复。已重编 MSVC/CMake Release `ngxshim.dll` 并执行 `gradle compileShaders cleanTest test build --no-daemon`（JUnit **`314/314`**，`67` 个测试类、`0` 失败/错误/跳过）、`spirv-val --target-env vulkan1.2`（**`49/49`**、`0` `_ph`）、[test_dh_column_reflection.py](../scripts/test_dh_column_reflection.py)（`30/30`、`0` 失败）及 **33** 项独立 Python/Slang 回归（已知既有/夹具失败 8 项：`test_dh_capture_retry.py` 独立 `javac` 清单缺 `LodShadowVolume.java`、`test_lod_rt_shader.py` L71 及调用方 `test_dh_interface_plane.py`/`test_dh_lod_ownership.py`、`test_first_person_material_scope.py`、`test_first_person_routing.py`、`test_rr_guide_math.py`、`test_ui_overlay_resize.py`；`test_dh_late_surface.py` 需外部抓帧 JSON 未运行）。同步清理测试配置 `E:\Minecraft\.minecraft\versions\26.3-Fabric 0.19.5\config\caustica.toml` 中已废弃的 `distant-fast-material` 与 `distant-fast-lighting` 条目，并原子部署 **`caustica-0.5-mc26.3-dh-p0p1-lossless-20261212-114641.jar`**（SHA-256 `3929252b7a0db00b9948033ffb8be57300966e6d2dd267ac09f756a3a8f4b059`，含 `49` 个 SPV 与 `3` 个 Windows 原生库），禁用前版 `caustica-0.5+mc26.3.p31-fg-rr-sizefix.jar`。

- 2026-12-07 实机 4 组 A/B（`Ctrl` / `P0+P1` / `Full_Off` / `Full_On`）+ 4 份 Nsight GPU Trace（`DH_ctrl` / `DH_P0P1` / `DH_Full_关设置` / `DH_Full_开启设置`，锁频 `1919 MHz / 8163 MHz`）验证通过且画面正常，结果见 [2026-12-06 参考 ITRP 的 DH 渲染架构优化报告 §8](performance/2026-12-06-itrp-dh-arch-opt.md#8-实机-4-组对照测试与-nsight-gpu-trace-硬件拆解2026-12-07)：
  - **P0+P1（默认无损）**：Nsight 整帧 **`30.663 -> 27.655 ms`**（`-3.008 ms`），稳态中位 **`30.210 -> 27.151 ms`**（`-3.059 ms` / `-10.1%`）；`DH.OPAQUE` `-1.57 ~ -1.98 ms`、`DH SSAO`（`-0.908 ms`）与 `distant_terrain.comp`（`-0.356 ms`）全消除，`pcie__read` 由 `15.24` 降至 `1.88–2.31 MB`（`-85%~-88%`）。
  - **P2 `_ph` 特化与可选开关拆解**：Pass B `_ph` 仅缩减 `-0.14 ~ -0.16 ms`（处于 `0.2 ms` 边缘）；`distantFastLighting` 几乎无收益（Pass B `9.287 -> 9.260 ms` / 稳态 `9.493 -> 9.494 ms`，受同 Warp 近景阴影掩盖）；**P3 `distantFastMaterial`** 稳定再降 `DH.OPAQUE` **`-0.84 ~ -1.11 ms`**（整帧 `27.188 ms` / 稳态 `26.137 ms`，累计 **`-3.48 ~ -4.07 ms`**），保留为默认关闭可选性能模式，后续可淘汰 `distantFastLighting`。

- 2026-12-07 修复 ITRP 架构测试包开启 `DISTANT_RAY_TRACING` 时 `DhSurfaceCapture.resolveShaders()` 无限递归（`StackOverflowError`）致全光追回退原版与加载距离内前景区块短暂缺块的问题（见 [BUGS.md](BUGS.md)），并补充 `DistantHorizonsCompat` `Error` 释放 `ownsRenderFrame`、`VanillaRenderController` 复位同步及 [DhSurfaceShadersTest.java](../src/test/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceShadersTest.java) 16 组合防递归单测。`gradle cleanTest test build --no-daemon` 通过（JUnit **`316/316`**，`67` 个测试类、`0` 失败/错误/跳过），`test_dh_column_reflection.py`（`30/30`）与 17 项无参 Python/Slang 回归通过（已知历史测试限制：`test_dh_capture_retry.py` 独立 `javac` 清单缺 `LodShadowVolume.java`、`test_lod_rt_shader.py` L71 及其调用方尾字段过时）。当前已将 `caustica-0.5-mc26.3-dh-itrp-opt-test-20261207-214736.jar`（SHA-256 `0363afa5b9838c82805341a3c574b9d9d4ebad44f8089d48f49a810f08915da3`）部署至 `E:\Minecraft\.minecraft\versions\26.3-Fabric 0.19.5\mods`，待实机重测 `Ctrl / P0+P1 / Full` 三脚本及可选模式。

- 2026-12-06 参考 ITRP 的 DH 渲染架构优化（**P0 显存与快照生命周期 / P1 Dedicated RT 2-MRT + SSAO & Composite 消除 / P2 Pass B `Primary Hit` 编译期特化与可选轻量化光照 / P3 可选 `DH 快速程序化材质`**）已完成开发与全量离线验证，详见 [2026-12-06 参考 ITRP 的 DH 渲染架构优化报告](performance/2026-12-06-itrp-dh-arch-opt.md)。完成 DH 全链路显存清单（Local Heap `7,956 MiB` / WDDM 预算 `6,364.8 MiB`：LabPBR `1,280 MiB`、DH VBO `1,173.7 MiB`、Caustica `RtContext` `1,990.8 MiB` 等）与消费方审计：默认无损启用 **Dedicated RT Capture**（复用 `dhColorTexture` 为未混合 `causticaSurfaceAlbedo`，去 `uLightMap` `-36` VS ops 与 `fragColor` `-69` FS ops；无透明绘制跳过 `OPAQUE_SNAPSHOT` `-0.15 ms`；懒分配备份释放 `13.78–55.12 MiB`；`completeMetadata && nearCoverageReady` 跳过 `DH SSAO` `-0.87 ms`/`-27.56 MiB` 及 `distant_terrain.comp` `-0.43 ms`/`-27.56 MiB`）及 **`CAUSTICA_SPECIALIZE_PRIMARY_HIT`**（`spirv-opt -O` 验证 `world_ph_ser` `-10,356` ops/`-16.9%`、`-411 OpPhi`、`-250.6 KB`）；另增两项独立默认关闭实验开关 `distantFastLighting` 与 `distantFastMaterial`（`rt_fast.frag` `460 -> 281` ops，`0` 图集采样）。RTX 4060 96 组（`393,216` 像素）离屏对比 `max_albedo_diff = 0` / `max_meta_diff = 0`、`315/315` JUnit、`65/65` SPIR-V、`30/30` 列反射及 18 项回归通过（已知既有测试局限同前：`test_lod_rt_shader.py:71` 及调用方）。已部署 `caustica-0.5-mc26.3-dh-itrp-opt-test-20261206-173223.jar`（提交 `59eda30`，SHA-256 `1dedbc279740dc6c5dac4b45566a778f0c3caf71d0948dd6cc54fca933ca2b28`），待实机在无 `VRAM demoted` 条件下完成 Nsight 分阶段 A/B 抓帧。

- 2026-12-06 DH 远景光追第二阶段 **P0（DH MRT Fragment 公共计算合并）** 与 **P1（`VRAM demoted` / `DH.OPAQUE` 硬件拆解）** 已完成实测，详见 [2026-12-06 DH MRT 优化记录](performance/2026-12-06-dh-mrt-opt.md)。[DhSurfaceShaders.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceShaders.java#L45-L120) 合并公共计算后，`spirv-opt -O` ops `471 -> 328`、RTX 96 组离屏 `max_diff = 0`、`309/309` JUnit 与 18 项回归通过，当前部署 `caustica-0.5-mc26.3-dh-mrt-shared-test-20261206-162304.jar`（SHA-256 `ce93865c14127a3374edc79e507e68bfcc6f8edb1fb988b90447f6b44d450b1d`）。5 份 Nsight 复测证实 `DH_frag` 样本降 **`-19.5%`**（`354k -> 285k`），但因本轮触发 **`VRAM demoted`**（`pcie__read` `6.6 -> 23.4 MB`、`DH1B2_1` `18ms` 异常帧高达 `181.9 MB`），`DH_vert` 升 `+38%` 掩盖了总耗时；建议清理显存占用并在无 `VRAM demoted` 下快速复核 `P0`，或推进 **P2（Pass B Primary Hit 特化）**。

- 2026-12-06 DH 远景光追性能线（`Caustica-dh-rt-perf` / `codex/mc26.3-dh-perf-opt`）：已完成 **DH-0** 同包 A/B/C/D 基准分析（见 [2026-12-06 DH-0 基准报告](performance/2026-12-06-dh0-benchmark.md)）、**DH-1B** 与 **DH-1B-v2** 实机复测（见 [2026-12-06 DH-1 优化记录](performance/2026-12-06-dh1-opt.md)）。`DH-1B-v2` 已部署 `caustica-0.5-mc26.3-dh1b2-metadepth-test-20261206-154158.jar`（SHA-256 `be81a6cc2c53b0d41dafca7ef901c496da3da80d136ec05595aa1a1fdccf6b54`）；同机位 `DH1B2_2/3`（`29.730 / 28.643 ms`）证实串行 `:63` 停顿已消解、`Pass B` `8.136 / 8.106 ms`，但 `Pass A`（`2.111–2.113 ms` vs 基线 `2.060 ms`）仍受 `3×3` `metadata + depth` 并发 `Long Scoreboard` 主导，属“收益不显著”已结束 `DH-1B` 微调，下一步转向 **`DH-1C` 远景查询早退隔离** 与 **`DH-1A`（`[unroll]`→`[loop]`）**。

- 2026-12-06 Pass B / RIS / SER 性能线（`codex/mc26.3-perf-opt`）已完成 `11-30` 至 `12-06` 共 14 份 Nsight GPU Trace 对比归档与 `P0-F` / `P1-F` 精度/消融收尾，详见 [2026-12-06 Pass B / RIS / SER 性能演进记录](performance/2026-12-06-passb-ris-ser-optimization.md)。已回退带量化负偏且未降耗的 `P1-F` RIS 位压缩与背面预剔除，保留 `P0-F` 压缩、`packHalf2x16`、`water_volume` 外提与 `cloud_volume` 截断，并修正 `risOn` 作用域（`world_near_ser` 降至 `11,729` 非调试 ops、`270 B` 峰值活跃态）。当前 `E:\Minecraft\.minecraft\versions\26.3-Fabric 0.19.5\mods` 启用基线包为 `caustica-0.5-mc26.3-passb-baseline-20261206-114005.jar`（SHA-256 `ba9d538288adb62f7aa6d4231a53608c3fb8d213596d274a54bae10afcef492c`；JUnit `309/309`、`run_13_regressions` `13/13`、Cutout `16/16` 通过，仅已知 `scripts/test_lod_rt_shader.py` L71 因既往 `WorldPush` 追加光池字段断言未更新而失败）。现已提交稳定性能优化基线并从此新建独立 DH 远景光追优化工作树（`Caustica-dh-rt-perf` / `codex/mc26.3-dh-perf-opt`），进入 **DH-0（A/B/C/D 基准测试）**。

- 2026-11-30 TIR 开启时只对齐直视玻璃首段 Guide 与 Pass B。现用 O3 包 `231508` 已包含该修正，独立重编的四个 PSR 主 Shader 与启用包的可执行反汇编一致。性能对照的普通 Shader 和全部间接 Shader 逐字节一致。后续性能测试使用 NVIDIA Nsight Graphics GPU Trace。

- 2026-11-29 性能线（`codex/mc26.3-perf-opt`）：已完成第 5 轮 Pass A/B 优化（基于 `190838` Trace `30.279 ms` / Pass A `5.454 ms` / `world_primary` `231,820` 样本分析：`fogPuffIntegral` 24 份展开致 `%main` `1,700` 个局部变量、`LG Throttle` 占 Pass A `13.9%`，且 `4^3` 在开阔天空多走 2 倍砖块）：`air_noise.slang` 将 `fogPuffSide` 收敛至 1 个循环调用点；`air_field.slang` 与 `air_volume.slang` 将前后越界、`8^3→4^3` 双层遍历与断点合并为单 `airMaskedSpan` + 单 `airMixedSpan` 调用点，并剪枝 `< 1e-4` 无效体积光射线；`RtFogExposureField.java` 增加 `8x8x8` 宏砖块（`384` `uint`s）前置跳过。`world_near_primary.rgen.spv` 含符号体积由 `2,716,720 B` 降至 `1,559,928 B`、`world_near_volume_ser.rgen.spv` 由 `2,774,528 B` 降至 `1,617,720 B`，JAR 由 `47.4 MB` 降至 `38.5 MB`；8 项 Python/Slang 回归（565 条断点射线偏差 `0.00000000`、reads `7666 vs 27254`）含 `--two-point`、`302/302` JUnit（66 组）与 `46/46` SPIR-V 校验通过；已部署测试包 `caustica-0.5-mc26.3-passa-debloat-macro8-test-20261129-210739.jar`（SHA-256 `c69149a406a53416343be6b2f1f46aa2e1ecd6b8fc241239a21e74214cabab5c`），实机 Nsight GPU Trace 待测。

- 2026-11-29 性能线第 4 轮记录：已完成第 4 轮 Pass A 优化（基于 `182946` Trace `29.671 ms` / Pass A `6.426 ms` vs `0.5` 基线 `25.431 ms` / `2.430 ms` 对比定位）：`RtEntities.java` / `trace.slang` 将 `Kind.RAIN` 隔离至独立 `RAIN_MASK = 0x20`（`CULL_RAIN`）并将 `traceRainLayer` 切至 `CULL_RAIN` + `MISS_GUIDE`；`RtFogExposureField.java` / `air_field.slang` 将暴露场砖块由 `8x8x8` 细分为 `4x4x4`（`BRICK = 4`）。测试包 `caustica-0.5-mc26.3-passa-rain-brick4-test-20261129-190838.jar`（SHA-256 `3dadd2942aeed07c46d9cf92ae55abf506e72c56e9559920636a64338bc1385e`）实测 Trace `frame_ms` `30.279 ms`，Pass A 由 `6.426 ms` 降至 `5.454 ms`（`air_field` `106,208 -> 61,641`），同期 Pass B `14.038 -> 15.560 ms`。

- 2026-11-29 性能线第 3 轮记录：已完成第 3 轮 Pass A 深度优化（基于 `174813` Trace `30.748 ms` / Pass A `7.039 ms` 热点继续下探）：`air_field.slang` 混合砖块内改增量 Amanatides-Woo `tMax`/`tDelta1` 步进、动态 `float4` 断点索引全标量化（`nextBpDist`）、`spanExposure == 0.0` 跳过与 8 角点移出高斯循环；`air_volume.slang` 与 `world_primary.rgen.slang` 清理动态索引并缩减跨 `TraceRay` 存活寄存器。`world_near_primary.rgen.spv` 降至 `2,716,736 B`、`world_near_ser.rgen.spv` 降至 `2,690,660 B`；8 项 Python/Slang 回归、`302/302` JUnit（66 组）与 `46/46` SPIR-V 通过；已部署测试包 `caustica-0.5-mc26.3-passa-dda-opt-test-20261129-182946.jar`（SHA-256 `d1e5c550dd55128ce9a4322e4327a05319fff5307b68aae51eef7dfffcb0adb5`），实测 Trace `frame_ms` `29.671 ms`，Pass A `6.426 ms`。

- 2026-11-29 性能线第 2 轮记录：完成 `air_field.slang` / `air_volume.slang` 单次稀疏砖块遍历多断点合并与单一调用点收敛：单次遍历产出体积光 4 断点及全射线光学深度（`!fogEnabled` 时仅遍历至 `<= 96 m`）；565 条射线断点透过率与独立调用最大偏差 `0.00000000`，场读取次数 `30603 -> 8711`，`world_near_primary.rgen.spv` `2,833,800 B`、`world_near_ser.rgen.spv` `2,807,548 B`；测试包 `caustica-0.5-mc26.3-singlepass-air-test-20261129-174813.jar`（SHA-256 `697e4b673e85ef7bfa217f362a8a3fc8a2dddc1c192d1fa0bbfb53bc197580f2`）实测 Trace `frame_ms` `30.748 ms`，Pass A `7.039 ms`。

- 2026-11-29 性能线上轮记录：移除 `RtDeviceBringup` 中 `-Dcaustica.rt.disableSer` 隐藏开关；完成 `lighting_probe`（`CAUSTICA_LIGHTING_PROBE`，默认关闭）与 `PSR`（`CAUSTICA_PSR`，默认关闭、运行时开启或调试视图 8/9/10 按需切 `_psr` 变体）编译期剥离。`world_near_ser.rgen.spv` 体积由 7,259,692 B 降至 3,555,336 B；302/302 JUnit、46/46 SPIR-V 与 8 项 Python/Slang 回归全部通过，已部署测试包 `caustica-0.5-mc26.3-ser-psr-probe-strip-test-20261129-164824.jar`（SHA-256 `9a565d869e2060b63c2be0d6386939802e02d11f27efb0dbd6e1886c480535e7`）。

- 2026-11-28 e-6-control 实测恢复 29–30 FPS，保留回退版。另有染色玻璃视角触发左下矩形乱码报告，重进后未复现；安装哈希一致，暂列偶发问题，等待复现证据。本轮仅记录。

- 2026-11-28 P2.1e-6-control：撤回无收益高光分离，运行时恢复 e-5，仅保留通俗悬浮说明；520/522 条目一致、Java 与 CPU 回归通过，已部署，SHA-256 98403ae42336f6acb68e1ed10f86f56df132a8304c46d9278f0df40b490158f3。用户补充此前 30 FPS 开关也不影响帧率；同条件跨版本性能待测，暂不新增算法。

- 2026-11-28 P2.1e-6 实测：高光分离无画质收益，FPS 30→25，关闭亦未恢复；安装哈希一致，4 primary SPV 各增 544 字节，Native 不变。日志显示本次 RR 档位/分辨率曾变化，需同档同场景跨 JAR 重启 A/B 才能归因；若确认回退恢复 e-5 渲染并保留易懂悬浮说明。后续转向 TIR 虚拟几何/有限面验证，本轮仅记录。

- 2026-11-28 P2.1e-6：新增默认关闭的 TIR 高光 Guide 分离，仅改变 TIR 成功像素的高光反照率/MV 所有权；普通 Guide 与辐射不变。中英文各 16 项悬浮说明改写及新选项说明。256 Java、160 PSR、22 数学、16 覆盖率、808 Guide CPU、4 SPIR-V、Java 编译通过；19 条目替换、503 一致，已部署，SHA-256 af0c2dab07a79c457b0efdda0638bac2588d39481b5d84a94a0d9af64c3f3943。画质待实测。

- 2026-11-28 A/B/C：关闭 TIR 或直视玻璃 Guide 后滞后消失，DLAA 仍有滞后（日志确认原生分辨率）。TIR bit512 依赖直视 bit64+平滑 bit128，主要嫌疑缩小至 TIR Guide；优先 P2.1e-6 独立高光所有权对照，再检验虚拟几何/实际光路。亮边变化未报告，本轮仅记录。

- 2026-11-28 P2.1e-5 实测：每帧重置仍有折射滞后，亮边扩大、波动增强；日志确认重置及局部遮罩实际提交成功（0x1），安装哈希一致，不证明模型内部响应。保持两项默认关闭，优先独立 TIR/直视 Guide 与 DLAA 对照，P2.1e-6 诊断 MV、虚拟深度及辐射路径匹配。本轮仅记录。

- 2026-11-28 P2.1e-5：RR 每帧历史重置诊断默认关闭，成功 Evaluate 状态变化日志核验实际遮罩提交；不改分辨率、Guide、Shader 或 Native。256 Java 状态组合及全部既有 CPU 回归、Java 编译通过；13 条目替换、509 一致，已部署并校验 SHA-256 5c7171717381ae78aff15d49838d5151c14e09afcb80b8246d4b149abced1347。实机 A/B 待测。

- 2026-11-28 RR 关闭对照：正常画面折射滞后消失，微亮边疑似消失（噪点影响判断）；PSR 调试全黑为 RR 兼容门控预期。优先 P2.1e-5 同分辨率 RR 历史重置诊断、光学 Guide 独立对照及 MV/深度连续性检查，未确定具体根因。本轮仅记录。

- 2026-11-28 P2.1e-4 实测：白色遮罩覆盖原橙色窄边，折射滞后与微亮边未改善；安装 JAR/解包 DLL 哈希一致，NGX 初始化与 RR Feature 创建成功，无相关 Evaluate 失败记录，但正常画面遮罩提交及模型响应未证实。保留默认关闭，优先 RR 开关同场景对照及 Guide 连续性诊断。

- 2026-11-28 P2.1e-4：RR 局部遮挡遮罩已接入，仅标记前帧 TIR 拓扑失配（28），R8_UNORM set 0 binding 11；独立默认关闭开关和黑白视图。160 PSR、22 数学、16 覆盖率、808 Guide CPU、4 primary SPIR-V 与 Java 编译通过。MSVC/CMake 安装完成，Native x64 Release 构建及加载通过，18 原导出保留、新能力导出返回 1，依赖一致。已部署，25 条目替换、497 一致，旧 P2.1e-3 禁用，安装 SHA-256 c304159ad4edafb4ecd43d6f775d4982e01bb4e966a66e1449568a27a2ae46f4。NGX 实际 Evaluate、画质及 FPS 待实机验证。

- 2026-11-28 P2.1e-3 实测：物理首界面回退未减轻折射滞后，微亮边仍在；截图橙色窄带精确匹配 PSR_TIR_PREVIOUS_PATH（13776 像素），确认前帧光路校验失败，非历史遮挡的直接证据。回退保留默认关闭；下一步优先验证并接入 NGX 局部遮挡变化遮罩，安装哈希一致。本轮仅记录。

- 2026-11-28 P2.1e-3：细分 TIR 当前/前帧光路与求解、裁剪失败，新增默认关闭的前帧失配物理首界面 Guide 回退；成功路径与辐射不变，不增射线。PSR 分类/覆盖视图绕过 SDR AgX 曝光。SDK 有局部遮挡遮罩但当前 Native 未接入、本机未发现 MSVC，暂缓 ABI 修改；非真正历史重置。126 PSR、22 数学、16 覆盖率、808 Guide CPU 回归、5 SPIR-V、Java 编译通过，已部署并核实 SHA-256 4e929f0c7e90b61d155b845ecbaf5cbd67a44c193a2e3ac45ab8fc2419cddbd0，旧 P2.1e-2 禁用。实机待测，详见实验记录。

- 2026-11-28 P2.1e-2 截图反馈：像素 RGB 与 AgX 反算确认折射滞后窄边主要为投影回退，宽蓝带是 TIR 成功，顶部玫紫是 TIR 展开出口非平行。未见大面积 wedge 成功色；实测收益未确定。优先细分 TIR/投影失败、边缘历史失配处理，保留成功路径。本轮仅记录，安装哈希一致。

- 2026-11-28 P2.1e-2：新增默认关闭非平行玻璃折射重投影，静态平滑双界面逆求前帧同一终点入射方向；天空反向 Snell，最多三条当前场景验证射线，失败回退。深度近似，高光 Guide 与辐射不变；不支持多层、动态终点或 TIR。117 PSR、22 数学、16 覆盖率、808 Guide CPU 回归、4 primary SPIR-V 与 Java 编译通过；已部署，旧 P2.1e-1 禁用，安装 SHA-256 60917c42081b96bb2946950390b0b87c99e719e6e516cb6e917020a49144e9b7。实机待测，实验见 docs/research/PSR_EXPERIMENTS.md。

- 2026-11-28 P2.1e-1 反馈：玻璃微弱边缘亮边仍在，移动时侧面折射内容有滞后感。旧回退重用当前命中距离，前帧入射方向未逆求；诊断模式禁用 RR 且显示分类色，不能证明原因。优先 P2.1e-2 非平行折射的两帧逆解与光路校验。安装哈希一致，本轮仅记录。

- 2026-11-28 P2.1e-1：新增默认关闭的玻璃全内反射 Guide（需直视玻璃修正及平滑光学法线）。单次 TIR 展开后平行出口，校验两帧无限平面光路，支持非 delta 实体/天空，最多额外两条探测射线，恢复原 Payload，不改辐射。103 PSR、22 数学、16 覆盖率、808 Guide CPU 回归、4 primary SPIR-V 和 Java 编译通过；定向打包 19 条目替换、503 一致，已部署并校验 SHA-256 73bec65a202bcb81b1cedef80f15624fcd074274003f4a9e4d08b2e18fb30f12，旧 P2.1d 禁用。实机待测，复杂光路仍回退，见 docs/research/PSR_EXPERIMENTS.md。

- 2026-11-28 P2.1d 实测：玻璃后镜面反射实体与天空清晰；透过玻璃看另一玻璃边缘仍有亮纹与波动。安装哈希一致，保留 P2.1d。下一步 P2.1e 非平行界面/TIR，先诊断与内部确定性反射续接；第二层玻璃和混合光路仍待解决。本次仅记录。

- 2026-11-28 P2.1d：新增默认关闭的玻璃后镜面 PSR（需镜面/直视玻璃修正），Pass A 平行板透射后探测确定性镜面链，先展开虚像再求两帧折射表观位置；天空无穷远，完整六项 Guide 一起替换，恢复原 Payload，不改辐射队列。受反弹/镜面上限及主导透射限制，额外探测成本待测。复杂/非平行/再遇玻璃仍回退。92 组 PSR、22 组数学、16 组覆盖率、804 组 Guide CPU 回归、4 个 primary SPIR-V 与 compileJava 通过；定向替换 19 个条目，503 个一致。已部署 P2.1d，禁用 P2.1c-1，SHA-256 e0a9bdf65a6387446664b706d26613038866a457a05a82ca0afe18b30b50a99d。未运行完整 Gradle assemble/JUnit，实机待反馈。实验见 docs/research/PSR_EXPERIMENTS.md。

- 2026-11-28 P2.1c-1 实测：法线平滑后玻璃正面透射清晰，其他面及玻璃/镜面组合仍模糊，金属/透明物体边缘亮纹仍在。已核实安装包哈希。Pass B PSR 仅从 bounce 0 开始，玻璃分裂后的续段未覆盖；优先 P2.1d 平行板后镜面链，之后非平行/TIR 和扰动法线。平滑默认关闭，保留实验；本次仅记录。

- 2026-11-28 P2.1c-1：新增默认关闭的地形玻璃光学法线平滑实验，几何法线供光照和 Guide 共用，保留材质其他参数；玻璃回退细分为法线、吸收、混合、界面等，未放宽接受条件。实验用于隔离 Normal Map 问题，不是最终凹凸折射重投影。85 组 PSR、22 组数学、16 组覆盖率、800 组 Guide 回归、13 个 SPIR-V 与 compileJava 通过；定向替换 28 个 JAR 条目，494 个一致。测试包 SHA-256 987a3ea6d1b1153caa3d08983e6c348c9041343940d311253734c8d89031f0cf；游戏运行中，未部署。未重跑全量 Gradle/JUnit，实机待测。见 docs/research/PSR_EXPERIMENTS.md。

- 2026-11-28 P2.1b 材质包对照：光滑染色玻璃中心移动清晰、凸起边框仍模糊；透射后金属/透明物体边缘亮纹。确认 dielectric Payload 保存 PBR 扰动法线，raygen 用作几何/折射法线，平行板严格判定可能因此回退。优先细分诊断、区分几何与着色法线及光路一致性，再研究混合/多级光路；仅记录，不修改运行时。

- 2026-11-28 P2.1b 实测：普通玻璃基本无问题，染色玻璃仍模糊；镜中染色玻璃截图为品红回退与青绿成功混杂。已核实 P2.1b 安装包哈希一致。下一步 P2.1c 分解回退原因、针对 RGB 吸收和主导光路判定实验；未确认具体回退原因，不贸然放宽阈值。本轮仅分析及记录。

- 2026-11-28 P2.1b：独立默认关闭的直视玻璃折射 Guide，复用现有平行板透射探测，重算两帧有效相机眼、表观深度及运动，天空使用 w=0；不改变反射 Guide、光照或射线数量。复杂路径回退，染色混合光路问题仍待验证。82 组 PSR、22 组数学、16 组覆盖率、800 组 Guide CPU 回归、4 个 primary SPIR-V 与 compileJava 通过；定向替换 19 条目，503 条目一致。P2.1b 测试包已构建，SHA-256 0be93dd14ce7e66567d3ec934aff116c7edc00502b5adaa227b01e5b2842c28a；Minecraft 正在运行，未替换 P2.1a。未执行全量 Gradle/JUnit。实验记录见 docs/research/PSR_EXPERIMENTS.md。

- 2026-11-28 性能复测：P1.1 全开 30 FPS、全关 30–31 FPS；P2.1a 开关均与 P1.1 基本一致。当前场景无明显版本性能回退，暂不拆分 Shader 变体；下一步 P2.1b 直接玻璃折射 Guide，染色玻璃残余模糊仍待处理。仅记录反馈。

- 2026-11-28 P2.1a 实测：镜中玻璃后天空/实体交界与斜视切换基本稳定、颜色正常；镜中及直接染色玻璃移动仍模糊。FPS 34→29，关闭新增功能未恢复。间接 SPIR-V 静态指令增加约 4.7%，存在运行时分支固定成本嫌疑但尚未测量 GPU 寄存器/帧时；优先同设置 P1.1/P2.1a 对照（排除 4→8 反弹差异），再评估独立 Shader 变体。暂停水面开发，本轮仅记录及静态分析。

- 2026-11-28 P2.1a：用户 4→8 次反弹对照，黑色区域移向更深倒影，支持反弹截断解释。新增默认关闭的镜中玻璃 PSR，稳定主导反射/单层静态平行板折射探测，分别求当前与前帧表观深度；最多两条额外 Guide 射线，恢复原 Payload，不改变着色。复杂透明路径与水面回退。67 组实际 PSR（模拟命中）、22 组数学、16 组覆盖率、796 组 DH 回归、8 个间接 SPIR-V 及 Java 编译通过；定向打包替换 23 条目，499 条目一致。已部署 P2.1a，P1.1 禁用，SHA-256 b6b845d37447a64781b084a24034e27f40883bbe9d42d3318a71d8988ccdd15d。未运行全量 Gradle/JUnit，实机待测。实验记录见 docs/research/PSR_EXPERIMENTS.md。

- 2026-11-28 P1.1 实测：自发光终点改善；深层镜中镜全黑符合最大反弹预算截断的源码行为，尚需 4/8 次反弹及 PSR 开关对照确认。P0.5 后原镂空问题不再出现，P0.4b 默认关闭、暂停研究并保留实验代码。下一阶段 P2.1 玻璃光路；本次仅记录反馈。

- 2026-11-28 P1.1：P1 实测有效，深层仍不稳定。新增多级 PSR 开关、1–8 级上限（默认 4，受最大反弹约束）和独立自发光终点实验开关（默认关）；复用 fogFeatures.w 的保留位，不改变 GPU ABI，设置变化重置 RR 历史。发光仅不透明非 delta 终点，HDR 发光保留在辐射中。47 组实际 PSR、22 组数学、16 组覆盖率、796 组 DH 回归、8 个间接 SPIR-V 与 Java 编译通过。定向替换 13 个 Java 类、2 份语言及 8 个 Shader，499 个条目与 P1 一致；已部署 P1.1，旧 P1 禁用，SHA-256 5797f84a4297053a1ff851963073e21c440e8b253cd17145d24ada52e3318ab0。未执行全量 Gradle/JUnit，游戏画质与性能待反馈。

- 2026-11-28 P1：P0.5 用户反馈明显改善，保留。新增最多四次确定性纯金属镜面链，累计虚像仿射变换、前帧平移与 Fresnel 权重；所有样本在该前缀暂缓轮盘赌，仅首样本提交 Guide。玻璃、水、发光及未解析镜面仍回退，最大反弹次数不变；36 组实际 PSR、22 组数学、16 组覆盖率、796 组 DH 回归及 8 个 SPIR-V 变体通过。定向打包，其余 514 条目一致；已部署 P1，禁用 P0.5，SHA-256 b16131d7dc303540741fc29b09e2287a7b801303eb3eaf0c8ccccbed150ee59e。未重跑完整 Gradle/JUnit，实际帧时与画质待测。实验记录见 docs/research/PSR_EXPERIMENTS.md。

- 2026-11-28 P0.5：P0.4b 实测收益不明显、天空背景轮廓波动更显著。新增 docs/research/PSR_EXPERIMENTS.md 持续记录每次实验及实测结论；当前优先天空终点无限远虚像 Guide，保持默认关闭的覆盖率过滤，不改变着色。28 组实际 PSR、22 组数学、16 组覆盖率、796 组 DH 回归和 8 个间接 SPIR-V 变体通过；定向替换 8 个 Shader，其余 514 条目逐字节一致。已部署 caustica-0.5+mc26.3-psr-p0.5-test.jar，旧 P0.4b 禁用，SHA-256 109c9976a937f10abdb43c2a79724e806a484a235b611d81c1664062b979709b。未重跑完整 Gradle/JUnit，实机画质与性能待反馈。

- 2026-11-27 P0.4b 实验：P0.4a 实测收益已记录并本地提交 19c6869。新增默认关闭的镂空覆盖率过滤，仅 RR 开启且 OMM 实际禁用时生效；地形 radiance/guide any-hit 根据 ray cone 做最多四个额外 Mip 0 二值采样，限制有效 sprite 和 8 texel 足迹，近处保留原判定。使用概率覆盖而非低 Mip 硬阈值；不修改阴影、实体、透明界面。16 组覆盖率、42 组 PSR、796 组 DH CPU 检查及 any-hit SPIR-V 校验通过。Gradle compileJava 已通过，assemble 打包超时；基于 P0.4a 定向替换最终 any-hit、13 个编译类及两份语言资源，余下 506 条目逐字节一致。已部署 `caustica-0.5+mc26.3-psr-p0.4b-test.jar`，实际旧启用 P0.3 已禁用，SHA-256 `183f37aa50fc40c43a3cbe1849ed213f00865eedb7814f5f6910502185720d2f`。未重跑完整 JUnit；待实测画质/性能，不是完整覆盖率 Mipmap，也不解决真实三角形轮廓。

- 2026-11-27 P0.4a 用户实测：植物镜中倒影明显改善，仅同一方块轮廓仍轻微波动。保留已验证 PSR 基线；P0.4b 镂空覆盖率过滤独立实验，不改变默认画质。

- 2026-11-27 P0.4a：P0.3 用户反馈普通方块轮廓细微闪烁无明显改善，提高 SPP/切换质量档也无明显收益。已在 Pass B 放行非发光、非 delta、不透明薄片 SSS 终点，使用实际命中六项 Guide，黄绿色区分 SSS 成功；不修改光照或透明度。20 组实际写入、22 组数学、796 组 DH Guide CPU 回归通过。P0.4b 待研究：any-hit 镂空固定 Mip 0 与 closest-hit ray cone LOD 不一致，不能直接换低 Mip 而忽略覆盖率，需独立验证。8 个间接 raygen SPIR-V 变体通过 Vulkan 校验，基于 P0.3 定向替换 8 个条目重新打包，其余 514 个条目逐字节一致；已部署 `caustica-0.5+mc26.3-psr-p0.4a-test.jar`，P0.3 已禁用，SHA-256 `ba3a36deeca7eb7dca50c4f9dc6e6afefd47e7e10556554609f6efe92edc6a36`。未执行全量 Gradle/JUnit，游戏动态画质待实测。

- 2026-11-27 PSR P0.3：将虚像 Guide 的所有权移至 Pass B，仅第一个未拆分相机样本的真实 delta 金属反射终点可覆盖 Pass A 物理回退。消除独立探测与压缩队列方向差异对 PSR 替换的影响；保留旧反射探测作回退、48B 队列及采样预算。22 组数学、12 组真实 Guide 写入/回退 CPU 检查、796 组 DH Guide 回归、12 个 raygen SPIR-V 变体通过；其余 22 个 Shader 与 P0.2 一致。定向构建并校验成功，已部署 `caustica-0.5+mc26.3-psr-p0.3-test.jar`，旧 P0.2 已禁用；SHA-256 `3a87d42867dc4e9ddbd3324abb7f04c62f5ed4726f396a2c53648d5a7ea71b1c`。游戏内稳定性及 GPU 帧时待实测，未重跑完整 JUnit。仍不支持植物 SSS、玻璃、多级 delta 终点。

- 2026-11-27 P0.2 用户实测：移动时普通倒影明显改善且优于关闭 PSR，回退视图大面积绿色；远处方块边缘仍波动，植物、玻璃、镜中镜波动强。下一阶段优先 P0.3 光路一致性和边缘稳定性，再做植物 Guide、P1 镜面链、P2 透明层。后续验证成功的测试 JAR 直接部署到指定 26.3 实例，旧 Caustica 包改名禁用。

  测试部署：python scripts/deploy_test_mod.py <已验证测试JAR>，默认目标 E:\Minecraft\.minecraft\versions\26.3-Fabric 0.19.5\mods；关闭游戏后部署，核对 Fabric ID、MC 版本、SHA-256，仅禁用旧 Caustica JAR（保留 .disabled），不修改其他 Mod。当前 P0.2 已由用户安装并核对一致。

- 2026-11-27 PSR P0.1/P0.2：根据移动时倒影波动及黑白遮罩跳变反馈，新增彩色回退原因，移除终点金属度和 alpha>=0.25 的人为限制，保留 delta/发光/SSS/非不透明回退；PSR 探测对齐 Pass B 的偏移、tmin、累计 ray cone。22 组 Slang 数值及 796 组 DH Guide 回归通过，4 个主射线变体 SPIR-V 校验通过；其余 30 个 Shader 与 P0 包一致。定向构建及包内校验成功：`build/psr-p0-stability/caustica-0.5+mc26.3-psr-p0.2-test.jar`。两阶段仍独立 trace，未部署、未重跑完整 JUnit，实机时域效果待验证。

- 2026-11-27 26.3 实现单次纯金属理想镜面 PSR P0，默认关闭；RR 专用实验模式暂不与 FG、DH、景深、动态模糊同时工作。现有反射探测命中粗糙非金属表面时替换虚像 Guide；增加 PSR 命中遮罩。19 组 Slang 数值、796 组 DH Guide、4 个主射线 SPIR-V 变体通过；其余 30 个 Shader 二进制与基线一致。定向构建 `assemble -x compileShaders` 成功，测试包 `build/psr-p0/caustica-0.5+mc26.3-psr-p0-test.jar` 与 `PSR-P0-test-materials.zip` 已校验；保留 `baseline-before-psr.jar`。未部署或实测，完整 JUnit 未重跑。

- 2026-11-27 26.3 修正 RR 反射 Guide：按实际偏移射线起点重建命中点，分别投影两帧虚像；天空反射按无限远方向处理，拒绝无效和 RG16F 溢出运动向量。10 组生产 Slang 数值回归、796 组 DH 遮挡 Guide 检查及主路径 Shader 的 SPIR-V 校验通过。全量 Shader 重编译已主动中止，未生成新 JAR 或部署。未增加射线数，折射 Guide、暗部采样和游戏内效果仍待验证。

- 2026-11-27 在 OSHACRA 同镜头拆分 26.3 补帧成本。仅垂直同步约 52 真实 FPS，保留额外呈现而旁路插帧约 39，正常补帧约 36。缩小信号量等待范围未改善吞吐或慢帧。[对照记录](performance/2026-11-26-port-and-fg-cost.md)

- 2026-11-26 26.3 已加入默认关闭的动态模糊和 0–200% 强度。显示阶段沿屏幕运动矢量采样，固定转头对照验证 0%、100% 和 200%，静止与界面保持清晰。300 项 JUnit 通过。

- 2026-11-26 复查 OSHACRA ISLAND 大窗口约 60 FPS。相同 26.3 镜头三组配对中，当前 RIS 比前包少约 0.85 ms 的间接耗时。历史 26.2 同地图日志的实际空气雾和动态水面开关与 26.3 不同。[实机复查](performance/2026-11-26-oshacra-fps-recheck.md)

- 2026-11-25 对照 Orion 0.61 的同帧材质复用，将 RIS 入选样本贡献复用合入 26.3。16384 组 RGB 逐位一致，RTX 4060 的灯房和俯视森林各两组同进程对照均省约 0.28 ms 的间接阶段 GPU 时间。[源码与实机对照](performance/2026-11-25-orion-upstream-ris.md)

- 2026-11-25 实测 4 MiB 世界空间辐亮度缓存原型。室内首版间接阶段少约 3.08 ms，森林多约 2.43 ms。保留实时直射的版本在室内收益波动，光照更新后的对照仍有亮度差。原型和采样在隔离实例中。[实测记录](performance/2026-11-24-sharc-primary-sources.md#2026-11-25-独立缓存原型)

- 2026-11-24 完成 SHaRC 接入评估和理想命中终止对照。RTX 4060 Laptop 的测试房最多减少约 1.99 ms 间接耗时，俯视森林约 0.50 ms。实装缓存的更新和查询成本待测。正式包的固定森林镜头亮度已复查。[SHaRC 对照](performance/2026-11-24-sharc-primary-sources.md#实机对照)

- 2026-11-24 26.3 实例已切换为 DH「仅生成区块」，采用 FEATURES 和 256 区块视距。空缓存实机对照确认新生成的远景包含树木和部分村庄建筑。原配置已备份，既有缓存会随生成更新。[缺树复测](BUGS.md#dh-未探索区块缺少树木和建筑)

- 2026-11-24 复测 26.3 单人存档缺树。256 区块的原生 DH 在原地会继续给地表缓存补树，改用仅生成区块在 65 秒对照中未改善补树数量。实测还在消化数小时量级的队列，实际存档和设置未改动。[缺树复测](BUGS.md#dh-未探索区块缺少树木和建筑)

- 2026-11-24 26.3 已部署补帧呈现模式修正。补帧有效时使用 FIFO，热关闭后按垂直同步选项恢复。独立客户端验证了两次热开启及关闭，300 项 JUnit 通过。两个单人存档远处的 DH 缓存仍有地表阶段数据，完整生成已在独立存档验证。

- 2026-11-23 修复 26.3 转向时远景被切边和望远镜内缺远景。DH 捕获同帧光追视图，独立客户端的普通、转向、窄视角、望远镜和普通 DH 均通过矩阵与出画检查。300 项 JUnit 通过。
- 26.3 运行包验证后部署到 `E:/Minecraft/.minecraft/versions/26.3-Fabric 0.19.5/mods`。本次已安装 `caustica-0.5+mc26.3.jar` 并以 `.jar.disabled` 保留前一包。按目标 Minecraft 版本选择实例，校验 SHA-256 后换包。

- 2026-11-23 26.3 新增「间接雾团采样质量」。默认高质量，性能档对普通漫反射使用两点求积。RTX 4060 同镜头实测间接阶段省 0.43 ms，增加约 1 FPS。关闭雾与体积光时，编译期裁掉雾路径的独立实验另省约 0.93 ms 的光追 GPU 时间，增加约 8.7 FPS。[设置与底层对照](performance/2026-11-23-indirect-optimization.md#质量设置与底层对照)

- 2026-11-23 定位 26.3 俯视镜头的间接阶段开销。停用流动雾团的消融约省 4.47 ms，反弹上限 4→3 的消融约省 4.1 ms，并提前了轮盘。保留雾团的两点求积原型在白天省 1.70 ms，增加约 5.8 FPS。先验证普通漫反射路径的适用范围与阴雨画面。[研究与实测](performance/2026-11-23-indirect-optimization.md)

- 2026-11-22 完成 26.3 与 Orion 后端对照，第一遍射线改用轻量的天空 miss 记录。同进程平视配对节省 0.55 至 0.64 ms 的主光线 GPU 时间，渲染帧率增加约 5 FPS。冻结俯视的 P50 改善约 0.22 ms，P95 波动。普通 DH 与远景光追已实机复验。[架构与实测](performance/2026-11-22-orion-native-architecture.md)

- 2026-11-22 `codex/mc26.3` 从 `449b742` 移植。独立实例使用 Windows x64 运行 JAR，在 RTX 4060 上验证普通 DH、远景 MRT 与两类远景代理、DLSS 光线重建、实生成补帧、Reflex 和 HDR10。窗口 854×480 到 1100×650 往返后恢复出画。构建依赖 Java 25、Gradle 9.6.0、Vulkan SDK 和 DLSS SDK，`CAUSTICA_DH_JAR` 指向 DH 3.3.2 的 26.3 JAR。26.2 测试实例继续使用其原包。
- 26.3 运行包为 `build/libs/caustica-0.5+mc26.3.jar`。299 项 JUnit 通过，包内 34 份 SPIR-V 和 3 份 Windows x64 NGX 库已核验。最终包默认 SDR 独立实机通过普通 DH、远景光追、补帧和窗口往返，正常退出。

- 2026-11-22 已启用 70af1 时序诊断包，299 项测试、34 份 Shader 与三份原生库核验通过。实机配对 711 组，应用的两次 Vulkan 呈现调用只隔约 0.13 ms，显示间隔变为 7.44 / 16.36 ms，后续查 Vulkan 交接后的呈现节奏。[诊断记录](compatibility/2026-11-22-fg-present-trace/README.md)

- 2026-11-22 完成同进程补帧开关对照。打开时为 41.9 真实 FPS、83.8 次显示更新每秒，间隔约 7.30 / 16.65 ms 成对交替。关闭后显示约 51.7 次每秒，用户反馈更卡并恢复开启。下一步按真实帧和生成帧追踪呈现时间。[实机对照](compatibility/2026-11-22-fg-display-ab/README.md)

- 2026-11-22 完成方块光源候选池离屏对照。64 项在典型灯数的分散命中上省约 0.22–0.44 ms，局部照度波动增加约 12%–13%。256 项减轻波动，高灯数分散命中反而慢约 0.37–0.38 ms。暂缓这两种候选。[单项验证](performance/2026-11-22-ris-presampling.md)

- 2026-11-22 核对本机 RTX Remix for Minecraft 0.1.0 的稀疏光照、保留式区块提交和 Vulkan 呈现。Caustica 本体下一项优先测发光候选访存，补帧按显示间隔测，换窗按驱动显存预算取证。[框架对照](performance/2026-11-22-caustica-rtx-remix-framework.md)

- 2026-11-22 High 海岸的同进程实测完成。精简 Shader 在普通 DH 配对约慢 0.23 ms，在 MRT 约快 0.11 ms。常规启动恢复原始 Shader，当前启用 f1ffd 并保留对照入口。PCL2 参数已恢复，298 项 JUnit 与整包核验通过。[实机对照](compatibility/2026-11-22-dh-opaque-packing/README.md)

- 2026-11-22 RTX 4060 同几何离屏对照。保留原生贴图并精简顶点输出，High 全尺寸由近到远耗时 8.62→6.39 ms，两轮像素读回逐字节一致。光照采样后移未见稳定收益。实机场景待测。[GPU 对照](performance/2026-11-22-dh-opaque-gpu-study.md)

- 2026-11-21 IterationRP 0.8.15 同位置 F3 读数为 Medium 89、High 74、Extreme 58 FPS。Medium 与 High 的帧间隔相差约 2.28 ms，Caustica 先前的同档差约 19.55 ms。测试使用约 2/3 宽高的 FSR2 光栅区域。保持全尺寸的原生光照采样后移候选完成离线校验，GPU 收益待实测。[路径对照](performance/2026-11-21-iterationrp-dh-comparison.md)

- 2026-11-21 只读复查 High 的地形开销。固定纵向上限，横向升档使缓存层数指标为 2.32 倍。固定 High 横向，纵向升档再为 1.53 倍。合成透视检查验证了提交前裁剪首尾整段背面可行，实际索引节省和 GPU 收益待测。[研究记录](performance/2026-11-21-dh-native-geometry-study.md)

- 2026-11-21 已启用 f85d8。单开普通 DH 时沿用纯近景 Shader，并加入原生分阶段计时、High 预设回跳修复和普通 DH 的 Reflex 长等待保护。同包同镜头全尺寸测得 Medium 44.5、High 23.8 真实 FPS，差异集中在原生不透明地形。用户确认可升档并已切回 Medium。[实机验证](compatibility/2026-11-21-dh-native-preset/README.md)

- 2026-11-21 已启用 b7325。关闭普通 DH 的同包实测由 34.4 升到 43.2 真实 FPS，间接光照由 14.73 降到 9.70 ms。293 项 JUnit、34 份 SPIR-V、整包和 RTX 4060 普通云模式管线校验通过。临时启动参数已恢复，a7bd7 已禁用保留。[优化与验证](performance/2026-11-21-version-performance-regression/near-only.md)

- 2026-11-21 RTX 4060 驱动复查。关闭 DH 的地址常量化后，主光线组栈 672→576 B，间接组栈 672→448 B。另定位 WG-133 日月图集描述符重叠，离线修正通过管线校验。尚无新实机 FPS。[驱动与源码对照](performance/2026-11-21-version-performance-regression/compiler-study.md)

- 2026-11-21 三版本同镜头复现性能回退。0.1.1、接入 DH 前的 0.5、关闭 DH 的 a7bd7 分别为 62.8、49.5、38.1 真实 FPS。离线常量化关闭路径可裁剪约四分之一的当前主光线及间接 Shader 指令。已恢复 a7bd7，代码根因仍待分段测量。[本轮取证](performance/2026-11-21-version-performance-regression/README.md)

- 2026-11-21 以 a7bd7 实测同路线晴天的默认与 8 线程组，分别约 33.66 和 27.03 实际 FPS。CPU P95 略降、P99 上升，保持默认线程数。雨天前测定位到 51.30 ms 的天气阶段尖峰。临时设置已恢复。[本轮取证](performance/2026-11-21-worker-cap-ab/README.md)

- 2026-11-21 用户确认「DH 低分辨率渲染」有效，关闭后远景清楚。56dd6 的相对显示调度实机出现明显顿挫，已恢复带分辨率开关的 a7bd7。用户复测确认顿挫减轻。[本轮实机与回退](compatibility/2026-11-21-dh-resolution-option/README.md)

- 2026-11-20 2560×1411 性能档同镜头实测，开启远景光追 17.3 实际 FPS，只关远景光追 19.5，再关普通 DH 32.1。已启用 afaf4，实录确认 DH 离屏采集为 1280×706，额外表面附件约 17 MiB，真实帧率仍为 16.6。[本轮记录](compatibility/2026-11-20-dh-native-resolution/README.md) · [整体性能审查](performance/2026-11-20-caustica-renderer-audit.md)

- 2026-11-20 已启用 3d39a。远景光追三角形与 GPU 预算收至 524,288 和 192 MiB，未配置限帧时的持续 Reflex 等待可退回普通提交。290 项 JUnit 和 28 份 SPIR-V 通过，实机流畅度待确认。[实录与验证](compatibility/2026-11-20-dh-pacing-budget/README.md)

- 2026-11-20 已启用 de805。cb390 在已发布 DH 三角形为 0 时，间接光照仍由 6.56 升至 17.19 毫秒。新版对有原生光照级别的远景漫反射面用光照图补光，再结束该段，保留直射阴影和光学交接。287 项 JUnit、14 组掩码、11 项光照控制和 28 份 SPIR-V 通过，帧率和亮度待实测。[记录](compatibility/2026-11-20-dh-native-lightmap/README.md)

- 2026-11-20 已启用 cb390。2560×1411 性能档实录开启远景光追后，间接光照由 9.9 增至 26.06 毫秒。新版沿用原生 DH 相机表面，空气中的漫反射续射只查近景，关闭后按最后使用时序回收 DH 帧缓冲。287 项 JUnit、13 组掩码控制和 28 份 SPIR-V 通过，同档位实机往返待测。[实录与参考](compatibility/2026-11-20-dh-ray-budget/README.md)

- 2026-11-19 已启用性能包 235b6。补帧显存不足后，只在明显缩小的尺寸允许一次重建，避免 bf70b 实录中的重复重建崩溃路径。287 项 JUnit、28 份 SPIR-V 及整包核验通过，修正版实机复测待确认，QHD 真实帧率仍待优化。[记录](compatibility/2026-11-19-rt-resize-recovery/README.md#实机复测)

- 2026-11-19 bf70b 实测缩回小窗口后补帧恢复，用户确认帧率基本恢复。多次显存不足和重建后，最后一次缩窗在 NGX 创建补帧时出现原生崩溃，已禁用并保留该包。QHD 实际 FPS 仍很低。后续修正限制显存不足后的原生重试次数。[实录与验证](compatibility/2026-11-19-rt-resize-recovery/README.md)

- 2026-11-19 已启用倒影测试包 97499，保留 3c8e1。可见的精细 DH 列可利用空闲队列补采，原始三角形快照占用为 0。用实录回放纳入 13 个合格地块后，原落空组补到 173 个底面。285 项 JUnit、DH 提供器测试和 28 份 SPIR-V 通过，实机观感与帧率待测。[实现与核验](compatibility/2026-11-19-dh-reflection-column-capture/README.md)

- 2026-11-18 用户确认 3c8e1 的远景跳变减少，已达到可游玩程度。一次新搭柱体出加载距离后消失，切换远景光追后恢复。远处倒影缺底面仍可复现，8388 实录和存档回放指向反射可用世界几何覆盖不足。[实机记录](compatibility/2026-11-18-dh-reflection-undersides/README.md)

- 2026-11-18 已启用 3c8e1，保留 df1b3。DH 光追在同一 64×64 区域内短距离移动时优先保留仍就绪的发布网格。三帧目录回放中，预算挤出的就绪网格从 9 次降到 0 次。284 项 JUnit、28 份 SPIR-V 和整包核验通过，高空广角实测待确认。[本轮记录](compatibility/2026-11-18-dh-coverage-residency/README.md)

- 2026-11-18 df1b3高空广角移动复测仍有跳变。三帧无同范围暂留命中，10个仍就绪的网格从发布集合退出。后续优先核对预算内世界区域的发布连续性与实机画面对齐。[移动复测](compatibility/2026-11-18-dh-region-handoff/README.md#移动复测)

- 2026-11-18 已启用df1b3网格交接测试包，保留2c24e。同一位置和精细度的新DH网格仍照常调度，等待期间可用旧网格为反射和阴影承接。281项JUnit、8组掩码控制及28份SPIR-V通过。原环带移动中的观感待实测。[交接与回放](compatibility/2026-11-18-dh-region-handoff/README.md)

- 2026-11-17 对照 Radiance 0.1.6 的 DH 设计。启用的 DH 几何进入同一 TLAS，新选择整批就绪才替换已发布远景，近景按完整列取得所有权。Caustica 在现有预算内可验证按世界区域交接。[源代码对照](compatibility/2026-11-17-radiance-dh-design/README.md)

- 2026-11-17 2c24e实机仍有加载距离外的环带光照和倒影跳变。用户确认同一帧可有两种状态，轻微移动会让部分区块切换。列反射在60135和67193中分别命中1893和1851个样本。以环带内移动连续性为当前验收重点。同步登记关闭DH后残块WG-128、小窗恢复滞后WG-113和关闭DH后的性能基线差距WG-129。[本轮对照](compatibility/2026-11-17-dh-ring-continuity/README.md)

- 2026-11-17 已启用2c24e DH列反射测试包并保留c2a60。原生水面的第一条上行反射落空时可用一格DH列及其真实材质，导向和光照共用。材料页在阴影页之后使用同一12 MiB缓冲。278项JUnit、30组反射控制与28份SPIR-V通过，环带观感与帧率待实机。[修改与核验](compatibility/2026-11-17-dh-column-reflection/README.md)

- 2026-11-16 c2a60实录15268、21522捕获原版加载距离外的两种水面状态。破碎帧6656/15841条反射落空，0条命中朝下面。恢复帧7202条命中DH三角形，2642条命中朝下面。两帧原生水面alpha均为191。用实际射线回放DH存档列数据找回3767条坏帧落空交点，着色仍待接入。[实机取证](compatibility/2026-11-16-dh-water-ray-probe/README.md#实机首命中)

- 2026-11-16 用户确认5d910在整个原版加载距离外的环带仍会出现亮暗和倒影切换。实录5047与5924匹配14433个岸坡表面样本，两个状态都发布同一网格11599/1416。c2a60实际反射和折射命中诊断包已启用，保留5d910，随后已采实机配对。[本轮记录](compatibility/2026-11-16-dh-water-ray-probe/README.md)

- 2026-11-16 近环带岸坡复现，31333和33965在相同日照下对齐41394个原生面，同一就绪网格只在好帧进入光追预算。现有预算内给可见地块最多三分之一的优先份额，回放两帧均选到原岸坡。已启用5d910并禁用保留5f827。 276项JUnit及28份SPIR-V通过。实机复测仍能切换，见后续记录。[本轮对照](compatibility/2026-11-16-dh-shore-coverage/README.md)

- 2026-11-15 已启用5f827 DH阴影测试包并保留f3022。原生表面完整时，小幅移动沿用已接受的次级网格排序基准，DH列遮挡保留最高实体区间。275项JUnit、28份SPIR-V和整包核验通过。近环带异常仍可复现，见后续记录。水下薄片实录2985支持两种取样方向交错，岸上底面缺失和水下薄片仍待修。[取证与验证](compatibility/2026-11-15-dh-shadow-stable-canopy/README.md)

- 2026-11-15 f3022 DH水面反射和折射测试包曾启用，保留23097。静水面15427确认可见岸坡位于当前三角形远景网格外，新增有界投影搜索找回了部分岸坡和水底交点。273项JUnit、238组交点测试和28份SPIR-V通过。用户复测仍见倒影缺底面、藻顶薄片，另外报告移动阴影不稳和树冠阴影缺失。沙坡配对定位到一个就绪网格跨帧进入光追预算。[本轮取证](compatibility/2026-11-15-dh-water-optical-coverage/README.md)
- 2026-11-15 启用23097 DH水底折射测试包并保留1e879。真实折射没有命中且同帧能验证可见不透明水底时，沿原入射方向保留表面。用户反馈暗块减轻，85423的24576个透射样本均有命中。残留最暗组中4308/6144个面的法线背向日光。普通DH海藻完整，远景光追仍有破碎。[折射记录](compatibility/2026-11-15-dh-underwater-dark-patches/README.md)
- 2026-11-15 启用1e879 DH水藻材质修复包并保留508d9。原适配器根据水标签将绿色不透明水藻当作折射面，新版保留其颜色和几何，按普通表面着色。用户确认原先黑柱和透明描边消失，17749同时确认首层仍有透明海面。修复已本地提交1e1ce5d，分支`codex/dh-integration`。[水藻材质证据](compatibility/2026-11-15-dh-aquatic-interfaces/README.md)
- 2026-11-15 用户反馈508d9的远景阴影看起来已正常，记为当前场景初步通过。旧截图的水藻黑柱、透明描边见WG-126。

- 2026-10-28实机追加：用户认可当前体积云（“还不错”）并要求提交；云形/条带改善获用户确认，实际GPU成本没有新测量。

- 2026-10-28云条带：完整Shader图像复现后，加入逐像素/逐帧去相关与成对密度积分，保留单区间一条光照链。构建和部署成功：`caustica-0.5-cloud-stratified-quadrature-test.jar`，旧包保留；离线条带检查通过，实机运动稳定性与成本待验收，见[记录](weather/cloud-banding-2026-10-28.md)。

- 2026-10-27云形追加：针对体积云太薄、齐平，增加云体厚度与局部云底/云顶变化，保持原采样预算。构建和部署成功：`caustica-0.5-cloud-depth-variation-test.jar`，旧包保留；观感/成本待验收，见[本轮记录](weather/cloud-relief-2026-10-27.md)。

- 2026-10-27体积云：新增独立体积模式，保留平面云默认低消耗；主视线三维积分，次级天空方向缓存，穿层/有限反射有界兜底。未合并DS水体或性能负结果实验；候选最终核验、部署及实机画面/FPS待完成，详见[体积云记录](weather/volumetric-clouds-2026-10-27.md)。
- 交付追加：构建和部署成功：`caustica-0.5-volumetric-clouds-test.jar`，原水体包保留。CodeGraph index受活动reader占用，sync已更新；实机画质/成本待验收，未宣称性能提升。

- 2026-10-24手持/缩窗：恢复被版本回退撤下的camera-only手持光追与配套数值修正；修正同帧UI目标resize后沿用旧清空标志的问题。构建和部署成功：`caustica-0.5-hand-rt-restore-test.jar`。当前雾/夕阳保留；手持待复测，小窗口持续错乱最终原因尚未确认，RR对照等用户饭后继续。详见 [本轮记录](first-person/2026-10-24/README.md)。

- 2026-10-24第二批：用户认可第一批“还不错”。新增可开关流动雾团、连续且隔墙独立的局部室内抑雾，并增强夕阳红晕；静止遮蔽场复用，移动/编辑/区块变化才后台重建。构建和部署成功：`caustica-0.5-fog-patches-shelter-sunset-test.jar`；实际观感与FPS待验收。详见 [第二批雾功能](weather/fog-phase2-2026-10-24.md)。

- 2026-10-24追加：实现第一批分层雾，统一雾/光柱密度，新增能见度及独立低空层，区分晨/昏/夜并平滑雨雾变化。构建和部署成功：`caustica-0.5-layered-fog-test.jar`；画面与FPS待实机确认。详见 [第一批分层雾](weather/layered-fog-2026-10-24.md)。

- 2026-10-24：完成当前雾气与ITRP Alpha0.8.15源码对照，记录WG-023的新反馈及雾/光柱浓度联动遗漏。建议先统一密度、分离远雾与低空雾层，再扩展晨雨变化、雾团和室内边界；目前仅研究，未改渲染代码或更换测试包。详见 [雾气改进建议](research/fog-improvement-options-2026-10-23.md)。

- 2026-10-23追加：完整雷暴雨丝调整为普通雨约两倍（增加100%）；闪电按原版无贴图顶点色接入专用自发光路径，避免误采图集。构建和部署成功：`caustica-0.5-storm-lightning-test.jar`；闪电实机颜色/亮度与暴雨FPS待确认。详见 `weather/storm-lightning-2026-10-23.md`。

- 2026-10-23：雷暴增加约50%雨丝且保留普通雨群位置；修正屋檐/一格台阶旁露天面湿润度被稀释，湿地沿开放通路向遮挡下渐退一格，墙/门/玻璃阻断延伸。构建和部署成功：`caustica-0.5-storm-wet-shelter-test.jar`；原场景观感与FPS待确认。详见 `weather/storm-wet-shelter-2026-10-23.md`。
- 用户认可上一透明雨候选整体观感（“还不错”），本轮保留其透明混合、雨环节律及夜间调整。

- 2026-10-22追加：修正雨环出生时间集中导致的全局空窗；参考ITRP设计独立实现低透明度雨，保留背景RR guides并使用环境光色。构建和部署成功：`caustica-0.5-continuous-transparent-rain-test.jar`；连续性/雨感及FPS待实机确认。详见 `weather/continuous-transparent-rain-2026-10-22.md`。

- 2026-10-22：雨丝再提速10%，共用地面/水面雨环加密并加快传播，增强水面雨环反射，降低夜间环境照明及自动曝光上限。构建和部署成功：`caustica-0.5-rain-ripples-night-test.jar`；观感与FPS待实机确认。详见 `weather/rain-ripples-night-2026-10-22.md`。
- ITRP源码对照发现独立低透明度雨遮罩与当前cutout/RR路径存在关键差别；透明雨层作为后续视觉优化，研究见 `research/itrp-rain-system-2026-10-22.md`，不把本次调速当作突兀感已解决。

- 2026-10-21：按用户要求切换至 `d4d7b6c`，当前分支 `codex/caustica-0.5-rain-streaks`；此前正式0.5上的未提交修改已归档保留。
- 三维雨丝落速调整为8–10格/秒，数量增加约33%。构建和部署成功：`caustica-0.5-rain-streak-speed-density-test.jar`；雨天观感、拖影和实际帧率待确认。详见 `weather/rain-streak-speed-density-2026-10-21.md`。

## 当前底座

- 分支性质：非官方 Caustica 分支（0.5）
- 基线：官方上游 Wavefront 渲染架构快照 `5d6bf62`
- 移植来源：早期实验分支 0.3.2
- 当前开发版本：0.5
- 2026-10-02 FG 弱屏闪排查（WG-072）：用户报告静止、窗口/全屏、HDR 关闭时开启 FG 整屏微闪，关闭 FG 即消失。同图诊断包计数上升但无流畅度提升且不闪，符合复制真实帧的诊断设计；0.1.3 为另一个下载 fork，当前聚焦本项目。发现深度/运动 guide 使用抖动射线而 FG opt.jitterOffset 恒为零，已将当帧位移按 -2×采样偏移/render 尺寸转换到 clip space 并单独传入 FG，无 RR/debug 时归零。恢复真实生成图输出，保留已验收的相机矩阵、RR jitter、MV scale=1 及呈现模式；重建原生 shim，保留旧 evaluate ABI。缺失输入回归先失败后通过；83 项 Java 测试、真实 DLL 的 FFM 浮点/清零/null 检查及完整构建通过。用户于 2026-10-02 反馈“这下修复好了”，WG-072 已通过实机复测；均匀呈现控制缺口作为独立事项保留，不继续为已验收的屏闪问题试改。
- 2026-10-02 远雨与冲击涟漪（WG-070/071）：用户认可上一版整体效果，选择近雨适度加密、远处连续而不成雨墙，以及小而清晰的随机扩散圆环。核对原版天气范围仅 3–10 格；独立 RT 雨区扩到 48 格，仅采已加载区块，保留完整屋顶/生物群系元数据与原雪范围。近雨间隔 3→2.5 m（约 +20% 密度），外圈稳定 LOD、边界淡出及雨专用视锥剔除；按真实 trace 分辨率提供有界像素支持，前帧宽度同步计算，近雨颜色/风向/透明轮廓保留。积水及真实露天水面改用原创随机短寿命扩散圆环，当前/前帧相位与屋顶暴露均接入，折射与焦散谱保留。79 项 Java 测试、生产 Slang 雨环数值检查、全 Shader/SPIR-V 验证及完整构建通过（缓存依赖离线构建，未升级）。已部署 caustica-0.5-rain-distance-ripple-test.jar，SHA-256 81C0E510327A822EA90B8A524310FE0797C51C145B6986E530364E7E5D733C16；旧 rain-volume-test 禁用保留。实际远雨、涟漪与 CPU/GPU 帧时待验收。
- 2026-09-30 雨覆盖与外观修正（WG-069）：用户选择中灰略淡、抬头仍清楚可见，以及主风向加局部差异/慢摆动。截图空缺来自窄固定交叉雨片；扩大载体和换随机种子仍有沿雨流方向的有限高度缺口，最终改为三维分布的短雨丝，侧视有长度、顺雨流观察自然缩成雨点。原创软边遮罩和世界列/雨滴 hash，未复制 ITRP；按真实相机前后位置和风场生成逐顶点位移，完整 footprint 按原版降雨高度裁剪，雪/积水/水花行为保留。36 个世界位置/视角/时间组合的中央四象限均有雨滴，百万生产 Slang 遮罩样本、历史顶点与屋檐检查通过；74 项 Java 测试、全 Shader/SPIR-V 验证及完整构建通过；已部署 caustica-0.5-rain-volume-test.jar，SHA-256 6B26127612ACA376B3039FBC63CB8DDB7F163BA2D739D8EA6E981E599076AFF0，旧 rain-streak-test 禁用保留。每列每 3 米约一张雨丝，24 米高度约 8 张，较旧 2 张雨片的几何成本更高；实际画面和 GPU 帧时待验收。
- 2026-09-30 雨丝测试（WG-068）：实机报告雨天移动拖影/发糊、静止雨点消失。发现雨使用逐帧随机透明命中、滚动纹理却无 Y 运动，旧 UV 还使雨向上移动。改为雨专用确定性 cutout、细长亮灰雨丝、轻微固定风向倾斜与世界相位；按 7–10 m/s 下落纹理生成 XYZ 位移，首次/暂停/时间跳变清零。参考本地 ITRP 的细雨轮廓与风向思路，自行实现；雪、积水、水花保持原行为。仍走原 RR 路径，未引入 ITRP 独立雨层合成；75 项 Java 测试、全 Shader 编译/SPIR-V 验证及完整构建通过；已部署 caustica-0.5-rain-streak-test.jar，SHA-256 E745786EC397521FE6888A435B5FF1AED0E671ECE5276EC7F0F2A9963F6AFAE3，旧发布版 0.5 JAR 禁用保留。实际拖影、静止可见度和帧时待实机验收。
- 2026-09-30 README 双语补充：英文版优先展示，完整中文版保留并提供语言跳转；两版均包含原作者声明、新增功能、安装要求、许可说明及 5 张截图。
- 2026-09-30 0.5：用户已确认 README 并授权推送开发分支、合并 main 和发布源码 ZIP/Mod JAR。核对原项目 LGPL-3.0-or-later，保留原署名与许可证，补充 LIWED 修改日期及 SDK 原始许可文本；对应源码与 JAR 同版发布。71 项 Java 测试及完整构建通过；README 展示指定 5 张截图，船紫块与 FG 全屏抖动已获用户实机确认。JAR 仅包含已构建的 Windows x64 原生库，SHA-256 AFD17B2E9CBF30F9BE43F0F6328A40158138D6D6F1CAC5CBE3760EBC358340E7；LGPL/原版权/NVIDIA 许可文本及 22 个打包 Shader 已核验。Release https://github.com/LIWED/Caustica-fork/releases/tag/v0.5 已发布，源码提交 54c3adc，GitHub 附件 digest 与本地 SHA-256 一致；开发分支已推送并快进合并 main。
- 2026-09-30 船内部紫块修正（WG-027）：核对 MC 26.2 字节码，BoatRenderer 使用 RenderTypes.waterMask()，该 pass 仅写深度、不写颜色且无 Sampler0；旧版按 water_mask 纹理路径过滤永不命中。改为在实体捕获入口按实际 RenderType 单例排除，消费本次提交排序，恢复 textureLocation 的 private 可见性。新增真实 waterMask 提交回归，旧过滤失败、新过滤通过；71 项 Java 测试与完整构建通过；核对新实体捕获类、版本、原生库、中英资源及 22 个打包 Shader，已部署 caustica-0.4.4-boat-water-mask-fix-test.jar，旧 boat-water-mask-test.jar 禁用保留。用户于 2026-09-30 反馈“可以了”，船紫块修正已通过实机复测；船舱漏水未单独反馈。
- 2026-09-30 视频设置分类：光线追踪的 44 个现有控件按渲染与性能、材质与光照、曝光与 HDR、景深与缩放、水体、雾气与体积光、云层与云影、调试分为 8 组；各组独立标题、双列排列，仍使用同一视频设置页的滚动列表，无二级页面。配置键、范围、默认值、回调及保存方式不变；新增中英文分类标题，44 个控件完整性/唯一性及中英文标题检查通过，70 项 Java 测试和完整构建通过，已部署当前测试包；实机布局待查看。
- 2026-09-30 实机反馈：用户确认 `fg-camera-test.jar` 后抖动问题“好了”，WG-063 标记为用户复测已解决；不再继续试改 RR jitter、FG jitter 或呈现模式。
- 当前启用测试包：`caustica-0.5-fg-guide-jitter-test.jar`（2026-10-02），SHA-256 `299FDBD6F5E1D4FC9B6A1148A37940C6594819D7EFAACA703A6C8805ABD65F71`。83 项 Java 测试及完整构建通过，真实插值标记 `duplicatePresent=false`、更新的原生 shim/FG 类、资源与 22 个 Shader 已核验。已部署约定 mods，只有一个 Caustica JAR 启用；旧同图诊断包禁用保留，恢复真正插值过渡，用户已确认修复有效。
- 2026-09-30 全屏抖动定位到 FG（WG-063）：用户实测窗口正常、世界内全屏及 ESC 背景抖动，退出世界正常；保留 RR、关闭 FG 后停止，关闭 VSync 仍抖。确认 FG 在 `updateMotion` 已推进历史后误用 `mvPrevProjView`，导致时间变换退化；且投影/逆投影向 native 传 NULL。改用当帧 `mvPushMatrix` 快照与相机位移，补传当前投影及逆矩阵。保留 NGX FG 像素 MV 的 scale=1（310.7 手册与 header 注释冲突，以手册为准），未改 RR jitter 或呈现策略。新增真实几何投影、首帧/静态及传参回归；构建通过，测试包部署和实机复测见下方更新。用户随后确认抖动问题已解决；FG jitter 参数及呈现策略未再改动。
- 2026-09-30 云影时域稳定性修正（WG-064）：生产 Slang 回归证实旧密度提前退出会漏掉最高 `0.5209445` 的密度，低太阳角单帧透射率差最高 `0.9999162`。改为保守密度上界、`sqrt(sunY² + 0.15²)` 平滑投影及低角度细节渐退/边缘软化；每层仍仅一次阴影密度采样，无新增视线步进或历史缓冲。低角度投影距离会缩短，这是稳定性近似而非物理半影；现有可见云绘制路径保留。524288 个晴天静态云样本的提前退出误差为零、单帧透射率差最高 `0.0310704`，世界重基准/相机/帧号/NEE 抖动不变性通过；67 项 Java 测试、全 Shader/SPIR-V 验证、完整构建和独立复查通过。已部署 `caustica-0.4.4-cloud-temporal-test.jar`，SHA-256 `43741DA36387BACFAE23A91C5635EA3B1C931AC608189982975F376192C54DA2`；实际启用的旧 `fog-settings-test` 已禁用保留，画面与 GPU 帧时待验收。
- 2026-09-30 全屏 jitter 核验（WG-063）：射线采样偏移为 `+jitter`，RR evaluate 实际传 `-jitter`，并非报告所述直接同号。NGX 需要投影/图像位移，单位为 render 像素、X 向右/Y 向下；反投影射线的采样偏移与图像位移相反。保留轴符号与 RR 参数，补充坐标约定及数值回归。全屏抖动根因和实机修复效果尚未确认，不将自动测试等同画面验收。
- 2026-09-29 修复日出日落时云影的开关式闪烁（由 Reasonix 实施）：云影交点距离 `t = 云层中点高度差 / 太阳高度` 在低太阳角下达数万格，导致相邻帧滑过约 100 个云团尺度、且 `t >= CLOUD_FAR`(32768) 时该层影被整层跳过（两层各触发一次，表现为多次闪）。改为限制**水平采样距离**（`CLOUD_SHADOW_REACH = 4000`，超出按比例收回）而非跳过；太阳高度低于约 `0.033`（≈1.9°）时采样点冻结，日出全程连续。65 项 Java 测试、全 Shader 编译与 SPIR-V 验证通过；已部署 `caustica-0.4.4-sunrise-fix-test.jar`，SHA-256 `EC27123114414C80A0A26A84F028F7C8E7999B83DC9D29B9F93E15A7C4819E96`，上一版 `fog-settings-test` 已禁用。
- 2026-09-29 雾气浓度各因子改为可配置设置（由 Reasonix 实施）：新增 `AIR_FOG_BASE`（整体倍率，默认 100%，上限 400%）、`AIR_FOG_RAIN`、`AIR_FOG_THUNDER`（各默认 150%）、`AIR_FOG_MORNING`（默认 100%）、`AIR_FOG_NOON`（默认 18%）。密度 = 强度 × 基础 × (1 + rain×雨天 + thunder×雷暴) × lerp(正午, 日出日落, lowSun)，移到 Java 侧计算；体积光所需的尺度经空闲的 `cloudTuning.z` 传递，**未改 ABI**。默认值下与上一版等价。中英各新增 10 条文本。65 项 Java 测试、全 Shader 编译与 SPIR-V 验证通过；已部署 `caustica-0.4.4-fog-settings-test.jar`，SHA-256 `2AEF3AE5598F14EBFAECF7AB59212B6FDE218632CAB49BFB9B5E12520ABB6263`，上一版 `fog-tod-test` 已禁用。
- 2026-09-29 雾气与体积光改为「基础 × 时段 × 天气」模型（由 Reasonix 实施）：`air_volume` 加入时段因子（`lowSun`/`timeDensity`，正午 0.18、日出日落 1.0），密度 = 基础设置 × 天气 × 时段：晴日正午 512 格透射率 `0.931`、日出 `0.670`、雨天日出 `0.368`、雷暴日出 `0.202`；基础系数 `0.00035→0.0008`。体积光改用与雾同一个 `densityScale`，散射份额改为 `2/(1+吸收率) × (0.35 + 0.65 × fogGain)`，故雾浓则光柱更亮（正午 0.47 / 日出 1.00 / 雷暴日出 2.30）。太阳低角度额外暖化（R +35%、G +8%、B −20%）。注：`absorption` 实际语义是压制散射，故未按字面与雾浓度正相关（那会让雾浓时光柱更暗），改为散射份额随雾增强。65 项 Java 测试、全 Shader 编译与 SPIR-V 验证通过；已部署 `caustica-0.4.4-fog-tod-test.jar`，SHA-256 `BAF3CB687D49971B8AFF72BF768BAA6CE87AD585C881BBFEF283A643F15AABF1`，上一版 `fog-weather-test` 已禁用。
- 2026-09-29 加强雨天的空气雾气（由 Reasonix 实施）：保留体积光受云影压制（用户明确"不要光束、要湿浊感"），只改空气雾。核对后发现雾的浓度一直偏低而非被改坏：旧权重下雷暴 `weatherDensity = 2.0`，512 格透射率 `0.705`（晴天 `0.839`），形不成湿浊观感。现提到 `rain×1.5 + thunder×1.5`（上限 `4.0`）：雨天 `0.749→0.646`、雷暴 `0.705→0.497`；并把 `weatherColor` 的云色混合上限由 `0.6` 降到 `0.4`，避免雷暴下偏暗的 `CLOUD_COLOR` 把雾一起压暗。65 项 Java 测试、全 Shader 编译与 SPIR-V 验证通过；已部署 `caustica-0.4.4-fog-weather-test.jar`，SHA-256 `88A6AEA5A8CBD8171354F99BE7A5126368C9FAF9AD8A9C6DD758EA506381F040`，上一版 `cloud-shaft-test` 已禁用。
- 2026-09-29 体积光受云影遮挡，再压暗雨天/雷暴（由 Reasonix 实施）：`air_volume` 的体积光项完全没有云影，按完整太阳强度散射，而云下直射已剩几个百分点，故阴天里体积光反而比晴天更显眼（"雾气环绕"）；该开关只作用于解析雾，关掉它不影响 shafts。现将 `cloudSunTransmittance` 乘入 `normalizedLight`，并补 `import cloud_volume`。`gloom` 提到 `rain×0.40 + thunder×0.35`：环境光倍率晴天 `0.70`、雨天 `0.254`、雷暴 `0.10`。65 项 Java 测试、全 Shader 编译与 SPIR-V 验证通过；已构建 `caustica-0.4.4-cloud-shaft-test.jar`，SHA-256 `B87B9C0446DFE220E8DE01FA3D0D95810DD8C614D482CF9D263B9F72B9039B8B`，部署待客户端关闭后自动切换。
- 2026-09-29 修正雷暴雾消失、天气亮度层次与云影采样平面（由 Reasonix 实施）：(1) `air_volume` 用 `weatherColor` 当雾辐亮度，而后者在雷暴时被 `lerp(fogColor, cloudColor, 1.0)` 整个换成接近黑的 `CLOUD_COLOR`，雾因此被染黑；混合系数上限压到 `0.6`。(2) 云覆盖率在雨与雷暴下都饱和，无法区分，故另加 `gloom = rain×0.25 + thunder×0.30`：环境光倍率晴天 `0.70`、雨天 `0.318`、雷暴 `0.18`。(3) 云影改用云层中点平面求交（与可见 slab 一致，避免云层高度变化时影子滑动），删除失效的 `cloudPlaneHit`。云影移动"一顿一顿"未定位，登记 WG-062。65 项 Java 测试、全 Shader 编译与 SPIR-V 验证通过；已部署 `caustica-0.4.4-cloud-weather-test.jar`，SHA-256 `1319475B59A44B4A3B34FB162EB139D380CA201DF002E0994DF03D8A4ED274E4`，上一版 `cloud-overcast-test` 已禁用。
- 2026-09-29 修正阴天的直射与漫射衰减（由 Reasonix 实施）：两处量级错误。其一，云影沿用视觉不透明度那套光学厚度，云下直射仍剩 `19%`；而太阳辐亮度是 `21` 量级，`19%` 比环境项高一个数量级，影子因此依旧清晰。改用独立的 `CLOUD_SHADOW_OPTICAL_DEPTH = 12.0`（真实对流云 `10–50`）：云中心 `0.0003`、典型点 `0.051`、云隙 `0.41`，云下直射归零、影子消失，云隙仍见阳光。其二，`weatherColor` 只由降雨/雷暴混合，不看云覆盖，故覆盖率 200% 时云仍用晴天雾色当辐亮度；现乘 `overcast = 1 - 0.60 × cover`，全覆盖时环境光约为晴天的 `40%`。65 项 Java 测试、全 Shader 编译与 SPIR-V 验证通过；已部署 `caustica-0.4.4-cloud-overcast-test.jar`，SHA-256 `DBDE81C3CDE644E3A0323010D6860D0DDE4139EDC2AFBE4D31CD7363C65D83EB`，上一版 `cloud-shadow-test` 已禁用；实机阴天亮度、影子消失与帧时待复测。
- 2026-09-29 修正云影强度与云底亮度（由 Reasonix 实施）：云影此前被 `CLOUD_SHADOW_STRENGTH = 0.55` 打折，而该折扣照"云中心密度 0.74"调，实际地面阴影测试只有一个交点、50% 覆盖下该点密度约 `0.33`，平均只削减 `23%`，被环境光稀释后不可见。现用云层完整光学厚度（`= 1.0`）：典型点 `45%`、云中心 `74%`、低太阳 `75%`。同时环境光此前完全未受影响——地面漫射光来自射向天空的射线，命中云时返回云的辐亮度，而云底系数只有 `0.66`；现改为 `0.40`，云下环境光降至 `0.61`。65 项 Java 测试、全 Shader 编译与 SPIR-V 验证通过；已部署 `caustica-0.4.4-cloud-shadow-test.jar`，SHA-256 `30885B50C6EDA5C89F3AD6303CBEB306B47ED43BAF225307451FEEDCCAB6408D`，上一版 `cloud-march-test` 已禁用；实机云影、云下亮度与帧时待复测。
- 2026-09-29 云层改为沿视线步进并加入抖动（由 Reasonix 实施）：远处水平条纹源于"按高度等间距切片"——`t = (高度-相机高度)/dir.y`，`dir.y` 越小切片在屏幕上散得越开。改为沿视线距离参数化：`cloudSlabIntersect` 求云层上下界交点后在 `[enterT, exitT]` 内等距离步进，起点做逐射线 + 逐帧抖动（两层不同相位），步数 4/6/8/10 跟随"云光照采样预算"档位；原固定高度切片与 `CLOUD_MIN_ELEVATION` 平视衰减被取代，只留 `lerp(0.85, 1.0, …)` 轻微修剪。做法依据 Toft 等 2016（约 1/16 步数）与各家引擎把抖动列为条纹标准解法的共识，抖动噪声由 DLSS-RR 时域滤波消解。65 项 Java 测试、全 Shader 编译与 SPIR-V 验证通过；已部署 `caustica-0.4.4-cloud-march-test.jar`，SHA-256 `0B8C55475FB7BFFB88FBAA3B3043ACDA16783C185473AFE4E60994CEB1529819`，上一版 `cloud-depth-test` 已禁用；实机条纹、噪声、立体感与帧时待复测。
- 2026-09-29 云层加入垂直切片结构（由 Reasonix 实施）："一片纸"是结构问题——单次平面求交加一个 2D 噪声场没有垂直结构。现把每层改为短栈水平切片，从同一 3D 噪声场按高度取样，切片间有视差、轮廓各异；粗形状留在 2D 场以保证地面云影与云形对应。新增 `CLOUD_LOW_THICKNESS = 46`/`CLOUD_HIGH_THICKNESS = 18`/`CLOUD_VERTICAL_SCALE = 0.052`；切片数复用"云光照采样预算"档位（4/3/2，最低画质单片），不新增设置。detail 权重 `0.19→0.30`。代价约 4 次解析求交（原 2 次），非体积步进。65 项 Java 测试、全 Shader 编译与 SPIR-V 验证通过；已部署 `caustica-0.4.4-cloud-depth-test.jar`，SHA-256 `07025D254EA25092F97BDB0E621E57923A52A3327940F8D005B32597138A69BC`，上一版 `cloud-horizon-test` 已禁用；实机立体感、云影与帧时待复测。
- 2026-09-29 云层平视可见度修正与再加浓（由 Reasonix 实施）：上一版偏淡的遗漏项是 `CLOUD_MIN_ELEVATION = 0.22`——低仰角视线厚度被削到五分之一，而看天多数时候接近平视。现提到 `0.50`，并加浓晴天覆盖率 `0.46→0.50`、低层厚度 `0.52→0.60`、高层 `0.30→0.34`、`ambient` 到 `0.50+0.45×sky`、云影强度 `0.45→0.55`。近地平线不透明度 `0.255→0.456`。云影的 `1/sin` 拉伸下限由 `0.22` 提到 `0.35`，避免加厚后低太阳角把晴天地面透射率压到 `0.091`（现 `0.181`）；正午云影 `0.588→0.473`。65 项 Java 测试、全 Shader 编译与 SPIR-V 验证通过；已部署 `caustica-0.4.4-cloud-horizon-test.jar`，SHA-256 `82AC359B49ABC488FC213F4C3A448396B4B59643905A332C2605A1A61FF2E56B`，上一版 `cloud-density-test` 已禁用；实机浓度、地平线云带与云影待复测。
- 2026-09-29 云层可见度按 SEUS 风格重调（由 Reasonix 实施）：晴天低层云不透明度仅 `0.20`（覆盖率 `0.24` × 厚度 `0.12`），加上 `direct 0.012`/`ambient 0.16` 的弱辐亮度，观感是薄雾而非云。现提高晴雨覆盖率（`0.24→0.46`、雨天 `0.80→0.96`）与厚度（低层 `0.12→0.52`、高层 `0.08→0.30`），不透明度变为 `0.61`/`0.39`；`ambient` 提到 `0.42+0.38×sky`、`direct` 提到 `0.030`，自阴影 `exp(-0.28×…)→exp(-0.45×…)`；新增 `CLOUD_SHADOW_STRENGTH = 0.45` 使地面云影单独用较弱系数（避免晴天日照被压到三分之一）。云形未动。65 项 Java 测试、全 Shader 编译与 SPIR-V 验证通过；已部署 `caustica-0.4.4-cloud-density-test.jar`，SHA-256 `AFFA96BBA2C90B157B61359BE9A6E1B1A0B55DE07A88F839B4492D588967907C`，上一版 `dof-motion-temporal-test` 已禁用；实机云形、浓密度、云影与帧时待复测。
- 2026-09-29 景深累积改用运动矢量并加邻域钳制（由 Reasonix 实施）：重投影从"矩阵 + 深度重建"改为消费 `gMotion`（与 DLSS-RR 同一张图，含物体运动、与 RR 输出对齐），push constant 由 192 缩回 56 字节（换为运动矢量缩放），描述符 8 个绑定；新增用清晰输入 5 点范围的邻域颜色钳制以抑制历史条带；混合权重 `0.1→0.2`（约 5 帧窗口）以优先保证移动可用。65 项 Java 测试、全 Shader 编译与 SPIR-V 验证通过；已部署 `caustica-0.4.4-dof-motion-temporal-test.jar`，SHA-256 `2D6E7D258523AF603869387836FECAAA43CBF29323CC398EEEB81BCA4EA493C4`，上一版 `dof-reproject-fix-test` 已禁用；实机移动拖影、夜晚表现、远景微缩与帧时待复测。
- 2026-09-29 修复景深时间累积的平移拖影（由 Reasonix 实施）：重投影先前把相机位移加在反投影得到的齐次点上（`h = inv(curViewProj)·clip`），而正确位置是 `h.xyz/h.w`，等价于位移项被乘了 `1/h.w = 距离`。解析验证：2 格处历史错位约 `38` 像素、100 格约 `75` 像素，1 格处恰好抵消，纯旋转为 0——完全对应"只有平移拖影"的现象。现改为反投影 → 透视除法 → 加位移 → 乘上一帧 view-projection，push constant 由 128 增至 192 字节传两个矩阵加 `cameraDelta`，修正后误差 `0.0000` 像素。65 项 Java 测试、全 Shader 编译与 SPIR-V 验证通过；已部署 `caustica-0.4.4-dof-reproject-fix-test.jar`，SHA-256 `7F9A1513CC7C8CEC510E7B717D7DCAAD9A5051D6FF986879D3495DFBE76E54F9`，上一版 `dof-temporal-test` 已禁用；实机移动拖影、远景微缩与焦平面附近闪烁待复测。
- 2026-09-29 景深时间累积（由 Reasonix 实施）：采样核改为逐帧旋转（黄金比 + R2），并与重投影后的上一帧历史按 `0.1` 权重混合；重投影复用世界着色器的运动矢量构造（上一帧 view-projection × 当前 clip 位置 + 相机位移），历史在越界、相机之后或逆距离相对差 `>0.08` 时丢弃。`RtComposite` 新增两张显示分辨率 `RGBA16F` 乒乓历史图并每帧交换，`RtDisplayPipeline` push constant 扩到 128 字节、绑定扩到 7 个。0.5 倍渲染分辨率合成场景实测帧间差平均 `0.0140→0.0043`、历史接受率 `99.3%`。65 项 Java 测试、全 Shader 编译与 SPIR-V 验证通过；`caustica-0.4.4-dof-temporal-test.jar` 已构建，SHA-256 `AB7DECBAC1A9AD016FD2E756109E1BC6048BBBEF8160C7D2EF773D2F674F344C`，部署待客户端关闭后自动切换；实机闪烁、鬼影、颗粒与帧时待复测。
- 2026-09-29 景深轮廓"薄膜"与分割线修复（由 Reasonix 实施）：`applyDepthOfField` 的中心深度改用 `sceneDepthLinear` 双线性读取。因 DLSS-RR 下深度 guide 为渲染分辨率、一个纹素覆盖多个显示像素，最近纹素会让近景失焦轮廓内一段像素继承背景深度而被判为合焦、保持不模糊，形成"轮廓内薄膜 + 外侧硬分割线"及镜头移动时的闪烁；0.5 倍渲染分辨率合成场景实测帧间差平均 `0.0121→0.0033`、极端 `0.2476→0.0791`。65 项 Java 测试、全 Shader 编译与 SPIR-V 验证通过；已部署 `caustica-0.4.4-dof-center-bilinear-test.jar`，SHA-256 `EFF54BB4857BDD3E92EF44FF2D8D95BF3029A393A5F488CD4B6FD89CE41C73BF`，上一版 `caustica-0.4.4-dof-spread-fix-test.jar` 已禁用；实机闪烁、薄膜、分割线与帧时待复测。
- 2026-09-29 景深扩散搜索与远景微缩尺度修正（由 Reasonix 实施）：`spreadCircleOfConfusion` 改用最近深度纹素单次读取并在同开销下把扩散档位加密到 `16/32/64/96/256/480` 次，中英 lang 文本同步；解决薄几何（叶片/草丛占搜索圆盘约 2%）漏检导致的模糊半径逐帧跳变，合成场景极端帧间差 `0.0882→0.0460`。"远景微缩"的弥散圆上限由硬编码 `12/24` 像素改为按显示短边缩放（`12 px @ 1080p`，近处 2 倍），1080p 观感不变、2560×1440 下变强为 `16/32`。65 项 Java 测试、全 Shader 编译与 SPIR-V 验证通过；已部署 `caustica-0.4.4-dof-spread-fix-test.jar`，SHA-256 `4BB405488AEC7C1168AEB31F66B3D4C729B107414792059EA5896AE9C466C0D6`，上一版 `caustica-0.4.4-dof-gather-test.jar` 已禁用；实机闪烁、颗粒、微缩强度与帧时待复测。
- 2026-09-29 景深重做为 ITRP 式 gather（由 Reasonix 实施）：`display.comp` 的颜色与反向深度改为逐样本手写双线性，新增亚像素弥散圆下限，权重改为按相对弥散圆的平方双边权重加自采样能量补偿，模糊半径由邻域扩散弥散圆驱动；删除原有的深度差阈值与 `min(0.75, …)` 前景混合，采样核改为逐像素哈希的黄金角螺旋并按面积分层。因该 pass 在 DLSS-RR 之后、无时间累积，采样核保持时间固定不加抖动，过渡区颗粒依赖采样档位。Java 侧、push constant 与全部设置项语义未变。65 项 Java 测试、全 Shader 编译与 SPIR-V 验证通过；已部署 `caustica-0.4.4-dof-gather-test.jar`，SHA-256 `69A0B2721CFDCE9C41E35E9BFD578E15439020EF309FBFEDA88A90FD4C531DA9`，上一版 `caustica-0.4.4-planar-cloud-test.jar` 已禁用；实机边缘噪点、闪烁、失焦轮廓观感与帧时待复测。
- 2026-09-29 云层方案回退与替换：用户实测前版即使仅一层也显著降帧，云形不满意。已删除体积光线步进、3D FBM/Worley 体积密度和三层板形，唯一云绘制路径改为两层解析平面云；低层积云与高层卷云按天气改变高度、覆盖和光学厚度，细节只做少量确定性噪声与近邻日照/天空探测。云影继续按每个地表点的世界坐标解析求交，不使用相机位置或全局云遮挡；空气/水下光束不再重复做云影积分。配置新增 `planar-clouds=true` 替换旧 `volumetric-clouds` 键，旧值保留但不再生效，云层数上限为 2。65 项 Java 测试和完整构建通过，已部署 `caustica-0.4.4-planar-cloud-test.jar`，SHA-256 `BDE4CC9977A948D2C1A9EF323D6F6D12E0925229939D737BF545D8C94EF47CFC`；实机帧时与观感待复测。
- 2026-09-29 体积云逐地点云影：修掉将玩家附近云透射率写入全局太阳光的路径；每个地表/粒子/体积光着色点沿其世界坐标至太阳积分云密度，云影不随相机移动。体积云改为可选 1–3 层（默认 2 层），独立 8–64 次视线采样（默认 24），低/中/高层分别采用积云塔与薄砧、碎云、卷云拉丝，结合 3D FBM、细胞侵蚀、风切变和缓慢生成消散；加入 Beer–Lambert 吸收、HG 前向散射、云内近似遮光和银边。65 项 Java 测试及完整构建通过，已部署 `caustica-0.4.4-cloud-shadow-test.jar`，SHA-256 `798401E6EB61D9B644E3F13B667AD73F4D5156F8C0BE697164E3F41864AE623C`；游戏内云影、形态和帧时待复测。
- 2026-09-29 体积云反馈修正：云密度场不再按高度大幅横移，云顶轮廓随云团强度变化，远处斜视增加自适应采样；首段相机射线命中地形时也绘制前方云层。体积云模式下地面直射光固定从云底下方采样，不随相机升高突然变亮。65 项 Java 测试及完整构建通过，已部署 `caustica-0.4.4-cloud-fix-test.jar`，SHA-256 `D1AEBD9B03D9D4260E5D7E3F8C61170205228EC67BBF6D2740DE173665BCE609`；游戏内画面与帧时待复测。
- 2026-09-29 体积云开发：参考 ITRP 的云层密度步进与晴雨覆盖分离方式，为现有天空 miss 着色增加可选的有限厚度体积云；设置包含开关、8/12/16 次采样质量、覆盖率、密度和风速。默认保留原平面云，避免现有画面与帧时突然改变。相机朝日月方向的直射光使用对应云层透射；65 项 Java 测试和完整构建通过，`caustica-0.4.4.jar` 已部署，SHA-256 `CF1FD2907EC32F187E5DADD3D9CE1650457E4DE752059DC8CE096664BAEABC2E`。云形、性能和日月遮挡待游戏内验证。
- 2026-09-29 WG-056 移动画质问题已归档为后续统一优化：关闭 DLSS 光线重建时原始光追噪点不可用；优先核验反射/透射运动 Guide 与透明物输入，再评估定向采样质量，暂不做虚假的时间累积强度设置。
- 2026-09-29 移动画面诊断中：当前玩家测试配置为景深关闭、手动曝光、DLSS 光线重建质量档及帧生成开启；主视线/运动 Guide 固定一次，`SPP` 仅增加后续路径。视频设置新增光线重建与帧生成开关，方便同场景区分时间重建和生成帧；65 项 Java 测试及 Shader/SPIR-V 验证通过，诊断包已部署。WG-056 尚未完成游戏内对照，水面反射和暗处稳定性未宣称修复。
- 2026-09-29 雨与景深修正：自动景深在准星及附近四个深度点取中值，减少雨丝掠过中心造成的瞬间跳焦；雨柱半宽 `0.20→0.12` 格。移除多余的 X 缩放复位键，仅用可重绑定的 C 键切换。固定焦距的远景微缩模式不变；65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过，测试包已部署，游戏内效果待验证。
- 2026-09-29 景深/缩放/雨丝试验：普通景深与前景弥散圆扩散均增加可选 `120` 次采样上限（含 `80/64` 过渡档），默认仍为 `16/8` 次；缩放键 C 改为按一次开启/再按关闭，新增可重绑定 X 键一键恢复正常视角，缩放倍率和 Shift＋滚轮焦距操作保持。雨柱半宽 `0.35→0.20` 格、纹理纵向密度 `0.25→0.45`，雪不变。65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过，测试包已部署；实机画面和极高采样帧时待验证。
- 2026-09-28 远景微缩景深再调校：远处失焦半径改为有界逆距离响应，避免天空和远方树林持续过度模糊；在原同深度模糊外增加近景弥散圆扩散，独立质量 `4/8/16/24` 次采样。启用远景微缩时按住缩放键（默认 C）＋Shift＋滚轮可调 `8–512` 格对焦距离，普通 C＋滚轮仍调缩放倍率；松键后写入配置。65 项 Java 测试、Shader 编译与 SPIR-V 验证通过，测试包已部署；实机效果与帧时待验证。
- 2026-09-28 景深轮廓降噪与缩放：景深采样档位扩为 `8/16/32/48`，模糊盘改成固定对称采样，并双向筛掉跨深度断层的颜色；用于缓解远景微缩模式下边缘噪点与闪烁。新增默认 C 的按住缩放键，控制设置可改键位；视频设置倍率 `1–8×`，按住时滚轮微调并保存。只缩放世界相机，手和 HUD 不缩放。65 项 Java 测试、全 Shader 编译及打包核对通过，测试包已部署；游戏内轮廓效果、缩放兼容性和帧时待验证。
- 2026-09-28 远景微缩景深：在既有准星自动对焦之外新增固定对焦模式与 `8–512` 格焦距，默认 `96` 格；沿用默认关闭的总开关、`0–200%` 强度和 `8/16/24` 次采样质量。按当前投影的反向深度比例计算远景失焦，普通模式算法不变；65 项 Java 测试、全 Shader 编译及打包核对通过，测试包已部署。游戏内画面及帧时待验证。
- 2026-09-28 景深与墙面雨痕：新增默认关闭的准星自动对焦景深、`0–200%` 强度和低/中/高 `8/16/24` 次采样质量；在 HDR 映射前使用放大后画面与反向深度，仅作用于世界，不模糊 HUD。露天侧面另加随降雨向下移动的细雨痕，停雨后流动停止、湿膜继续干燥。65 项 Java 测试、完整构建与 Shader 编译通过；游戏内观感和帧时待验证。
- 2026-09-28 雨天侧面与连接纹理修正：露天实体方块侧面使用向外相邻空间的天空可见性产生较薄湿膜，侧面不生成积水；实体块上的裁切层连接纹理与底材同样受雨，伸出源方块的顶点按实际相邻列采样。65 项 Java 测试、完整构建与打包 Shader 核对通过；新测试包已部署，游戏内观感待确认。
- 2026-09-28 ESC 返回后画面错乱仍未解决：修补输出图像重建时的描述符重绑后，17:14 截图再次出现大块紫黑纹理；缩放窗口可恢复。原句柄复用是假设而非已证实根因，后续排查暂停/恢复的图像绑定与同步，见 WG-047。
- 2026-09-28 雨天地面过渡：原地形整块 `canSeeSky` 标志造成屋檐/树荫边界的干湿硬切；现将相邻地面角点的天空可见性平均并按命中位置插值，湿膜、积水和涟漪同步渐变，不增加像素阶段天空射线。参考 ITRP 的位置相关湿润度调制思路；用户反馈当前测试版效果可接受，其他场景与帧时尚未全面验证。
- 2026-09-28 水体调校分支 `codex/water-caustics-0.4.4`：增强短波波峰的二维弯曲，扩大并旋转焦散细节的解析变形；浅水焦散增亮、3–5 格深水峰值收敛。水体基础吸收改为偏青蓝的光谱比例，水雾调为较克制的青绿色，保留透明度与生物群系控制。61 项 Java 测试、全 Shader 编译及 `assemble` 通过；测试包 `caustica-0.4.4-water-caustics-test.jar` 已部署，SHA-256 `19B252419E57F4AC0C9EC5C534DA8DBCA4CB7BF8A4F377D9C515061C2A2283BD`。旧水体源码契约仍有 6 条过时断言，旧天气契约仍有 8 条过时断言；游戏内色彩、运动与帧时待验证。
- 当前阶段：已接入资源包高度图 POM，并在本分支调校水体和焦散；版本号仍为 0.4.4。POM 与水体游戏内画面、GPU 帧时待验证。
- 2026-09-27 帧率排查中：历史日志证实切换 DLSS 后同分辨率可持续约 30 秒低帧；将重建时 10 张图像的布局初始化合并为一次 GPU 提交，减少切换瞬间的同步等待。诊断包复现：2560×1410 DLAA 约 3–5 实际帧/秒，GPU 100%、显存 7664/8188 MiB，FG 获取/插帧的持续耗时很小；关闭 Reflex 后仍连续约 90 秒为 4 帧，排除其为该场景主因。新交换链复用旧句柄时跳过 Reflex 设置与重建图像前旧 NGX 特性未释放已修正；显存和 POM 的持续负载仍待定位。
- 修正版游戏复测：2560×1440 首次均衡约 38.7 帧，经历质量与 DLAA 后均衡降至约 11.8 帧、性能约 16.9 帧，说明修正版尚未消除高档位后的持续降帧。下一步同步记录 GPU 总显存与档位切换时间；Windows WDDM 的总显存读数并非 Caustica 独占用量。
- 后续控制测试：DLAA 2560×1410 下游戏进程专用显存约 6380 MiB、实际约 11 帧；切回质量后先约 6460 MiB / 19–21 帧，约 10 秒后降至约 5860 MiB / 25 帧，均衡最终约 32–38 帧。两轮均见显存高位与短暂低帧相关；未证实显存耗尽或具体保留方。新增输出重建时 VMA 显存快照供下一轮定位，POM 基线帧率差距尚未优化。
- 雨天改进已部署测试：雨丝和落地溅射均改为中性灰，后者保留原贴图轮廓并使用较低随机透明度；露天朝上不透明地面下雨即出现少量积水，随后约 75 秒扩展到全湿，停雨约 120 秒干燥；湿膜改变粗糙度、法线和反射，降雨时才有涟漪。时间同步回拨不再清零湿润度。沿用地形构建时的天空可见性，避免首版 closest-hit 内联查询引发的设备丢失；雪地不积雨水。太阳与月亮圆盘在云下按云光学厚度进一步衰减；游戏画面、稳定性和帧时待复测。
- 体积光调校中：空气光束与大气雾开关解耦，四次遮挡采样集中到相机附近 96 格并增强定向散射；水下保持八次采样。新增独立的“体积光吸收率”`0–200%`，默认 `100%` 保持上一版光束，调低让空气和水下光束更亮、更长，调高则更快衰减；不改变原雾色、直达水体透明度或采样次数。画面和帧时待实机复测。
- 雪天改进中：雪花从两张全高固定平面改为最多三段连续的 X/Z 弯曲漂移，各雪柱独立相位，附带逐顶点运动向量；纵向 UV 已修复上飘，雪片缩小约 20%、调为更灰且更轻透。雨柱未修改；雪天画面与帧时待实机验证。

## 资源包视差（2026-09-21）

- 视频设置新增“视差遮蔽映射”开关（默认开）和“视差深度”`0–200%`（默认 `100%`），支持保存；配置键为 `composite.parallax`、`composite.parallax-depth`。
- 使用 LabPBR `_n.png` Alpha 高度，白色为表面、黑色为最深；`100%` 对应纹理尺度的 `25%` 深度。颜色、法线、AO、粗糙度、金属度及自发光统一使用偏移 UV。
- 仅作用于带法线/高度图的不透明实体地形；水、玻璃、镂空植物、实体和粒子不启用。原版无高度图材质保持原样。当前不改变几何轮廓、射线命中距离和阴影几何。
- 步数按视线跨过的高度纹素自适应，最多 `128` 层、`5` 次交点细化；远处/掠射角渐退，退化 UV/三角形安全回退。纹理内循环及覆盖三线性高一级 mip 的边界保护避免采到邻图。
- `WorldPush.flags` 的 bit 8 和 bits 16–23 发布开关/深度；ABI 仍为 `672` 字节，水体参数和射线拓扑不变。
- 2026-09-22 验证：直接执行生产 Slang 的 `23` 项 CPU 检查通过，材质/POM JUnit `29/29` 通过；全量 Java 为 `75` 项、`64` 通过、`11` 失败，失败均是既有焦散缺失 API/冻结候选。Java、测试源码、生成 ABI 及全部 Shader 编译通过，大气/天气契约通过，独立代码复查通过。
- 既有水体契约仍报 WG-032 三项缺失 API 和未完成 round-3 的 I1 probe；生产 `water.slang` 与交接哈希一致。
- 2026-09-22 首版 POM 测试包为 `caustica-0.4.4-pom-test.jar`，SHA-256 `485390D7AC497850402A999677B7A75CDA41FF0FEB52E0D495AFE2D97BE43398`；现已禁用保留。
- 2026-09-27 画面反馈修正：材质页独立使用线性过滤，平滑高度采样；POM 命中点沿主光源计算局部自阴影，并为深缝增加有界遮蔽。颜色图仍使用原采样器，材质/射线 ABI 不变。Slang 数值检查 `28/28`、全部 Shader 编译和材质聚焦 JUnit 通过；运动闪纹、阴影与帧时待新包游戏内复测。
- 2026-09-27 侧壁薄片修正：交点处用高度梯度与三角形 UV 度量重建侧壁法线，并按实际跨越纹素提高首交点追踪精度；`35/35` 项生产 Slang 数值检查、全 Shader 编译、材质聚焦 JUnit 与 `assemble` 通过。侧壁游戏画面及 GPU 帧时待复测。
- 当前测试包（2026-09-30）已部署至 `E:\Minecraft\.minecraft\versions\caustica_test\mods\caustica-0.4.4-cloud-temporal-test.jar`，SHA-256 `43741DA36387BACFAE23A91C5635EA3B1C931AC608189982975F376192C54DA2`；旧包已禁用保留，目录内仅一个 Caustica JAR 启用。67 项 Java 测试、完整构建及 22 个打包 SPIR-V 核对通过；云影画面与帧时、全屏 jitter、移动反射/暗处稳定性需实机验证，ESC 错乱仍未解决。部署前现场为 `fog-settings-test` 启用、`sunrise-fix-test` 禁用，与较早部署记载不符；本条以实际核验结果为准。
- 本地源包为 `build/libs/caustica-0.4.4.jar`，内嵌版本 `0.4.4`；`assemble` 成功，已核对最新水体 Shader、类及 DLSS 库。
- 后续每次生成新的可用 JAR 后自动部署至同一测试实例并禁用旧 Caustica，用户已持续授权；保留旧文件和其他 Mod。
- 待游戏验证：带高度图资源包的砖石近景、斜视/远景渐退、深度 `0/100/200%`、图集接缝、反射、DLSS 运动稳定性与 GPU 帧时。

## 当前实验分支 Task 1

- 新增持久化 Water Transparency `0–200%` 滑杆，默认 `100%`；`WorldPush.waterTuning.y` 每帧发布，ABI 总长与既有偏移不变。
- Pass A、Pass B 与 Transmission Guide 共用透明度有效消光和真实段距离；非水路径保持基础消光。Water Fog Strength 仅调节 `0.018 × clamp(strength, 0..2)` 的翠绿/青蓝散射与丁达尔光束，不再改变直达水体能见度。
- CPU 锚点覆盖生物群系色 `(0.25, 0.46, 0.90)`、透明度 `0/100/200%` 与深度 `1/5/10/20m`；聚焦水体 JUnit、两份源码契约、强制 Shader 编译、ABI 与射线调用拓扑验证通过。
- 尚未完成：透明度 `0/100/200%` × 深度 `1/5/10/20m` × 水雾 `0/100/200%` 的游戏内画面、运动连续性及 GPU 帧时测量。

## 0.4.4 开发状态

- WG-029：水下焦散仅以钳制后的 `worldPush.sunDir.w` 调制其相对中性值的偏离；太阳昼夜因子为零时立即返回 `1.0`，不削弱月光辐亮度、可见性或完整 NEE 项。
- WG-030：Water Fog 开启且当前介质为水时，`clamp(strength, 0..2)` 缩放 `WATER_SCATTERING_COEFFICIENT` 并加入有效消光；清水基础吸收保持不变，但深水透射会随强度提高而降低。
- Pass A、Pass B 与 Transmission Guide 继续共享同一有效消光；游戏内昼夜、水雾 `0/100/200%`、运动、生物群系、画面和 GPU 帧时验证待完成。
- 两份源码契约、51 项 JUnit、强制 Shader 编译和完整离线构建通过；`caustica-0.4.4.jar` 为 `21,092,688` 字节，SHA-256 `1ADB0984DE035E87CDE3FC8B07496CED51F238F2875D0F5999A8175F2CFBB7D2`，内嵌版本为 `0.4.4`。

## 0.4.3 开发状态

- 基础水体吸收校准为 `(0.118, 0.052, 0.058)`；Water Fog Strength 只调节翠绿至青蓝散射，不再改变直接 Beer-Lambert 吸收。
- 焦散新增六层仅供焦散使用的短波细节谱及解析二维 warp；基础波与细节梯度在统一增益/坡度限制前合并，并将 Jacobian 差分尺度与 LOD footprint 分离。
- 固定 CPU 镜像回归覆盖峰值密度、方向熵、各向异性、自相关、脊线半峰宽、峰间距、能量范围、确定性、时间连续性和世界重基准不变性。

## 0.4.2 状态

- 深水基础吸收更新为 `(0.120, 0.095, 0.105)`；水体生物群系吸收和中性浑浊消光接口保持不变。
- 视频设置新增持久化的“水波幅度”滑杆，范围 `0–200%`，默认 `100%`；每帧通过 `WorldPush.waterTuning.x` 发布。
- 水面/反射使用十二层波，折射使用低频有界八层波，物理焦散使用十二层波；三者按独立 gain 与坡度上限消费同一幅度。`0%` 回退到几何法线并输出中性焦散。
- Pass A、Pass B 与 Transmission Guide 复用 `waterRefractionNormal`；上一帧仅全反射时采用保守 motion 回退，不增加 `traceGuide`、`traceRadiance` 或 `visibility` 调用。
- Transmission Guide 在每次有限命中后按真实 `payload.hitT` 推进 ray cone，并为当前/上一帧方向分别计算水体 footprint，与 radiance 路径保持相同折射 LOD。
- 已完成自动验证：两个源码契约通过；离线 Gradle `generateShaderRecords compileJava test compileShaders build` 通过，JUnit 为 `45 tests, 0 failures, 0 errors, 0 skipped`；已生成 `build/libs/caustica-0.4.2.jar`。
- 已完成截图验收并确认失败：水体整体偏黑失色，焦散亮纹规则、稀疏且近似平行。根因尚未诊断；水波幅度 `0/100/200%`、运动连续性、previous-only TIR 回退和 GPU 帧时仍需系统实机测试。

## 0.4.1 状态

- 视频设置提供独立的“大气雾”“体积光”开关及 `0–200%` 大气雾强度。
- 空气介质使用解析指数高度雾；首个相机空气段使用固定四层太阳/月亮可见性采样形成体积光，后续路径不重复采样。
- 天气驱动世界锚定动态厚云片、天空、天体与直射光；晴、雨、雷及真实闪电信号具有不同照明反馈。
- 仅在 RT 确认取消 vanilla level renderer 后捕获不可变雨雪柱快照。
- 雨雪转换为 terrain-rebased 交叉双 quad，复用动态粒子 mesh/BLAS 生命周期并仅参与 primary ray。
- 独立 rain/snow 纹理使用安全 bindless slot；any-hit 将纹理 alpha、天气强度及 vanilla 距离淡出结合。
- 水体吸收与浑浊消光提高，深水可见度降低，并保持浅水琥珀到深水翠绿蓝青的层次。

## 已移植

- Pass B 对命中段和有限天空段统一应用当前介质 Beer-Lambert 衰减。
- Transmission Guide 对每段传播应用当前介质衰减。
- 移除 Guide 的玻璃界面重复染色。
- 水体折射使用由几何法线构建的低频有界八层波法线；`0%` 回退到几何法线。
- 水面 Fresnel、反射、反射引导和焦散继续使用动画波浪法线。
- 折射失败/全反射时强制反射，不更新介质栈。
- 水面与焦散共享统一的 12 层非谐波解析频谱；各层使用独立方向、相位和二维波峰弯曲，并保留 footprint LOD。
- 水下物理焦散使用十二层波的 Jacobian 聚焦，并保留稳定主光方向与深度/角度淡出。
- 近岸焦散使用更小的深度自适应采样，并只增强相对中性聚焦的浅水对比。
- 水体使用红强、蓝略强于绿的光谱吸收，以及由浅水琥珀过渡到低饱和翠绿蓝青的散射。
- 视频设置提供默认开启的“水体雾气”；关闭后仅移除水中散射，保留随深度增强的光谱吸收。
- 水中方向散射使用 8 层、最大 48 方块的视线积分；各层独立查询太阳/月亮遮挡与入水光程，并逐帧抖动后交给时间重建收敛。
- 视频设置提供 0–200% 水雾强度；清水基础吸收不变，但启用 Water Fog 时强度同时缩放翠绿/青蓝散射及其中性散射消光，因此会降低深水有效透射。
- Pass A、Pass B 与 Transmission Guide 共用同一有效消光，避免水底可见度和重建引导不一致。

## 明确未移植

- `minecraft:light` 专用点光源表及相关采样。
- 离线 FP32 累积和冻结状态机。
- 旧静态/CDF 光源基础设施。
- 旧版单体 `world.rgen.slang` 和旧材质 ABI。

## 后续目标

1. 游戏内验证 0.4.4 昼夜焦散与水雾强度 `0/100/200%` 的基础吸收不变性、深水有效透射、翠绿/青蓝水色、静止/移动连续性和 GPU 帧时。
2. 复测深水层次、previous-only TIR motion 回退，以及晴/雨/雷/雪场景的画面连续性。
3. 对比大气雾/体积光开关与 `0/100/200%` 雾强度，检查室内外光柱、运动稳定性和 GPU 帧时。
4. 单独修复染色玻璃仅在移动时出现的明显拖影。

## 验证状态

- 移植契约测试：通过。
- Atmospheric volume/weather 契约：通过。
- Shader 编译：通过。
- 0.4.1 Java、Shader、完整 JUnit（45 tests，0 failures/errors/skipped）及 focused 雨雪测试：通过。
- NGX shim：已生成。
- 0.4.1 完整 Gradle 构建：通过；`build/libs/caustica-0.4.1.jar` 已生成。
- 0.4.0 JAR：已完成完整构建。
- 0.4.1 JAR：已完成完整构建。
- 0.4.1 游戏内视觉与性能验证：待执行；自动测试不能替代实际画面和帧时测量。
- 0.4.2：wavefront water/glass 与 atmospheric volume/weather 源码契约通过；离线完整 Gradle 构建通过，JUnit `45/0/0/0`，`build/libs/caustica-0.4.2.jar` 已生成。
- 0.4.3：两份公开源码契约、50 项 JUnit、强制 Shader 编译和完整离线构建通过；`caustica-0.4.3.jar` 为 `21,089,743` 字节，SHA-256 `B62EAAA522520DEFEAC594DC7699086FEDB7386FD1092484B88C40042FBCE8C9`，内嵌版本为 `0.4.3`。
- 0.4.3 参考画面目标与 GPU 中位帧时增幅 `<=5%` 尚未实机确认；构建产物不纳入源码分支。
- 0.4.4：两份公开源码契约、完整 JUnit `51/0/0/0`、强制 Shader 编译和完整离线构建通过；WorldPush ABI 为 `672` 字节，既有槽位偏移经复核保持 `384/388/392/396`、`curViewProj=400`，全局调用数保持 `traceGuide=2`、`traceRadiance=2`、`visibility=6`。
- 0.4.4 游戏内昼夜、水雾 `0/100/200%`、运动、生物群系、画面与 GPU 帧时验证待执行；构建产物不纳入源码分支。
