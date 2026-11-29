# Caustica 26.3 性能回退调查交接

日期：2026-11-29  
交接对象：下一位继续调查的 AI / 工程师

## 0. 第一优先级

1. **不要提交、推送、合并。** 当前所有改动都在工作树中，用户未授权 commit/push/merge。
2. **不要把 SER 关闭当成优化。** 实测 `SER=none` 明显更慢，SER 必须保持开启。
3. 先让用户从 PCL JVM 参数中删除 `-Dcaustica.rt.disableSer=true`，再继续测性能。
4. 当前分支是本地分支 `codex/mc26.3-sss-integration`，基于 `codex/mc26.3` 的 `aeccf8f`，并保留了用户原有未提交 PSR 改动。

## 1. 工作树与当前包

工作树：

`F:\mygit\test\Caustica_n\Caustica-26.3`

分支 / HEAD：

- branch: `codex/mc26.3-sss-integration`
- HEAD: `aeccf8fc61b9d5faec621403b6fb557750a96250`

当前启用包：

`E:\Minecraft\.minecraft\versions\26.3-Fabric 0.19.5\mods\caustica-0.5-mc26.3-airfield-probe-opt-test-20261129-151236.jar`

SHA-256：

`d71afe36abfa52b9c78fb45c5454c329584cae1f0eb2a21ad98e8a86d08b5c41`

旧包均已禁用保留。部署约定已写入：

`F:\mygit\test\Caustica_n\AGENTS.md`

目标 Mods 目录：

`E:\Minecraft\.minecraft\versions\26.3-Fabric 0.19.5\mods`

## 2. 当前未提交改动

本次性能工作：

- `shaders/world/air_field.slang`
  - 空气暴露场 brick 遍历优化：`/8`、`%8`、`cell/size` 改为位运算。
  - 预计算 `1/rd`。
  - 缓存同一 8×8×8 brick 的 header。
  - 轴循环加 `[unroll]`。
- `shaders/world/lighting_probe_math.slang`
  - probe 标志关闭时立即返回，避免每像素计算区域。
- `src/main/java/dev/comfyfluffy/caustica/rt/RtDeviceBringup.java`
  - 新增隐藏开关 `-Dcaustica.rt.disableSer=true`。
  - **这个开关应当移除或保持默认无效**，因为实测 SER 是净收益。
- `docs/CHANGELOG.md`
  - 已记录 air_field 优化、SER A/B 和测试包。

用户原有未提交 PSR 工作仍需保留：

- `scripts/test_psr_actual.py`
- `scripts/test_rr_guide_math.py`
- `shaders/world/guides.slang`
- `src/main/resources/assets/caustica/lang/en_us.json`
- `src/main/resources/assets/caustica/lang/zh_CN.json`
- `scripts/__pycache__/`（无关缓存）

## 3. 已确认的版本性能趋势

四份基准 Trace 使用相同场景/设置。数据来自 Nsight GPU Trace：

| 版本 | GPU 帧时间 | trace A | trace B | 光追合计 | DLSS-RR |
|---|---:|---:|---:|---:|---:|
| 0.1.1 基线 | 19.18 ms | 9.92 ms（单遍） | — | 9.92 ms | 8.15 ms |
| 0.5 | 25.43 ms | 13.47 ms | 2.43 ms | 15.90 ms | 8.13 ms |
| 0.5-mc26.3 | 33.91 ms | 15.10 ms | 9.30 ms | 24.40 ms | 8.13 ms |
| 26.3-psr-p2.1e-7 | 36.65 ms | 17.79 ms | 9.34 ms | 27.14 ms | 8.13 ms |

阶段结论：

- **DLSS-RR 恒定约 8.13 ms，不是回退来源。**
- 0.1.1 → 0.5：+6.25 ms，单遍变两遍并加入 primary/guide 路径。
- 0.5 → 0.5-mc26.3：+8.48 ms。
  - primary/Guide 那遍 `2.43 → 9.30 ms`，增加约 6.87 ms。
  - `air_field.slang:97` 成为最高源码热点，占 5.66%。
  - 26.3 primary Shader 占比从 2.03% 升到 19.70%。
- 0.5-mc26.3 → PSR p2.1e-7：+2.74 ms。
  - 间接 `world.rgen` 那遍 `15.10 → 17.79 ms`。
  - `world.rgen` 样本量约 +26.9%。
  - 新热点：`trace_ser.slang:39`、`lighting_probe_math.slang:11`、payload `packHalf2`。

Trace 路径：

- 0.1.1：
  `%USERPROFILE%\Documents\NVIDIA Nsight Graphics\trace-011-balanced.ngfx-gputrace`
- 0.5：
  `%USERPROFILE%\Documents\NVIDIA Nsight Graphics\trace-05-balanced.ngfx-gputrace`
