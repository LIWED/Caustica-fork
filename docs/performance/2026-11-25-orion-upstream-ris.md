# Orion 0.61 源码对照与 RIS 贡献复用

2026-11-25 核对本机 `Orion-upstream` 的 `6ff2a5e` 和 Caustica 26.3 的 `d4aa33b`。

## Orion 当前路径

- 0.61 的配置缺省值和原生覆盖值都是 1，选择 SHaRC。环境变量仍可覆盖。当前表默认 `2^20` 个槽。训练网格按内部像素数选择步幅，目标约 32000 条训练射线，Resolve 默认隔帧。查询检查入射段的长度和粗糙光束覆盖，接收点的反照率与发光参与查询。旧的 `sharc-default-off.md` 描述的是之前的设置。[默认配置](<F:/mygit/test/Caustica_n/Orion-upstream/src/main/java/com/example/client/config/RTXSettingsConfig.java:3995>) · [宿主启用与预算](<F:/mygit/test/Caustica_n/Orion-upstream/cpp/backend/Sharc.cpp:50>) · [Resolve](<F:/mygit/test/Caustica_n/Orion-upstream/cpp/backend/Sharc.cpp:2085>) · [查询](<F:/mygit/test/Caustica_n/Orion-upstream/cpp/shaders/rgen_main_body.glsl:7280>)
- 当前线路将材质从太阳阶段写给局部光与间接光等后续阶段。没有有效记录时重新解析，校验臂会按字段比对。宿主注释记录 Orion 自己的跨阶段复用对照为 −0.74 ms。太阳路径进一步拆分的动机是减少驱动冷编译的时间和内存峰值。[材质记录读写](<F:/mygit/test/Caustica_n/Orion-upstream/cpp/shaders/rgen_main_body.glsl:603>) · [拆分和复用设置](<F:/mygit/test/Caustica_n/Orion-upstream/cpp/backend/Settings.cpp:528>)

## Caustica 隔离对照

沿用同帧计算复用的思路，验证 Caustica 原有 RIS 接收点。每个候选的未遮挡 RGB 已在 `risInitial` 里算过，入选后保留这一值供 `shadeReservoir` 使用。候选选择、权重、随机数、遮挡偏移和透射射线沿用现行路径。省去入选样本着色时的重复几何与 BRDF 或 SSS 计算，也将样本记录减少四个 32 位字段。[原有候选及着色](../../shaders/world/lighting.slang#L234)

用 Slang 从两版实际源码提取评估与着色逻辑，固定候选和模拟可见性，覆盖普通表面、SSS 背光、双面粒子和空样本。16384 个结果的 RGB 逐位一致，其中 12849 个非零。近景、近景 SER、通用和通用体积云四个变体通过 `spirv-val --target-env vulkan1.2`。四者各减少 866 条非调试 SPIR-V 指令，其中各少 13 条浮点除法和 14 条点积，静态 TraceRay 指令数一致。GPU 寄存器占用和运行耗时仍需游戏对照确认。

`build/orion-upstream-check` 保留候选 JAR、数值验证和沿用的同进程 A/B 驱动。本轮另一个 Minecraft 进程占用 GPU，尚未取得无竞争的实机样本。候选留在隔离目录。
