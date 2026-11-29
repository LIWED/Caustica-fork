# Caustica 26.3 PSR / 玻璃折射拖影研究交接书

交接日期：2026-11-29；面向接手的 Codex。目标：在不牺牲已恢复的性能和已有画质改进的前提下，定位 TIR Guide 导致的折射拖影。

## 1. 接手前必读：不要混淆两条实验线

- 项目：F:\mygit\test\Caustica_n\Caustica-26.3；当前分支 codex/mc26.3-sss-integration，HEAD aeccf8f。旧 PSR 实验原在 codex/mc26.3。
- 交接时工作树不干净：除未提交的 P2.1e-7（guides.slang、两个 PSR 测试、两份语言资源），还有其他性能开发的 air_field.slang、lighting_probe.slang、lighting_probe_math.slang、RtDeviceBringup.java、CHANGELOG.md，以及未跟踪的性能交接书和 analyze_gpu_trace_mcp.py 等。状态可能继续变化，先 git status / git diff / git log。
- 已有根目录 caustica-26.3-performance-handoff.md 是另一条性能调查线的交接；先读。该文档要求当前不提交、不推送、不合并；本交接不覆盖其他 Agent 的代码或文档。不要 git reset --hard、clean、盲目 checkout、revert 或覆盖整个生成目录。用户明确授权后才能整合或提交。
- 当前启用模组实际是 caustica-0.5-mc26.3-airfield-probe-opt-test-20261129-151236.jar（SHA256 D71AFE36ABFA52B9C78FB45C5454C329584CAE1F0EB2A21AD98E8A86D08B5C41），不是 e-7。不能假设该包包含 e-7；需查包内容。性能线要求 SER 开启，检查 PCL 是否还带 -Dcaustica.rt.disableSer=true。
- 本次只创建交接书，不修改/提交其他工作树内容。P2.1e-7 的历史任务会话已失效，无法取回最终部署输出；但下面的独立 JAR 核验已完成。

## 2. 当前最重要的实机证据

| 实验 | 结果 | 判断 |
|---|---|---|
| 关闭 RR | 折射滞后消失；亮边疑似消失，原始噪点妨碍判断 | RR/Guide 相关性强；不是严格同分辨率对照 |
| P2.1e-3 物理首界面 Guide 回退 | 无明显改善 | 保留默认关闭 |
| P2.1e-4 局部遮罩 | 橙色窄边变白；滞后、亮边仍在 | NGX 成功提交遮罩但无观察到的收益 |
| P2.1e-5 每帧重置 | 仍滞后；亮边范围扩大、波动变强 | 不再把全局重置当修复 |
| A：只关闭 TIR Guide | 滞后消失 | 当前最有价值的定位证据 |
| B：关闭直视玻璃 Guide | 滞后消失 | 同时关闭 TIR，非独立证据 |
| C：恢复光学 Guide，DLAA | 滞后仍在 | 1959×1106 原生输入输出，排除单纯提高采样分辨率即可解决 |
| P2.1e-6 高光所有权分离 | 无改善；约 30→25 FPS，关闭开关也不恢复 | 已撤回，别重新做同样实验 |
| e-6-control 回退 | 恢复 29–30 FPS | 支持版本级性能影响，但静态寄存器/栈/调度根因未证实 |

补充：之前两次约 30/25 FPS 时，切换实验设置均对 FPS 不敏感；曾出现 RR 档位、窗口大小变化。因此新版本必须做同场景同档位跨 JAR 重启对照。不要用 SPIR-V 字节数推算 GPU 开销。P2.1e-6 各 primary SPV 仅增 544 B 仍有上述性能反馈。

独立问题：2026-11-28 染色玻璃特定视角时屏幕左下出现固定矩形彩色乱码，截图 20.50.33、20.51.11，第三张 20.52.19 正常；重进后无法复现。可能是资源/同步/显示异常，不能认定染色玻璃或 PSR 导致；待复现时保存日志、窗口/分辨率和 RR/PSR 状态，不盲改。参见 BUGS.md 及旧 WG-098。

## 3. 光学研究轨迹（详细记录见 PSR_EXPERIMENTS.md）