- 0.5-mc26.3：
  `%USERPROFILE%\Documents\NVIDIA Nsight Graphics\trace-05-mc263-balanced.ngfx-gputrace`
- PSR p2.1e-7：
  `%USERPROFILE%\Documents\NVIDIA Nsight Graphics\trace-263-psr-p21e7-balanced.ngfx-gputrace`

原始中文文件名版本在：

`E:\NVIDIA Nsight Graphics\documents`

## 4. air_field 优化结果

优化后两份 Trace：

- `E:\NVIDIA Nsight Graphics\documents\26.3-airfield-opt-test-20261129-143737.jar-2.ngfx-gputrace`
- `E:\NVIDIA Nsight Graphics\documents\0.5-mc26.3-airfield-opt-test-20261129-143737.ngfx-gputrace`

结果：

| 指标 | PSR p2.1e-7 基线 | air_field 优化两轮 |
|---|---:|---:|
| GPU 帧时间 | 36.65 ms | 35.02 / 35.32 ms |
| primary/Guide trace | 9.34 ms | 7.19 / 7.87 ms |
| 间接 trace | 17.79 ms | 18.57 / 18.12 ms |
| `world_primary` 样本 | 558,253（18.3%） | 398,424 / 400,903（约 13.7%） |
| `air_field:97` 热点 | 5.24% | 已退出前 12 |
| Register allocation stall | 30.52% | 30.83% |

结论：

- 主射线/Guide 那遍稳定快约 **1.5–2.2 ms（约 19%）**。
- 总帧只快 **1.3–1.6 ms（约 4%）**，因为间接 pass 同期略升。
- 优化是真实有效的，应保留。
- 优化后剩余最大热点转为：
  - `world.rgen.slang:565` 约 3.7–4.0%
  - `trace_ser.slang:39` 约 3.0%
  - `lighting_probe_math.slang:11` 约 2.4–2.5%
  - `world_common.slang:301` `packHalf2` 约 1.2%
  - `trace.slang:188` 阴影 TraceRay 约 1.0%

## 5. SER=none 的反效果（重要）

用户用 `LatestLaunch.bat` 加参数启动，日志确认：

```text
SER=none
```

Trace：

`%USERPROFILE%\Documents\NVIDIA Nsight Graphics\trace-noser-latest.ngfx-gputrace`

结果：

| 指标 | SER=EXT | SER=none |
|---|---:|---:|
| GPU 帧时间 | 35.0–35.3 ms | **46.02 ms** |
| trace A | 18.1–18.6 ms | **28.55 ms** |
| trace B | 7.2–7.9 ms | 8.00 ms |
| Register allocation stall | 约 30.8% | **47.47%** |
| `world.rgen` 样本 | 28–30% | **36.42%** |
| `world.rmiss` 样本 | 约 2.3% | **7.95%** |
| `world.rchit` 样本 | 约 5.6% | **7.08%** |

结论：

- SER 关闭后 `trace_ser` 热点消失，但 raygen/miss/closest-hit 和寄存器分配停顿大幅上升。
- SER 是净收益功能，必须保持开启。
- 当前 PCL JVM 参数中有 `-Dcaustica.rt.disableSer=true`，需要删除。
- `RtDeviceBringup.java` 中的隐藏开关建议直接移除，避免后续误用。

## 6. Nsight MCP 接入方式

Nsight Graphics 2026.4 自带 MCP Server：

```powershell
& 'E:\NVIDIA Nsight Graphics\host\windows-desktop-nomad-x64\ngfx-mcp.exe' `
  --profile workflow --transport http --port 7661
```

Qoder 用户级连接器：

- 名称：`nsight-graphics`
- 类型：Streamable HTTP
- URL：`http://127.0.0.1:7661/mcp`
- 工具数：13

常用工具调用顺序：

1. `mcp__nsight-graphics__ngfx_get_api_manifest`
2. `mcp__nsight-graphics__ngfx_open_artifact({path})`
3. `mcp__nsight-graphics__ngfx_describe_artifact({artifactId})`
4. `mcp__nsight-graphics__ngfx_get_schema({artifactId, entity})`
5. `mcp__nsight-graphics__ngfx_query(...)`

可用实体：

- `frames`
- `actions`
- `metrics`
- `shader_profiler`
- `shader_profiler_hotspots`
- `events`
- `markers`
- `queues`

注意：

