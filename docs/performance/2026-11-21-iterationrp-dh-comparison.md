# IterationRP 和 Caustica 的 DH 渲染成本对照

2026-11-21，用户确认档位变化较小的观察来自 `distant 1.21.4`。日志确认旧对照运行 IterationRP 0.8.7、Iris 1.8.8、DH 2.4.5-b 与 OpenGL，本轮同一实例已加载 IterationRP 0.8.15。Caustica 的分档实测来自 `f85d8`、DH 3.3.0 与 Blaze3D Vulkan。[Caustica 的 High／Medium 样本](../compatibility/2026-11-21-dh-native-preset/README.md#同包预设实测)

## 用户实测

IterationRP 0.8.15 的三张 F3 截图均为 2560×1440，玩家位置一致，朝向和日照略有变化。下表按截图即时 FPS 换算帧间隔。97–99% 是 F3 显示的 GPU 利用率。图里的 Sodium 几何池属于原版区块渲染，本次截图没有显示 DH 的 VBO Render Count。[截图读数](2026-11-21-iterationrp-dh-comparison.json)

| DH 预设 | 用户估计 FPS | 截图 FPS | 换算帧间隔 | 较 Medium 增加 |
| --- | ---: | ---: | ---: | ---: |
| Medium | 90 | 89 | 11.24 ms | — |
| High | 75 | 74 | 13.51 ms | 2.28 ms |
| Extreme | 60 | 58 | 17.24 ms | 6.01 ms |

Caustica 此前 2560×1411 的 Medium→High 同镜头对照增加约 19.55 ms。两边各自的档位差明确，跨渲染器的镜头、光栅分辨率和几何计数还没有对齐。

## 已核对的差异

- 两个 DH JAR 的 Medium 和 High 横向门槛及纵向上限一致。旧 2.4.5-b 的 Extreme 一格精度门槛约为 1,229 格，3.3.0 约为 704 格。截图里的画面、资源加载和每帧提交量还需同镜头核对。[枚举与对照数据](2026-11-21-iterationrp-dh-comparison.json)
- 两份 IterationRP 包的本机设置都是 `FSR2_SCALE=1`。实际 ZIP 中的 `dh_terrain` 随这个选项压缩顶点在屏幕上的覆盖，宽高约为输出的 2/3。以这次的 2560×1440 输出计算，配置的光栅区域约为 1706×960，约占全尺寸的 44.4%。Iris 把 DH 绘制接入光影的 G-buffer；IterationRP 在后续统一升频。Caustica 的普通 DH 在已测场景以全尺寸捕获，并在 DLSS 光线重建之后合成。这个交接差异与此前降低普通 DH 捕获分辨率会显著变糊的观察一致。[Iris 的 DH 程序](https://shaders.properties/current/reference/mod-support/distant_horizons/)
- Iris 的本地字节码显示，普通 DH 绘制绑定光影帧缓冲，并在 `DhApiBeforeApplyShaderRenderEvent` 接管原生最终应用。两份 IterationRP 的 `dh_terrain` 写颜色、材质和法线等 G-buffer，并使用原有顶点色与光级。Caustica 普通 DH 则使用原生 Blaze 地形 Shader，每顶点采样 Minecraft 光照图，有贴图的 LOD 在片元阶段再采样 DH 方块图集。
- Caustica 本机开启了 DH 纹理，纹理细节级别上限为 2。该模式按缓存分块的细节级别决定是否附纹理。前一轮全方向离线选块模型中，达到该条件的分块由 Medium 的 280 个变为 High 的 763 个。模型统计表明 High 覆盖了更广的可贴图区域，实际发生贴图采样的片元量仍需测量。[选块模型](2026-11-21-dh-native-geometry-study.json)

Caustica 的 19.6 ms 档位差主要发生在不透明绘制。SSAO 和 DH 合成的档位差合计约 0.28 ms。按已提交索引量归一化，每百万索引的不透明 GPU 时间仍由约 0.166 ms 升到 0.512 ms。索引量增加和每百万索引的额外成本都值得单独验证。精确归因需要 IterationRP 的实际索引量、GPU 分阶段计时和 Caustica 的顶点与片元调用计数。

## 保持全尺寸捕获的候选

DH 生成一个四边形时，四个顶点写入相同的光级。离线候选让顶点仅传递未乘光照的颜色和一个 `flat` 光级，在片元阶段按原采样坐标和 LOD 还原原生颜色，保留方块图集采样及原有的裁剪逻辑。Vulkan SPIR-V 检查确认顶点纹理采样从 1 次降到 0 次，片元从 1 次变为 2 次，两套 Shader 均能链接。40 万次合成插值的最大浮点分量差为 5.96×10⁻⁸，8 位量化有 3 个分量相差一级。混合光级的反例出现明显误差，光级一致性是这个变化的必要条件。[离线检查结果](2026-11-21-iterationrp-dh-comparison.json)

该候选改变了 GPU 工作落点，实际速度取决于顶点与片元调用量。后续实机对照应固定 High 的索引量、捕获尺寸以及贴图选项，测不透明 GPU 时间，再核对同一镜头的草地渐变、暗处和水边颜色。当前数据来自 CPU 与 Shader 编译检查，测试实例仍启用 `f85d8`。
