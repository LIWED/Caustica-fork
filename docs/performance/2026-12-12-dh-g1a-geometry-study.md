# 2026-12-12 DH-G1-A：远景不透明几何朝向区间与裁剪潜力研究

## 1. 研究目标与基线约束

- **基线提交**：`4adafaa`（分支 `codex/mc26.3-dh-perf-opt`，保留无损 P0+P1 优化，未引入任何降质材质/精度开关）。
- **本轮范围（仅 G1-A 统计）**：在不改变任何 DH 绘制调用、VBO 数据内容、RT BLAS 或透明水面渲染行为的前提下，审计 DH 3.3.2（`DistantHorizons-3.3.2-26.3-fabric-neoforge.jar`）与 RenderPearl Vulkan 渲染契约，部署无侵入区间统计模块 [DhLodOpaqueBounds.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhLodOpaqueBounds.java)，并通过真实 SQLite `FullData` 多生态/多视角离线回放与单元测试评估 G1-B 裁剪潜力。

## 2. DH 3.3.2 与 RenderPearl Vulkan 几何契约审计

通过 `javap` 反汇编与着色器核验确认，历史 [2026-11-21-dh-native-geometry-study.md](2026-11-21-dh-native-geometry-study.md) 的关键前提在当前 DH 3.3.2 上**完全成立**，并补充了关键安全边界条件：

1. **顶点布局（`BlazeDhTerrainRenderer.tryInit`、`LodQuadBuilder.putVertex`、`terrain/blaze/vert.vsh`）**：
   - 固定 `16 B/vertex`、`64 B/quad`：`+0..5` 为相对 `minCornerBlockPos` 的无符号整型坐标 `uvec3(x,y,z)`，`+6..7` 为 `meta`（高字节打包 `±0.01f` X/Z 微偏移与光源），`+8..11` 为 RGBA，`+12` `irisMaterial`，`+13` `irisNormal`（`0=DOWN,-Y`、`1=UP,+Y`、`2=NORTH,-Z`、`3=SOUTH,+Z`、`4=WEST,-X`、`5=EAST,+X`），`+14..15` `textureTile`。
2. **面生成与 VBO 切分顺序（`LodQuadBuilder.makeVertexBuffers` / `putQuad`）**：
   - `makeVertexBuffers` 按 `EDhDirection` 固定单调序 `0..5`（`D → U → N → S → W → E`）写入不透明四边形，按 `maxBufferByteSize = 2,097,152 B`（`32,768` quad/VBO）切分至 `vboOpaqueWrappers[]`；每个子 VBO 内部及子 VBO 之间均严格保持 `0..5` 单调递增且共享对应 `opaque` 缓冲顺序。
   - **关键异常保护**：反汇编 `LodQuadBuilder.putQuad` 发现当 `BufferQuad.hasError == true` 时会强行将 `irisNormal` 覆写为 `0`（`DOWN`）。若不校验几何本身，异常面可能混入 `DOWN` 区间。因此 [DhLodOpaqueBounds.analyzeOpaqueBuffer](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhLodOpaqueBounds.java) 在上传工作线程扫描时额外强制校验：
     - `remaining` 为 `64 B` 整数倍；
     - `irisNormal` 严格属于 `0..5` 且单调非降；
     - 每个 quad 的 4 个顶点在对应主轴坐标完全相等（共面常量），且两个三角形 `[0,1,2]` 与 `[2,3,0]` 的三维叉积与声明法线严格同向（当场识别并拒绝 `hasError` 覆写面或异常绕序）。
     - 任一检查不通过或 `abs(earthCurveRatio) > 1.0f` 时标记 `safe = false`，回退原始完整绘制。
