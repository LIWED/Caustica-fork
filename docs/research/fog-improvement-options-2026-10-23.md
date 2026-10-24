# Caustica雾气改进建议（2026-10-23，10-24补齐）

范围：用户认为当前雾单调、偏淡，希望参考ITRP讨论优化和功能扩展。本轮为源码/配置研究，不改渲染代码、配置或部署。当前本地包仍为 `caustica-0.5-storm-lightning-test.jar`（SHA F68686E2…），源码为d4d7b6c底座叠加此前未提交修改。

## 当前已有能力与主要限制

- 已有指数高度雾，以及最多4次相机段太阳/月亮遮挡采样；解析雾作用于合格空气段，方向光柱仅相机段采样，避免随SPP/反弹重复支付阴影成本。[空气体积][air]、[Pass A][pass-a]、[Pass B][pass-b]
- 密度只有高度和全局天气/时段变化，没有雾团噪声或局部雾体。基准高度固定Y64，指数系数0.004，相当于250格才下降至原密度约37%，近地层次较宽。[CPU参数][cpu-fog]、[高度积分][height]
- 当前“晨雾”使用低太阳高度权重，同时覆盖日出、日落及整夜；并未分成独立的清晨、傍晚和夜间曲线。[CPU参数][cpu-fog]
- 环境散射使用全局weatherColor；方向光柱叠加日/月光、相位及遮挡，近96格、最多4个样本。没有按雾所在位置划分室内/室外，也没有方块灯的体积散射。[散射][air-color]、[方向光柱][shafts]
- 有一处浓度联动遗漏：airVolume.x乘了强度×基础×天气×时段，但cloudTuning.z仅为天气×时段，光柱从后者计算密度，未包含两个用户浓度旋钮。注释声称共享完整密度，实际接线不一致；它需要修正，但当前strength=1/base=1.03时只相差约3%，不足以独自解释单调观感。[CPU参数][cpu-fog]、[共享输入][cpu-shafts]、[散射][air-color]

## 为何偏淡：参数推导

读取当前测试实例caustica.toml：雾开启，strength=1、base=1.03、noon=0.18、morning=1.51、rain=1.95、thunder=1.5，体积光开启。[配置][config]
以下假设Y64、水平视线、无启动参数覆盖，按源码计算背景透射T，不是最终显示亮度/FPS实测，实际也受散射、曝光、海拔和时段影响。

| 条件 | 100格背景透射 | 200格背景透射 |
| --- | --- | --- |
| 晴天正午 | 98.53% | 97.08% |
| 满雨量正午 | 95.72% | 91.62% |
| 满雨量/雷暴正午 | 93.61% | 87.63% |
| 晴天低太阳高度 | 88.30% | 77.97% |
| 满雨量/雷暴低太阳高度 | 57.48% | 33.04% |

因此近中景在正午本来就只有很弱的空气衰减；加上空间密度平滑，较容易呈现成远处一层色，而不是有厚薄和聚散的空气体积。这是根据源码的视觉推断，未做实机A/B。

## ITRP值得参考的设计

- 本地Alpha0.8.15默认开启体积雾，组合独立基础远雾与高度集中层；高度带默认50–65格，衰减厚度另设，而非单一宽泛的全高指数梯度。[ITRP设置][itrp-settings]、[密度][itrp-density]
- 每个相机步使用阴影贴图判断受光，区分背景透射、天空散射和定向散射，并沿主光评估雾本身的光学厚度。[ITRP体积积分][itrp-volume]
- 噪声雾团、多octave及风漂移是源码中的可选分支；本地默认VFOG_NOISE_TYPE=0，不能把ITRP自然观感全归因于默认噪声。[ITRP设置][itrp-settings]、[密度][itrp-density]
- 主雾在当前渲染分辨率合成，默认进入下游全画面TAA，特定超分设置会替换该路径；反射/透明路径有低质量分支。不能把它描述为默认独立半分辨率雾缓冲或雾专属历史，也不能直接把阴影贴图步数等价成Caustica的RT阴影射线预算。详细证据见 [ITRP雾系统研究](itrp-fog-system-2026-10-23.md)。

