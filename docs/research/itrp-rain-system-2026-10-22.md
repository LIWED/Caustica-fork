# ITRP 雨天系统源码对照（2026-10-22）

## 来源与范围

- 本机包：`E:\Minecraft\.minecraft\versions\voxy1.21.11-Fabric 0.18.4\shaderpacks\iterationRP Alpha 0.8.15.zip`。
- SHA-256：`717D0B7211BEF3894A35B2F9632A318B3661C9F1FCEED9003D35C86D0DBCC433`。另发现 0.8.11、0.8.7，本笔记只分析 0.8.15，不代表这些版本或作者最新版本。
- 为保留行号，将 16 个相关文件原样解压到项目外的 `F:\mygit\test\Caustica_n\.superpowers\research\itrp-alpha-0.8.15`；来源和文件列表见该目录 `manifest.json`。以下 ITRP 引用指向这份本地源码。
- 先用 CodeGraph 查询了 Caustica 的 `RtWeatherSnapshot`、`RtRainField` 和 `captureWeatherMesh`。ITRP 包没有 `.codegraph`，未创建索引。
- 本轮只读源码并整理设计，没有运行 ITRP 对照录像，不能把以下推断当成已测定的视觉根因。未复制其实现进 Caustica；其许可证要求跨项目使用源码前取得授权。[许可证][license]

## ITRP 实际做法

| 环节 | 源码证据与含义 |
| --- | --- |
| 雨丝轮廓 | Weather FS 采样引擎提供的 `tex`，丢弃 alpha 小于 0.1 的位置，输出 RGB 为零、alpha 为纹理 alpha。[Weather FS][weather-fs] 本包没有独立的 rain.png，具体轮廓也受游戏/资源包纹理影响，不能仅凭此包声称某个毫米宽度或特殊雨滴模型。 |
| 合成方式 | 天气阶段只累积遮罩，RGB 保持背景，alpha 乘以剩余透射率。[混合配置][blend] 随后从 `1-colortex0.a` 取雨遮罩，按天空光和日/月光颜色混合进画面；普通雨、默认可见度 1、全雨量时混合系数至多约 0.15，雪的分支另有权重。[雨合成][rain-composite] 这与让一根雨丝完全遮住后方场景不同。 |
| 速度、尺度 | Weather VS 接收原版顶点与纹理矩阵，保留传入 UV，没有自行计算世界空间每秒落速。[Weather VS][weather-vs] 因此没有证据支持“ITRP 的落速就是某个 m/s”。不能把其效果简单归结为比 Caustica 更快。 |
| 风与扰动 | 世界位置驱动扰动相位，另有慢时间变化；主风 X/Z 加旋转扰动后，按相对高度改变顶点位置。风还受平滑天空亮度控制，室外/遮蔽转换不是瞬时切换。[Weather VS][weather-vs] 默认主风 0.1/0.05、扰动 0.05。[雨设置][settings] |
| 时域 | 雨遮罩在 composite9 合入场景，后续 composite17 再执行全画面 TAA。[雨入口][composite9]、[TAA 入口][composite17] TAA 有邻域颜色约束和深度拒绝。[TAA][taa] Weather VS/FS 没有专门输出逐雨滴运动矢量，不能声称它对真实雨滴下落做了精确重投影。 |
| 雨量与远近 | 雨合成乘平滑 wetness，湿/干半衰期默认各 10 秒；相机天空亮度与生物群系降水条件也做秒级平滑。[半衰期][halflife]、[环境平滑][smooth] Weather FS 中没有单独的距离淡出函数，具体雨区范围/原版柱 alpha 仍受引擎输入控制，本次未核验引擎实现。 |
| 地面雨环 | 采样 60 帧循环的预制法线动画图，位置固定在世界 XZ，速度、尺度和强度分开调节。[雨环函数][ripple] 地面受朝上程度、雨量、孔隙率、天空亮度控制，强度按 `exp2(-距离×0.05)` 淡出；20 格剩约一半。[地面接入][terrain-ripple] |
| 水面雨环 | 与地面共用同一雨环函数，叠加到水面法线；保留朝上限制、距离淡出、水下法线翻转，改变反射/折射法线而不是另画发光圆环。[水面接入][water-ripple] |
| 与环境协调 | 雨色来自当前天空光及日/月光之和。[日月与天空][light-colors] 雨量也控制云覆盖/密度/受光、体积雾密度和雨天 Bloom；默认雨雾倍率为 2。[天气设置][settings]、[雨合成][rain-composite]、[雨天 Bloom][bloom] “自然”是多个分量共同变化，不能只按单根雨丝的颜色判断。 |

## 与当前 Caustica 的关键差别