3. **共享 IBO 与 Vulkan 背面剔除状态**：
   - `AbstractDhRenderApiDefinition.useSingleIbo()` 在 Windows/Linux（`!MACOS`）恒返回 `true`；`IndexBufferBuilder.buildBufferInt` 将 `GLOBAL_INDEX_GPU_BUFFER` 固定填为每 quad 6 个 `uint32` 索引 `[4q+0, 4q+1, 4q+2, 4q+2, 4q+3, 4q+0]`。
   - RenderPearl `VulkanRenderPipeline` 开启 `VK_CULL_MODE_BACK_BIT`（`2`）与 `VK_FRONT_FACE_CLOCKWISE`（`1`，配合正 `VkViewport.height` 等价 GL CCW）。
   - `VulkanRenderPass` 同时提供 `drawIndexed` 封装（`VK12.vkCmdDrawIndexed`）与 `multiDrawIndexed(IntBuffer, int, int, int)`（`EXTMultiDraw.nvkCmdDrawMultiIndexedEXT`，步距 `VkMultiDrawIndexedInfoEXT.SIZEOF = 12 B`）。
4. **当前配置与近远顺序观测（DH-G2 前置信号）**：
   - 当前实例 `DistantHorizons.toml`：`verticalQuality=HIGH`、`horizontalQuality=HIGH`（`distanceUnitInBlocks=16`、`quadraticBase=2.2`、`lodChunkRenderDistanceRadius=128` 即 `2048` 格）、`enableCaveCulling=false`、`earthCurveRatio=0`、`transparency=COMPLETE`。
   - `RenderBufferHandler` 使用 `loadedNearToFarBuffers`（按曼哈顿距离由近及远排序）。

## 3. G1-A 实现与保守剔除安全性验证

- **实现位置**：
  - [DhLodOpaqueBounds.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhLodOpaqueBounds.java)：在异步构建线程上传前记录每 VBO 最多 6 个连续朝向区间 `(dir, startQuad, endQuad, minPlane, maxPlane)`，每帧在渲染线程按 `O(segments)`（每 VBO 至多 6 次标量比较，零顶点遍历）统计两种理论上无损的裁剪比例，默认完全静默（仅在开启 `-Dcaustica.dh.g1aStats=true` 时每 5 秒输出 `[DH G1-A]` 滚动汇总）。
  - [DhLodMeshCaptureMixin.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/mixin/DhLodMeshCaptureMixin.java)：在上传前分析 `opaque`、异步完成后绑定至 `LodBufferContainer` 并在 `close()` 时清理。
  - [DhSurfaceTerrainMixin.java](../../src/main/java/dev/comfyfluffy/caustica/compat/dh/mixin/DhSurfaceTerrainMixin.java)：仅在 `opaque == true` 时且位于 `DistantStage.OPAQUE` GPU 计时区间外部执行 `recordRenderStats(p, buffers)`，不污染 GPU 计时且不改动原生绘制。
- **保守安全边界**：`positionMargin(camCoord) = max(0.5, abs(camCoord) * 1e-4)`，覆盖顶点 `±0.01` `microOffset`、`float32` 相机相减截断及微面对齐误差。
- **单测验证（[DhLodOpaqueBoundsTest.java](../../src/test/java/dev/comfyfluffy/caustica/compat/dh/DhLodOpaqueBoundsTest.java)）**：
  - 遍历全部 6 个朝向多高度层级、近边界与极值相机坐标及 `Matrix4f` 透视投影 + `float32` 着色器算术仿真，确认任何被区间判定为背面的区段均不存在正向三角形；
  - 验证 `hasError` 覆写 `irisNormal=0`、墙面错标 `DOWN`、非单调顺序及非整 quad 字节长度均准确触发回退；
  - 区分单次绘制首尾裁剪（`trim1`）与全背面区间剔除（`multiCull`）及其合并可见连续段数（`visibleRunCount`）。

## 4. 真实存档多生态、多高度离线回放统计

使用离线研究驱动直接调用 DH 3.3.2 的 `FullDataSourceV2DTO → FullDataToRenderDataTransformer → ColumnRenderBufferBuilder → LodQuadBuilder` 真实渲染建网管线，按 `HIGH` 水平质量（`256 * 2.2^dl`）与 `2,048` 格半径四叉树剖分，对本地两个大型存档导出并重放了 5 大代表性地域（涵盖城市、山地、森林、平原、海岸及地面 `Y=66` 至高空 `Y=420` 视角）：

