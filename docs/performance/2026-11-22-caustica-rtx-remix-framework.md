# Caustica 与 RTX Remix for Minecraft 渲染框架对照

2026-11-22，Caustica `codex/dh-integration`，源码基准 `be141cb`。对照依据为 NVIDIA 官方发布源码、本机已安装配置、Caustica 源码和既有实机采样。

## 对照版本

本机 `RTX` 实例的 Fabric 元数据是 `rtx-remix-renderer 0.1.0-202610230634-170197a`，依赖 Minecraft Java 1.21.1。该构建与 NVIDIA 的 v0.1.0 发布对应。官方仓库开放了 Minecraft 接入和 Remix API，随包固定的 dxvk-remix 运行时源码尚未公开。以下由发布源码核对场景和呈现接口，用公开通用 Remix 的文档解释配置。[NVIDIA 发布](https://github.com/NVIDIAGameWorks/rtx-remix-minecraft/releases/tag/v0.1.0) · [运行时源码范围](https://github.com/NVIDIAGameWorks/rtx-remix-minecraft/blob/v0.1.0/docs/GETTING_STARTED.md#local-runtime-builds)

可复查的本机配置来自 `E:/Minecraft/.minecraft/versions/RTX`。实例的 `rtx.conf` 开启稀疏渲染，质量值为 `0.3`，允许未采样像素复用 RTXDI，并合并初级与次级镜面反照率作为水面重建输入。官方记录了移动和新区块直射光闪烁、复用鬼影以及水下细节的取舍。本机 `user.conf` 还保存了 DLFG 开启、轻量预设、`samplingRate=0.125`、分辨率指数 `0.83`、最大反弹 `8`。公开运行时文档说明采样率可随分辨率缩放。实际生效比例、真实 FPS 和显示间隔仍需同镜头测量。[官方随包配置](https://github.com/NVIDIAGameWorks/rtx-remix-minecraft/blob/v0.1.0/packaging/rtx.conf#L153-L168) · [公开选项含义](https://github.com/NVIDIAGameWorks/dxvk-remix/blob/main/RtxOptions.md)

| 环节 | RTX Remix for Minecraft v0.1.0 | Caustica |
| --- | --- | --- |
| 场景更新 | Java 缓存区块的原生实例，创建或变化时提交。保留的地形实例在没有变更时可复用。[区块管理](https://github.com/NVIDIAGameWorks/rtx-remix-minecraft/blob/v0.1.0/src/main/java/com/nvidia/rtxremix/minecraft/terrain/ChunkManager.java#L1728-L1759) | 近景已有区块构建、独立上传与退役。DH 接入还要处理原生光栅表面和次级光追的几何或列数据，部分补采会请求重新走 DH 上传入口。[GPU 生命周期](../../src/main/java/dev/comfyfluffy/caustica/rt/RtGpuExecutor.java#L108) · [DH 补采](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhLodMeshes.java#L120) |
| 光照工作 | 随包配置启用稀疏采样，并为未采样像素开启 RTXDI 复用。已公开配置能确认采用了跨像素和历史信息的设计方向。[光照配置](https://github.com/NVIDIAGameWorks/rtx-remix-minecraft/blob/v0.1.0/packaging/rtx.conf#L153-L168) · [RTXDI](https://github.com/NVIDIA-RTX/RTXDI) | 首段生成 DLSS 引导和续射。第二段按内部尺寸派发，发光方块 RIS 在符合条件的每级命中独立选候选。[两次派发](../../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java#L1338) · [间接光照](../../shaders/world/world.rgen.slang#L82) |
| 呈现所有权 | Minecraft 的 OpenGL 界面通过外部图像与 GPU 信号量交给 Vulkan 运行时。Minecraft 调用 `remixApi.present`，由同一原生端控制交换链。[Java 入口](https://github.com/NVIDIAGameWorks/rtx-remix-minecraft/blob/v0.1.0/src/main/java/com/nvidia/rtxremix/minecraft/RemixRenderer.java#L1320-L1350) · [外部图像接口](https://github.com/NVIDIAGameWorks/rtx-remix-minecraft/blob/v0.1.0/rtxremix-java/native/include/remix_c.h#L1052-L1084) | 生成帧跟着 Minecraft 的一次 submit，随后在 Minecraft 的真实帧 present 前提交生成帧。额外取图、补帧、真实帧和 Reflex 时间戳分布在不同钩子。[呈现入口](../../src/main/java/dev/comfyfluffy/caustica/rt/RtFramePresenter.java#L30) · [真实帧钩子](../../src/main/java/dev/comfyfluffy/caustica/mixin/VulkanGpuSurfaceMixin.java#L328) |

## 优先切入点

### 1. 降低每个真实帧的次级光照工作

同一镜头的 0.1.1、接入 DH 前的 0.5 和关闭 DH 的 a7bd7 分别为 62.8、49.5、38.1 真实 FPS。换算为 15.92、20.20、26.25 ms。第一段约 4.28 ms 的退化已经发生在接入 DH 之前。此后同包纯近景裁剪把间接光照由 14.73 降到 9.70 ms，真实 FPS 从 34.4 升到 43.2。最早一批旧包缺少相同阶段计时。[三版本](2026-11-21-version-performance-regression/README.md) · [纯近景同包取样](2026-11-21-version-performance-regression/near-only.md)

Caustica 的发光候选从空间格查别名表，再查发光记录。这组访问按命中重复，常用实测档为 12 候选。源码保留了 `5d6bf62` 的历史 GPU 探针记录。当时在 18.0 ms 帧、8 候选下移除这组依赖读取，约省 5.9 ms，次级命中约占 4.3 ms。强行共享随机种子最多省 1.3 ms，还曾出现块状噪点。这是成本归因的旧样本，当前场景预计收益需要重测。[RIS 历史探针和候选循环](../../shaders/world/lighting.slang#L223) · [独立 proposal RNG](../../shaders/world/world.rgen.slang#L60)

- 首选小实验是缓存**同一提议分布的候选表**。保留原始与后续命中的候选数，按格或帧预采样并记录对应概率，像素独立选样。检查加权、方块光可见性和动态 light grid 换代，再测建表加间接阶段总耗时。采样分别覆盖晴天海岸、发光方块密集场景和移动。这样能检验减少重复访存的实际价值。
- 若高反弹漫反射仍占主要成本，试在**次级漫反射**上做带历史有效性判断的稀疏采样。保留主表面、直射遮挡、水的反射和折射的基线预算。历史失效时补算，检查新加载区块、离屏倒影、夜间亮斑和转头鬼影。RTX Remix 的稀疏光照配置给出了可对照的工程取舍。[官方配置](https://github.com/NVIDIAGameWorks/rtx-remix-minecraft/blob/v0.1.0/packaging/rtx.conf#L153-L168)
- 另有首交点复用机会。Pass A 在天空或非水、非介质分支返回原射线段，Pass B 再追同一段完成着色。水和玻璃已沿首界面写出分支。1280×706 时，单支记录每帧 48 字节写加 48 字节读合计约 82.73 MiB 的逻辑记录流量，实际 DRAM 流量需另测。先统计天空、普通不透明面和介质的占比，再用小型命中记录对照两次遍历的代价。比较 GPU 总时间、组栈和寄存器开销，保留现有分派作为基线。已实机启用 SER 与 opacity micromap，复用命中和减少候选访存属于新增工作。[Pass A 返回点](../../shaders/world/world_primary.rgen.slang#L108) · [Pass B 追踪](../../shaders/world/world.rgen.slang#L103) · [记录读出](../../shaders/world/world.rgen.slang#L520)

### 2. 用实际显示间隔定位补帧顿挫

Caustica 的 PresentMon 大窗口样本把相邻显示间隔分成一短一长，二者中位数分别为 1.47 和 81.83 ms，全段 P95 为 88.47 ms。另有 854×480 约 84.9 真实 FPS、约 170 次呈现提交每秒但玩家仍觉卡的反馈。它们是两个采样条件。现有数据支持在高真实 FPS 场景补采实际显示间隔。Java 相对时钟调度包曾明显加重顿挫，已经回退。[显示采样和回退](../compatibility/2026-11-21-dh-resolution-option/README.md)

先在同一路线和窗口测 RTX Remix 与 Caustica 的 FG 开关两组，分别对齐真实帧时间、PresentMon 显示间隔的 P50/P95/P99、丢弃呈现和前台焦点。Caustica 同时记录真实帧和生成帧的 acquire、提交、present 与 Reflex 帧 ID。若真实渲染稳定且已显示间隔持续成对偏斜，再试把两路图像由一个 Vulkan 呈现状态机持有。按交换链代次更新同步资源，用支持的呈现反馈决定时机。RTX Remix 的对照价值在于单一所有权，已公开源码未给出该专用运行时的具体调度算法。[Caustica 额外取图与 present](../../src/main/java/dev/comfyfluffy/caustica/rt/RtFramePresenter.java#L119) · [RTX Remix 呈现入口](https://github.com/NVIDIAGameWorks/rtx-remix-minecraft/blob/v0.1.0/src/main/java/com/nvidia/rtxremix/minecraft/RemixRenderer.java#L1320-L1350)

若差值主要落在补帧推理的 GPU 时间，再核对 Vulkan SDK 可用的补帧模型。通用 Remix 文档把 `litePreset` 对应到轻量模型。Caustica 的 NGX 创建入口传入尺寸、格式和 UI 重合成参数，模型采用库默认选择。测试模型时固定补帧倍数和呈现策略。[Remix 模型选项](https://github.com/NVIDIAGameWorks/dxvk-remix/blob/main/RtxOptions.md) · [Caustica 补帧创建](../../native/ngx_shim/ngx_shim.cpp#L515)

### 3. 给换窗和大场景保留显存余量

最新 f1ffd 客户端的 12:41:46 日志记录 22 页 PBR 图集，2048×2048、三个未压缩 RGBA8 mip 链，合计 1408 MiB。日志同时记录 3816 个 spec 来源和 2666 个 normal 来源。命中着色器按材质标记决定是否读取某通道，分配端对每张逻辑页仍建立三组图像。可在现有打包器上离线统计各通道的面积、重复页和空页，再比较共享默认图像、通道独立排布能够省多少。首验保留原采样精度、边缘 gutter 和 mip 结果。[三组页分配](../../src/main/java/dev/comfyfluffy/caustica/rt/material/RtBlockMaterials.java#L233) · [RGBA8 图像](../../src/main/java/dev/comfyfluffy/caustica/rt/material/RtMaterialPageTexture.java#L39) · [按标记采样](../../shaders/world/world.rchit.slang#L208)

| 基础帧资源 | 1280×706 光追 / 2560×1411 输出的名义大小 |
| --- | ---: |
| 两条 48 B 续射记录的完整容量 | 82.73 MiB |
| 六张 DLSS 引导和 HDR Trace Color | 37.92 MiB |
| 全尺寸 RR 输出和 SDR 显示图 | 41.34 MiB |
| 小计 | 161.99 MiB |

小计按 texel 和 buffer 大小计算，另有对齐、主要渲染目标、DH、NGX、FG、可选 HDR/景深、几何和贴图。作为数量级校验，同次启动 12:41:41 记录的 VMA heap 0 新 allocationBytes 为 168.99 MiB。HDR 与景深关闭时已有 1×1 占位。全尺寸输出重设会等待设备空闲并释放上一代 NGX 历史。它能解释切换处的等待。缩回后的持续低帧还需按同一时间线检查预算、NGX 结果、提交等待与 Reflex。[资源重建和格式](../../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java#L893) · [既有尺寸往返](../compatibility/2026-11-19-rt-resize-recovery/README.md)

当前 VMA 仅启用 BDA allocator 标志。该日志的 heap 0 budget 为 6364.80 MiB，恰为上报 7956 MiB 堆的 80%，usage 与 blockBytes 相同。这是 VMA 无预算扩展时的估算特征。设备支持时打开 `VK_EXT_memory_budget`，按阶段记录驱动估计的用量和预算，用现有 graphics-use 时间线追踪何时能安全回收旧资源。High 的整卡用量曾到 7566 MiB，加上已出现的 NGX 显存不足，使这个调查有明确触发场景，当前数据尚无法确认驱动换页。[VMA 初始化](../../src/main/java/dev/comfyfluffy/caustica/rt/RtContext.java#L125) · [VMA 预算计算](https://github.com/GPUOpen-LibrariesAndSDKs/VulkanMemoryAllocator/blob/master/include/vk_mem_alloc.h) · [High 实测](../compatibility/2026-11-21-dh-native-preset/README.md) · [GPU 资源退役](../../src/main/java/dev/comfyfluffy/caustica/rt/RtGpuExecutor.java#L151)

### 4. DH High 的实机热点仍在原生几何

只开普通 DH 时，同包 Medium→High 的原生不透明索引量约 846 万→4100 万，GPU 时间约 1.40→21.00 ms。间接光照约 7.07→7.30 ms。最新游戏内精简顶点传值对照约慢 0.23 ms，远景光追的 MRT 对照约快 0.11 ms。此前降低捕获尺寸还出现远景模糊。对 High 保留全尺寸，下一项有区分度的实验是用实机顶点缓冲统计朝向分组能安全跳过的索引，同时测顶点、片元调用数和 GPU 时间。光栅裁剪维持相同的几何权属和次级射线覆盖。移动遇到的二次上传可以另外按 DH 区域和代次统计。[预设计时](../compatibility/2026-11-21-dh-native-preset/README.md#同包预设实测) · [精简实测](../compatibility/2026-11-22-dh-opaque-packing/README.md) · [保守索引裁剪](2026-11-21-dh-native-geometry-study.md#保留画质的几何优化验证) · [Radiance 的 DH 接入](../compatibility/2026-11-17-radiance-dh-design/README.md)
