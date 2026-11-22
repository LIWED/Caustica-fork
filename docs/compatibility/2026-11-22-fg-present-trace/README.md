# 对齐真实帧、生成帧与显示事件

上一轮实机对照中，补帧开启后约有 83.8 次显示更新每秒。相邻提交的短、长间隔中位数约为 7.17 / 16.78 ms，显示侧约为 7.30 / 16.65 ms。本轮记录应用调用边界，判断呈现进入系统之前的时间分布。[上轮实测](../2026-11-22-fg-display-ab/README.md)

## 取证方法

- 按需开启 JFR 事件 `dev.comfyfluffy.caustica.PresentStep`。记录真实与生成帧的 native acquire、CPU 补帧录制、Minecraft submit、两类 native present 以及 Reflex 等待。每次呈现包括应用帧号、图像索引和原生返回码，真实帧同时记录调用原本携带的 Vulkan Present ID。[事件定义](../../../src/main/java/dev/comfyfluffy/caustica/rt/RtPresentTrace.java) · [JFR 事件开关](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.jfr/jdk/jfr/Enabled.html)
- JFR 事件默认关闭。采样覆盖取图和呈现调用的 CPU 边界，补帧录制事件是 CPU 记录命令的时间。交给 GPU 的推理执行时间仍需单独的 GPU 计时。
- 同时用 PresentMon 采测试进程的 QPC 和显示回报。按同一交换链每组呈现的时序与数量配对。多个边界偏移下都稳定且只有两条候选的帧，才纳入真实帧与生成帧的对应结果。对额外事件的回放能拒绝有歧义的一帧。

## 本机验证

299 项 JUnit 通过，其中新增的 JFR 测试验证事件启用、字段读回与嵌套帧作用域。独立 JVM 用 `jcmd JFR.start` 录到 393 个呈现事件。34 份 Shader 通过 SPIR-V 校验，三份原生库与上个测试包一致。

`caustica-0.5-fg-present-trace-test.jar` 已启用，SHA-256 为 `70af1507795acef64ccc1abff37dee06a6dc8a6926dace5d57066e2f803336ed`。f1ffd 已禁用保留。采集配置与配对程序存于 `build/frame-cadence-trace`，复用上轮的前台标记脚本。同进程实机数据待采。