### 4.1 全局安全与几何结构结论

| 场景 | 采样中心 `(X, Z)` | 渲染区块 (`dl0/dl1/dl2`) | 不透明 VBO 数 | 非安全 VBO (`unsafe`) | 原始 VBO 体积 | 360° 总索引数 | 95° 视锥 8 向均值索引 (`avgIdx`) |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: |
| 城市 (`CITY_GREENFIELD`) | `(1947.0, 1274.5)` | `631` (`236/237/158`) | `692` | **`0` (`0.000%`)** | `670.33 MiB` | `65,896,248` | `25,541,768` |
| 山地 (`MOUNTAIN_OSHACRA`) | `(-25600.0, 38912.0)` | `636` (`240/244/152`) | `735` | **`0` (`0.000%`)** | `431.93 MiB` | `42,460,020` | `15,907,268` |
| 森林 (`FOREST_OSHACRA`) | `(-27136.0, 35072.0)` | `629` (`240/244/156`) | `926` | **`0` (`0.000%`)** | `1196.44 MiB` | `117,614,730` | `44,665,055` |
| 平原 (`PLAINS_OSHACRA`) | `(-29184.0, 34304.0)` | `638` (`240/244/154`) | `773` | **`0` (`0.000%`)** | `658.22 MiB` | `64,705,248` | `24,295,261` |
| 海岸 (`COAST_OSHACRA`) | `(-29696.0, 35840.0)` | `640` (`240/244/156`) | `789` | **`0` (`0.000%`)** | `889.26 MiB` | `87,417,516` | `32,927,880` |

- **100% 结构安全性**：横跨 `3,915` 个真实 VBO（共 `~3.85 GiB`、约 `3.78 亿` 索引），`unsafeVbos = 0`，未出现任何 `hasError` 覆写、非共面或非单调缓冲。
- **各朝向几何占比高度稳定**：垂直侧壁（`N/S/W/E`，各占 `15.0%–16.9%`）合计占总几何的 **`61.1%–66.4%`**；顶面 `UP` 占 **`20.8%–24.5%`**；底面 `DOWN` 占 **`12.8%–14.5%`**。

### 4.2 不同高度与视锥下的裁剪潜力（95° 视锥 8 方向均值，括号内为 360° 全景均值）

