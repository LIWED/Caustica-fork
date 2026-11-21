# 关闭 DH 时的纯近景测试包

2026-11-21 在 `caustica_test` 启用 `caustica-0.5-near-world-test.jar`。SHA-256 为 `b7325e302dc6065d0c9c3ac35b04c5fe02a76a508ee6194f4eb381d6f5d9388a`。a7bd7 已禁用保留。

关闭「Distant Horizons 远景」或未装 DH 时，世界主光线和间接光照自动采用纯近景 Shader。普通 DH 开启时保留通用 Shader，包括只关闭「远景光追（实验）」的情况。两种云模式均可用 EXT SER 或常规 TraceRay 间接模块。四套程序复用描述符和 WorldPush 布局，首次选到某套才创建管线与 SBT，验收帧时间从加载稳定后起算。

## 验证

- 293 项 JUnit 通过。新增检查覆盖变体选择、普通和体积云包内天空绑定，以及两种 SER 模式的远景表面资源裁剪。首次试验中的地址函数仍留下六个远景采样描述符，回归报错。改用编译条件排除这些路径后通过。
- 34 份 JAR 内 Shader 与本次编译输出一致，逐份通过 `spirv-val`。Fabric 元数据核对通过，三份 Windows 原生库与 a7bd7 逐字节一致。
- 两套普通云 EXT SER 管线在 RTX 4060 上创建成功，Khronos 校验层无警告或错误。主光线组栈 672→576 B，间接组栈 672→448 B。此验证未派发场景射线。

| SPIR-V 指令数 | 通用 | 纯近景 |
| --- | ---: | ---: |
| 普通云主光线 | 86,529 | 64,462 |
| 普通云间接（SER） | 88,019 | 67,410 |
| 普通云间接（TraceRay） | 87,977 | 67,368 |
| 体积云主光线 | 86,026 | 63,960 |
| 体积云间接（SER） | 88,560 | 67,950 |
| 体积云间接（TraceRay） | 88,518 | 67,908 |

## 实机对照

保持同一 JAR、镜头、天气、时间、2560×1411 窗口、DLSS 性能档和补帧设置，关闭普通 DH。默认日志为 `[RT world shader] variant=NEAR_ONLY` 或 `NEAR_ONLY_VOLUME`。在对照启动中加入 `-Dcaustica.rt.forceGeneralWorldShaders=true`，确认日志为 `GENERAL` 或 `GENERAL_VOLUME`。等待各自载入和管线编译结束，比较真实帧率、主光线、间接光照和帧时间。当前只有编译与驱动数据，实机场景收益待测。
