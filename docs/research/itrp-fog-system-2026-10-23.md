# ITRP 雾系统源码研究（2026-10-23，10-24补齐）

范围：本地 iterationRP Alpha 0.8.15 源码；区分包内默认值、可选分支和设计建议。未确认用户运行ITRP时的外部设置，未测其帧时，也未改动Caustica渲染代码。

来源：`E:\Minecraft\.minecraft\versions\voxy1.21.11-Fabric 0.18.4\shaderpacks\iterationRP Alpha 0.8.15.zip`，SHA-256 `717D0B7211BEF3894A35B2F9632A318B3661C9F1FCEED9003D35C86D0DBCC433`。解包研究目录位于工程外的 `.superpowers/research/itrp-alpha-0.8.15`；下列引用均指向本地原始源码，不复制第三方实现或资源。

## 默认值与可选功能

| 项目 | 包内默认值 | 证据 |
| --- | --- | --- |
| 体积雾 | 开启；主视线6步 | [设置][settings] |
| 空间噪声 | 关闭，VFOG_NOISE_TYPE=0；可选噪声分支 | [设置][settings]、[密度][density] |
| 高度层 | 50–65格范围内密度不随高度衰减，范围外平滑下降；falloff=40 | [设置][settings]、[高度密度][density] |
| 基础远雾 | 独立baseDensity，与高度层相加；按时段和远距设置缩放 | [基础浓度][base] |
| 主光方向雾自遮蔽 | 每个视线步另取4个密度样本 | [设置][settings]、[主光积分][lighting] |
| 彩色透明阴影 | VFOG_STAINED关闭；开启后读透明深度与颜色 | [设置][settings]、[阴影采样][shadow] |
| 室内雾 | INDOOR_FOG关闭；使用相机天空亮度近似压低雾 | [室内设置][indoor-setting]、[室内处理][indoor] |
| TAA | 开启；超分设置可替换composite17路径 | [TAA设置][taa-setting]、[程序开关][programs] |

“自然感来自噪声”并不适用于此包的默认值。源码显示默认主要由基础远雾、高度集中层、时段/天气变化及受光遮挡组合；它们对实际观感的贡献仍是源码推断，未做独立实机消融。

## 密度与天气

- 无噪声分支将高度层与基础雾相加，再乘时段/天气因子；高度带之外用指数衰减，不是整个世界共用单一宽高度梯度。[密度函数][density]
- 噪声分支支持多层频率、覆盖阈值及风漂移，XYZ缩放不同。水平/垂直scale设置虽有声明，本研究所读密度函数使用固定缩放，不能仅凭菜单声明认定设置实际生效。[噪声密度][noise]、[风][wind]
- 主合成根据fogTime、wetness及局部降水条件调整倍率，默认雨倍率2；这是独立于雨丝轮廓的空气介质变化。[天气调用][weather]
- 步长另乘0.23979，基础密度又依赖far/LOD距离；因此原始density数值不能直接搬到Caustica比较雾浓度。[距离缩放][base]

## 光照、遮挡与室内边界

- 相机视线步进同时积分背景透射、天空散射和主光散射，最后组合三者；主光有前向相位，雾与光束的强度可分别调节。[积分][lighting]、[颜色合成][color]
- 每个视线步读取solid shadow map；彩色透明阴影只在可选分支启用时读取。沿主光方向的额外循环查询的是雾密度，不是每步新增4条几何阴影射线。VFOG_VOLUMETRIC_LIGHTING的外层条件在此文件中被注释，不能仅关同名宏就推断循环消失。[主光积分][lighting]、[阴影][shadow]
- VFOG_CLOUD_SHADOW设置默认关闭，函数内逐位置云影代码也被注释；仍有全局天气/云遮蔽因子影响光束颜色。不能宣称此版本默认实现局部云影投射到雾。[局部云影][cloud]、[全局着色][color]
- 室内抑雾依赖eyeBrightnessSmoothCurved，属于相机周围环境的近似，不是逐雾采样位置判断封闭空间。用于Caustica时，应保留透窗可见的室外雾，不能照搬相机进屋就压低整条视线的策略。[基础密度][base]、[室内处理][indoor]

## 合成与成本边界

- composite9引入Volumetric_FS，在当前渲染像素上读取背景与深度并合成雾；默认TAA位于后续composite17。启用特定超分设置时composite17被禁用，不能把TAA路径描述为无条件运行。[雾入口][entry]、[像素读取][pixels]、[TAA入口][taa]、[程序开关][programs]
- 所查主雾路径没有独立半分辨率雾缓冲或雾专用历史；下游全画面时域处理不等于雾专属历史。这两者若用于Caustica，属于新架构方案。
- 透明和镜面体积路径定义VFOG_LQ，将视线步数降至3。[透明入口][translucent]、[镜面入口][specular]、[步数][steps]
- ITRP以阴影贴图查询几何遮挡；Caustica当前使用RT visibility。不能把ITRP的6步直接等价为Caustica增加至6条实时阴影射线，更不能仅按步数预测FPS。

适合借鉴的顺序：密度分层与明确能见度 → 清晨/降雨形态 → 缓慢低频雾团及局部室内边界 → 受控预算下的体积光。Caustica具体方案见 [雾气改进建议](fog-improvement-options-2026-10-23.md)。性能成本和视觉收益均待实现后验证。

[settings]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/Settings.glsl:518
[density]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/IndividualFunctions/VolumetricFog.glsl:5
[noise]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/IndividualFunctions/VolumetricFog.glsl:32
[base]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/IndividualFunctions/VolumetricFog.glsl:93
[wind]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/IndividualFunctions/VolumetricFog.glsl:114
[lighting]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/IndividualFunctions/VolumetricFog.glsl:127
[shadow]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/IndividualFunctions/VolumetricFog.glsl:163
[cloud]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/IndividualFunctions/VolumetricFog.glsl:182
[color]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/IndividualFunctions/VolumetricFog.glsl:212
[indoor-setting]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/Settings.glsl:459
[indoor]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/IndividualFunctions/VolumetricFog.glsl:232
[weather]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/Programs/Composite/Volumetric_FS.glsl:172
[entry]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/composite9.fsh:7
[pixels]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/Programs/Composite/Volumetric_FS.glsl:107
[taa-setting]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/Settings.glsl:572
[taa]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/composite17.fsh:7
[programs]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/shaders.properties:111
[translucent]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/Programs/Composite/Translucent_FS.glsl:65
[specular]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/Programs/Composite/SpecularVolumetric_FS.glsl:62
[steps]: F:/mygit/test/Caustica_n/.superpowers/research/itrp-alpha-0.8.15/shaders/Lib/IndividualFunctions/VolumetricFog.glsl:83