| 场景 | 相机高度 `camY` | `trim1` 单次首尾裁剪 | `multiCull` 全背面区间剔除 | `multiCull` 相对 `trim1` 增益 | 活跃 VBO 平均连续段 (`avgRuns` / `max`) | 可整包跳过 Draw (`skipDraws`) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| **城市 (`CITY`)** | `66.0`（街道） | `8.30%` (`8.07%`) | `28.69%` (`29.04%`) | `+20.39 pp` | `1.87` (`max 3`) | `2.00%` |
| 城市 (`CITY`) | `75.0`（地面） | `8.47%` (`8.23%`) | `28.86%` (`29.21%`) | `+20.39 pp` | `1.87` (`max 3`) | `2.00%` |
| 城市 (`CITY`) | `110.0`（中层） | `21.35%` (`20.88%`) | `41.74%` (`41.85%`) | `+20.39 pp` | `1.87` (`max 3`) | `2.00%` |
| 城市 (`CITY`) | `142.0`（存档默认） | `22.20%` (`21.89%`) | `42.59%` (`42.87%`) | `+20.39 pp` | `1.87` (`max 3`) | `2.00%` |
| 城市 (`CITY`) | `260.0 / 420.0`（高空） | `22.38%` (`22.08%`) | `42.77%` (`43.06%`) | `+20.39 pp` | `1.87` (`max 3`) | `2.00%` |
| **山地 (`MOUNTAIN`)** | `66.0`（谷底） | `11.98%` (`8.30%`) | `33.66%` (`32.77%`) | `+21.68 pp` | `1.96` (`max 3`) | `0.37%` |
| 山地 (`MOUNTAIN`) | `95.0`（山坡） | `15.18%` (`14.73%`) | `37.09%` (`39.29%`) | `+21.91 pp` | `1.99` (`max 3`) | `0.37%` |
| 山地 (`MOUNTAIN`) | `145.0`（山脊） | `17.95%` (`19.30%`) | `39.92%` (`43.87%`) | `+21.97 pp` | `1.99` (`max 3`) | `0.37%` |
| 山地 (`MOUNTAIN`) | `225 / 260 / 420`（峰顶/高空） | `18.03%` (`19.43%`) | `39.99%` (`44.00%`) | `+21.96 pp` | `1.99` (`max 3`) | `0.37%` |
| **森林 (`FOREST`)** | `66.0`（林地） | `10.87%` (`11.01%`) | `29.61%` (`30.11%`) | `+18.74 pp` | `1.77` (`max 3`) | `9.00%` |
| 森林 (`FOREST`) | `80.0`（树冠） | `13.79%` (`13.87%`) | `32.53%` (`32.98%`) | `+18.74 pp` | `1.77` (`max 3`) | `9.00%` |
| 森林 (`FOREST`) | `110.0` | `20.69%` (`20.60%`) | `39.43%` (`39.71%`) | `+18.74 pp` | `1.77` (`max 3`) | `9.00%` |
| 森林 (`FOREST`) | `142.0` | `23.54%` (`23.51%`) | `42.28%` (`42.63%`) | `+18.74 pp` | `1.77` (`max 3`) | `9.00%` |
| 森林 (`FOREST`) | `260.0 / 420.0`（高空） | `24.24%` (`24.24%`) | `42.99%` (`43.36%`) | `+18.75 pp` | `1.77` (`max 3`) | `9.00%` |
| **平原 (`PLAINS`)** | `66.0`（地面） | `13.46%` (`14.51%`) | `31.80%` (`32.22%`) | `+18.34 pp` | `1.98` (`max 3`) | `6.73%` |
| 平原 (`PLAINS`) | `80.0` | `15.72%` (`17.15%`) | `34.15%` (`34.89%`) | `+18.43 pp` | `2.02` (`max 3`) | `6.73%` |
| 平原 (`PLAINS`) | `110.0` | `20.24%` (`22.90%`) | `38.72%` (`40.65%`) | `+18.48 pp` | `2.06` (`max 3`) | `6.73%` |
| 平原 (`PLAINS`) | `142.0` | `23.26%` (`25.33%`) | `41.74%` (`43.08%`) | `+18.48 pp` | `2.06` (`max 3`) | `6.73%` |
| 平原 (`PLAINS`) | `260.0 / 420.0`（高空） | `23.40%` (`25.50%`) | `41.88%` (`43.25%`) | `+18.48 pp` | `2.06` (`max 3`) | `6.73%` |
| **海岸 (`COAST`)** | `66.0`（海面） | `17.34%` (`17.72%`) | `35.33%` (`35.35%`) | `+17.99 pp` | `1.97` (`max 3`) | `6.21%` |
| 海岸 (`COAST`) | `80.0` | `19.00%` (`19.46%`) | `36.99%` (`37.08%`) | `+17.99 pp` | `1.97` (`max 3`) | `6.21%` |
| 海岸 (`COAST`) | `110.0` | `22.71%` (`23.36%`) | `40.69%` (`40.98%`) | `+17.98 pp` | `1.97` (`max 3`) | `6.21%` |
| 海岸 (`COAST`) | `142.0` | `24.49%` (`25.33%`) | `42.48%` (`42.96%`) | `+17.99 pp` | `1.97` (`max 3`) | `6.21%` |
| 海岸 (`COAST`) | `260.0 / 420.0`（高空） | `24.67%` (`25.53%`) | `42.66%` (`43.15%`) | `+17.99 pp` | `1.97` (`max 3`) | `6.21%` |

## 5. 关键结构发现与 G1-B 设计建议