- P0：理想金属镜面 PSR，后支持普通非 delta 终点、实际 Pass B 终点、薄 SSS、天空方向。镂空覆盖率实验无收益，默认关闭，OMM 开启。
- P1/P1.1：多镜面展开链，支持可调层数、发光不透明终点；用户验证有效。深镜黑区也受最大反弹预算约束。
- P2.1a：镜中玻璃，强反射或静态平行板透射；控制条件下未观察到该阶段降帧。染色/凹凸材质仍可能模糊。
- P2.1b：直视平行玻璃虚拟深度与两帧独立表观位置求解，复用已有透射探测；普通玻璃效果较好。
- P2.1c-1：玻璃光学法线平滑，使用几何法线而非 PBR 扰动法线。对凹凸材质折射模糊有改善，代价是失去凹凸折射效果；保留颜色、粗糙度与吸收。
- P2.1d：透过静态平行玻璃观察金属镜面，先展开镜链再修正平行板；用户确认玻璃→镜→普通景物/天空清晰。
- P2.1e-1：单次 TIR 展开，静态平行展开出口、普通不透明/天空终点；成功蓝色区域，原边缘出现滞后。
- P2.1e-2：非平行两界面逆向折射，有限面验证；用户仍报告边缘滞后和微亮边，收益未确认。
- P2.1e-3：诊断颜色绕过 SDR AgX，橙色对应前帧 TIR 无限平面路径失败（reason 28）；物理 Guide 回退无收益。
- P2.1e-4：R8_UNORM disocclusion mask，set 0 binding 11，sky atlas binding 10 不变；仅 reason 28 写 1。NGX v1 能力导出及实际成功提交已验证，模型响应未证实。局部遮罩无收益。
- P2.1e-5：每次 RR Evaluate 请求 InReset=1，成功调用日志确认；滞后仍存在，亮边波动恶化。默认关闭。
- P2.1e-6：只分离 TIR 成功像素的高光所有权（普通 Guide 不变）；无收益且疑似静态性能回退，control 已完整恢复 e-5 运行时，保留通俗中英文悬浮说明。

## 4. 最后一轮 P2.1e-7：已实现、未确认实机

- 文件：shaders/world/guides.slang 中 TirPlanePath、tirPlanePath、validateTirPrevious、resolveSingleTirGuide；脚本 scripts/test_psr_actual.py、scripts/test_rr_guide_math.py；en_us/zh_cn 的 glassTirPsr.tooltip。
- 不增加设置，复用原默认关闭的 TIR 开关。原先 tirPlanePathValid 仅验证无限平面交点顺序、临界角及出口；现在计算 entry/bounce/exit 三个交点。
- 当前解析交点与实际 trace 的入口/反射点/出口距离须 <=0.02，包含正常 bias 容差。动态终点（motionPrev >0.0001）拒绝；静态终点保留原虚拟深度/MV 求解。
- 平移（两帧 eye 差 >0.00001）时额外验证前帧入口、TIR 反射面、出口和最终不透明终点/sky，最多 4 次 traceGuide；检查命中位置、材料、IOR、进入/退出、法线及静态运动。接口匹配复用 wedgeInterfaceMatch；前两次 CULL_PRIMARY，后续 CULL_SECONDARY；当前 TLAS 不是上一帧 TLAS，不能保证真实历史遮挡，也不能证明同材质相邻物体身份一致。
- 失败时保持原回退行为；新 reason 33 = PSR_TIR_PREVIOUS_VISIBILITY，紫色 (0.65,0.25,1.0)，成功仍亮蓝。未扩大历史遮罩，仍只标记 reason 28。仅改变 Guide，不改实际辐射。
- 注意：该实现可能有明显静态编译成本，四个 SPV 较 control 增 45180–45228 B；TIR 关闭时不会执行新增验证，但无法保证静态资源成本消失。务必先测关闭时 FPS，再测开启时画质与 FPS。
- 已执行 171 PSR CPU/mock 命中（含 11 新案例：逐交点/终点失配、sky、移动反射面/终点、平移成功、静止无额外 probe）、256 Java 状态组合、22 数学、16 镂空、808 Guide CPU 全通过；4 primary SPV slangc + spirv-val Vulkan1.2 通过。CPU mock 不是真 GPU 遍历；未实机 A/B、未执行完整 Gradle/JUnit。
- build/psr-p2.1e-7/caustica-0.5+mc26.3-psr-p2.1e-7-test.jar，SHA256 119557E6140535B45F62D19531610EF37CA5731A7C539C8638490CE0923C71EB。交接时重新打开 ZIP，CRC 通过，522 条目相同名称，6 条变化（4 primary SPV + 2 lang JSON），516 逐字节一致。Java 类与 Native DLL 沿用 control。该包不含后来其他 Agent 的性能改动。未确认先前是否部署过；当前明确未启用。