## 建议优先级与功能扩展

下列成本为架构预估，均须实测，尚未实现。

| 优先级 | 方案 | 画面目标/功能 | 预计成本与边界 |
| --- | --- | --- | --- |
| P0 | 统一有效密度，按能见度标定 | 强度旋钮确实联动；用多少格开始雾化来描述效果 | 低，先验证数学/参数，不增加阴影射线 |
| P1 | 基础远雾+独立低空雾层 | 山体逐层淡去、近处较清晰、山谷/水面上方有明确雾带 | 低至中，均匀层可保留解析积分；先做清楚的高度/厚度控制 |
| P1 | 分离晨、昏、夜及雨后过渡 | 清晨地雾、正午散开、暴雨雨幕、雨停后缓慢消散 | 低；当前已有天气倍率，扩展形态和时间曲线，避免重复增加同义开关 |
| P1 | 低频世界锚定雾团（增强档） | 雾有薄厚、缓慢聚散和随风移动 | 中，限制密度采样，不增加细碎快速噪声；防止转头boiling/历史拖尾 |
| P1 | 局部室内外遮蔽 | 封闭室内保持清晰，透过窗户仍看见室外雾 | 中，需要雾采样位置的局部信息；只按相机位置关全局雾会误删窗外雾 |
| P2 | 受光/散射颜色与体积阴影完善 | 逆光光晕、树隙光束、暖晨光和较暗夜雾，雨雾不依赖强光柱才能可见 | 中至高，先复用现有预算；再考虑低分辨率/独立历史，避免直接提高全分辨率RT样本 |
| P2 | 生物群系、地形跟随和局部雾体 | 河岸/沼泽浓、山顶清、森林分布变化，可选洞口或指定区域雾 | 中至高，处理屋顶/树冠与真实地面差别，平滑边界和场景切换 |
| P3 | 方块灯/闪电局部照雾 | 灯下雾锥、彩色体积光、雷光照亮局部雾团 | 高，需筛选少量重要光源并限制遮挡预算；不是目前已有的全局雷光提亮 |

建议首轮先交付P0、两层雾和清楚的晨雨变化，再加低频雾团与室内边界；随后评估体积光架构与局部光源。设置优先提供晴朗/晨雾/雨幕等预设，以及能见度、雾层高度/厚度、雾团强度/速度、质量档，避免堆一组原始采样参数。

验收应同时覆盖：海边晨雾、正午远山、森林逆光、雷暴、室内望向窗外和转头运动；看层次、细节/反射、室内串雾、条纹/boiling与FPS/GPU帧时。分析阶段不承诺固定性能收益，第三方源码只参考设计，不复制实现。

[air]: F:/mygit/test/Caustica_n/Caustica-pom-relief-publish/shaders/world/air_volume.slang:16
[height]: F:/mygit/test/Caustica_n/Caustica-pom-relief-publish/shaders/world/air_volume.slang:32
[air-color]: F:/mygit/test/Caustica_n/Caustica-pom-relief-publish/shaders/world/air_volume.slang:68
[shafts]: F:/mygit/test/Caustica_n/Caustica-pom-relief-publish/shaders/world/air_volume.slang:97
[cpu-fog]: F:/mygit/test/Caustica_n/Caustica-pom-relief-publish/src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java:1002
[cpu-shafts]: F:/mygit/test/Caustica_n/Caustica-pom-relief-publish/src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java:1033
[pass-a]: F:/mygit/test/Caustica_n/Caustica-pom-relief-publish/shaders/world/world_primary.rgen.slang:68
[pass-b]: F:/mygit/test/Caustica_n/Caustica-pom-relief-publish/shaders/world/world.rgen.slang:97
[config]: E:/Minecraft/.minecraft/versions/caustica_test/config/caustica.toml
[itrp-settings]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/Settings.glsl:518
[itrp-density]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/IndividualFunctions/VolumetricFog.glsl:5
[itrp-volume]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/IndividualFunctions/VolumetricFog.glsl:125
