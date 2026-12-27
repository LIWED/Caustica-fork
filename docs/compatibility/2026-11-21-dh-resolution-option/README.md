# DH 分辨率开关与帧呈现检查

## 分辨率

- 用户反馈上一版固定跟随内部尺寸，远方轮廓和材质明显变糊。上一轮 2560×1411 性能档的额外表面附件约由 69 MiB 降至 17 MiB，实机帧率没有测到收益。[上一轮实测](../2026-11-20-dh-native-resolution/README.md)
- 视频设置的「光线追踪 → 渲染与性能 → DH 低分辨率渲染」默认关闭，按输出尺寸绘制。开启后，Caustica 调用 DH 捕获时采用光追内部尺寸。实际模式变化会重置运动、光线重建、补帧和景深历史。
- `a7bd7` 的 290 项 JUnit、28 份 SPIR-V，以及 JAR 内两种语言、配置默认值、原生库和 Shader 核验通过。[包核验](verification.json)
- 固定 2560×1411 输出与性能档，实机日志在 11:56:53、12:02:30 和 12:05:50 分别记录 DH 采集 2560×1411、1280×706、2560×1411。用户确认切换有效，关回后清楚。

## 帧呈现

854×480 输出在 11:39:11–11:39:22 的提交统计中，真实帧中位数为 84.9 FPS，生成加真实帧的提交中位数约 170 FPS。[上一包提交采样](prior-submission-rate.json)

2560×1411、DLSS 性能档、补帧开启时，PresentMon 采到约 15.8 秒的 377 次呈现，显示模式为 Hardware Composed Independent Flip。188 对相邻显示间隔均出现长短不均，较短间隔中位数 1.47 ms，较长间隔中位数 81.83 ms，所有显示间隔的 P95 为 88.47 ms。该组约 24 次呈现每秒。[大窗口显示采样](display-cadence-baseline.json)

`b0eb7` 首次实现相对呈现时间，实机日志显示调度未激活。独立 Win32 交换链探测确认，RTX 4060 Laptop 支持相对时间，提供交换链本地时间域，支持的呈现阶段掩码为 `0x5`。[首版包核验](paced-verification.json)

`56dd6` 选用交换链本地时间域及 `IMAGE_FIRST_PIXEL_OUT` 阶段。实机日志记录 `active=true stage=0x4`，并持续发出有目标间隔的补帧组。293 项 JUnit、28 份 SPIR-V 和整包核验通过。[包核验](local-clock-verification.json) · [实机调度记录](local-clock-runtime.json) · [Vulkan 相对呈现时间](https://docs.vulkan.org/refpages/latest/refpages/source/VkPresentTimingInfoFlagBitsEXT.html)

用户反馈 `56dd6` 明显一顿一顿。12:28:37 的样本包含交换链重建，随后窗口统计为约 3.5 实际 FPS，补帧准备平均 176.7 ms。12:29 已恢复用户核对过画质开关的 `a7bd7`，禁用保留 `56dd6`。回退后用户确认明显顿挫减轻，分支运行源码与 `a7bd7` 对应提交一致。[回退记录](rollback-observation.json)

这一轮开始时，旧包在 11:43:22 随输出调整再现 `NgxLibrary.createDlssg` 的原生访问异常，记录在 WG-113。显示节奏采样采用固定窗口尺寸。
