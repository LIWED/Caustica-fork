# Caustica 渲染性能审查 · 2026-11-20

审查对象为 `codex/dh-integration`。在同一镜头、同一窗口和 DLSS 性能档，玩家关闭远景光追只追回 2.2 实际 FPS，再关闭普通 DH 追回 12.6。普通 DH 的帧时间差约 20.1 ms，覆盖它引入的全部 CPU 与 GPU 工作。[实机对照](../compatibility/2026-11-20-dh-native-resolution/runtime-comparison.json)

## 帧内工作

Minecraft 与 DH 分别提供近景加速结构和原生远景表面。Caustica 发布带预算的 DH 次级几何和列数据，第一段光追解析相机可见性、介质界面并写重建引导数据，第二段消费续射记录并评估直接光、间接光及光学分支。DLSS 光线重建之后合入仍由原生 DH 着色的部分，再进行曝光、颜色映射和呈现。云环境已有方向缓存。近景几何上传和退役已有独立 GPU 队列和时间线。[帧编排](../../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java) · [GPU 资源生命周期](../../src/main/java/dev/comfyfluffy/caustica/rt/RtGpuExecutor.java#L36)

## 同镜头实测

2560×1411 输出，1280×706 光追，DLSS 性能档，补帧开启。数值为各稳定阶段的中位数。

| 工作 | 远景光追开 | 只关远景光追 | 再关普通 DH |
| --- | ---: | ---: | ---: |
| 实际生成帧率 | 17.3 FPS | 19.5 FPS | 32.1 FPS |
| 含补帧的呈现帧率 | 34.5 FPS | 39.0 FPS | 64.2 FPS |
| 主光线 | 4.20 ms | 3.38 ms | 4.25 ms |
| 间接光照 | 19.19 ms | 15.15 ms | 15.56 ms |
| DLSS 光线重建 | 4.67 ms | 4.71 ms | 4.98 ms |
| DH 合成 | 0.38 ms | 0.45 ms | — |
| TLAS | 0.14 ms | 0.14 ms | 0.17 ms |

远景光追开启时云环境耗时约 0.054 ms。原生 DH 采集先于现有光追计时；CPU 等待、无 HUD 捕捉和交换链也在阶段标记之外。各阶段来自独立采样，差额只能作为下一轮定位依据。上一包 `3d39a` 有 48 组同档位 GPU 样本，Reflex 已退回普通提交后，间接阶段中位数为 19.85 ms，实际帧率 17.7，TLAS 0.14 ms。[阶段计时](../../src/main/java/dev/comfyfluffy/caustica/rt/RtGpuFrameTimings.java#L34) · [上一包数据](../compatibility/2026-11-20-dh-native-resolution/prior-runtime.json)

## 优化顺序

1. **拆开测量原生 DH 绘制。** 旧版 DH 的地形、SSAO、雾目标以及额外表面附件都按 2560×1411 建立。新版实机已将其降至 1280×706，表面附件约由 69 降至 17 MiB，真实帧率仍为 16.6。DH 3.3.0 的 Blaze 地形渲染器按可见缓冲逐个绑定、提交 `drawIndexed`。下一步用同帧 GPU 标记分别测不透明地形、SSAO、透明几何和雾，同时统计提交的绘制和索引数。根据测量决定优先处理可见几何量、绘制批次还是某项后处理。[捕获尺寸](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DistantHorizonsCompat.java) · [缩小尺寸实录](../compatibility/2026-11-20-dh-native-resolution/runtime-result.json)
2. **减少间接阶段每条路径的工作。** IterationRP 让漫反射、镜面路径复用同一张预计算的天空方向图，并在 `PT_IRC` 路径中跨帧更新三维辐照度缓存。实际移植复用思路后，Caustica 的天空表耗时约 0.009 ms，测试场景未见可辨别的帧率提升。当前间接阶段依旧最贵。优先按漫反射、镜面、介质分类记录每帧射线数、命中来源和光源候选次数。本轮配置为 12 个 RIS 候选、最高 8 次反弹。再针对已测热点试受限的远景漫反射预算或空间辐照度复用，验收夜间灯光和移动噪点。[续射和光源采样](../../shaders/world/world.rgen.slang#L47)
3. **消除 DH 元数据补采触发的重复上传。** 原生 DH 网格已可绘制时，适配层仍可能经 `uploadRenderDataToGpuAsync` 请求同一区块的元数据与列。上一包实录 30 秒内新增 121 个捕获请求。建议让 DH 首次构建产出带坐标、细节级别和 generation 的不可变列数据，供光追读取。近景权属和整代发布继续作为几何交接约束。用移动时提交字节数、长帧及倒影连续性验收。[捕获路径](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhLodMeshes.java#L120)
4. **追踪缩放重建和显存预算。** 输出与 DH 保护图像重建都有设备级空闲等待。可用现有 graphics-use 时间线在最后使用完成后退休旧图像，先测实际等待再合并重建点。VMA 当前只开启 BDA 标志，日志中 `usage` 等于 `blockBytes`。读取设备支持的堆预算，并纳入 NGX、Minecraft 和 DH 分配。调大窗口后曾采到 38.67–42.55 ms 的 RR，同分辨率后续回到约 4.8 ms，具体触发条件仍待复现。afaf4 启动记录已有 22 页材质图集、每页三张纹理，总计 1408 MiB。可独立测量默认法线、AO 等大面积重复数据，用于判断是否值得独立分配可选通道和压缩图集。[输出重建](../../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java) · [VMA 初始化](../../src/main/java/dev/comfyfluffy/caustica/rt/RtContext.java#L125) · [材质页分配](../../src/main/java/dev/comfyfluffy/caustica/rt/material/RtBlockMaterials.java#L252)
5. **缩小稀疏的第二支续射队列。** 每内部像素预留两条 48 字节记录，1280×706 时约 82.73 MiB，2560×1411 原生分辨率约 330.70 MiB。第二条仅在特定介质分支写入。主记录可保留直索引，第二条用有界紧凑存储。需要验证全屏水面下的容量和原子开销，以及反射、折射的稳定性。[记录分配](../../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java) · [分支写入](../../shaders/world/world_primary.rgen.slang#L276)

当前 TLAS 时间戳不足 0.2 ms，次级几何构建与上传另计。优先从已实测的两段高成本做起。

## 验收

- 固定海岸位置、时间、天气、视角和 RR 档位，记录远景光追开启、仅关闭远景光追、关闭普通 DH 时的真实帧率、时间中位数与 P95、呈现帧率和各阶段耗时。
- 在同设置下做小窗口→大窗口→原尺寸往返，区分首帧重建、后续稳定段和缩回后的持续低帧。同时核对水边、远处树冠和放大时的轮廓是否出现新增瑕疵。