1. **为什么单次连续绘制（`trim1`）只能裁掉不足一半的可剔除面？**
   - DH 在索引缓冲中的布局固定为 `[DOWN(0), UP(1), NORTH(2), SOUTH(3), WEST(4), EAST(5)]`。
   - 地面上方视野内 `UP(1)` 几乎恒可见，因此“前缘裁剪”通常只能剥离 `DOWN(0)`（地面视角下仅 `0%–55%` 背面，高空 `100%` 背面）；“后缘裁剪”仅当整个区块位于相机西侧从而使尾段的 `EAST(5)` 背向时才生效。
   - **绝大多数背向侧面（`NORTH(2)`、`SOUTH(3)`、`WEST(4)`）被夹在 `UP(1)` 与 `EAST(5)` 之间形成“中间空洞”**，占全部总索引的 **`18.0%–22.0%`**，纯首尾单次绘制 `trim1` 无法触及；因此地面 `trim1` 仅 **`8.3%–19.0%`**，高空 **`18.0%–24.7%`**。
2. **多段合并绘制（`multiCull`）潜力与实现成本极低**：
   - 将相邻可见方向合并后，每个非跳过 VBO 至多分裂为 **`<= 3`** 个连续索引段（跨全场景统计 **`avgRuns = 1.77–2.06`，`max = 3`**），却能稳定裁掉 **`28.7%–37.1%`（地面）** 至 **`40.0%–43.0%`（高空）** 的图元/顶点输入。
   - 且不修改原始 DH 几何顺序、不改动 RT BLAS，单个 VBO 仍可在一次管线绑定内通过 RenderPearl `VulkanRenderPass.multiDrawIndexed`（若设备特性开启 `multiDraw`）或同一 VBO 内至多 1–3 次连续 `drawIndexed` 提交。
3. **下一步建议（G1-B 决策前置条件）**：
   - 见 §6 实机采集结果。

## 6. 实机 DH-G0 基线与 `[DH G1-A]` 验证（2026-12-12）

使用 `LatestLaunch_DH_G1A.bat`（`-Dcaustica.dh.g1aStats=true`）在同一世界 `OSHACRA ISLAND`（`2560×1411` 显示、`1485×818` RT 渲染、DLSS-RR Quality 1、`8` 弹、`8` RIS 候选、`mode=dedicated-rt`）完成实机采集，保留 Nsight GPU Trace `E:\NVIDIA Nsight Graphics\documents\dh-g1a-stats-20261212-122508.ngfx-gputrace` 及 `latest.log`。

### 6.1 实机 `[DH G1-A]` 与离线预测高度吻合（且揭示更强不对称）

| 视角（`latest.log` 窗口） | 相机坐标 `(X, Y, Z)` | Draws / 容器 | 总索引 (`indicesMean`) | `trim1` | `multiCull` | 连续段 `avgRuns` (`max`) | 异常 / CPU 耗时 |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 加载高点 (`12:49:40`, `83f`) | `(-27732.2, 104.9, 36527.1)` | `237.3 / 205.5` | `29,418,241` | `28.76%` (`8.46M`) | **`44.07%`** (`12.96M`) | `1.94` (`max 2`) | `unsafe=0`, `43.5 us` |
| 抓帧地面主视角 (`12:50:11..12:51:28`, 约 `1,200f`) | `(-27735.5, 66.6, 36505.6)` | `251.0 / 194.0` | `31,316,184` | **`6.69%`** (`2.10M`) | **`34.13%`** (`10.69M`) | **`2.31` (`max 3`)** | **`unsafe=0`, `31.1–38.6 us`** |

- 抓帧地面视角望向西北（`N -Z`/`W -X` 背面占比达 **`93.2%` / `91.5%`**，`S`/`E`/`U` 均为 **`0.0%`**）：因尾段 `EAST(5)` 与头后 `UP(1)` 均完全正向，`trim1` 仅能裁掉 `DOWN(0)` 的 `23.5%`（总索引 **`6.69%`**），而 `multiCull` 裁掉 **`34.13%`**（**`5.1×` 于 `trim1`**），且全过程 **`unsafe = 0`、`untracked = 0`**、CPU 开销仅 `~35 us`。