- Caustica 在 `d4d7b6c` 底座上已经有世界空间短雨丝、端视雨点、局部风摆、前后帧逐顶点位移和 48 格远雨 LOD；不缺“独立雨丝”这个基础。[三维雨丝][caustica-ribbon]、[远雨区][caustica-field]
- **最值得优先处理的差别是透射与重建路径。** 当前雨走确定性 cutout，alpha 只决定是否命中，命中后成为粒子表面；颜色是灰色常量乘 lightmap tint。[雨材质选择][caustica-capture]、[any-hit][caustica-anyhit]、[closest-hit][caustica-chit] 雨还写入 RR 首命中法线、位置和运动信息，背景不会像 ITRP 的低权重透明合成那样完整保留。[RR guides][caustica-guide] 推断：这会增加近雨遮挡感，以及雨/背景交替时对重建历史的压力；需实机验证，尚非唯一已证实根因。
- 当前 alpha 近/远为 0.92/0.58，再乘 LOD 与边界渐隐；进入 cutout 后，**降低这个 alpha 主要收缩轮廓或提前消失，不等价于将雨半透明叠加**。[三维雨丝][caustica-ribbon] 所以仅调灰度、落速和密度不能复现 ITRP 的轻薄感。
- Caustica 的真实水面已经有共用的 `rainRipple` 路径；不是完全未实现。[水面雨环][caustica-water] 本次应检查可见性、天空暴露、法线幅度/频率及远处过滤，增强原实现，避免叠加第二套不相干的雨环。

## 可执行建议与范围

1. **本次小范围修改**：略提实际落速；分别调雨环事件密度和传播速度；核实水面调用条件与前后帧法线一致性；夜间只调环境/日月照明关联量。沿用现有原创雨环与运动矢量，不引入 ITRP 贴图或代码。
2. **下一项优先视觉工作**：为雨保留背景透射。候选为单独生成雨颜色/透射层，再按遮挡深度合成；或在相机射线中累积有限雨贡献后继续背景。两者都涉及路径、深度、RR/FG 及资源生命周期，属于独立架构改动，不能以“减小 alpha”冒充完成。
3. **再协调天气层次**：用统一平滑雨量联动雨丝可见度、远雨、雾和天空照明；对近雨/远雨逐项验收。不要为了浓密感无限增加几何或把雨环坡度一并放大。
4. **验收重点**：同一雨量下转头、屋檐出入、夜间灯下、远水面各看一轮；同时观察背景是否被雨挡黑/挡亮、是否拖尾及 FPS。源码阅读不能替代这些观感检查。

## 一手源码位置

[license]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/LICENSE.md:15
[weather-fs]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/Programs/Gbuffers/Weather_FS.glsl:26
[weather-vs]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/Programs/Gbuffers/Weather_VS.glsl:24
[blend]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/shaders.properties:256
[rain-composite]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/Programs/Composite/Volumetric_FS.glsl:87
[settings]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/Settings.glsl:392
[composite9]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/composite9.fsh:7
[composite17]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/composite17.fsh:7
[taa]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/Programs/Composite/TAA.glsl:278
[halflife]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/Programs/Composite/Soild_FS.glsl:100
[smooth]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/shaders.properties:740
[ripple]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/IndividualFunctions/Ripple.glsl:41
[terrain-ripple]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/Programs/Gbuffers/Terrain_FS.glsl:469
[water-ripple]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/Programs/Gbuffers/Water_FS.glsl:158
[light-colors]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/Programs/Composite/Overworld_VS.glsl:104
[bloom]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/Programs/Final_FS.glsl:183
[caustica-ribbon]: F:/mygit/test/Caustica_n/Caustica-pom-relief-publish/src/main/java/dev/comfyfluffy/caustica/rt/entity/RtWeatherSnapshot.java:157
[caustica-field]: F:/mygit/test/Caustica_n/Caustica-pom-relief-publish/src/main/java/dev/comfyfluffy/caustica/rt/entity/RtRainField.java:16
[caustica-capture]: F:/mygit/test/Caustica_n/Caustica-pom-relief-publish/src/main/java/dev/comfyfluffy/caustica/rt/entity/RtEntities.java:1108
[caustica-anyhit]: F:/mygit/test/Caustica_n/Caustica-pom-relief-publish/shaders/world/world.rahit.slang:70
[caustica-chit]: F:/mygit/test/Caustica_n/Caustica-pom-relief-publish/shaders/world/world.rchit.slang:315
[caustica-guide]: F:/mygit/test/Caustica_n/Caustica-pom-relief-publish/shaders/world/world_primary.rgen.slang:100
[caustica-water]: F:/mygit/test/Caustica_n/Caustica-pom-relief-publish/shaders/world/water.slang:251

## 后续实现追加（2026-10-22）

本笔记上文的“当前Caustica”描述是研究时的cutout快照。随后已独立实现背景射线透过雨、受限查询累积软覆盖、最多15%的透明混合和环境色响应，RR使用背景guide。雨仍与背景一起经RR，未采用ITRP贴图或代码，也未宣称达到相同自然度。另修正雨环出生集中在周期前55%导致的全域空档。验证与待验收边界见 `../weather/continuous-transparent-rain-2026-10-22.md`。