## 5. Codex 建议排查顺序

1. 先读性能交接，区分当前性能线和 PSR 线，不覆盖现有工作。备份或用隔离 worktree（用户授权后）做独立 PSR 实验。
2. 先在原 control/e-7 包同条件下确认问题是否仍复现。先关闭 TIR 测基线 FPS；固定 RR 档、渲染/窗口分辨率、视角、材质、光照、maxBounces=8 等，关闭 FG/DH/DOF/运动模糊，物理回退/局部遮罩/每帧重置都关。测试正常画面而非 reason debug。
3. 只开启 TIR，观察折射清晰度、移动滞后、亮边、FPS。reason debug 9：亮蓝成功、橙色 reason28 前帧数学光路失败、紫色 reason33 前帧实际几何验证失败。debug 不执行正常 RR，不能把 debug 无拖影当修复。截图/视频记录，查看日志确认 RR 模式和分辨率。
4. 如果 e-7 无益或关 TIR 也明显掉帧，不再盲加验证射线；退回 control 的运行时（注意保留其他开发线），研究虚拟位置及 Guide 与实际 radiance 路径的一致性。建议重点检查：当前虚拟投影与 jndc 的误差；光路展开、真实出射点、偏移 bias；TIR 成功/失败区域普通 MV 与虚拟深度的跳变；gSpecMotion 与普通 MV 已做分离无收益；透射路径和实际队列的光路/介质/随机分支是否一致。
5. 先设计可重复、轻量的诊断，不要继续堆默认关闭的 runtime 分支。若要进一步拆分实验 Shader 变体或增加 probe，必须用 GPU capture（参考性能交接中的 Nsight/AgentDock 采集方案）检查寄存器、stack、occupancy、主射线阶段耗时，而非仅看 SPV 大小。
6. 若 TIR 仍无法稳定改善画质，保持默认关闭，优先保留已实测有效的平行玻璃/透射后镜面/平滑光学法线，再推进 PBR、多层透明、水面 PSR 与 RR/FG Guide 分离。不要以关闭 TIR 宣称修复。

## 6. 代码导航与约束

- shaders/world/world_primary.rgen.slang：Pass A 首界面、透射/反射分流、Guide 探测；shaders/world/guides.slang：resolveTransmissionGuide / resolveSingleTirGuide / resolveWedgeGeometry / writeGuides / writeDebugView。
- shaders/world/psr_actual.slang、psr_glass.slang、rr_guide_math.slang：Pass B 实际 PSR、镜链展开、Snell 平行板表观位置、投影约定；world.rgen.slang 是 Pass B 实际辐射。world_core.slang/trace.slang/medium.slang：payload、trace、介质与 bias。勿把 Guide 的 probe 当实际 radiance。
- RtComposite.java：RR 兼容门控、fogFeatures.w 位打包、资源生命周期/屏障；RtPipeline.java：描述符；RtDlssRr.java、NgxLibrary.java、native/ngx_shim/ngx_shim.cpp：RR 资源及 Evaluate。
- 普通六项 RR 输入为 gDepth/gNormal/gMotion/gAlbedo/gSpecAlbedo/gSpecMotion；gPrimaryProtection 保持物理首界面，遮罩另行输入。虚拟深度 reversed-Z，sky w=0 depth=0，MV 为 prev-current（渲染像素单位，去 jitter），prev 位置须按当前相机相对坐标加 camDelta（sky 不加）；避免重复扣除 object motion。
- fogFeatures.w 低 4 位为镜面层数，16 发光，32 镜中玻璃，64 直视玻璃，128 平滑光学法线，256 玻璃后镜面，512 单次 TIR（需64+128），1024 非平行（需64+128），2048 物理回退，4096 局部遮罩。8192 高光分离已撤回，不应重新启用。
- RR 兼容门控要求 RR（正常/相应 debug）且无 FG、DH、DOF、motion blur 等；关闭 RR 导致 PSR debug 黑色是已知行为。正常 debug 9 的色彩已绕过 SDR 曝光和 AgX。