- **中文 Trace 路径可能导致 provider 失败。** 先用 ASCII 文件名复制到
  `%USERPROFILE%\Documents\NVIDIA Nsight Graphics\` 再打开。
- MCP Server 是前台进程；之前用 2 小时后台超时运行。若断开，重启上面的命令并重试连接器。
- 并行打开多份大 Trace 可能导致 provider 失败；逐份打开、逐份查询。
- Trace 中只有 NGX marker，没有 Caustica 自带的 stage marker；primary/indirect 的归属是根据 Shader 占比和阶段结构推断，不是 marker 标签。

## 7. 构建与测试命令

环境：

```text
JAVA_HOME=D:\program\java25
Gradle=F:\mygit\test\Caustica_n\Caustica-fork\.toolchain\gradle\gradle-9.5.0\bin\gradle.bat
VULKAN_SDK=F:\mygit\test\Caustica_n\Caustica-fork\.toolchain\VulkanSDK\1.4.350.0
DLSS_SDK=F:\mygit\test\Caustica_n\Caustica-fork\third_party\DLSS
CAUSTICA_DH_JAR=F:\mygit\test\Caustica_n\Caustica-26.3\run\mods\DistantHorizons-3.3.2-26.3-fabric-neoforge.jar
```

构建：

```powershell
cd F:\mygit\test\Caustica_n\Caustica-26.3
gradle.bat build --rerun-tasks --console=plain
```

雾/空气场回归：

```powershell
$env:VULKAN_SDK='F:\mygit\test\Caustica_n\Caustica-fork\.toolchain\VulkanSDK\1.4.350.0'
python scripts\test_fog_puffs.py
python scripts\test_fog_phase2.py
python scripts\test_air_density.py
```

已有验证记录：

- fog puffs：1278 例通过
- fog phase2：565 例通过；最大透过率误差 0.00007597
- air density：1091 例 + 16 项通过
- 全量 JUnit：321/321
- SPIR-V：34/34

field 读取次数在 `air_field` 测试中从 208 降到 117。

## 8. 下一步调查重点

优先级从高到低：

1. **恢复 SER**
   - 删除 PCL JVM 参数 `-Dcaustica.rt.disableSer=true`。
   - 建议移除 `RtDeviceBringup` 中的隐藏开关，避免误开。
2. **把 PSR/probe 从生产基线中编译期剥离**
   - 当前 `lighting_probe_math:11` 仍约 2.4–2.5%。
   - PSR 关闭时仍保留完整分支和 payload 逻辑。
   - 建议做独立 `CAUSTICA_PSR` / `CAUSTICA_PROBE` 编译变体，而不是只用运行时 flag。
3. **继续优化间接 pass**
   - `world.rgen.slang:565` 约 3.7–4.0%。
   - `trace_ser:39` 约 3.0%，但 SER 不能关；应减少 SER invoke 周边工作，而不是移除 SER。
   - `world_common.slang:301` `packHalf2` 约 1.2%。
4. **评估 wavefront 两遍架构**
   - 0.1.1 单遍 9.92 ms；0.5 两遍合计 15.90 ms。
   - 这是架构级成本，可能需要 Pass A/B 命中复用或重新审视分遍策略。
5. **26.3 air field 进一步优化**
   - 当前优化后 `air_field` 已退出热点前列；后续收益小于 PSR/probe/间接 pass。
6. **不要继续追 RR**
   - RR 始终约 8.13 ms，完全没回退。

## 9. 建议的下一轮实验

固定同一个场景、分辨率、RR/FG/预设，分别抓：

1. 当前优化包 + SER 恢复；
2. 去掉 PSR/probe 常驻代码的编译变体；
3. 间接 pass 继续使用 SER、但关闭 probe；
4. 对照 `world_primary` / `world.rgen` / `trace_ser` / `lighting_probe` 热点和总帧。

每轮记录：

- `frame.gpu_time_ms`
- 两遍 `trace_rays`
- `world.rgen` / `world_primary` 样本占比
- `trace_ser`、`lighting_probe`、`air_field` 热点
- Register allocation stall、SM/RTCore/L2/DRAM 吞吐

## 10. Suggested skills for next agent

- `matt-pocock-skills:diagnosing-bugs` — 继续性能回退的分层诊断。
- `systematic-debugging` — 在改代码前建立假设、证据和复现。
- `matt-pocock-skills:tdd` — 修改 shader/Java 前后补生产数值回归。
- `verification-before-completion` — 声明优化有效前重新跑同口径 Trace 和测试。
- `matt-pocock-skills:handoff` — 若再次交接，沿用本格式。

## 11. 相关文档

- `F:\mygit\test\Caustica_n\Caustica-26.3\docs\CHANGELOG.md`
- `F:\mygit\test\Caustica_n\Caustica-26.3\docs\PROJECT.md`
- `F:\mygit\test\Caustica_n\Caustica-26.3\docs\research\PSR_EXPERIMENTS.md`
- `F:\mygit\test\Caustica_n\AGENTS.md`
- Nsight MCP 官方文档：
  https://docs.nvidia.com/nsight-graphics/UserGuide/automation.html
- GPU Trace 官方文档：
  https://docs.nvidia.com/nsight-graphics/UserGuide/gpu-trace-overview.html
