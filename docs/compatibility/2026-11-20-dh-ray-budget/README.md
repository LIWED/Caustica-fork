# DH 漫反射开销与关闭时的资源回收

用户报告性能档原来约 85 FPS，开启远景光追后跌到 20 FPS 以下，关闭后也感觉没有回到原水平。

## 原版实录

| 2560×1411 时段 | 光线重建 | 实际 FPS 中位数 | 呈现 FPS 中位数 | GPU 间接光照中位数 |
| --- | --- | ---: | ---: | ---: |
| DH 光追开始前 | 性能 | 41.8 | 83.5 | 约 10 ms |
| DH 光追工作中 | 性能 | 12.2 | 24.4 | 约 26 ms |
| 关闭后的采样 | 平衡 | 约 16 | 约 32 | 约 7 ms |

记录显示同分辨率性能档开启 DH 时，间接光照是最大的 GPU 分段增量。关闭后间接光照回落，内部渲染尺寸已从 1280×706 改为 1485×818。恢复程度要用固定光线重建档位的开关往返对照。[运行统计](runtime-toggle-baseline.json)

## 参考

- IterationRP 的发布记录列出了体素跟踪半径选项，以及在阴影贴图范围外使用屏幕空间阴影的处理。[IterationRP 0.7.7 发布记录](https://github.com/Vital-Leg/IterationRP-Alpha/blob/0.7.7/README.md)
- Iris 提供独立的 DH 地形、水体和深度输入。Bliss 在合成时读取 DH 深度，与近景深度合并，并单独提供 DH 阴影贴图选项。[Iris 的 DH 接口](https://shaders.properties/current/reference/mod-support/distant_horizons/) [Bliss 深度合成](https://github.com/X0nk/Bliss-Shader/blob/Stable/shaders/dimensions/composite.fsh#L1803-L1855) [Bliss 配置](https://github.com/X0nk/Bliss-Shader/blob/Stable/shaders/shaders.properties)

## 本轮实现

Caustica 沿用原生 DH 相机表面、材质与深度输入，把空气中的漫反射续射限制在近景场景。反射、折射、水下光学和直射阴影继续查 DH 几何。普通光追与 SER 路径共用这一条件。

关闭远景光追时，将列数据、近景覆盖表和实例属性表的帧资源按最后一次提交的使用时序回收，缓冲在回收前仍计入预算。关闭远景合成时，首界面保护图也回到一像素占位。日志记录开关边界、输出尺寸、档位和待回收的字节数，便于原地比较性能。

287 项 JUnit、13 组射线掩码控制、28 份 SPIR-V 和整包核验通过。cb390 已在 caustica_test 启用，235b6 已禁用留存。固定档位的实机帧率、间接光照和倒影观感待测。[核验与部署](verification.json)