### 6.2 `DH-G0` 实机分阶段与 Nsight `DH_P0P1` 对照（`VRAM demoted` 诊断）

稳态窗口（`12:50:11..12:51:28`，`n=37` 窗口均值）与 Nsight 单帧 `dh-g1a-stats-20261212-122508` vs `2026-12-07` `DH_P0P1` 对比：

| 指标 | `2026-12-12` 实机稳态中位 / Nsight | `2026-12-07 DH_P0P1` Nsight | 差值 / 原因定位 |
| --- | ---: | ---: | --- |
| GPU 频率（`gpc / sys / dramc`） | `1919.22 / 1691.57 / 8162.83 MHz` | `1919.31 / 1690.16 / 8162.82 MHz` | **锁频完全一致** |
| 输入图元 `pda__input_prims_realtime` / `smsp__inst` | `10,499,488` / `1,697.4M` | `10,491,392` / `1,688.4M` | **工作量几乎一致（`+0.08%` / `+0.5%`）** |
| `frame.gpu_time_ms` | **`42.946 ms`** | **`27.655 ms`** | **`+15.290 ms`** |
| `DH.OPAQUE` 主 draw (`stage=OPAQUE`) | **`20.759 ms`**（日志中位 `20.245 ms`） | **`6.306 ms`** | **`+14.453 ms`（占整帧增幅 `94.5%`）** |
| `OPAQUE_SNAPSHOT` / `TRANSPARENT` / `CAPTURE` | `0.172 / 0.058 / 20.506 ms` | — | 透明部分仅 `0.058 ms` (`194` draws) |
| `Pass A (primary)` / `Pass B (indirect)` / `RR` | `2.160 / 9.472 / 8.564 ms` | `2.101 / 9.429 / 8.133 ms` | RT 与 RR 均正常一致 |
| `PCIe read` (`pcie__read_bytes.sum`) | **`228.13 MiB`**（`239,216,400 B`, `35.44%`） | **`1.88 MiB`**（`1,969,877 B`, `0.45%`） | **`121.4×`，典型重度 `VRAM demoted`** |
| `PCIe write` (`pcie__write_bytes.sum`) | **`175.43 MiB`**（`183,947,802 B`, `27.25%`） | **`71.09 MiB`**（`74,541,980 B`, `17.15%`） | **`2.47×`（`+104.34 MiB`）** |
| `dramc` / `lts` 吞吐与 PS 平均 Warp 延迟 | `14.33%` / `15.90%` / `508.8 cyc` | `22.73%` / `23.45%` / `326.8 cyc` | PS Warp 延迟 `+55.7%` 等候主机内存读取 |
| `caustica:dh_rt/terrain` VS / FS 样本 | `329,398` (`12.76%`) / `433,659` (`16.80%`) | `259,969` (`11.46%`) / `251,137` (`11.07%`) | VS `+26.7%`、FS `+72.7%`（+ 路面近距离像素覆盖 `+35.5%`） |

### 6.3 关键结论：对 `G1-B` 与 `M1` 的直接指导

1. **当前 `+14.45 ms` 并非代码退化，而是 WDDM `VRAM demoted` 触发跨 PCIe 拉取 DH 顶点/纹理与写出 MRT**：在清洁显存下同工作量 `DH.OPAQUE` 仅为 `6.306 ms`；一旦超出 `6,364.8 MiB` 预算，单帧多出 `228 MiB` PCIe 读与 `175 MiB` 写（已接近 PCIe 读取带宽上限），说明 **DH-M1 显存驻留排查与减负优先级极高**。
2. **明确否定仅靠 `trim1` 收尾 G1-B**：实机固定西北视角中 `trim1` 仅能裁掉 **`6.69%`**，而 **`multiCull`（合并为 `avgRuns = 2.31`、`max 3` 段）可裁掉 `34.13%`（高空 `44.07%`）**。后续若推进 **G1-B**，应直接评估 `multiDrawIndexed`（单命令多区段，不改几何与 BLAS），并在无 `VRAM demoted` 与当前受限状态下分别做交错 A/B 实机验证。
