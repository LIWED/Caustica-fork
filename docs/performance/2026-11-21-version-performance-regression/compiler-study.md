# 关闭 DH 后的 Shader 编译与驱动复查

2026-11-21，RTX 4060 Laptop、NVIDIA 621.24。延续[同镜头实测](README.md)。0.1.1、接入 DH 前的 0.5、关闭 DH 的 a7bd7 分别为 62.8、49.5、38.1 真实 FPS。当前样本间接光照 GPU 中位数 11.83 ms，主光线 3.82 ms，DLSS 光线重建 4.86 ms。两个旧包缺少同一套 GPU 阶段计时。以下试验在游戏外创建管线和查询驱动数据，缺少场景射线和实时帧耗时。[编译与校验数据](compiler-study.json)

## 两段回退的源码范围

从包内 SPIR-V 调试记录提取源码，统一换行后逐字匹配 Git 对象。原始 0.1.1 的两个匹配文件对应 `9ac4901`，接入 DH 前 0.5 的七个对应 `54c3adc`，a7bd7 的八个也与渲染提交 `8688f69` 匹配。范围是匹配到的世界 Shader 源码。

- 原始版在同一 raygen 内完成世界路径追踪，方块光靠路径命中发光面累积。到接入 DH 前的 0.5，`2cf7397` 引入对方块光的 RIS 采样，`5d6bf62` 将近景首段和续射拆成两次派发，通过全局记录和屏障传递。在 1280×706 时，续射队列预留 82.7 MiB，两版 0.5 的记录容量相同。队列容量本身无法衡量传输耗时。
- 两版 0.5 包内的 `lighting.slang` 一致。当前帧仍启用 12 候选发光方块采样。调用次数、各条续射的材质分布和实际 GPU 耗时仍需对照。关闭 DH 会跳过表面采集和 LOD 快照，且水面保护图只需 1×1 占位。两段世界光追仍用同一组包含远景分支的 Shader。

## RTX 驱动复查

对照组与裁剪组用同一版 Slang 编译，采用相同的描述符布局、两个 raygen、两个 miss、16 个三角形命中组、EXT SER 和 OMM。裁剪组将关闭 DH 时为空的四个地址常量化。两组共用离线修正绑定后的天空 miss。Khronos 校验层通过管线创建，驱动为两组都返回零个可执行统计条目。下表使用可读出的 Shader 组栈大小。[Vulkan 栈查询](https://docs.vulkan.org/refpages/latest/refpages/source/vkGetRayTracingShaderGroupStackSizeKHR.html)

| 阶段 | 对照组 SPIR-V 指令 | 裁剪组 SPIR-V 指令 | 对照组 Shader 组栈 | 裁剪组 Shader 组栈 |
| --- | ---: | ---: | ---: | ---: |
| 主光线 | 86,529 | 64,462 | 672 B | 576 B |
| 间接光照（EXT SER） | 88,015 | 67,410 | 672 B | 448 B |

间接 raygen 的组栈下降约 33%。同一管线内多个 raygen 取最大值，按本次返回的 miss 和 hit 组栈，默认管线栈预算从 672 降到 576 B。驱动编译后仍有可量化的资源差异，实际占用率和帧时间需要 GPU 派发测量。[Vulkan 默认栈计算](https://docs.vulkan.org/spec/latest/chapters/raytracing.html#ray-tracing-pipeline-stack)

另做一次单变量编译，固定光照取证关闭。在通用组和纯近景组中，主光线指令数均相同，间接 Shader 均仅减少 111 条指令。正常游戏里取证原本就由运行时位控制。当前静态证据更支持优先验证纯近景管线。实机对照应固定镜头、画质和 RIS，在同一构建内比较关闭 DH 时两套 Shader 的主光线、间接光照和真实帧时间，灯光采样与派发拆分另行验证。

## WG-133 天空贴图描述符重叠

`c2da9f7` 新增首界面保护图，将世界管线的存储图范围扩大到绑定 3–9。Java 已将日月图集放到 set 0 binding 10，`world.rmiss.slang` 还在 binding 9。用包内 miss 创建两套试验管线时，校验层都报 `VUID-VkRayTracingPipelineCreateInfoKHR-layout-07988`。只修正测试副本的这一处绑定后，两套管线创建时均无校验警告或错误。普通和体积云 miss 的源码副本均已重新编译并检查为 set 0 binding 10。[Vulkan 绑定规则](https://docs.vulkan.org/spec/latest/chapters/pipelines.html#VUID-VkRayTracingPipelineCreateInfoKHR-layout-07988)

这是已复现的管线接口错误。它对日月采样画面、驱动稳定性和实机帧耗的影响仍待测。测试实例当前启用的包为 a7bd7。
