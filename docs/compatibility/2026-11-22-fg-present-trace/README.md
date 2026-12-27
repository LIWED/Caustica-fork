# 对齐真实帧、生成帧与显示事件

上一轮实机对照中，补帧开启后约有 83.8 次显示更新每秒。相邻提交的短、长间隔中位数约为 7.17 / 16.78 ms，显示侧约为 7.30 / 16.65 ms。本轮记录应用调用边界，判断呈现进入系统之前的时间分布。[上轮实测](../2026-11-22-fg-display-ab/README.md)

## 取证方法

- 按需开启 JFR 事件 `dev.comfyfluffy.caustica.PresentStep`。记录真实与生成帧的 native acquire、CPU 补帧录制、Minecraft submit、两类 native present 以及 Reflex 等待。每次呈现包括应用帧号、图像索引和原生返回码，真实帧同时记录调用原本携带的 Vulkan Present ID。[事件定义](../../../src/main/java/dev/comfyfluffy/caustica/rt/RtPresentTrace.java) · [JFR 事件开关](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.jfr/jdk/jfr/Enabled.html)
- JFR 事件默认关闭。采样覆盖取图和呈现调用的 CPU 边界，补帧录制事件是 CPU 记录命令的时间。交给 GPU 的推理执行时间仍需单独的 GPU 计时。
- 同时用 PresentMon 采测试进程的 QPC 和显示回报。按同一交换链每组呈现的时序与数量配对。多个边界偏移下都稳定且只有两条候选的帧，才纳入真实帧与生成帧的对应结果。对额外事件的回放能拒绝有歧义的一帧。

## 本机验证

299 项 JUnit 通过，其中新增的 JFR 测试验证事件启用、字段读回与嵌套帧作用域。独立 JVM 用 `jcmd JFR.start` 录到 393 个呈现事件。34 份 Shader 通过 SPIR-V 校验，三份原生库与上个测试包一致。

`caustica-0.5-fg-present-trace-test.jar` 已启用，SHA-256 为 `70af1507795acef64ccc1abff37dee06a6dc8a6926dace5d57066e2f803336ed`。f1ffd 已禁用保留。采集配置与配对程序存于 `build/frame-cadence-trace`，复用上轮的前台标记脚本。

## 17:00 同进程实机

用户回到原场景，保持补帧开启。2560×1411 输出、1280×706 光追，DLSS 性能档，普通 DH 开启、远景光追关闭，14721 光源。160 次前台检查全部通过，裁去首尾后分析 17.08 秒。记录 722 次生成帧和 722 次真实帧调用，显示侧记录 1444 次更新、0 个丢弃，约 84.54 次更新每秒。711 组通过时间窗与顺序检查，10 组窗口有歧义，最后一组缺少窗口终点。比较相邻组的间隔使用其中连续的 705 对。[实机摘要](runtime-trace.json)

| 时间间隔中位数 | 同组生成帧→真实帧 | 真实帧→下一组生成帧 |
| --- | ---: | ---: |
| 两次 `vkQueuePresentKHR` 调用开始 | 0.13 ms | 23.32 ms |
| PresentMon 的系统提交事件 | 16.48 ms | 7.34 ms |
| 显示更新 | 7.44 ms | 16.36 ms |

生成帧调用返回后，约 0.008 ms 就进入同组的真实帧调用。从调用开始到 PresentMon 记录的系统事件，生成帧和真实帧的中位数分别约为 2.30 和 18.52 ms。应用把两张图接连交给 Vulkan，长短节奏在交接之后形成。后续应量 GPU 图像就绪到交换链出队的时间，检验呈现侧的节奏调整。

两次底层取图在该窗口分别约 0.005 ms 和 0.008 ms。应用 submit 中位数为 10.40 ms，Reflex 等待为 9.08 ms。能配对的 721 个应用帧里，两段合计中位数约 19.66 ms，P95 为 21.14 ms。Minecraft 的 Vulkan submit 还包含 `awaitSubmitCompletion`，这个时间覆盖了命令提交与旧提交完成等待。[真实帧与生成帧的入口](../../../src/main/java/dev/comfyfluffy/caustica/mixin/VulkanGpuSurfaceMixin.java)
