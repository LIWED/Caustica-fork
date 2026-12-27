# ITRP 体积云技术对照（2026-10-27）

范围：研究本地 iterationRP Alpha 0.8.15 的实际路径，用于 Caustica 原创体积云设计；本记录不是性能验收结果。保留现有平面云作为低消耗模式，不合并本轮以外的水体修改。

## 来源与边界

- 原包：`E:\Minecraft\.minecraft\versions\voxy1.21.11-Fabric 0.18.4\shaderpacks\iterationRP Alpha 0.8.15.zip`。
- 包 SHA-256：`717D0B7211BEF3894A35B2F9632A318B3661C9F1FCEED9003D35C86D0DBCC433`。
- 当前研究目录：`F:\mygit\test\Caustica_n\shaders\itrp`；以下行号均为其中源码。版本/作者见 `lang/en_US.lang:3–5`。
- ZIP 根目录 `LICENSE.md` 标明 ©2025 Tahnass，并要求使用其中部分源码或再分发时取得许可。因此只研究方法与调用结构，不复制 ITRP 代码、噪声纹理或其他资源；Caustica 实现及噪声独立生成。
- 公共技术依据：[Guerrilla Nubis 2017](https://www.guerrilla-games.com/read/nubis-authoring-real-time-volumetric-cloudscapes-with-the-decima-engine)、[Nubis 概览 2018](https://www.guerrilla-games.com/read/nubis-realtime-volumetric-cloudscapes-in-a-nutshell)。其平台耗时不能外推 Caustica。

## 已核实的成本控制

| 项目 | 本地源码证据 | 含义 |
| --- | --- | --- |
| 纹理密度场 | `shaders.properties:459–460`，`NUBIS.glsl:3–48` | 基础噪声 128³ RGBA8、细节噪声 32³ RGB8；不是每步现场计算多层三维 hash。 |
| 先粗后细 | `Lib/IndividualFunctions/NUBIS.glsl:31–45` | 基础密度非空且请求细节时才读取细节纹理；空云不支付全部侵蚀成本。 |
| 有界视线积分 | `NUBIS.glsl:115–122,141–158` | 默认 `CLOUD_QUALITY=1.0`（`Lib/Settings.glsl:481`）时每条云视线 12–20 步；靠地平线更多，透射率低于 0.0001 提前结束。 |
| 有界自阴影 | `NUBIS.glsl:61–89` | 5 次沿光线逐渐拉开的密度探针，最后 2 次省略细节；直射相函数与经验多次散射/天空光共同塑形。 |
| 主天空独立积分 | `Lib/Programs/Composite/Sky_Overworld_FS.glsl:67–118` | 先排除有几何深度的像素，再独立计算天空和体积云；并非直接显示下面的低分辨率 skybox。 |
| 次级天空缓存 | `Lib/Programs/Composite/SkyImage_CS.glsl:74–135` | 统一生成天空/云辐射和透射率，默认累计 97% 历史；时间跳变或首帧清历史。 |
| 缓存默认大小 | `Lib/Settings.glsl:113`，`shaders.properties:273–275`，`SkyImage_CS.glsl:30–50` | 默认每面 64，六面排成 192×128 的 3×2 图集；不是 192×128 经纬图。 |
| 反射/GI 查缓存 | `Lib/PathTracing/Tracer/SpecularTracer.glsl:16–17`，`Lib/Programs/Composite/DiffuseTracing_FS.glsl:74–75,432–433`，`Translucent_FS.glsl:716` | 次级路径不为每次天空查询重复完整云积分，是移植到光追管线时最关键的摊销方式。 |

`NUBIS.glsl` 的密度纹理采样固定 LOD 0；此次未发现分层空区跳跃、密度 mip 层级加速，不能把这些宣传成该版本已有实现。主天空有逐帧采样偏移，但上述 97% 累计属于次级 skybox；不能据此宣称主天空已有专门的低分辨率云重投影。

云影消费者见 `Lib/IndividualFunctions/CloudShadow.glsl:28–52`，默认范围/大小见 `Lib/Settings.glsl:512–515`。`NUBIS.glsl:199–210` 有双粗密度探针的 `CloudShadowTex` 定义，但本目录只检出其定义，未确认生产者与运行绑定；因此不将完整云影缓存视为已验证的默认运行路径。

## Caustica 的实现取舍建议

1. 保留平面云默认模式与旧配置；增加“云模式：平面／体积”，现有覆盖度、浓度、速度和云层数继续生效。
2. 体积模式使用独立生成的可平铺三维噪声、垂直轮廓、粗密度门控及细节侵蚀；直射遮蔽和低阶多次散射分开控制，雨天自然增厚并压暗云底。
3. 主视线使用完整但有上界的积分；反射/GI 使用小尺寸方向环境缓存，显式记录其相机中心近似。不要把 12–20 步及每步 5 次光照采样无差别搬进所有次级天空 miss。
4. 云影沿用有界世界坐标粗探针；避免每个 NEE、空气雾或水体积分点重新做完整云自阴影。
5. 对历史采用时间相关权重，并在传送、维度/模式变化、太阳或天气跳变时失效；闪电不能被长历史压住。首次读图前必须完成初始化，缓存写入和光追读取有明确屏障。
6. 平面模式不调度体积计算；体积资源按需分配。模式切换应只改变云路径，避免触发材质/地形重载。

建议初始质量预算（Caustica 的独立设计参数，非 ITRP 原值，最终以实际实现及验收为准）：

| 档位 | 每层主视线步数 | 每个非空样本的光照探针上限 | 次级环境缓存 |
| --- | --- | --- | --- |
| 低 | 12–16 | 2 | 约 128×64 等面积量级 |
| 中 | 16–24 | 3 | 约 192×128 等面积量级 |
| 高 | 24–32 | 5 | 约 256×128 等面积量级 |

缓存格式、投影和分辨率须作为 Caustica 自身选择，不必照搬图集布局。现有“云采样数”应继续给出清楚的实际预算；不能让两层云悄悄变成无限制翻倍。

## 验收重点

2026-10-28实现差异追加：`Sky_Overworld_FS.glsl:88,118`把`BlueNoiseTemporal().xy`传给云积分，`TemporalNoise.glsl:8–9`含像素噪声及时间旋转，`NUBIS.glsl:121`偏移视线起点。首轮Caustica固定中点遗漏了这一步；当前独立空间哈希/时间旋转及双密度积分属于自身实现，不把它称为ITRP的蓝噪声算法，也未复制其资源。水平条带的生产图像复现与修正见`../weather/cloud-banding-2026-10-28.md`。

- 数值：相机位于云下、云内、云上；水平射线；天空及有限距离几何；跨坐标重定位时密度连续；透射率在 [0,1]，零密度为单位透射且无 NaN。
- 画面：晴/雨/雷暴、日出日落/夜晚、地平线、云底/边缘/穿云、运动时稳定性、云影和水面反射；切换回平面后效果保留。
- 性能：同场景、同设置先 FG-off，分别测试天空占比较大与地面占比较大；预热后至少配对记录主视线、环境缓存与总 GPU 帧时。FG-on 单独评估。
- 生命周期：首次开启、反复开关、窗口缩放、资源重载、退出/重进存档、传送；平面/关闭态不增加体积云 dispatch，资源不逐次泄漏。
- 构建成功只代表候选可测试；实际画质、成本及相对 ITRP 的体验均待用户实机验收。
