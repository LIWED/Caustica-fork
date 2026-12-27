# 厚云漫射、晨昏受光与晴空蓝度

2026-12-22 · 基于 P44 `528b407` 的离线试验。未改运行时。常用实例检查时启用 `fg-behind-glass-fix-20261221-234839`，包内缺少 P44 的 cloud_view、cloud_weather、cloud_resolve 三个独立着色器，不能当作 P44 实机基线。

[拖动比较同一片云](cloud-lighting-2026-12-22.html) · [P44 实机记录](../weather/cloud-types-p44.md)

从左到右是基线、只加漫射、再分开云与地表调色并调整蓝天、最后按受光强弱重新分配亮暗。从上到下是正午、日出后、落日前、太阳接近西侧地平线。同一行固定曝光。

![P44 离线光照对照](cloud-lighting-2026-12-22.png)

## 参考与差距

- [HanPi Volume Cloud · AshenOneArt](https://github.com/AshenOneArt/HPVolumeCloud) 的 `phi_fwd` 是厚云内近似各向同性的漫射场。[EvaluateSunLuminance 与 EvaluateCloud](https://github.com/AshenOneArt/HPVolumeCloud/blob/main/VolumetricClouds.hlsl) 在朝光源的采样中估计散射沉积、扩散衰减和边界受光，再把颜色随太阳变化的漫射按视线段不透明度积入。作者保留了方向性散射。仅沿一个方向估算，属于实时近似。
- 本地 Ray 的 `program/sky/sun_sky_light.csh:222–244` 单独求代表云高的日月照度。`lib/sky/cloud_lighting.glsl:44–141` 分开天光、地面反照、逐阶减弱方向性的散射、近处遮光与上层透射率。iTRP 的 `Lib/IndividualFunctions/NUBIS.glsl:61–87` 采用快慢衰减两项，并按局部高度调节底部亮度。
- P44 [光照积分](../../shaders/world/cloud_nubis.slang#L425) 的慢衰减项也乘了与直射相同的双 HG 权重。正对光源时权重约 8.29，垂直于光源时约 0.49。比值仅描述该项方向性。晴天环境项来自[雾色](../../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java#L1905)，缺少独立天光和地面反照。中档低云的三个探测段只累计到 84 格，无法可靠估计厚云完整光路。
- [低太阳直射](../../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java#L1943) 为了保护地物颜色，在西侧近地平线趋近按亮度重配的浅暖色。云也取这个值。[天空合成](../../shaders/world/world.rmiss.slang#L243) 还将天空和云一起传给 [duskAmbient](../../shaders/world/twilight.slang#L69)，最强时向灰色混合 82% 再按通道压暗。日出没有同等的西侧处理。命中地形的[有限云段](../../shaders/world/world_primary.rgen.slang#L186) 直接累加云辐射，路径不同。重构时要统一云的颜色处理，避免穿云时跳色。
- [天空散射](../../shaders/world/world.rmiss.slang#L203) 以固定 1.2 增强饱和度，大气本身仍随时间变化。仅增强饱和度可能强化青色。试验按太阳高度与视线仰角增强蓝通道并守住亮度，保留地平线。实机还要检查雾、曝光、色调映射以及间接光是否偏蓝。

## 试验读数

海岛附近 X −27327、Y 88、Z 36834，朝 −Z。两层、中档、59% 云量、5495 格。沿用 P44 的密度、光照探测和视线积分。第二列用已有近处与总光学深度控制低云漫射的建立和衰减，独立于观察方向。没有移植 HP 的代码或实现其完整扩散核。第三列恢复云光色度并保留原暮光压暗。第四列额外用光学深度限制厚处的补光、增强薄处直射，并试加低太阳暖色。

| 指标 | 基线 | 只加漫射 | 分开调色 | 分区受光 |
| --- | ---: | ---: | ---: | ---: |
| 正午厚云区域线性亮度中位数 | 0.374 | 0.761 | 0.761 | 0.728 |
| 正午该区域亮度 P90/P10 | 2.54 | 1.73 | 1.73 | 3.44 |
| 西侧太阳高度约 0.86° 时该区域线性 R/B 中位数 | 0.66 | 0.70 | 6.29 | 10.60 |

厚云按 8 帧平均透射率小于 0.1 筛选，共 22255 像素。各方案同一时刻每帧透射率逐像素相同。纯晴空 5208 像素在前两列也相同。表内取显示映射前的数据。每列分别使用相同的四档曝光，不能跨行判断日夜明暗。

**取舍**　第二列容易抹平起伏，第四列晨昏薄边偏强，横纹更显眼。优先在第三、四列之间调节，保留云底冷色。正式实现可按各层代表高度预计算独立日月光色，继续控制地表染色。P45 云影缓存应为低云提供上层剩余透射率，避免把已计入的自遮挡重复乘到漫射上。检查云下、云内、俯视地形、水面反射、雷雨、日月交替与快速转向。

## 复现与限制

使用 P44 的 Java 噪声和 CPU Slang 测试驱动。先运行 `python scripts/test_cloud_banding.py --out build/p44verify` 生成噪声，再运行 [cloud_lighting.py](../../scripts/experiments/cloud_lighting.py)，入口在 [cloud_lighting.slang](../../scripts/experiments/cloud_lighting.slang)，结果写入 `build/cloud-lighting/study.png`。需 Vulkan SDK、MinGW、JDK 25、NumPy 和 Pillow。

每格 384×168，8 帧均值。直接算大气散射，雾色使用随太阳高度缩放的固定样值。未模拟太阳圆盘、地平线附加余晖、场景雾、自动曝光、游戏色调映射、时域重建或帧生成。太阳均在地平线以上，尚未测落山后高云受光。未测 GPU 耗时。
