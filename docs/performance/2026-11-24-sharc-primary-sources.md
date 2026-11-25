# Caustica 26.3 的 SHaRC 接入依据

核对日期为 2026-11-24，Caustica 源码基线为 `b0f1330`。NVIDIA 的 SHaRC 1.8.3 用稀疏路径更新世界空间出射辐亮度缓存，再在合格的间接命中处复用路径后缀。26.3 的终止对照显示，普通地形漫反射在灯房中有约 2 ms 的可替代工作，俯视森林约 0.5 ms。缓存自身的运行成本仍待测。[SHaRC 1.8.3](https://github.com/NVIDIA-RTX/SHARC/commit/4e21b585c33c83d723ca9a1e11bbb1090d145793) · [RTXPT 的缓存信号](https://github.com/NVIDIA-RTX/RTXPT/blob/main/Docs/intro/step-5.md#what-the-cache-stores)

## 三个阶段的契约

1. **Update** 在内部渲染分辨率抽取稀疏路径。SDK 建议从每 5×5 像素随机选一条开始，约 4%。RTXPT Intro 使用 4×4，约 6.25%。逐帧改变块内位置。`SHARC_UPDATE=1`，每条路径调用 `SharcInit`。每个命中把该面的局部出射项传给 `SharcUpdateHit`，返回 `false` 就结束更新路径。miss 将这一段的环境辐亮度交给 `SharcUpdateMiss` 后结束。采样下一段后，给 `SharcSetThroughput` 的是该段权重 `f·|n·ω|/pdf`，包含实际使用的波瓣选择和轮盘补偿。SDK 会为保留的上游顶点连续相乘，调用方在下一段把通量和局部辐亮度分别重置为 1 和 0。纯 Lambert 漫反射加余弦采样的段权重为漫反射反照率。Update 读写哈希并原子写入累积数据。库默认从已解析历史重采样，可能在向上游传播历史贡献后提前结束。首轮可关闭重采样以固定训练路径预算，默认保留顶点数会由 2 变为 4。[官方 Update 指南](https://github.com/NVIDIA-RTX/SHARC/blob/4e21b585c33c83d723ca9a1e11bbb1090d145793/docs/Integration.md#sharc-update) · [样本传播实现](https://github.com/NVIDIA-RTX/SHARC/blob/4e21b585c33c83d723ca9a1e11bbb1090d145793/include/SharcCommon.h#L545-L722) · [RTXPT Update](https://github.com/NVIDIA-RTX/RTXPT/blob/main/Docs/intro/step-5.md#training-on-sparse-paths) · [库的传播深度选项](https://github.com/NVIDIA-RTX/SHARC/blob/4e21b585c33c83d723ca9a1e11bbb1090d145793/include/SharcCommon.h#L90-L100)
2. **Resolve** 每槽调用一次 `SharcResolveEntry`，空槽直接返回。用当前与历史的样本数加权合并，限制历史帧权重，按无样本帧数淘汰过期条目。普通模式对已合并槽清零当帧累积，启用响应式光照时由宿主在 Update 前清零整张累积表。相邻层历史混合要传上一帧相机位置。这个阶段会写哈希键、累积和已解析三个缓冲。Vulkan 同队列按初始化清零 → RT Update → Compute Resolve → RT Query 建立读写依赖，同一缓存跨帧复用时也要保护上一帧读取及 Resolve 写入。[Resolve 源码](https://github.com/NVIDIA-RTX/SHARC/blob/4e21b585c33c83d723ca9a1e11bbb1090d145793/include/SharcCommon.h#L826-L981) · [SDK 资源绑定](https://github.com/NVIDIA-RTX/SHARC/blob/4e21b585c33c83d723ca9a1e11bbb1090d145793/docs/Integration.md#resource-binding) · [响应式光照](https://github.com/NVIDIA-RTX/SHARC/blob/4e21b585c33c83d723ca9a1e11bbb1090d145793/docs/Integration.md#responsive-lighting) · [Vulkan 存储缓冲同步](https://docs.vulkan.org/guide/latest/synchronization_examples.html#compute-to-compute-dependencies)
3. **Query** 按集成指南使用 `SHARC_QUERY=1`。在合格命中处用与 Update、Resolve 一致的坐标、网格参数和编码调用 `SharcGetCachedRadiance(params, hit, outRadiance, skipResponsiveLighting)`。只读哈希和已解析缓冲。哈希须命中，已解析样本数须严格大于 `SHARC_SAMPLE_NUM_THRESHOLD`。库默认阈值为 0，RTXPT Intro 为 2。成功后做一次 `L += T_in × L_cache` 并结束路径，失败则继续常规着色和续射。`T_in` 是到达此面的累计通量，包含已计算的当前段透射。采样必须先得到命中位置、法线和资格字段，因而当前射线和这些属性解析仍有开销。[库的阈值与编译选项](https://github.com/NVIDIA-RTX/SHARC/blob/4e21b585c33c83d723ca9a1e11bbb1090d145793/include/SharcCommon.h#L70-L99) · [查询实现与阈值比较](https://github.com/NVIDIA-RTX/SHARC/blob/4e21b585c33c83d723ca9a1e11bbb1090d145793/include/SharcCommon.h#L732-L774) · [RTXPT Query](https://github.com/NVIDIA-RTX/RTXPT/blob/main/Docs/intro/step-5.md#querying-from-the-gi-ray)

默认查询值已含训练所估计的命中面材质响应和该面局部光。查询点的反照率、NEE、RIS 和已包含的发光各只计一次，已完成的路径前缀仍要累加。启用 `SHARC_MATERIAL_DEMODULATION` 时，更新端用正值因子去调制，库查询端乘回。启用 `SHARC_SEPARATE_EMISSIVE` 时，向 `SharcHitData.emissive` 传入应计的发光，库查询端加回。Caustica 的上一顶点 RIS 与直接命中发光有配套门控，首个原型可只查询非发光面，训练后缀沿用原发光门控。训练的漫反射 miss 继续服从 `showCelestial` 的日月盘规则，日月 NEE 会覆盖这个光源。RTXPT Intro Step 6 同样在缓存查询前处理直接命中发光和已有的显式光源采样覆盖。[SHaRC 材质与发光约定](https://github.com/NVIDIA-RTX/SHARC/blob/4e21b585c33c83d723ca9a1e11bbb1090d145793/include/SharcCommon.h#L208-L223) · [库查询端重建](https://github.com/NVIDIA-RTX/SHARC/blob/4e21b585c33c83d723ca9a1e11bbb1090d145793/include/SharcCommon.h#L752-L763) · [RTXPT 去重](https://github.com/NVIDIA-RTX/RTXPT/blob/main/Docs/intro/step-6.md#count-emission-and-the-environment-once) · [Caustica 发光门控](../../shaders/world/world.rgen.slang#L338) · [Caustica 日月盘规则](../../shaders/world/world.rgen.slang#L78) · [发光判定源码](../../shaders/world/lod_emission_policy.slang#L7)

## 26.3 的首个查询位置

从 `tracePath` 内已完成当前段空气与介质贡献、已经识别材质、即将计算该面的发光与显式光源采样处试验。起步只接受空气中的普通静态近景粗糙漫反射面，上一段由漫反射真实发出，且射线段长达到当前命中体素尺度。RTXGI 示例用 `√3 × voxelSize` 和上一波瓣足迹筛选，RTXPT Intro Step 6 的段长阈值为体素边长。Caustica 的 `hitDepth` 从每条首遍终端续射记录的首个命中开始计数，该面需要完整着色。只看 `bounce > 0` 会纳入分裂主路径的终端命中。普通不透明材质类别也会出现在非地形实例上，资格需使用真实几何类别。第一人称、实体、粒子、DH、透射、水、金属、近镜面、SSS 和发光命中先走现有路径。用于帧耗时对照的首版可让现有预算的最后一个着色顶点沿用常规着色，防止该顶点从缓存取到额外的后缀能量。[Caustica 深度与介质](../../shaders/world/world.rgen.slang#L82) · [命中后材质和发光](../../shaders/world/world.rgen.slang#L318) · [几何实例分类](../../shaders/world/world.rchit.slang#L292) · [RTXGI 示例](https://github.com/NVIDIA-RTX/RTXGI/blob/main/Samples/Pathtracer/Pathtracer.hlsl) · [RTXPT 波瓣与段长](https://github.com/NVIDIA-RTX/RTXPT/blob/main/Docs/intro/step-6.md#decide-when-the-cache-is-safe-to-use)

训练与查询都应使用同一稳定空间键。26.3 的 RT 坐标随地形原点重基，直接哈希重基坐标会使历史错误复用或失效。可用整数块或分区锚点配合局部小数恢复稳定位置，或者在实验中随重基清缓存并把恢复成本纳入测量。世界或维度切换、传送和照明突变需要明确的历史失效方式。默认键由量化坐标、距相机的网格层级和法线符号组成，同一格仍可能混合薄墙或材质边界。以无参与介质的场景起测可先量纯表面缓存，加入空气雾后要求训练后缀包含相应散射与透射。[哈希网格实现](https://github.com/NVIDIA-RTX/SHARC/blob/4e21b585c33c83d723ca9a1e11bbb1090d145793/include/HashGridCommon.h#L144-L207) · [Caustica 重基](../../src/main/java/dev/comfyfluffy/caustica/rt/terrain/RtTerrain.java#L82) · [空气与水的段贡献](../../shaders/world/world.rgen.slang#L134)

## 显存、Vulkan 和分发

标准布局每槽 40 B，由 8 B 哈希、16 B 累积和 16 B 历史组成。三块缓冲等容量且初始清零。以下是按槽数计算的逻辑分配，另计驱动分配与调试开销。`2^22` 时 Resolve 单遍遍历哈希就要逻辑读取 32 MiB，速率与实际显存流量由驻留和占用决定。方向编码将每槽升到 64 B，`2^22` 对应 256 MiB。[资源和方向编码](https://github.com/NVIDIA-RTX/SHARC/blob/4e21b585c33c83d723ca9a1e11bbb1090d145793/docs/Integration.md#directional-radiance-encoding) · [缓冲类型](https://github.com/NVIDIA-RTX/SHARC/blob/4e21b585c33c83d723ca9a1e11bbb1090d145793/include/SharcTypes.h#L18-L37)

| 槽数 | 标准布局 | 64 位键加 32 位锁 |
| ---: | ---: | ---: |
| `2^18` | 10 MiB | 11 MiB |
| `2^20` | 40 MiB | 44 MiB |
| `2^22` | 160 MiB | 176 MiB |

原生 64 位键 CAS 需要 `shaderInt64` 与 `shaderBufferInt64Atomics`。关闭 `HASH_GRID_ENABLE_64_BIT_ATOMICS` 时标准键仍为 64 位，更新阶段另用每槽 4 B 的锁。`HASH_GRID_COMPACT=1` 使用原生 32 位 CAS，坐标每轴由 17 位降至 8 位，大坐标和细体素须实测是否混叠。累积用 32 位整数原子加，应记录定点辐亮度的溢出与哈希探查失败。SHaRC 1.8.3 对插入失败安全早停，较早版本有相关索引修复。[哈希宽度与锁](https://github.com/NVIDIA-RTX/SHARC/blob/4e21b585c33c83d723ca9a1e11bbb1090d145793/include/HashGridCommon.h#L56-L85) · [CAS 分支](https://github.com/NVIDIA-RTX/SHARC/blob/4e21b585c33c83d723ca9a1e11bbb1090d145793/include/HashGridCommon.h#L228-L266) · [Vulkan 原子特性](https://docs.vulkan.org/refpages/latest/refpages/source/VkPhysicalDeviceShaderAtomicInt64Features.html) · [SHaRC 版本记录](https://github.com/NVIDIA-RTX/SHARC/blob/4e21b585c33c83d723ca9a1e11bbb1090d145793/CHANGELOG.md#183)

SHaRC 1.8.3 的已解析布局包含原生 `float16_t4`，`SHARC_USE_FP16=0` 仅让训练权重使用全精度。按生成的 SPIR-V capability 确认逻辑设备已启用 `storageBuffer16BitAccess`，并依实际发出的 `Float16` 等 capability 核对 `shaderFloat16`。Caustica 的工程源码已有 `shaderInt64` 和 `shaderFloat16` 请求，`shaderBufferInt64Atomics` 与 `storageBuffer16BitAccess` 尚需核实最终启用状态。SDK 文档覆盖 DXC HLSL 和带辅助头的 GLSL。Slang 有可映射至 `OpAtomicCompareExchange` 的 64 位缓冲 CAS，仍需针对本项目编译器核对类型、绑定和字节布局，用反射或反汇编确认步长和对应 feature，再用 `spirv-val` 与 Vulkan 验证层检查三个阶段。[SDK 编译要求](https://github.com/NVIDIA-RTX/SHARC/blob/4e21b585c33c83d723ca9a1e11bbb1090d145793/docs/Integration.md#shader-compiler-requirements) · [Slang CAS](https://docs.shader-slang.org/en/latest/external/core-module-reference/types/rwbyteaddressbuffer-0126d/interlockedcompareexchange64-0bi.html) · [Vulkan 16 位存储](https://docs.vulkan.org/refpages/latest/refpages/source/VkPhysicalDevice16BitStorageFeatures.html) · [Vulkan 半精度](https://docs.vulkan.org/refpages/latest/refpages/source/VkPhysicalDeviceShaderFloat16Int8Features.html) · [Caustica 设备特性](../../src/main/java/dev/comfyfluffy/caustica/rt/RtDeviceBringup.java#L142) · [Caustica 半精度特性](../../src/main/java/dev/comfyfluffy/caustica/mixin/VulkanBackendMixin.java#L61) · [Caustica 编译入口](../../build.gradle#L140)

NVIDIA RTX SDK 许可第 1、2、4(e) 节约定应用内对象代码分发与衍生样例源码条件，并限制使 SDK 受开源许可约束的用法。Caustica 自有源码采用 LGPL-3.0-or-later，既往发布附同版源码。可先评估独立实现的 Slang 缓存，采用 NVIDIA 头文件或改写代码的方案需要单独核对其源码与二进制分发条件。[NVIDIA SDK 许可](https://github.com/NVIDIA-RTX/SHARC/blob/4e21b585c33c83d723ca9a1e11bbb1090d145793/License.md) · [Caustica 许可](../../LICENSE.md) · [Caustica 源码发布记录](../PROJECT.md#L131)

## 实机对照

RTX 4060 Laptop，1920×1080 输出、960×540 DLSS-RR 输入，1 SPP、4 次反弹、8 个 RIS 候选，空气雾开启，补帧、DH 和体积光关闭。固定天气、时间和镜头，在同一管线交错对照。探针完成当前射线、材质解析和这一段空气积分，再在合格表面直接结束。只接受从近景实心地形一路漫反射到达的静态非发光粗糙表面，射线段长至少 1 方块。所有这些位置都假设命中，省下的局部着色和续射构成可替代的成本。探针丢弃了对应辐亮度，数值未计入缓存更新、合并和查询。每个首间接命中条件取两次前后基线插值的配对差值中位数。

| 镜头 | 间接 GPU 基线 | 从第一个间接命中起省 | 从第二个间接命中起省 |
| --- | ---: | ---: | ---: |
| 俯视森林 | 10.58 ms | 0.50 ms | 0.13 ms |
| 带天窗和海晶灯的测试房 | 11.14 ms | 1.99 ms | 0.24 ms |

第一次双场景探针在森林采样期间以原生状态 `0xC0000374` 退出，该轮 GPU 帧时间未计入结果。随后分场景采样，两组均正常退出。森林第一轮的切换截图中，整帧显示亮度均值降低 0.37%，32×32 地形块的亮度绝对差 P95 为 6.10%。用原安装包、固定镜头和自动曝光拍摄的 8 帧里，整帧均值的峰峰差为 0.095%，地形块峰峰差 P95 为 1.41%。这些数来自色调映射后的截图。实机记录存于本机 `build/sharc-budget` 的 `summary.json` 和 `brightness-summary.json`。

本机 NVIDIA 驱动通过 `vulkaninfo` 报告 `shaderInt64`、`shaderBufferInt64Atomics`、`shaderFloat16` 和 `storageBuffer16BitAccess` 可用。独立 Slang 计算探针产生了设备地址的 `OpAtomicCompareExchange`、`OpAtomicIAdd` 和 `Float16`，通过 Vulkan 1.2 SPIR-V 校验。逻辑设备启用和真实缓存运行是后续验证项。

当前预算支持先验证室内的可关闭原型。森林收益在理想命中条件下也只有约半毫秒，更新和扫描表格可能会吃掉这点收益。首遍引导、DH 自身栅格化及 DLSS 重建仍各有独立成本。

- 实装后沿用固定俯视镜头和灯房的同进程交错对照，另测薄墙、快速移动和灯的增删。稳态先预热，重基、传送与灯变另测恢复帧数。用长时间平均的线性 HDR 间接亮度和 RR 后画面检查漏光、偏色与残影，补帧关闭时另记渲染帧间隔 P50/P95。[26.3 既有对照](2026-11-23-indirect-optimization.md#同进程实机定位) · [RTXPT 验证场景](https://github.com/NVIDIA-RTX/RTXPT/blob/main/Docs/intro/step-5.md#what-to-look-for)
- 从 `2^18` 或 `2^20` 槽和 4% 稀疏 Update 起测。记录缓存占用、失败原因、逐深度查询资格与命中率、实际少发的续射和遮挡射线，以及冷启动与稳定 GPU 时间。现有 Stage 时间戳可扩展到清理、Update、Resolve 与 Query 加剩余追踪，合计与原 `indirect` 比较，再看全帧时间与 RR。另做一组只保留 Update 和 Resolve 的测量验证它们的固定成本，计时组关闭详细计数。分辨率越低，全表 Resolve 的固定开销越可能主导。以 960×540 为例，5×5 更新约 20,736 条路径，`2^20` 仍扫描约 105 万槽。[Caustica GPU 计时插入点](../../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java#L1340) · [Vulkan 时间戳](https://docs.vulkan.org/refpages/latest/refpages/source/vkCmdWriteTimestamp2.html)
- NVIDIA 白皮书在 RTX 5090、1080p 原生、RTXGI2 样例的单场景中报告全帧 4.30 → 3.69 ms，下降 14.2%，其中 Update 0.69 ms、Query 2.56 ms。Caustica 的通过条件是配对全帧耗时实降且接受画质，统计时保留 Minecraft 植被等现有透明裁剪。其收益随可缓存路径长尾、光照变化和 GPU 而变。[NVIDIA 白皮书表 6](https://github.com/NVIDIA-RTX/Whitepapers/blob/main/pt_performance_whitepaper/README.md#sharc-update-regime-optimization)

## 2026-11-25 独立缓存原型

在隔离客户端实现了独立的 Slang 世界空间缓存。256K 个 16 B 槽合计 4 MiB。64 位键存重基后的体素位置和朝向，64 位值一次原子提交 RGB9E5 辐亮度、样本数和帧龄。稀疏训练复用主遍的路径记录，每 5×5 像素选择一条，随后正常派发查询和剩余追踪。两者使用 Vulkan 缓冲区依赖排序。设备特性按需启用，实际 RTX 4060 日志确认可用。[Vulkan 64 位原子](https://docs.vulkan.org/refpages/latest/refpages/source/VkPhysicalDeviceShaderAtomicInt64Features.html)

同一进程五个交错窗口测开关，1080p 输出、960×540 DLSS-RR、1 SPP、4 弹、8 RIS 候选，固定时间和曝光，关闭 DH 和补帧。统计间接阶段的总时间，包含训练派发、缓冲同步、查询和原路径中的剩余工作。命中率按符合条件的查询抽样。首版从第二个表面命中开始缓存包含该面的局部着色。灯房两组配对分别减少 3.75 和 2.41 ms，符合条件的查询命中率 98.52%。森林分别增加 3.13 和 1.73 ms，命中率 5.54%。

首版在灯房启用时，采样区域的显示亮度均值增加 2.96%，32×32 像素块绝对差 P95 为 15.31%。移除 36 个海晶灯后，光源表从 2170 减至 2082，缓存重置并重新学习。移除后第 4 秒的缓存图和第 7 秒的参考图相比，亮度均值仍高 6.93%。这是不同帧的近似误差和时间变化的合计，尚不足以确认缓存里残留了旧灯的历史。原始 JFR、日志及对照截图保存在本机 `build/radiance-prototype/room-a` 和 `build/radiance-prototype/forest-a`。

第二版将体素边长减到四分之一方块，查询前照常计算命中面的直射和 RIS，缓存从下一条射线开始的辐亮度。训练和查询分别编译。灯房命中率 96.77%，两个间接阶段配对分别省 0.84 ms 和增加 0.14 ms。固定曝光下，静态画面采样区域的亮度均值比参考高 3.15%，局部差 P95 为 18.60%。移除灯后按第 4 秒和第 7 秒对照，均值仍高 5.65%。两版的绝对基线时长有漂移，判断以同进程配对为准。第二版样本在 `build/radiance-prototype/room-tail`。

用字节校验与安装包相同的 JAR 做空开关对照。间接耗时约 14.06 ms，两个同态配对差为 −0.02 和 +0.33 ms。移除灯后的两次截图亮度均值只差 0.17%，局部差 P95 为 5.45%。这些对照支持将第二版保留在隔离实验中。正式包的基准样本在 `build/radiance-prototype/room-stock`。
