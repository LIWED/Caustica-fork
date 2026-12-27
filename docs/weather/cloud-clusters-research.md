# 让云团聚成大片，同时保留天空缺口

基线为第二阶段 `c0463a6`。**建议分别控制云系范围和云腹宽度。** 放宽低云天气带后，最大连片会增大，但四个区域的厚云平均连续长度反而可能缩短。先把高覆盖区域组织起来，再让三维主体横向变宽。保留局部云塔、碎云和细节原有尺度。

## 现有实现与参考依据

- [P43](cloud-banks-p43.md) 已有弯曲云带、独立缺口和共用云底。[第二阶段](nubis2.md) 调整翻滚和丝缕，在粗密度为零处会提前返回，单改侵蚀无法跨越这种间隙。[着色器](../../shaders/world/cloud_nubis.slang) 中的 `lowCloudWeather` 控制覆盖，`cloudDensity` 还要通过主体与阈值的比较。
- 据 [RtCloudNoise](../../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtCloudNoise.java) 和[早期形态试验](../research/cloud-morphology-2026-12-21.md)，基线天气带 R 的主格距约 1305×590 格，缺口 R 约 410×305 格。三维主体 G 仍有约 71、35 格两档起伏。格距由纹理周期和频率算得，实际云宽需从密度场测量。
- Guerrilla [Nubis 2017，第 54–58 页](https://www.advances.realtimerendering.com/s2017/Nubis%20-%20Authoring%20Realtime%20Volumetric%20Cloudscapes%20with%20the%20Decima%20Engine%20-%20Final%20.pdf#page=54) 用低频场调节区域覆盖，并展示 Perlin 偏连片、Perlin-Worley 偏岛状的差异。Webanck 等的 [Procedural Cloudscapes，第 4 节](https://perso.liris.cnrs.fr/eric.galin/Articles/2018-cloudscapes.pdf#page=4) 将总体密度分布和高频变化分开建模。
- [NASA 智利沿海卫星观测](https://science.nasa.gov/earth/earth-observatory/ex-cell-ent-clouds-off-chiles-coast-150926/) 展示了云围绕空隙以及云填满单元的两种形态。[WMO 堡状云](https://cloudatlas.wmo.int/en/clouds-species-castellanus.html) 的多个塔状突起共享底部。可用这两种特征检查俯视留白和侧面层次。下文参数是工程试验值。
- 本地 Ray `75b70ab` 的 `shaders/lib/sky/cloud_density.glsl` 第 232–247 行在大积云附近压低中小单元的出现率，并使层积云顶向边缘降低。iTRP 的 `Lib/IndividualFunctions/NUBIS.glsl` 第 3–48 行在主体和覆盖计算之后按需侵蚀。可借鉴前者保留大团外的留白，沿用后者的空区早退。

## 离线实测

晴天自动模式，沿用[四区、12 格间距、每列 80 点](../research/cloud-morphology-2026-12-21.md)的测法。各区按垂直密度累积量选最高的 30% 为厚云，合并横纵扫描段求平均长度，按上下左右计算最大连通片占厚云面积。表中均为四区等权平均。

| 云量 | 天气场 | 实际低云占地 | 厚云连续长度 | 最大连片占比 |
| --- | --- | ---: | ---: | ---: |
| 59% | 基线 | 39.1% | 148 格 | 37.3% |
| 59% | A | 38.2% | 144 格 | 56.1% |
| 59% | B | 38.6% | 153 格 | 58.3% |
| 83% | 基线 | 55.1% | 179 格 | 45.0% |
| 83% | A | 54.6% | 173 格 | 57.9% |
| 83% | B | 55.0% | 190 格 | 63.9% |

- **A** 将 `band` 周期从 5220×2360 调到 8000×3800。令 `k = smoothstep(0.35, 0.61, band.r)`，`front = lerp(gap.r, band.r, 0.62 + 0.19*k)`，覆盖公式中 `gap.g - 0.54` 的系数从 0.20 改为 `0.24 - 0.12*k`。云带内部减少局部切割，外围保留凹口。
- **B** 在 A 基础上，让邻近的密集云柱有一部分共同的对流变化。在计算 `deck` 前令 `active = lerp(active, smoothstep(0.38, 0.76, 0.58*band.r + 0.42*band.g), 0.55*smoothstep(0.32, 0.62, band.r))`。只测晴天。把 0.55 推到 1 时，83% 云量下有一区最大片占 85.6%，容易过度连接。
- **区域差异明显。** 59% 时，B 在海岛区的连续长度由 126 增至 204 格，在第四区却由 189 降至 130 格。另试 7600×4000、固定云带权重 0.76、缺口 G 系数 0.14，在 83% 时海岛低云占地从 58.2% 降至 37.4%。单看一个机位容易误判。

**复测方法与边界。** 本次在内存中以 NumPy 和 SciPy 按基线公式重算天气图，使用项目 64³ RGBA8 噪声、周期三线性采样、24 格网格和半精度取整。将四通道结果传入 [CPU 测试入口](../../src/test/cpp/cloud_banding_runner.cpp) 的 `runCloudImage`，使用 `build/edge2-check/cloud_banding.dll`、区域编号 0–3、模式 −8、320×224，再按 [stats](../../scripts/experiments/cloud_morphology.py) 统计。83% 基线复算与原有四区数组的连续长度和最大连片占比按表中精度一致。测试脚本的列探针固定写入 0.83，59% 实验通过输入天气图控制，限于已缓存的低云区域。以上仅替换天气图，三维密度和边缘保持第二阶段。未测试新云塔、实机画面或 FPS。

## 下一步验证建议

1. 先只将低云 `mass` 的水平采样频率乘 0.72，保持垂直频率、`turret`、边缘采样域及风速不变。再配 A，仍碎才配 B。保留晴天积云的离散特点。避免随局部湿度直接缩放绝对坐标，以免远离原点时纹理被拉成条纹。
2. 用相同天气和机位对照。建议四区平均占地变化控制在 3 个百分点以内，连续长度争取提高 25%，单区最大连片超过 75% 时检查是否盖满天空。若有效列不足 30%，改用固定累积密度门槛并单列结果，避免把空列算进厚云。
3. 保持天气缓存、远处程序化回退和阴影共用计算。上述候选无需增加纹理读取或步数，但覆盖变化会影响早退。复跑 [连续积分测试](../../scripts/test_cloud_banding.py) 和[第二阶段海岛回放](nubis2.md)，对照云视图与环境缓存 GPU 时间、真实 FPS、低角度缺口、侧视塔顶和穿云稳定性。