## 7. 构建、基线及部署

- 稳定对照包 build/psr-p2.1e-6-control/caustica-0.5+mc26.3-psr-p2.1e-6-control.jar，SHA256 98403ae42336f6acb68e1ed10f86f56df132a8304c46d9278f0df40b490158f3。与 e-5 运行时完全一致，仅两份语言资源改写；用户实测 29–30 FPS。
- 历史提交：193fe29 e-5，ec9cc8a A/B/C，835ef46 e-6，8b07556 无收益/性能，9b2b18e control，aeccf8f 恢复帧率及偶发乱码。e-7 未提交，不要误认在 HEAD 内。
- Vulkan SDK：../Caustica-fork/.toolchain/VulkanSDK/1.4.350.0；DLSS SDK：../Caustica-fork/third_party/DLSS；JAVA_HOME 用户环境（D:\program\java25）；MinGW g++；MSVC Build Tools 2022 17.14.45，Windows SDK 22621、CMake 3.31.6 已安装。NGX x64 Release 曾成功构建，MinGW 链接 NGX MSVC 静态库失败，不伪造安全符号。
- CPU 回归：python scripts/test_psr_actual.py、test_rr_guide_math.py、test_dh_protection.py、test_cutout_coverage.py、test_rr_temporal_diagnostics.py；需 VULKAN_SDK、JAVA_HOME 等。Java compileJava：.\gradlew.bat --offline compileJava -x compileShaders；CAUSTICA_DH_JAR 指向当前版本 mods 下实际 DH JAR。
- 主射线变体源 shaders/world/world_primary.rgen.slang：world_primary、world_volume_primary、world_near_primary、world_near_volume_primary；volume/near 分别 -DCAUSTICA_VOLUME_CLOUDS=1、-DCAUSTICA_NEAR_ONLY=1。slangc -target spirv -profile spirv_1_5 -matrix-layout-column-major -warnings-as-errors all -warnings-disable 41012 -g；spirv-val --target-env vulkan1.2。其他 Shader 依赖变化必须重新评估，不盲用旧 SPV。
- 之前定向打包以已验证 JAR 为基准，逐条核对资源、ZIP CRC、Fabric id caustica、MC 26.3、34 SPV、class 集合及 SHA256；仅替换确实变更且已验证的条目。当前其他性能线已修改生成资源，不能假定与 e-7 基线一致。
- 模组目录 E:\Minecraft\.minecraft\versions\26.3-Fabric 0.19.5\mods；scripts/deploy_test_mod.py 验证包、备份禁用旧 Caustica、安装并核验唯一启用及 hash；仅用户授权、Minecraft 已退出时执行，不强杀进程。
- 每轮实验结论写入 docs/research/PSR_EXPERIMENTS.md、docs/PROJECT.md、docs/CHANGELOG.md、docs/BUGS.md，简洁记录验证/局限。更新悬浮说明用大白话描述可改善的现象和已知无收益/副作用，不宣称未验证效果。当前共享工作树有并行工作，先协调再提交，禁止擅自推送。

## 8. 完成标准

下一轮的成果不必是更多设置；应至少得到可复现的证据：同设置跨 JAR FPS、TIR 开关 A/B、reason 分类与具体 Guide/辐射对应失配。保留有效 PSR、不显著降低关闭实验时性能，不修改真实光照来掩盖 RR 拖影。所有未验证内容明确标注。
