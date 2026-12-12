# P3.1 镜面帧生成交接

## 复测结果（2026-12-12）

`p31-fg-pair` 待用户动态验收。使用 OSHACRA ISLAND 副本，清除 12 块玻璃、9 块其他镜面，保留 15 块原镜面。窗口 2560×1411，内部 1485×818，SDR、RR 平衡、镜面 PSR、2× FG，关闭 DH。使用交接脚本原轨迹，每个真实帧横移 0.055 格，未记录用户手动移动的精确速度。

静态单镜面反射到天空时，以齐次方向投影得到运动，平移不影响天空。此前虚像运动只覆盖有限端点，天空沿用镜面运动。仅补天空后，正向 11 帧叶缘平均 RGB 误差由 6.03 降到 5.11。再将 FG 专用深度同步换为同一虚像的反向 Z 深度，降到 4.12。三个像素半径内沿横纵方向检查同一镜面，排除了街景左上角的金属百叶。保留原视差保护、物理运动缓冲和玻璃设置。

下表包含反向的三帧，共 14 个生成帧。每个参考机位关闭 FG 并静止 16 帧，日志核对参考位置为两端相机中点。统计 1024×640 中央读回的叶缘 [210,285)×[0,75) 和内部 [12,186)×[8,175)，逐像素计算 RGB 绝对误差，范围 0–255，不过滤匹配失败区域。

| 输入 | 叶缘均值 | 逐帧叶缘 P95 均值 | 内部均值 |
| --- | ---: | ---: | ---: |
| 纯物理 | 3.93 | 13.45 | 13.42 |
| 纯物理重复 | 3.88 | 13.29 | 13.34 |
| 旧候选 | 6.24 | 24.88 | 3.95 |
| 深度与运动同步 | 3.93 | 13.55 | 3.94 |

反向第一帧（18）最明显。叶缘区域两端均呈蓝天且变化小的像素中，生成帧与两端均值偏差超过 10 的累计像素数从 133 降为 1。该指标只检测稳定背景上的残影。第 12、17、42 帧镜外运动改写均为 0。叶片细节仍比静止参考柔和。

![反向第一帧，依次为物理、旧候选、深度与运动同步、静止参考](fg-mirror-pair-18.png)

复现时从工程根目录运行以下命令。两次准备后分别在各自的 `run-wedge-mirror-street-*` 目录用 Java 25 执行 `java @client.args` 并保存输出为 `stdout.log`。使用新目录，保留原始存档。

```powershell
$probe = "scripts/experiments/psr_p23a"
python -B "$probe/prepare_fg_mirror_street.py" --windowed --root build/before candidate physical repeat no-fg reference
python -B "$probe/prepare_fg_mirror_street.py" --windowed --root build/after --runtime build/libs/caustica-0.5+mc26.3.p31-fg-pair.jar candidate
python -B "$probe/compare_fg_midpoints.py" build/before build/after
```

完整构建通过，311 项 Gradle 测试和 201 项 PSR 检查通过。已核对 54 个 Shader、版本、原生库与 SHA-256，常用实例启用 `p31-fg-pair`，旧包禁用保留。无读回的正式运行包短回放，按旧、新、新、旧顺序，场景准备完成后 2× 帧生成稳定区间显示帧率中位数依次为 62.1、57.1、57.4、53.8 FPS。各轮启动时均有一次复制回退，场景准备完成后未见回退。短回放不足以判定性能变化。

## 原始反馈

**旧候选实机验收未通过。** 用户在原街景复测后确认，横移时镜中近处树叶仍有纹理重叠和局部拉扯。此前用户的开关对照只在开启 DLSS 帧生成时复现。染色玻璃折射滞后已单独验收，设置为关闭「玻璃边缘物理 Guide 回退」、开启「玻璃局部历史拒绝遮罩」。

## 原复现要求

1. 使用 OSHACRA ISLAND 原街景里 `z=36529` 的单面镜和现有树叶。**保持镜前无遮挡，清除测试视线里的玻璃和第二面镜子。** 在存档副本操作，复现路线全程保持镜前净空。
2. 以最新实机日志中的 **2560×1411** 起测，内部尺寸为 1485×818。用 SDR、DLSS 光线重建平衡档、镜面 PSR、2× 帧生成，关闭 DH 远景。2026-12-12 `latest.log` 在 14:14:45 记录进入 `NEAR_ONLY_FG_MIRROR`，14:15:36 记录 RR 遮罩已提交。
3. 在用户原镜头与横移速度下复现。分开保存连续的真实帧和生成帧，校准生成帧的中间位姿，再用固定中间位姿实际渲染参考图。优先看用户指出的近叶纹理、错位最重的帧和匹配失败区域。对照同轨迹的纯物理 FG、当前候选及关闭 FG。以用户原场景的动态观感确定是否通过。

## 现有证据和入口

- 工程 `F:\mygit\test\Caustica_n\Caustica-guide-status`，分支 `codex/mc26.3-p31-gameplay`，镜面补偿提交 `182daa2`。常用实例已启用 `caustica-0.5+mc26.3.p31-fg-mirror.jar`，Gemini 的 `dh-g1b-cull` 包以 `.jar.disabled` 保留。
- 候选用通过验证的静态单面镜虚像运动补偿 FG，保留物理深度。范围由当前帧的镜面邻域和视差检查决定。代码入口为 [`fg_mirror_motion.slang`](../../shaders/world/fg_mirror_motion.slang) 与 [`RtComposite.java`](../../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java)。
- 2560×1440 自动回放里，123 个可唯一匹配的近叶横移纹理块的位移绝对误差 P95 从 3.15 降至 0.14 像素。该统计遗漏了部分无法匹配的重影，实机问题仍在。`build/psr-p31-fg-mirror-candidate` 保存摘要和对照图，原始读回已清理。 [实验记录](PSR_EXPERIMENTS.md#p31-单镜面-fg-运动补偿2026-12-12)
- 复用 `scripts/experiments/psr_p23a/prepare_fg_mirror_street.py` 的 `candidate physical repeat no-fg` 四组，按实际复现调整分辨率和相机轨迹。现有 `occlusion` 模式会在镜前加石块和染色玻璃，属于已完成的写入范围检查。 [回放脚本](../../scripts/experiments/psr_p23a/prepare_fg_mirror_street.py)
