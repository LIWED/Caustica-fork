# DH 分辨率开关与帧呈现检查

## 分辨率

- 用户反馈上一版固定跟随内部尺寸，远方轮廓和材质明显变糊。上一轮 2560×1411 性能档的额外表面附件约由 69 MiB 降至 17 MiB，实机帧率没有测到收益。[上一轮实测](../2026-11-20-dh-native-resolution/README.md)
- 视频设置的「光线追踪 → 渲染与性能 → DH 低分辨率渲染」默认关闭，按输出尺寸绘制。开启后，Caustica 调用 DH 捕获时采用光追内部尺寸。实际模式变化会重置运动、光线重建、补帧和景深历史。
- `a7bd7` 的 290 项 JUnit、28 份 SPIR-V，以及 JAR 内两种语言、配置默认值、原生库和 Shader 核验通过。[包核验](verification.json)
- 固定 2560×1411 输出与性能档，实机日志在 11:56:53、12:02:30 和 12:05:50 分别记录 DH 采集 2560×1411、1280×706、2560×1411。用户确认切换有效，关回后清楚。

## 帧呈现

854×480 输出在 11:39:11–11:39:22 的提交统计中，真实帧中位数为 84.9 FPS，生成加真实帧的提交中位数约 170 FPS。[上一包提交采样](prior-submission-rate.json)

2560×1411、DLSS 性能档、补帧开启时，PresentMon 采到约 15.8 秒的 377 次呈现，显示模式为 Hardware Composed Independent Flip。188 对相邻显示间隔均出现长短不均，较短间隔中位数 1.47 ms，较长间隔中位数 81.83 ms，所有显示间隔的 P95 为 88.47 ms。该组约 24 次呈现每秒。[大窗口显示采样](display-cadence-baseline.json)

`b0eb7` 对支持相对呈现时间的 Vulkan FIFO 与 FIFO Relaxed 交换链，将连续的生成帧和真实帧安排到独立时间点。时距根据最近两段真实帧间隔估计，交换链重建、暂停及生成帧空档会重置计时。RTX 4060 Laptop 已通过物理设备特性查询。293 项 JUnit、28 份 SPIR-V 和整包核验通过，已启用并保留 `a7bd7`。实机后需要核对交换链的定时支持、调度日志、观感与显示间隔。[包核验](paced-verification.json) · [Vulkan 相对呈现时间](https://docs.vulkan.org/refpages/latest/refpages/source/VkPresentTimingInfoFlagBitsEXT.html)

这一轮开始时，旧包在 11:43:22 随输出调整再现 `NgxLibrary.createDlssg` 的原生访问异常，记录在 WG-113。显示节奏采样采用固定窗口尺寸。
