# Caustica 26.3 间接光照优化候选

源码基线为 `da8c32c`。前次 RTX 4060 Laptop 的一个 1080p 俯视样本中，间接阶段约 18.74 ms。上一轮的轻量天空 miss 收益集中在第一遍。间接阶段负责终点着色、后续反弹、日月显式采样、发光方块 RIS 和介质积分，本轮逐项量测这些工作的成本。[前次俯视基线](2026-11-22-orion-native-architecture.md#第一遍射线的实测) · [间接入口](../../shaders/world/world.rgen.slang#L47)

## 同进程实机定位

固定同一片森林和山谷的 54° 俯视镜头，冻结世界，每组固定日夜时间。RTX 4060 Laptop，1920×1080 输出、960×540 DLSS 输入，关闭补帧、Reflex 和 DH。用每次试验前后的基线按时间插值，取三组差值的中位数。GPU 时间来自间接阶段时间戳，帧率来自 JFR 帧开始间隔。当前基线白天为 12.18–12.90 ms，夜间为 11.82–12.49 ms。

| 单项开关 | 白天间接 GPU 时间变化 | 夜间间接 GPU 时间变化 |
| --- | ---: | ---: |
| 空气雾关 | −4.97 ms | −4.99 ms |
| 反弹上限 4 → 3 | −4.11 ms | −4.06 ms |
| 反弹上限 4 → 2 | −4.46 ms | −4.00 ms |
| RIS 候选 8 → 4 | −0.26 ms | −0.67 ms |

反弹上限 4 → 3 同时将俄罗斯轮盘的起点从第 2 弹提前到第 1 弹，以上收益包含两项影响，且每次续射还会做雾积分。下一项反弹实验固定上限 4，只对空气中的连续漫反射提前轮盘，仍以存活概率补偿通量。这样可以量到提前终止的收益，并用夜间噪声、亮度和水面倒影约束画质。[轮盘起点](../../shaders/world/world.rgen.slang#L59) · [通量补偿](../../shaders/world/world.rgen.slang#L492)

## 空气雾是当前优先项

对白天同镜头再交错测三组，关闭流动雾团使间接阶段减少 4.47 ms，关闭局部室内抑雾减少 1.09 ms，两项同时关闭减少 5.38 ms。日志确认遮蔽场 384 个砖块均为全露天。抑雾开关的差值涵盖砖块遍历和积分分段，以此选择快路径后还需要单测等价版本。流动雾团在每个积分区间运行四点求积，采样粗、细两级三维噪声。体积光的四条遮挡射线有独立开关和相机段预算。[雾积分入口](../../shaders/world/air_volume.slang#L53) · [遮蔽场遍历](../../shaders/world/air_field.slang#L43) · [雾团求积](../../shaders/world/air_noise.slang#L62)

把四点坐标移出循环，并在粗噪声已决定饱和值时跳过细噪声。原型的 1278 个数值案例、20448 个输出浮点数与基线逐值相同。三组实机间接阶段差值为 −0.20、+0.28、+0.18 ms，收益不稳定。两点求积原型也通过这组数值测试，对高精度参考的最大绝对透射率误差为 0.000767，原四点为 0.000038，测试允许 0.003。这是有限路径样本，游戏验收仍需覆盖低空移动、阴雨和封闭空间。[数值验收](../../scripts/test_fog_puffs.py)

| 雾气开启时的白天原型 | 间接 GPU 时间变化 | 帧间隔 P50 / P95 变化 | 渲染帧率变化 |
| --- | ---: | ---: | ---: |
| 第二遍均匀区间的流动雾团改用两点求积 | −1.70 ms | −1.65 / −3.02 ms | +5.81 FPS |
| 全露天时跳过遮蔽砖块遍历，按原三个区间积分 | −0.01 ms | −0.22 / −0.58 ms | +0.42 FPS |

两种原型在同一进程交错运行，每种三组。两点原型的间接阶段差值为 −1.70、−1.38、−1.74 ms。露天快路径在 1278 个全露天数值案例中的光学结果与基线一致，字段读取上限从 16 次降至 0 次，其实机间接阶段差值为 −0.01、−0.57、+0.07 ms。关闭局部抑雾的较大差值还包括同一段雾的分段方式变化。[遮蔽场积分](../../shaders/world/air_field.slang)

优先验证两点求积在普通漫反射路径上的效果，第一遍、镜面和折射路径用四点，混合遮蔽格继续用原积分。白天俯视的研究版在第二遍的所有适用区间运行两点，收窄之后需要重测收益。验收镜头包含低空平移、阴雨浓雾、穿门窗和水面倒影。接下来再独立测提前漫反射轮盘，避免把两项收益相加估计。实验数据保存在本机 `build/research-indirect`，其中 `indirect-summary.json`、`fog/fog-summary.json` 和 `fog/followup/followup-summary.json` 包含各测量区间、阶段样本数和配对差值。

## 质量设置与底层对照

26.3 的「视频设置 → 雾气与体积光 → 间接雾团采样质量」提供高质量和性能。默认高质量是四点，性能档对纯漫反射链上的空气雾段采用两点。视线、手部、镜面与介质路径使用四点。两种积分共用采样循环，沿用既有 WorldPush 布局与运行时切换。实机核验了菜单组、缺项默认值和 TOML 保存。[质量选项](../../src/main/java/dev/comfyfluffy/caustica/client/RtVideoOptions.java) · [续射选档](../../shaders/world/world.rgen.slang)

最终 JAR 在同一 1080p 俯视镜头做了三组交错。性能档间接阶段少 0.425 ms，渲染帧率增加 1.00 FPS，帧间隔 P50 和 P95 分别少 0.303 和 0.318 ms。此前 1.70 ms 的研究版覆盖第二遍更多路径。这里的帧率结果来自关闭 DH 与补帧的固定镜头。

前次 26.2 同镜头对照先从原始 0.1.1 的 62.8 FPS 降到接入 DH 前的 49.5 FPS，再降到关闭 DH 的 38.1 FPS。原版采用单遍世界射线，后来引入单独的引导阶段与发光方块 RIS。当前 26.3 关闭雾、体积光、云、水面与水雾效果、视差、景深及 DH 时，首遍、间接、TLAS 和 DLSS 重建约为 1.04、5.88、0.19、2.90 ms。再关 RIS 的同包对照，间接阶段少 1.07 ms。两次实验分别使用各自的 Minecraft 版本与镜头。[26.2 历史基线](2026-11-21-version-performance-regression/README.md) · [单遍与双遍源码对照](2026-11-21-version-performance-regression/compiler-study.md)

同一 26.3 Vulkan 进程中，两组都关闭雾与体积光，保留 8 个 RIS 候选。将雾积分在编译期替换成相同的恒等输出后，首遍和间接的非调试 SPIR-V 指令数从 128582 和 135423 降至 36451 和 43315。三组实机差值的中位数分别为首遍 −0.245 ms、间接 −0.682 ms、帧间隔 P50 −0.861 ms、渲染帧率 +8.725 FPS。这验证了本镜头里运行时关闭功能仍有结构开销。优先验证受控的 Shader 专用化和缓存，其次量重复首命中与材质解析。原始对照保存在本机 `build/indirect-fog-quality` 的 `live-final-summary.json` 和 `core-ab-summary.json`。[Khronos 专用化常量说明](https://docs.vulkan.org/samples/latest/samples/performance/specialization_constants/README.html)

## 1. 保留 RIS 胜出样本已算出的贡献

`risInitial` 逐个计算候选的未遮挡 RGB 贡献和目标权重，选中时保存位置、灯法线、亮度和面积。`shadeReservoir` 随即用同一接收点和同一灯样本重算 RGB，再发一条遮挡射线。可将胜出样本的 RGB 随位置保留，替换随后只供重算使用的灯法线、亮度和面积字段。保持候选数、局部与全局混合 PDF、随机数调用、SSS 和粒子双面分支，以及最终阴影偏移和透射计算。这一步既适用于普通表面也适用于粒子。每个有效 reservoir 省一次几何项和 BRDF 或 SSS 求值，收益取决于有效 reservoir 数和编译后寄存器占用。[候选求值](../../shaders/world/lighting.slang#L43) · [胜出样本](../../shaders/world/lighting.slang#L263) · [最终阴影](../../shaders/world/lighting.slang#L297) · [粒子调用](../../shaders/world/world.rgen.slang#L293) · [表面调用](../../shaders/world/world.rgen.slang#L411)

本轮候选数减半的收益小于雾积分和反弹预算，胜出贡献复用适合后续在灯密集的场景独立测量。使用固定种子比较选中位置、最终权重、无阴影贡献和 HDR 输出。此前共享 64 项候选池让局部照度波动增加约 12%–13%，256 项在高灯数分散命中时增加了耗时。[候选池对照](2026-11-22-ris-presampling.md#方法)

## 2. 复用首遍已解析的不透明命中

Caustica 的首遍 guide 射线与相机辐射射线共用 radiance 命中组，普通地形命中会插值、取材质图集与 LabPBR、按条件做 POM。首遍只在每像素的 48 B 续射记录保存射线、通量和介质状态等，间接阶段在每个样本重新发相机射线并解析普通表面。可先实验把首个近景不透明命中的着色字段交给间接阶段，并把新增缓冲的写读与首遍时间计入总成本。原记录对方向作八面体量化，首遍原方向和间接阶段解码后的方向在轮廓、透明裁剪和细纹理处可能取得不同结果。先用调试臂比较两条现有命中的距离与材质字段，再用同一射线参数比较重射与传递结果。水面与玻璃的分支续射、第一人称、粒子、天空、DH 原生与远景权属均走原路径，透明裁剪继续由既有 any-hit 决定。[首遍命中](../../shaders/world/world_primary.rgen.slang#L55) · [命中组](../../shaders/world/trace.slang#L100) · [材质解析](../../shaders/world/world.rchit.slang#L512) · [透明裁剪](../../shaders/world/world.rahit.slang#L210) · [打包方向](../../shaders/world/segment.slang#L92) · [间接续射](../../shaders/world/world.rgen.slang#L90)

Orion 的 K1 将普通不透明命中的距离与身份写入像素和样本对应的记录。K2 读取后内联解析材质，实际启用的跨阶段复用让太阳阶段解析一次，后续局部光与间接阶段读回材质字段。无有效记录时重新解析。宿主默认开启复用，其源码备注记载对应的 `trace` 对照节省 0.74 ms。该量级属于 Orion 自身实验。分阶段有助于减少材质分歧和活跃状态，额外写读的代价需要在 Caustica 测量。[Orion 交接记录](<F:/mygit/orion-main/cpp/shaders/rgen_k1_landing.glsl:69>) · [Orion K2 解析与复用](<F:/mygit/orion-main/cpp/shaders/rgen_main_body.glsl:538>) · [Orion 宿主默认值与记录](<F:/mygit/orion-main/cpp/backend/Settings.cpp:538>) · [Laine 等的 GPU 波前论文](https://research.nvidia.com/publication/2013-07_megakernels-considered-harmful-wavefront-path-tracing-gpus)

## 3. 测出反弹长尾再调整漫反射续射

Caustica 在 `bounce <= maxBounces` 的最后一个顶点仍计算局部光，随后停止续射。SSS 仅在间接阶段前两次命中生效，合格表面的 RIS 候选数随设置。普通表面和介质分支已使用通量最大分量决定俄罗斯轮盘的存活率，存活时除以该概率。Orion 用独立漫反射计数，对较远主命中限制漫反射弹数，水和玻璃保有独立界面计数。Orion 的轮盘同样补偿存活通量。[Caustica 路径循环](../../shaders/world/world.rgen.slang#L58) · [介质轮盘](../../shaders/world/world.rgen.slang#L240) · [终点及表面轮盘](../../shaders/world/world.rgen.slang#L450) · [Orion 漫反射距离分档](<F:/mygit/orion-main/cpp/shaders/rgen_main_body.glsl:5542>) · [Orion 轮盘](<F:/mygit/orion-main/cpp/shaders/rgen_main_body.glsl:5804>) · [PBRT 轮盘与方差](https://pbr-book.org/4ed/Light_Transport_I_Surface_Reflection/A_Better_Path_Tracer)

用弹数对照定位成本，同时计数各深度的命中、续射、遮挡与终止原因。硬降低弹数会丢掉长路径能量，适合用作消融。若测到长尾，优先在至少两次连续空气中普通漫反射后调节轮盘，继续以所用存活概率补偿通量。保留全局上限及当前顶点的发光、日月光和方块光，排除水、折射、镜面路径和 DH 交界。用固定曝光的夜间灯房、背光植被与水下镜头检验亮度均值、亮点噪声和运动稳定性。[现行 DH 射线路由](../../shaders/world/world.rgen.slang#L90) · [日月与发光采样](../../shaders/world/world.rgen.slang#L335)

## 4. 从稳定的首个接收面验证局部光历史

Orion 的局部直射默认用单帧 RIS。可选模式会重投影、验证接收面和灯代次、限制历史权重并重新判遮挡。历史偏差修正还可能发额外可见性射线。Caustica 若要以历史换候选数，可从相机直达的不透明首个接收面试起，以深度、法线、运动和灯身份核对历史，失败时恢复完整的新候选数。保留具有全局支持的新样本、当前帧透射阴影以及发光命中抑制的配套逻辑。优先检查转头露出的区域、灯的增删、夜间局部亮度与 DH 交界。动态反弹点缺少对应的稳定屏幕身份，先量重投影通过率、额外访存和遮挡成本。[Orion 默认模式](<F:/mygit/orion-main/cpp/backend/Settings.cpp:341>) · [Orion 历史合并](<F:/mygit/orion-main/cpp/shaders/rt_test.rgen:7638>) · [Orion 最终阴影](<F:/mygit/orion-main/cpp/shaders/rt_test.rgen:7829>) · [Caustica 反弹发光门控](../../shaders/world/world.rgen.slang#L335) · [ReSTIR 论文](https://benedikt-bitterli.me/restir/) · [RTXDI 集成文档](https://github.com/NVIDIA-RTX/RTXDI/blob/main/Doc/Integration.md)

Orion 还提供可选 SHaRC。它稀疏更新世界空间缓存，查询受段长与光束覆盖约束。命中有效缓存时累加辐亮度并结束路径，水和玻璃沿独立分支。类似方案只有在深层漫反射成本可观时值得验证，计时应合计更新、合并、查询与剩余追踪，并测夜间灯变化后的残影和跨面漏光。[Orion SHaRC 开关](<F:/mygit/orion-main/cpp/backend/Sharc.cpp:36>) · [Orion 缓存查询](<F:/mygit/orion-main/cpp/shaders/rgen_main_body.glsl:6855>) · [NVIDIA SHaRC 集成文档](https://github.com/NVIDIA-RTX/SHARC/blob/main/docs/Integration.md)
