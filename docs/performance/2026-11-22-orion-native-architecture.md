# Caustica 26.3 与 Orion 的渲染后端

## 工作归属

Caustica 在 Java 中采集 Minecraft 场景，并通过 LWJGL 构建 Vulkan 命令。Slang 编译成 SPIR-V，由 GPU 执行。区块上传与 BLAS 已有独立批处理和时间线，当前帧仍由 `RtComposite` 协调实体采集、DH 捕获、光追和 DLSS。[Caustica 帧入口](../../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java) · [区块提交](../../src/main/java/dev/comfyfluffy/caustica/rt/RtGpuExecutor.java)

本机 Orion 的 Java 层采集区块和实体，按区块或实体批次通过 JNI 传入原生顶点地址。C++ 后端向游戏命令缓冲记录光追工作，并在后台编译启动管线，使用磁盘管线缓存。Caustica 的世界光追变体在首次使用时同步编译，当前调用传入空的 `VkPipelineCache`。两套 Mod 的光线、材质和重建预算要在同配置下实测才可归因。[Orion 批量入口](<F:/mygit/orion-main/src/client/java/com/example/vulkan/NativeVulkan.java:107>) · [Orion 帧记录](<F:/mygit/orion-main/src/client/java/com/example/client/mixin/VulkanCommandEncoderMixin.java:139>) · [Orion 后台编译](<F:/mygit/orion-main/cpp/backend/RtPipelineAsync.cpp:557>) · [Caustica 管线创建](../../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtPipeline.java#L294) · [Vulkan 光追管线 API](https://docs.vulkan.org/refpages/latest/refpages/source/vkCreateRayTracingPipelinesKHR.html)

C++ 适合持有长期存活的 GPU 资源，并对合并、上传和退役做批调度。CPU 原语只有在包含整批准备、跨语言交接和写回的实测里降低帧时间尾部，才值得迁移。实体写入原型的 256 组模型输出校验和一致。24 面模型中，逐项写入的两轮中位数为 37.7、40.7 ns/面，临时数组加批量复制为 58.1、59.0 ns/面。JFR 的 `FloatArrayList.grow` 采样落在 `appendQuad`，现有捕获会预留容量，批写原型的额外复制抵消了减少调用的收益。

## 第一遍射线的实测

第一遍射线使用轻量 miss 记录确定天空引导数据，由第二遍计算天空辐射。它保留相同的相机、近景和 DH 原生表面命中入口，沿用体积云模式已有的 guide 射线。[第一遍射线](../../shaders/world/world_primary.rgen.slang) · [相机射线路由](../../shaders/world/trace.slang)

RTX 4060 Laptop、1920×1080 输出、960×540 DLSS 输入，关闭补帧和闲置降帧。在同一 Vulkan 进程、同一管线的两个 raygen 记录之间交替，每个镜头三组按 AB、BA、AB 排序的配对。以各对差值的中位数报告，FPS 来自 JFR 的渲染帧开始时间。

| 固定镜头 | 第一遍 GPU 时间变化 | 帧间隔 P50 变化 | 渲染 FPS 变化 |
| --- | ---: | ---: | ---: |
| 近景平视 | −0.547 ms | −0.444 ms | +4.72 |
| 普通 DH 平视 | −0.639 ms | −0.638 ms | +5.33 |
| 近景俯视，世界正常运行 | −0.074 ms | +0.713 ms | −2.16 |
| 近景俯视，冻结世界复测 | −0.247 ms | −0.216 ms | +0.57 |

冻结世界复测用了六组配对，俯视 P95 的配对中位变化为 +0.405 ms，各组有升有降。独立俯视基线中，间接光照约为 18.74 ms，提交调用的墙钟中位数约为 26.97 ms。提交时长包含驱动和等待，JFR 采到了实体写入的 CPU 工作。面向整帧吞吐量，主要目标是次级光照的材质命中、反弹与光源读取。[分阶段计时](../../src/main/java/dev/comfyfluffy/caustica/rt/RtGpuFrameTimings.java)

冻结复测后切到 DH 远景光追，首次切换约 91 秒后恢复出画。普通 DH、远景 MRT 与 41 个活跃远景光追网格的绘制均有实机记录。远景光追阶段使用与运行 JAR 逐字节一致的 SPIR-V。针对首次开关停顿，后台编译和持久化缓存是可独立验证的后端改动。[Khronos 管线缓存指南](https://docs.vulkan.org/guide/latest/pipeline_cache.html)
