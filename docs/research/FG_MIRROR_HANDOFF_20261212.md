# P3.1 镜面帧生成交接

**实机验收未通过。** 用户在原街景复测后确认，横移时镜中近处树叶仍有纹理重叠和局部拉扯。此前用户的开关对照只在开启 DLSS 帧生成时复现。染色玻璃折射滞后已单独验收，设置为关闭「玻璃边缘物理 Guide 回退」、开启「玻璃局部历史拒绝遮罩」。

## 下轮复现

1. 使用 OSHACRA ISLAND 原街景里 `z=36529` 的单面镜和现有树叶。**保持镜前无遮挡，清除测试视线里的玻璃和第二面镜子。** 在存档副本操作，复现路线全程保持镜前净空。
2. 以最新实机日志中的 **2560×1411** 起测，内部尺寸为 1485×818。用 SDR、DLSS 光线重建平衡档、镜面 PSR、2× 帧生成，关闭 DH 远景。2026-12-12 `latest.log` 在 14:14:45 记录进入 `NEAR_ONLY_FG_MIRROR`，14:15:36 记录 RR 遮罩已提交。
3. 在用户原镜头与横移速度下复现。分开保存连续的真实帧和生成帧，校准生成帧的中间位姿，再用固定中间位姿实际渲染参考图。优先看用户指出的近叶纹理、错位最重的帧和匹配失败区域。对照同轨迹的纯物理 FG、当前候选及关闭 FG。以用户原场景的动态观感确定是否通过。

## 现有证据和入口

- 工程 `F:\mygit\test\Caustica_n\Caustica-guide-status`，分支 `codex/mc26.3-p31-gameplay`，镜面补偿提交 `182daa2`。常用实例已启用 `caustica-0.5+mc26.3.p31-fg-mirror.jar`，Gemini 的 `dh-g1b-cull` 包以 `.jar.disabled` 保留。
- 候选用通过验证的静态单面镜虚像运动补偿 FG，保留物理深度。范围由当前帧的镜面邻域和视差检查决定。代码入口为 [`fg_mirror_motion.slang`](../../shaders/world/fg_mirror_motion.slang) 与 [`RtComposite.java`](../../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java)。
- 2560×1440 自动回放里，123 个可唯一匹配的近叶横移纹理块的位移绝对误差 P95 从 3.15 降至 0.14 像素。该统计遗漏了部分无法匹配的重影，实机问题仍在。`build/psr-p31-fg-mirror-candidate` 保存摘要和对照图，原始读回已清理。 [实验记录](PSR_EXPERIMENTS.md#p31-单镜面-fg-运动补偿2026-12-12)
- 复用 `scripts/experiments/psr_p23a/prepare_fg_mirror_street.py` 的 `candidate physical repeat no-fg` 四组，按实际复现调整分辨率和相机轨迹。现有 `occlusion` 模式会在镜前加石块和染色玻璃，属于已完成的写入范围检查。 [回放脚本](../../scripts/experiments/psr_p23a/prepare_fg_mirror_street.py)
