# Bug 记录

## 2026-12-27 Linux 检出后 DH 原生着色器校验失败

[PR #2 第二轮检查](https://github.com/LIWED/Caustica-fork/actions/runs/52094846014/job/161082424536) 中 447 项测试有 6 项失败。两个 DH 测试资源在 Git 中被转换为 LF，Windows 检出的 CRLF 恰好与官方 JAR 一致，Linux 上则触发 `Unsupported DH terrain shader source identity`。按原始字节保存这两个文件并关闭换行转换。保留运行时 SHA-256 检查及全部测试。[修复后的 Windows、Linux 和打包检查](https://github.com/LIWED/Caustica-fork/actions/runs/52097973062)均通过，修复包含在 0.6.3。

## 2026-12-27 PR #2 的 Windows 原生库构建在安装 Vulkan 时失败

[失败日志](https://github.com/LIWED/Caustica-fork/actions/runs/52088684002/job/161062018608) 显示旧安装脚本找不到 `unzip`，退出码 127。Linux 原生库已通过，打包因前置任务失败跳过。Windows 桥接库只引用 Vulkan 头文件，现直接检出 Khronos 的 SDK 对应标签并将根目录传给 CMake。干净的打包机另需准备未入库的 DH 和 Sodium 编译依赖。

## 2026-12-27 合并时波高表和焦散计数共用偏移

两侧水体参数都从 208 写入扩展字段，直接保留任意一侧会丢失另一项。现在 Java 与 Slang 使用 240 字节布局，波高与可见性地址分开，新增编译结果与上传字节的交叉检查。休眠时继续查表和计数，确保再次看见水底能恢复光子焦散。带和不带 Sodium 的注水、排水与再注水回放均通过。[合并核对](performance/2026-12-27-gemini-sync.md)

## 2026-12-27 HPWater 随包声明不完整

旧版双语 README 已有 HPWater 署名，打入 JAR 的第三方声明缺少该条目。0.6.2 补齐上游链接、使用范围、对应源码和许可全文，核对 JAR 内两项 HP 声明及许可文件。

## 2026-12-27 局部区段编辑反复重算完整挡雨高度表

脏区通知转换为区段后丢失了局部 XZ 范围，单点编辑也会丢弃整张 16×16 高度表。sodium6 在原有边界内合并受影响的列，更新时复制旧表并按列重算，保留在途任务的只读数据。区块对象替换和卸载后完整重建。对未正确通知远距离碰撞形状变化的模组，可用 `-Dcaustica.rt.incrementalRainHeights=false` 复查。[第五阶段实测](performance/2026-12-27-sodium-snapshots.md)

## 2026-12-27 跳过光栅地形后，未使用的动画仍在绘制

早期兼容层为防止镜面等间接可见材质停帧，每帧都激活整个方块图集的动画。sodium5 改用已发布 RT 区段和动态材质的贴图引用，在图集更新前激活。单镜中墙面能连续变色，移除、传送和资源重载后引用也能更新。无 Sodium 时继续走原版路径。[实测和回退参数](performance/2026-12-27-sodium-animations.md)

全量对照首次启动在进入主菜单前以 `0xC0000005` 退出，没有取得原生崩溃栈。同包新副本重试通过，既有的偶发启动问题仍未定位。

## 2026-12-27 FG 平顺与 Reflex 帧首等待

ihou 独占回放中，即使将节拍保持时间降至零，跳过 Reflex 帧首调用时真实帧呈现仍阻塞约 39 ms。保留平顺并恢复帧首调用后约 0.22 ms。fg1 只在已启用 Reflex 且连续出现高占比等待时恢复该调用，交换链重建或 Reflex 模式重设后重新判断。未改变 FG 生成内容及呈现队列。[环境、对照与未覆盖情况](performance/2026-12-27-fg-present.md)

## 2026-12-27 ihou 隔离回放中的 FG 呈现等待与启动异常

同一机位切换「帧生成节拍平顺」开、关、开，真实帧呈现调用耗时中位数为 37.7、0.2、36.9 ms。旧版隔离回放也有长等待，手动试玩日志未见同等阻塞。触发条件仍待定位，保留原设置。另有一次无 Sodium 客户端在主菜单操作时原生退出 `0xC0000005`，相同参数重试通过。[对照数据](performance/2026-12-27-ihou.md)

## 2026-12-27 重叠更新反复撤销区段组

原先每个方块通知都会生成一组区段，后续相邻通知可能反复使同一组失效。部分成员已经完成、其他成员仍在排队时，旧组取消还可能丢弃未发布结果。现在在同一 tick 合并相交范围，保留组归属直到整组发布。取消时只重排仍处于加载范围且未排队的已完成成员。增加负坐标、跨边界、随机重叠与中途取消测试。[ihou 对照](performance/2026-12-27-ihou.md)

## 2026-12-27 区段堆积和后备 tick 重复补发

渲染线程按区段数派发，纯空气也会创建邻域快照，工作线程完成后立即上传。大区段同时完成时，数量上限不能限制上传字节。旧任务离开窗口后也可能继续构网。现在按任务身份取消，跳过符合条件的空气区段，并对地形上传按实际字节排队。清场先释放等待项，再等其他任务结束。

低预算实验还发现长帧后连续补跑 tick 会反复发放额度。后备轮次现在至少相隔 45 ms，恢复渲染的首帧沿用上一轮余额。CSV 分开记录帧内累计量、单轮峰值与队列深度。[复测和限制](performance/2026-12-27-terrain-streaming.md)

## 2026-12-27 Sodium 重复构网

Sodium 在提取阶段调度地形任务，晚于此阶段的光追接管只能取消绘制。UI9 基线传送 256 格仍有 232 个非空网格进入上传。现在仅在上一帧成功替换世界且当前资源就绪时，通过 Sodium 自身的空任务处理流程省去不含方块实体的区段构建。退出光追时恢复调度，卸载区段时释放记录。

## 2026-12-27 光追重启与资源重载同时发生

隔离测试用代码关闭光追，在重新启用的同一刻触发资源重载。关闭 Sodium 优化的对照也停留在光栅渲染。地形流送需要材质就绪，而重载时的材质重绑又等待地形。现在仅在地形尚未就绪、重载遮罩已关闭且图集句柄更新后，由客户端 tick 初始化材质。

恢复材质后，无 Sodium 测试还在 `RtEntities.beginBuildIfNeeded` 等待已销毁上下文的时间线值。光追关闭时在设备空闲后重建实体帧列表，避免复用旧信号量的等待值。再测确认重载后重新绘制光追画面。

## 2026-12-27 Sodium 实例偶发原生退出，待复查

最终包加 Sodium、关闭 FG，在主菜单阶段分别出现过一次 `0xC0000005` 和 `0xC0000409`，均未进入世界。没有可定位的原生栈，不能判定两次退出同源。独占复测在延迟 4.5 秒操作菜单、立即操作菜单、关闭地形优化三种条件下均完整通过。尚未确认原生退出根因。因其他会话启动游戏或监控提前中止的轮次不计入结论。

## 2026-12-27 移动中室内石砖墙短暂出现暗块

Novigrad 回放中，半格 SHaRC 间接光被棋盘格复用时，主要由反弹光照亮的墙面局部变暗。仅关视差仍有波动。保留后续反弹缓存，按像素足迹和直接光占比减少首跳复用。暗处会增加追踪开销。[现场与回归方法](performance/2026-12-27-wall.md)

## 2026-12-27 Sodium 下缺少 UI9 入口

Sodium 替换视频设置页，原版页面注入的按钮不会出现。通过 `sodium:config_api_user` 仅在启用光追时注册一个外部页面，返回时沿用传入的 Sodium 页面实例，保留待应用的设置。

## 2026-12-27 设置菜单与重置

- 26.3 原生按钮以 1 表示左键，首轮测试中硬编码 0 导致 Shift 点击无效。改为使用原生按钮校验及点击事件自带的 Shift 状态。键盘激活不执行重置。
- 光源、轮廓和诊断配置此前依赖按需加载，统一注册后再重置。角度恢复内部默认值，避免重复转换。移除循环选项中低云类型、云模型等重复标题。

## 2026-12-27 HPWater 的分发说明待补齐

HPWater 改编来源此前只在部分源码中说明。README 已补中英文署名和对应版本源码入口。现有发行包的第三方说明仍未列出 HPWater，发布前需核对受 MPL 2.0 约束的文件范围、许可声明及随包源码获取说明。

## 2026-12-27 HPC7 云层重复计算与动态基准异常

输入完全不变的连续帧仍重算天气图、光照体、云影和雨后透光图。加入严格输入校验、提交确认及资源失效处理。27,648 条常规与 13,824 条动态射线检查通过。

旧版 HPC6 计时对照包动态重跑两次在进入世界前报 `VK_ERROR_DEVICE_LOST`，发生在等待信号量和获取交换链图像时，原因未确认。该轮未纳入性能结论。崩溃报告保留在 build/fogbench 下 gpt7livebase 和 gpt7repeat 两个回放目录的 crash-reports 中。[验证记录](weather/hpc7.md)

## 2026-12-27 HPC6 碎云边缘漏采时历史采样位置错误

中心射线穿过云隙时，重建颜色可能来自邻块，中心距离却为零。旧逻辑将这部分云色视为无限远天空，平移镜头或风吹时无法正确追踪。现在沿用当前滤波范围内对不透明度贡献最大的有效邻块的云距和风坐标。HPC5 复现用例失败，HPC6 四个采样相位通过；纯天空不读历史。[实机观察](weather/hpc6.md)

## 2026-12-27 雨后侧向光柱不明显

原来雨后增强依赖朝日夹角，侧视增益趋零，最长还受到 512 格空气积分范围限制。HPC5 基于透光口的局部对比度分离多束光，侧向可见，距相机最远 960 格。地形遮挡按分段估算，正对太阳仍有透视汇聚。[验证与限制](weather/hpc5.md)

## 2026-12-26 HPC4 层积云在雨中出现反向变化

初版把雨势同时用于决定云团位置和填充量，自动混合的少数格点出现雨越强覆盖率越低或云底抬高。改为用稳定的区域场确定云团分布，云缝只随湿度增加而填补。以 36%、74%、107% 云量逐步增加水汽，三组 512 × 512 天气图均通过逐点单调性检查。[分层云测试](weather/hpc4.md)

## 2026-12-26 HPC3 云冠内部闪动

轮廓收窄后，420 格机位的近景对数步进在部分云肩采样不足，32 帧线性亮度波动达到 0.0758，超过 0.060 回归阈值。HPC3 按包围层相对高度逐渐细分近景步进，复测降到 0.0537。近距离穿云可能增加采样成本。[三高度对照](weather/hpc3.md)

## 2026-12-26 HPC1 连片厚云底部层次偏平

高光学厚度下，扩散源经过软限幅后明暗差异收窄。HPC2 对低云日光漫射增加朝向、光程和局部高度权重，天气缓存边缘和体素占比高的区域淡出坡度。固定厚云样本的 P90/P10 从 2.55 回升至 3.44，透射率不变。[回归与限制](weather/hpc2.md)

## 2026-12-26 厚云内部日光偏弱与构建环境差异

原低云漫射同时受总光学厚度和近段光学厚度抑制，云核容易变灰。HPC1 在日光下用扩散核替换这一项，保留原模式供对照。固定视线下厚云的平均线性亮度上升约 29%，云体透射率保持一致。[验证条件](weather/hpc1.md)

首轮打包漏设 `DLSSG_SDK`，Gradle 回退到基础 DLSS SDK 的帧生成库，校验发现与 W14 不同。重新指定 `Caustica-fork/third_party/DLSS-310.7.0-dlssg` 构建，三个 Windows DLL 均与 W14 逐字节一致。

## 2026-12-26 HPWater 的相邻射线重复计算波高

大面积三维水面上，相邻射线反复计算同一批网格顶点和前帧高度。新增可关闭的 512 KiB 高度表，表外保持逐点计算。港口四轮交替复测中主射线加制表约节省 1.09 ms，间接光仍占主要开销。[性能与等价测试](weather/water14.md)

## 2026-12-26 白天亮度与对比度排查

同机位核对 P45、nubis6b、0.6.1 和 focus12b。确认晴日直射对比与雾、泛光设置影响画面，自动曝光在高亮场景已触及下限。暂未发现曝光算法回归，保留用户设置与默认调色。[实机结果与复原参数](weather/daylight13.md)

## 2026-12-26 焦散碎点和关闭风浪后水面仍空算

光子使用独立高频波，过滤和亮度曲线放大孤立亮点。改用实际表面梯度，按光子尺度和接收像素过滤，限制峰值。交互强度非零曾使静水持续运行模拟与焦散，旁观者在水面上方悬停也会误触发。现在按真实波源和尾波控制，排除旁观者与未接触水面的玩家。[对照和局限](weather/water-focus12.md)

## Gemini 分支 8fa829e8

## 2026-12-27 Phase 2 街景 HPWater 1 像素布尔门控误唤醒（Phase 2.1 已修复并部署，待实机复测）

- **问题现象（Nsight GPU Trace `java_2026_12_27_13_47_35.ngfx-gputrace` + `latest.log`，对比 `124955`）**：
  - Phase 2 中 Pass B1（`world_direct` 寄存器 `96 → 80`、占用率 `28.6% → 38.5%`、`sharcSegmentClearInline` 采样 `-53.8%`、无重叠耗时 `2.60 → 2.212 ms`）与 Pass B2（`3.407 → 3.151 ms`）均实测提速，三大光追主 Pass（A+B1+B2）合计由 `8.267 ms` 降至 `7.613 ms`（`-0.654 ms`）；
  - 但核心大头 **HPWater 光子焦散三 Pass（`1.510 ms`）在同街景中并未被门控关闭**（因 `134735` 太阳偏低命中隐藏水池 `rq2` 反增 `+0.12 ms`，再叠加笔记本温控导致 `latest.log` 中 `rr` 漂移至 `8.422 ms`、帧尾 `EV746` 重叠下帧 `0.591 ms` HPWater，用户实感帧率略降）；
  - Nsight 函数树证实：`COMPLEX_583`（`world.rgen`）内 **`hpWaterCausticLookupAddr` 采样为 `0`**（屏幕零可见水底焦散），但 `hpWaterMarkVisible` 采样 `10` 次——原因为 1 像素布尔标志挂在水面命中（`isWater`）上且 `world.rgen.slang:1391` 在粗糙高光反射上也置位 `LOOP_SHOW_CELESTIAL`，导致街尾栏杆缝隙的零星掠射水面像素或粗糙反射即误唤醒全套 `209` 万光子焦散管线。
- **修复方案（`wavefront-compact-p21`，零画质损失）**：
  - `hpwater_types.slang`、`world_primary.rgen.slang`、`world.rgen.slang`、`RtHpWater.java`：移除水面命中处标记（恢复 Pass A 零额外开销），改为仅在 `world.rgen.slang` 阳光水底焦散查表且满足 `showCelestial && rayConeSpread < 0.02` 时调用 `hpWaterMarkCausticVisible()` 原子计数（上限 `256`），CPU 端设 `CAUSTIC_VIS_PIXEL_THRESHOLD = 48` 像素阈值（占屏 `0.004%`，约 7×7 像素；潜水态保持 0 帧直唤，低于阈值无缝走 `HPWATER_FLAG_CAUSTICS_FALLBACK` 解析 RGB 焦散）；
  - `hpwater_caustic.comp.slang`：为 `rq1`/`mrq`/`rq2` 补齐 `RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES`；
  - 校验通过：JUnit **86/406**（新增阈值边界断言）、5 项 Python 回归、SPIR-V **83/83**（0 违规）、RTX 4060 无头 250 轮 VVL 0 报错/像素逐位一致验证全通过；构建包 `caustica-0.6.1-mc26.3-wavefront-compact-p21-20261227-143717.jar`（SHA-256 `20f276b3c165946bf48b0b5c73e6e77a404e4516b20447e40cbb1b5eee68bfbf`）已部署至本地 26.3 实例，待实机复测与抓帧验收。

## 2026-12-27 干场景 HPWater 空跑、SHaRC 防漏光过敏感与 `world.rchit` 通用热点（SHaRC/`rchit` 已实机 `134735` 验证提速 `-0.654 ms`，HPWater 门控由 Phase 2.1 修正）

- **问题现象（Phase 1.5 实机 Nsight GPU Trace `java_2026_12_27_12_49_55.ngfx-gputrace` + `latest.log`，对比基线 `184802`）**：
  - Phase 1.5 已成功将整帧从 `22.917 ms` 降至 `18.859 ms`（`-4.058 ms / +21.5% FPS`）、Caustica Core 从 `14.902 ms` 降至 `10.855 ms`（`-27.2%`），其中 Pass B2 暴降 `-4.383 ms`（`7.790 → 3.407 ms / -56.3%`，`No Instructions` 由 `44.6%` 骤降至 `10.2%`，有效线程/Warp 升至 `20.29 / 63.4%`），Pass A 降至 `1.650 ms`，Pass B1 无重叠耗时恢复至 `2.59–2.64 ms`（`Branch Resolving` `-79%`，L2 吞吐 `61.9% → 26.7%`，0 次 ABI 调用）；
  - 新抓帧进一步暴露三项可无损回收的剩余热点：
    1. **干场景 0% 可见水面仍每帧空跑 HPWater 光子焦散三 Pass（`1.391 ms` = `EV50 1.096 + EV53 0.248 + EV56 0.047 ms`）**：且 `TR_EV78` / `TR_EV81` 中存在翻越房屋落到远处海面的不可见漫反射弹射，若未区分享受光学可见链路与漫反射弹射会导致干街道误唤醒；
    2. **Pass B1 中 `shadow_query.slang:380`（`sharcSegmentClearInline`）占 `9.74%`（`20,820` 采样）**：因 `sharcTapNeedsClearance` 相对阈值仅 `0.015`（1.5%），晴天开阔街面 1-SPP 正常起伏即触发大量多余防穿墙 `RayQuery`；
    3. **`world.rchit` 中 `HitTriangleVertexPosition(0..2)`（`96% MIO Throttle`，占 Pass A `4.07%`）、6 次 `sqrt()` 的 `rayConeTextureLod` 与 `srgbToLinear` `pow(..., 2.4)` 存在可无损削减的固定开销**。
- **修复方案（`wavefront-compact-p2`，零画质损失）**：
  - **干场景 HPWater 光学可见性门控**（`hpwater_types.slang`、`hpwater.slang`、`world_primary.rgen.slang`、`world.rgen.slang`、`RtHpWater.java`、`RtComposite.java`）：新增 4 槽 `64 B` 主机可见标志环（`RAY_TRACING_SHADER → HOST_READ` 屏障）、6 帧加载/传送预热、12 帧防抖迟滞与 `HPWATER_FLAG_CAUSTICS_FALLBACK` 无缝解析 RGB 回落，仅按直接水面 / `showCelestial` 光学链水体与焦散 / CPU 潜水态唤醒；干场景彻底跳过 `1.39 ms` 光子焦散与全干 `64×64` 盒波动方程，急转入水首帧与不可见漫反射弹射零黑闪；
  - **SHaRC 防漏光阈值与剪枝**（`shadow_query.slang`）：相对对比度阈值由 `0.015` 提至 `0.14`（严格保留 `+ 1.0e-5` 暗室封严底限），新增 `w10/w01 > 0.005`、`w11 > 0.01` 剪枝及 `RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES`；
  - **`world.rchit` 与 `srgbToLinear` 提速**（`world.rchit.slang`、`math.slang`）：标准水体逐位等价早出跳过 `uv0..uv2`/`HitTriangleVertexPosition`/`GetDimensions`/LOD、`rayConeTextureLod` 改用平方边长消除 6 次 `sqrt()`、`srgbToLinear` 改用精确 `t²`-加权 `sqrt(t)` 三次多项式（最大误差 `1.7e-5`）。
  - 校验通过：JUnit **86/406**（新增 `RtHpWaterTest` 6 场景门控单测）、5 项 Python 回归、SPIR-V **83/83**（0 违规）、RTX 4060 无头 250 轮 VVL 0 报错/像素逐位一致验证全通过；构建包 `caustica-0.6.1-mc26.3-wavefront-compact-p2-20261227-132922.jar`（SHA-256 `91ab422c71956d812c4c79d5b5bbb47e4bbf492619201f8e2d338e2b935eecad`）已部署至本地 26.3 实例，待实机复测与抓帧验收。

## 2026-12-27 Phase 1 Pass B1 计算着色器 `[noinline]` 回归与 Pass B2 双续体 L1 I-cache 抖动（Phase 1.5 已实机 Nsight `124955` 验收通过）

- **问题现象（Nsight GPU Trace `java_2026_12_27_11_47_20.ngfx-gputrace` 黄昏、`java_2026_12_27_11_47_34.ngfx-gputrace` 白天同机位，对比基线 `184802`）**：
  - `wavefront-compact-p1-fix` 实机 4,000+ 帧零崩溃，且 Pass B2 Wavefront 压实大获成功（`7.790 ms → 4.721 ms`，`-3.069 ms / -39.4%`，`SKY 0.126 ms @ 99.99% 一致性`，`COMPLEX 0.376 ms`，VRAM 写吞吐 `-67.5%`）；
  - 但整帧净收益被两项编译/指令缓存问题掩盖（`22.917 ms → 22.617 ms`）：
    1. **Pass B1（`world_direct.comp`）翻倍（`2.007 ms → 4.258 ms`，`+2.251 ms / +112%`）**：Phase 1 为 `world_direct.comp` 开启 `-DCAUSTICA_OUTLINE_RAYGEN=1`，导致两个每像素高频热点 `visibilityInline`（`23.6%`）与单调用点 `sharcReadIndirectIrradBilinearGuarded`（`21.6%`，仅 `return true;` 一行就因间接返回停顿 `74% Branch Resolving` 占全 Pass `5.04%`）落入 `DontInline` ABI 调用；`VK_KHR_pipeline_executable_properties` 实测证实 NVIDIA Ada 上计算着色器一旦含任何 `DontInline` 即被迫分配 ABI 栈帧（`128 regs / 272 B lmem / 12,544 B smem`，哪怕仅保留 5 个冷 `DontInline` 仍需 `368 B lmem`，而零 `DontInline` 仅 `96 regs / 32 B lmem / 9,984 B smem`），造成 `Branch Resolving` 9.1×、`No Instructions` 6.2×、L2 吞吐 `+18.1%` 与 Occupancy `38.5% → 31.2%` 回归；
    2. **Pass B2 `world_bounce`（`4.219 ms`）中高达 `44.6%`（`6.13 / 13.92` 常驻 Warps，约 `1.88 ms`）停顿在 `Stalled on No Instructions`**：主因为 `p1-fix` 在弹射循环内放置了 `bounce == 1` SER 与 `bounce >= 2` `TraceRay` 两个追踪调用点，导致 NVIDIA RT 编译器生成双份循环体续体并发冲刷 Ada 128 KB L1 指令缓存，叠加每跳外提调用 `visibilityInline`（`7.7%`）与 `sharcDepositSplit`（`4.1%`）；
    3. 另确认 Pass A 表观 `1.780 → 2.250 ms` 采样数反降 2.4%，系 MC 侧 `227,027` 个 `Pixel Warps` 异步重叠在 Pass A 窗口（基线 `184802` 中对应 `305,989` 个 `Pixel Warps` 重叠在 Pass B2 窗口）；同时干场景 0% 水面仍每帧消耗 `1.760 ms` HPWater（列入 Phase 2）。
- **修复方案（`wavefront-compact-p15`，零画质损失）**：
  - `build.gradle`、`world_direct.comp.slang`、`shadow_query.slang`、`sharc.slang`：移除全部 4 份 `world_direct*.comp` 的 `-DCAUSTICA_OUTLINE_RAYGEN=1`，并恢复 `visibilityInline`、`sharcReadIndirectIrradBilinearGuarded`、`sharcDepositSplit` 内联（全部冷路径 HPWater/水体/体积云/空气雾/雨纹/SSS/动态光继续保持 `[noinline]`）；
  - `world_indirect_bounce.rgen.slang`：改为循环内单一 `traceRadianceReordered(...)` 调用点 + 循环外不可达 `if (worldPush.maxBounces == 0xFFFFFFFFu) traceRadiance(...)` 守卫，既满足 NVIDIA 621.24 驱动 `OpTraceRayKHR >= 1` 防 `IP_INVALID` 条件，又彻底消除双份循环续体 L1 I-cache 抖动，`group0Stack` 由 `192 B` 降至 `160 B`（基线 `896 B`）；
  - `RtWorldShaderVariantTest.java`：新增断言强制 4 份 `world_direct*.comp.spv` 的 `DontInline` 函数计数严格为 `0`。
  - 校验通过：JUnit **86/405**、5 项 Python 回归、SPIR-V **83/83**（0 违规）、RTX 4060 无头 250 轮 VVL 0 报错/像素逐位一致验证全通过；构建包 `caustica-0.6.1-mc26.3-wavefront-compact-p15-20261227-123843.jar`（SHA-256 `979906886df33346c623091ae9a14311d86785e617c65ca748ebf698d9989004`）已部署至本地 26.3 实例，待实机复测与抓帧验收。

## 2026-12-27 `wavefront-compact-p1` 进世界 `VK_ERROR_DEVICE_LOST`（`IP_INVALID`）崩溃（已实机验证 4,000+ 帧零崩溃）

- **问题现象**：部署首版 `wavefront-compact-p1` 后进世界随机或很快触发 `VK_ERROR_DEVICE_LOST`（三次实机复现均报 `VK_DEVICE_FAULT_ADDRESS_TYPE_INSTRUCTION_POINTER_INVALID_EXT` / `precision=0x10`，分别发生在 `NEAR_ONLY_VOLUME` 第 946 / 351 帧及 `NEAR_ONLY` 第 3 帧）。临时开启 `heavy-crash-diagnostics = true` 捕获 `1.36 MB` 厂商故障转储并用 `nv-aftermath-format.exe` 解码后精确定位至 `world_bounce_near_ser.rgen.spv`（`ray_tracing_01 @ 0x00000250`，映射至 `world_indirect_bounce.rgen.slang:213` `bounceMediumIsAir`，紧随 `OpHitObjectExecuteShaderEXT` 续体恢复入口之后，`Shader Instruction Error`），且已确认 `caustica.toml` 的 `heavy-crash-diagnostics` 恢复为 `false`。
- **根因定位（本地 RTX 4060 `AD107-B` / NVIDIA 驱动 `621.24` 无头 Vulkan 14 组对照实测证实）**：
  - 逐项排除 `vkCmdTraceRaysIndirectKHR`（直接 `vkCmdTraceRaysKHR` 同样必现）、`VkLayer_KHRONOS_validation`（0 报错）、续体栈大小（`vkCmdSetRayTracingPipelineStackSizeKHR(2048)` 仍必现）、`[noinline]` 外提（移除 `-DCAUSTICA_OUTLINE_RAYGEN=1` 仍必现）、未初始化 `OpUndef` 循环 Phi 与 CFG 分支形态；
  - 对照证实：**NVIDIA `621.24` 光追编译器存在单续体 SER 循环重入代码生成缺陷**——当一个 `RayGenerationKHR` SPIR-V 模块在 `for` 弹射循环内使用 `OpReorderThreadWithHitObjectEXT` + `OpHitObjectExecuteShaderEXT` 且模块内 **`OpTraceRayKHR` 计数为 `0`**（全代码库 14 份 SER 着色器中唯独 `world_bounce_near_ser` 与 `world_bounce_near_volume_ser` 两份满足该条件，`group0Stack` 异常缩小至 `96 B`）时，第 1 次弹射（`bounce == 1`）正常执行，一旦任一线程循环回跳进入第 2 次弹射（`bounce >= 2`）并在 `OpHitObjectExecuteShaderEXT` 后恢复执行即必现 `IP_INVALID` 硬件异常。
- **修复方案（`wavefront-compact-p1-fix`，零死代码、零画质损失）**：
  - `shaders/world/world_indirect_bounce.rgen.slang`：`#ifdef CAUSTICA_ENABLE_EXT_SER` 下在满载高发散的 **`bounce == 1`** 继续使用 `traceRadianceReordered(...)`（保留主要 SER 相干性收益），而在稀疏尾段 **`bounce >= 2`**（经天空未命中、SHaRC 命中与 RR 衰减后）直接走 `traceRadiance(...)`（`OpTraceRayKHR`），双重根除缺陷（既保证全部 SER 模块 `OpTraceRayKHR >= 1`，又在语义上彻底杜绝同一线程跨循环重入 SER），同时将 `RisGridContext prevRisCtx` 显式初始化为 `risGridContextEmpty()` 消除两处循环头 `OpUndef` Phi；
  - `RtWorldShaderVariantTest.java`：新增 SPIR-V 二进制回归护栏，强制断言全部 SER 精简弹射变体必须同时包含 `OpTraceRayKHR`（`4445`）、`OpReorderThreadWithHitObjectEXT`（`5315`）与 `OpHitObjectExecuteShaderEXT`（`5319`）；
  - 校验通过：RTX 4060 无头测试正式编译产物 `world_bounce_near_ser.rgen.spv` 在 `VK_LAYER_KHRONOS_validation` 零报错、混合命中/水体/动态光 50 轮 + 全命中 50 轮 100% 零崩溃且像素与非 SER 版本逐位一致（`nonZero=118725, bad=0, meanRGB=(0.54392, 0.54874, 0.54952)`，GPU 平均 `1.433 ms` 优于非 SER `1.496 ms`）；JUnit **86/405**、5 项 Python 回归全部通过、SPIR-V **83/83**（0 违规）。构建包 `caustica-0.6.1-mc26.3-wavefront-compact-p1-fix-20261227-113922.jar`（SHA-256 `2688765766a3e7360df5ffef4f5381a0709878799de38546abcf6f334613ce45`）已部署至本地 26.3 实例（首版 `wavefront-compact-p1` 已禁用保留），待实机复测。

## 2026-12-26 光线追踪框架高溢出与 Pass B2 死线程瓶颈（Phase 1 已修复 SER 崩溃并部署，待实机复测）

- **问题现象（Nsight GPU Trace `java_2026_12_26_18_48_02.ngfx-gputrace`，RTX 4060 Laptop）**：干爽晴天室外场景（无水/无雨/无镜面/无玻璃）整帧 `22.917 ms`（DLSS-RR `8.015 ms` + Caustica RT 核心 `14.902 ms`），呈现四大架构级瓶颈：① **Pass B2 `TR_EV83` 耗时 `7.790 ms`（占非 DLSS 52.3%）**：全屏 2D 派发下 ~65% 线程已由 Pass B1 终止（`PATH_DONE`）或仅为天空像素，仍与复杂像素共用含 PSR/FG/HPWater 的 `40,979` 指令巨型 `%main`，导致 `248,596` 次 `LDL/STL` 局部内存溢出、VRAM 写吞吐高达 `23.94%`（约 475 MB/Pass）、寄存器受限 `38.06%`、占用率仅 `25.8%` 且 `NOINST` 指令缓存未命中 `17–46%`；② **Pass B1 `DISP_EV79` 耗时 `2.007 ms`**：未启用 `-DCAUSTICA_OUTLINE_RAYGEN=1`，`%main` 膨胀至 `20,273` 指令（`0` 个 `DontInline`）导致寄存器压力高与 `27.4%` 占用受限；③ **Pass A `TR_EV75` 耗时 `1.780 ms`**：`hpwater` + `rainRipple` 内联导致 `%main` 达 `83,153` 指令；④ **干场景 HPWater 焦散空跑 `1.451 ms`**（列入 Phase 2）。
- **Phase 1 修复（`wavefront-compact-p1`，基于 `e689e46d`，零画质损失）**：
  - 落地 **Wavefront Pass B2 流压实 + 三轨道精简间接追踪**（`vkCmdTraceRaysIndirectKHR` + 子群投票 `WaveActiveCountBits`，复用 `primaryHitBuffer` 64 B 对齐尾部，0 新增 `WorldPush` 字节与描述符绑定）：Pass B1 互斥分流为 `DONE`（0 线程）、`BOUNCE`（独立精简管线 `world_bounce*.rgen.spv`，`%main` 从 `40,979` 降至 `8,998` 指令，−78.0%）、`SKY`（`world_sky*.rgen.spv`，`%main` 仅 `139` 指令、`cullMask=0` 直达 `world.rmiss`）、`COMPLEX`（1D 压实 `world.rgen`）；
  - 落地 **全局冷路径 `[noinline]` 外提**（严格保持 0 处传递闭包 `DontInline -> OpTraceRayKHR`）：HPWater `*Addr(uint64_t configAddr, ...)`、`rainRipple`、`hpWaterWaveCrestGlow`、`shadeDynamicLightsInline` 及 `world_direct*.comp` `-DCAUSTICA_OUTLINE_RAYGEN=1`，使 Pass B1 `%main` 降至 `7,568`（−62.7%）、Pass B2 复杂轨道降至 `25,522`（−37.7%）、Pass A 降至 `67,798`（−18.5%）；
  - 校验通过：JUnit **86/405**、`test_rr_guide_math.py` **29/29**、`test_psr_actual.py` **230/230**、`test_primary_hit.py` **1024/1024**、`test_air_density.py` **100%**、`test_lod_rt_shader.py` **246/246**、SPIR-V **83/83**（0 处 `DontInline -> OpTraceRayKHR` 违规）。构建包 `caustica-0.6.1-mc26.3-wavefront-compact-p1-20261226-220221.jar`（SHA-256 `ac18bbb72b8166b902d099bcfb959b76f5d5428ae3878f5c42cd50f8df42e9cb`）已部署至本地 26.3 实例（旧包 `caustica-0.6.1+mc26.3.w13.jar` 已禁用保留），待实机复测并对照 `latest.log` `[RT GPU raw]` / 新 Nsight 抓帧评估是否推进 Phase 2。

## 2026-12-26 动态模糊、景深与 PSR 设置互斥冲突（已部署，待实机复测）

- **问题现象**：开启「景深」或「动态模糊」任一项时，`RtOpticalGuideStatus.blocker()` 会强制禁用全部镜面/玻璃 PSR 光学 Guide（设置状态页显示「需关闭景深 / 需关闭动态模糊」并回退非 PSR 着色器变体）。若直接放开限制，显示后处理 `display.comp` 存在四处与 PSR 光学虚拟深度/运动（`gDepth` / `gMotion`）冲突的隐患：① `motionLinear()` 跨镜框、玻璃边缘与 TIR 接缝无保护双线性混合相反或大跳变速度向量，产生假速度动态模糊拖影与景深时域重影；② `applyMotionBlur()` 仅校验深度差，未阻断同深度但运动方向相反的镜面/TIR 接缝跨界采色，且会在 `PSR_TIR_PREVIOUS_PATH` 入口面回退运动上误加拖影；③ `resolveTemporal()` 未读取 `gDisocclusionMask` 且缺少 `NaN/Inf` 守卫；④ 运行时切换 PSR 选项未重置 `dofHistoryValid` 与 `fgReset`。
- **修复（`psr-dof-motion-blur`，基于 `8916265a`）**：
  - `RtOpticalGuideStatus` 移除 `dof`/`blur` 阻塞项（保留 RR、非 SDR 2× FG 与 DH 守卫），更新中英文 `mirrorPsr`/`directGlassPsr` 提示；
  - `RtComposite` 在 PSR 标志或选项变更时同步重置 `dofHistoryValid = false` 与 `fgReset = true`，并将 `gDisocclusionMask` 接入 `RtDisplayPipeline` `binding 10`（0 额外显存，`PUSH_BYTES` 保持 `72 B`）；
  - `shaders/display/display.comp` 引入 `sanitizeMotion()`、`opticalDisocclusion()` 与深度+速度双边运动采样 `motionBilateral()`，`applyMotionBlur()` 补齐 disocclusion 保护与采样速度一致性权重，`resolveTemporal()` 补齐 disocclusion 即时拒绝与非有限值守卫；
  - 校验通过：JUnit **85/402**、`test_rr_guide_math.py` **29/29**、`test_psr_actual.py` **230/230**、`test_primary_hit.py` **1024/1024**、`test_air_density.py` **100%**、`test_lod_rt_shader.py` **246/246**、SPIR-V **73/73**。构建包 `caustica-0.6.1-mc26.3-psr-dof-motion-blur-20261226-180454.jar`（SHA-256 `6cb73c28fcd0c6cdd24d5e90412bd82cfe8ff233152f0c6dd2cc8ccd8c8e1a3d`）已部署至本地 26.3 实例（旧包 `caustica-0.6.1+mc26.3.focus12b.jar` 已禁用保留），待实机复测。

## 2026-12-26 旧版水波与水下开销

首次移植 0.5 时直接沿用解析焦散，每次聚光要计算三个落点，每点 12 个基础波和 6 个细节波。海岸实测间接光阶段约 29 毫秒，抵消了省去三维水面求交的收益。新增独立开关，默认关闭 0.5 下的焦散和交互波，允许按需启用 HPWater。另修复切换按钮重复显示「水面系统」的问题。[选项与对照](weather/water05.md)

## 2026-12-26 双台阶和楼梯在半格处分两次发亮

模型内埋藏的半格面截断了 SSS 射线。网格生成时按方块形状移除两侧都实心的内部面，局部覆盖的踏面按原 UV 裁切。特殊斜面与非半格模型保持原状。固定曝光、下方海晶灯，粉色羊毛拼接双台阶接缝上下选区的 8 位灰度均值从 66.4 / 15.5 变为 15.6 / 14.2，侧看楼梯从 66.1 / 15.6 变为 15.2 / 14.0。

## 2026-12-26 贴面光照与浮船遮水

相邻遮挡面会剔除贴面发光面，局部光的正反面判断也易受法线贴图干扰。合入按材质保留接触面、按几何法线判断入射方向及背光透射的修复。船帮和木桨原先会被波浪位移跨过，船舱缺少专用遮水几何。合入波谷阻挡检测和原版浮船遮水掩码，覆盖主射线、反射、阴影与焦散。

## 2026-12-26 沙漠、恶地能看到雨丝但地表不湿

雨丝接受干旱区开关，地形网格仅给原版 RAIN 群系记录遮雨值，导致干旱区露天面始终为干燥。给主世界干旱区单独记录受雨标记，沿用屋顶、侧面、雪和水下遮挡检查，在命中和水面焦散计算时读取每帧雨区掩码。切换设置无需重新加载地形。[验证](weather/video8.md)

## 2026-12-26 干旱地区只有水面有雨纹

雨丝按原版群系过滤，沙漠、恶地返回 NONE，水面雨纹却读取全局雨势。新增可关闭的主世界干旱区降雨选项。在同一存档副本的两个露天机位，中央 7×7 雨柱由 0 恢复至 49。平原保持 49，屋顶下与雪地保持 0。另修复水波 CPU 回归脚本未绑定 waves.bin 导致的空采样器错误。[记录](weather/weather7.md)

## 2026-12-26 缩小视野后恢复时的碎云颗粒

长积分区间漏采薄云，块级重建放大了小轮廓的孤立亮点和蓝孔。增加斜视长路径采样，使用局部方差抑制异常值。沙漠回放恢复 54° 后高频波动从 0.867 降至 0.455。极清晰档仍有少量残余，天空占比大时开销上升。另修复下界显示主世界云层的问题。[复测记录](weather/nubis6.md)

## 2026-12-26 多云塔轮廓重复与对照测试误差

第四阶段所有塔共享同一模型。混合模式改为按区域选择烘焙体积，保留「原型云塔」选项。初次对照复用了模型编号作帧号，导致同一云形的反射抖动不一致。固定测试帧后两种方式采样的首塔相同。[验证](weather/nubis5.md)

## 2026-12-26 云层周期性停顿和跳动

游戏整刻与帧内小数直接相加，旧存档整刻转为单精度后每八刻才改变一次。海岛副本中 239 个相邻帧间隔有 227 个位置不动。改为先减整数基准再加双精度小数。校时导致额外整刻变化时使用客户端帧间隔。保留暂停和冻结行为，最终回放相同窗口没有停顿或倒退。[逐帧对照](weather/nubis4.md)

## 2026-12-26 大云带仍被分割成小块

仅拉宽天气带时，原有高频三维主体仍会切碎云腹。分别控制天气场和低云主体的水平尺度，保留碎云与侵蚀频率。不同区域的改变量不同，层云模式部分地区的厚云较集中。[四区数据和局限](weather/nubis3-stage3.md)

## 2026-12-26 云塔和薄云边缘纹理相似

低云和中云原来共用同一组细节侵蚀，薄云与高对流区域的轮廓变化有限。第二阶段将翻滚团块和卷曲丝缕分开，用局部密度、相对高度和对流强度选择比例。保留原始开关路径。远处仍随距离减弱细节，未修改大尺度云形。[实测](weather/nubis2.md)

## 2026-12-25 远云过早变淡及同层遮光不足

- 体积云在显示距离之前已大幅降低密度。6465 格设置下，5000 格处旧权重约 4%，远云增强提高到约 28%。实际天空覆盖仍由视角、云高、天气和遮挡决定。视距不补绘未加载地形。
- 第一阶段给下方记录的 84 格近程探针追加三维日光遮挡。只影响低云局部直射，未改变雾中云影。加速日落回放末段仍有一次较大亮度下降，尚未确认正常时间流速下是否可见。[实测](weather/nubis1.md)

## 2026-12-25 低角度同层云遮挡范围有限（待实机验证）

质量 1 低云自遮挡只积分前 84 格，跨层云影不包含本层远段。固定晴天云场的离线对照显示，低太阳角度下延长光程可显著降低部分采样点的直射透射率。拟单独测试远段光学厚度缓存，尚未更改运行时。[范围与限制](weather/nubis3.md)

## 2026-12-25 晨昏光束跳变与落日回亮

- 低太阳角度下每刻投影位置可移动数十格。0.6 的云影图在此处逐渐切回更稀疏的逐点积分，两个分支都可能在一刻内从全亮变成全暗。现在按相邻太阳高度积分透射率后再插值，并让云影、缺口增强与直射光分别淡出。保留地形投影。
- 首版在间接光路径改写帧数据，实机耗时异常。改用只读帧数据和独立方向参数后恢复，未安装首版。
- 日落时过早撤销曝光补偿，夜间上限尚未接管。改为同曲线交接，避免亮度上限在太阳刚落下时抬高。深夜自动曝光上限比旧版降低 0.75 EV。手动曝光设置不变。[回放与时间轴](weather/sunset-20261225.md)

## 0.6 已知限制

- 实测合并版首次切换平面云时出现过约 52 秒的停顿，随后恢复。多层玻璃的运动稳定性和长时间显存表现仍需复测。0.6 保留该版渲染实现，[详见验证记录](weather/gemini-p45-20261224.md)。

## P45 与 Gemini 合并检查

- 两边都从 WorldPush 偏移 1040 开始追加字段。合并保留动态灯、波形参数、HPWater 地址和灯数组原位，云字段移到 1568–1679。Java 序列化与 Slang 反射同时校验。
- 旧 LOD 测试假定覆盖范围是帧数据最后四项，反射测试仍查找单次全反射、旧玻璃入口和旧泛光布局。更新测试接入当前生产函数，保留独立预期值与六项错误注入。
- 隔离回放首次从体积云切换到平面云时，日志从发出切换到新管线就绪相隔约 52 秒，随后恢复并切回体积云。未测反复冷启动，尚未定位耗时来源。多层玻璃残余运动问题仍按原记录跟踪。

## P45 云影投影和间接光成本

- P44.5 地面与雾逐点重复计算整列云影，低中云不考虑上方其他云层。P45 将全列和各层透射率写入同一张图。接近云底、投影边界和低角度光照时逐步回退，避免将完整云层的阴影错误套在云内物体上。
- 首轮 P45 同版本开启和关闭共享缓存的间接光耗时为 3.631 和 3.743 毫秒，单独停用缓存未恢复 P44.5 的表现。第二版将间接射线偶尔需要的有限云段积分移到独立函数，保留相同的积分和遮挡。[实机复核与限制](weather/cloud-shadows-p45.md)

## P44.5 光照与采样稳定性

- 海岸至雨天回放真实帧率下降约 8.3%，间接光 GPU 时间从 3.092 增至 3.958 毫秒。直接云视图增加 0.063 毫秒。归因未确认，后续分开测间接光的有限云段与环境缓存回退。

- P44 两次去色令落日云层偏灰。现将云的日月照度按高度计算，云与地形路径共用暮光衰减，保留云的光源色。原有地表光照保持不变。
- 首个版本的高空斜视亮边放大采样抖动，Y 420 时域标准差 0.06172。降低远处亮边和中高云侧光权重后降至 0.05612，低于原阈值 0.060。远景仍需观察。[测试说明](weather/cloud-lighting-p445.md)
- 初版沿用地表月相权重，导致新月时云比满月时亮。云层已改为与月盘一致的余弦权重并加入回归测试。地表月光仍使用原权重，后续单独评估对夜景的影响。

## P44 厚云偏灰、晚霞失色（调研记录）

- 慢衰减光仍套用直射相位。云沿用低太阳地表色，天空路径再叠加暮光去色和压暗，地形前方的有限云段走另一套合成。已做[离线分项验证](research/cloud-lighting-2026-12-22.md)。候选分区受光增强了横纹，后续需控制局部增益并统一不同路径的云光照。

## P44 远景与云内采样

- 旧体积云使用固定衰减曲线和 5400 格上限，调整地形视距不会延长云层显示。P44 的云层视距控制积分上限和远景衰减，保留地形遮挡。
- 首版压缩远景步距过多，Y 640 透射率误差超过原门槛。第二版在云内仍会随终点变化重排近端样本。最终采用较温和的远景压缩和云内对数分段，增加遮光前段对远端裁剪的稳定性检查。[测试数据](weather/cloud-types-p44.md)

## P42 低云过于零散（P43 已缓解）

- 局部细胞噪声同时影响成云区和主体轮廓，云间容易出现贯穿底部的缺口。离线试验将大范围分布和小尺度细节分开后，连续厚云明显变长。个别区域又可能连成过大的一片，需保留透光缺口。[数据与后续验证](research/cloud-morphology-2026-12-21.md)
- P43 首版在海岛上方有大片平滑灰底。第二版降低高覆盖区域饱和度，将连接集中到云底上方，并在局部恢复空隙。局部厚云底仍偏暗，高空侧视有浅横纹，尚未确定与 P40 横线是否同源。[实机记录](weather/cloud-banks-p43.md)

## P40 玩家截图反馈（2026-12-20，P42 已缓解）

- 图 1、2、4（22.19.52、22.22.54、22.18.30）在逆光云底、雨天穿云和晴天仰视时可见横向分层线。确认步数取整会让相邻视线的采样位置成排跳变，已改为连续步距和末段裁剪。
- 图 1、3（22.19.52、22.24.58）在薄云逆光处和雨云亮区有成片的明暗颗粒。P42 分开前后半段采样，以遮光贡献重心稳定光照和重投影，对重建离群值限幅。相似机位的雨云亮区改善明显，雨中穿云仍有波动，未精确复现玩家全部机位。[回放与误差记录](weather/cloud-stability-p42.md)

## P40 近云与计时

- 近云高频纹理连续受多层扭曲，仰视时边缘拉出尖刺。降低高频扭曲并缩窄低云密度过渡，配合交错采样重建。毛刺减少，部分云底仍偏软。
- 新增 cloudView 通道初版未出现在 GPU 日志，阶段总数固定为 12 排除了索引 12。改为从新增阶段推算上限。最终晴雨两组均已记录耗时，整帧性能仍待优化。[数据](weather/cloud-view-p40.md)

## P39 体积云

- 第一版的薄高云斜穿距离过长，二次分段把最稀疏的采样留给远端，出现地平线条带。改为等长成对采样，中高档按路程加密，并对远景施加平滑衰减。三高度 32 帧测试最差值从 0.05264 降至 0.00244，原上限 0.01。[回归记录](weather/cloud-shape-p39.md)
- 高云沿风向拉伸过多，部分角度像平行长带。降低长宽比和随高度的横向偏移，给近处云缘增加小尺度侵蚀。云影范围仍比可见云远。

## 2026-12-20 体积云回归检查

- [历史水平条带](weather/cloud-banding-2026-10-28.md)与固定采样高度、长区间单点密度有关。后续降分辨率时保留分层扰动与成对密度采样，复测地平线和穿云。地面、空气雾和水下光照会分别查询云影，实际开销待[分项测量](research/cloud-renderers-2026-12-20.md)，本次未修改渲染逻辑。

## 2026-12-23 体积 SSS 过渡生硬硬截断 & 封闭暗室四边 0.25 格漏光/POM 亮纹与偶发闪烁（已修复待实机验收）

- **实机现象（用户 3 张截图）**：
  1. **SSS 过渡生硬且无自然渐变（图 1、图 2）**：室内 1 格厚雪块墙体与柱边在背光处出现刺眼霓虹青白长条并触发泛光，在约半格处骤然硬截断成全黑；室外雪墙顶面下方与准星方块中部同样存在明显亮暗阶跃，且顶面灌木树影呈硬块锯齿直投到阴影侧面；
  2. **封闭暗室四边边缘漏光、POM 细亮纹与偶发一亮一亮（图 3）**：完全封闭的暗室背墙四周（上/下/左/右）及地面接缝均出现宽约 0.25 格的均匀线性亮带（含墙外泥土暖褐与天光蓝灰），墙面与地面 POM 凸起侧缘散布 1 纹素亮线，且暗室偶发阵性变亮闪烁。
- **逐项根因定位**：
  1. **SSS 过渡硬截断与过曝**：① 初版 `sssTransmitColor` 厚实体光密过低（雪块 `density · σ_B ≈ 0.73`），导致 1 米厚雪墙在 `tExit = maxPenetration (1.19 格)` 处蓝通道仍保留 `42%` 透射，紧接着超出 `TMax` 骤跌为 `0%`，形成刀切般明暗硬线；② `visibilitySssSolidInline` 沿单一 `lightDir` 发射无散射直线激光，把块角与顶面树影原封不动硬投射到背光面，且未乘出射面真实余弦辐照 `dot(outwardN, L)`；③ 正面 Burley 渗光在 `r = maxR` 处同样保留 `82%` 能量直接硬截断；
  2. **封闭房间四边 0.25 格漏光**：`world_direct.comp.slang` 调用的 `sharcReadIndirectIrradBilinear` 在 `LOD 0`（`vSize = 0.5` 格）下距墙角 `0..0.25` 格区间内，无几何遮挡校验地向垂直墙/地板/天花板另一侧跨格采样相邻体素（权重从墙角 `0.5` 线性递减至 `0.25` 格精确归 `0`），直接把相邻空间或墙角外侧体素辐照拉进暗室四边；
  3. **POM 亮纹与暗室偶发闪烁**：`world.rchit.slang` 将 `payload.normal` 覆盖为可偏转 80°–89° 的 POM 凸起侧壁法线并丢弃原始几何法线 `geoN`，导致 Pass B1/B2 中 `hitPos + n * SURF_BIAS` 垂直离面间隙低于 `RAY_TMIN (0.001)` 甚至在墙角横向穿入邻墙，大量漫反射/阴影射线以 `dot(rd, geoN) < 0` 穿墙漏入墙腔与室外天光（形成亮纹）；漏出的单条高亮度天光射线随机写入 `prevSharcSlot`（并叠加边缘体素在 `SHARC_MIN_INDIRECT_SAMPLES = 24` 阈值与自动曝光极限增益间起伏），引发暗室周期性「一亮一亮」闪烁。
- **修复（`sss-smooth-room-seal`）**：
  - **SSS 扩散与零硬截断**：`sss.slang` + `shadow_query.slang` 引入 IGN 蓝噪声 56°–72° 散射锥 `sssDiffusedProbeDir()` 替代直线激光、强制 `exitHasSss` 与出射面入射余弦加权 `pow(exitNdl, 0.75)`、对 3D 体积透射与正面 Burley 渗光统一施加 $C^1$ 边界归零窗 `sssRangeWindow = (1 - (d/max)^2)^2`，并校准厚实体光密与近各向同性相函数；
  - **零膨胀几何法线 `geoN` + POM 半球锁死 + SHaRC 跨墙阻断**：在 `Payload.iorTransmission` / `PackedPrimaryHit.surf1.w`（低 3 位 `7u`，与 `fgMirrorPlaneKey` 互斥）携带精确 `geoN`，所有前/背面射线起点与正面光照/漫反射/光泽弹射均受 `geoN` 约束；SHaRC 哈希插槽统一使用 `geoN` 并排除陡峭 POM 侧壁（`dot(n, geoN) < 0.70`）；`shadow_query.slang` 新增带硬件 `RayQuery` 平行墙面阻断的 `sharcReadIndirectIrradBilinearGuarded()` 彻底封堵跨墙/跨门双线性渗光。
  - 校验通过：JUnit **77/366**、`test_primary_hit.py` **1024/1024**、`test_air_density.py` **100%**、PSR **230/230**、SPIR-V **68/68**，包 `caustica-0.5-mc26.3-sss-smooth-room-seal-20261223-232143.jar` 已部署待实机复测。

## 2026-12-23 原版与实体方块缺失次表面散射及树叶方块背面自遮挡失效（已迭代至 `sss-smooth-room-seal` 待实机验收）

- **现状与根因**：
  1. 旧版 Caustica 仅在 LabPBR 资源包 `_s` 显式绘制 `blue ≥ 65` 且为 `nonSolid` 图层时启用简易零厚度背面阴影射线；原版纹理与未绘 SSS 的材质包全图 `sss == 0`，且所有实心透光材质（雪块、蓝冰、蜂蜜、蜡烛、珊瑚、蘑菇、苔藓、石英、玩家/生物皮肤）被 `allowSss = nonSolid` 强制屏蔽；
  2. 旧版树叶方块为 6 面体且开启 OMM 加速，从背面发射的普通 `visibility()` 射线会立刻撞到自身对侧面或相邻叶层返回 `0.0`，实心方块更会 100% 撞到自身对侧面归零，且 `ndl == 0` 掠射角无包裹透光、无阴影边缘扩散。
- **修复（`sss-volumetric`）**：
  - 新增 `RtSssMaterials` 内置材质分类 + `MaterialHeader.extensionOffset` 元数据打包（保留 LabPBR `_s` 逐纹素控制），在 `shadow_query.slang` + `sss.slang` 实现 OMM 兼容的叶冠多层穿透测厚 `visibilitySssCanopyInline`、实心 3D 出射测厚防穿墙漏光 `visibilitySssSolidInline`、4 套物理色散吸收谱、双瓣 HG 相函数、带表面防穿墙探测的 Burley 阴影边缘渗光以及能量守恒薄叶间接背面透射，并新增「次表面散射（SSS）」开关/强度/质量三项实时设置。
  - 校验通过：JUnit **77/366**、`test_air_density.py` **100%**、PSR **230/230**、SPIR-V **68/68**，包 `caustica-0.5-mc26.3-sss-volumetric-20261223-223038.jar` 已部署待实机复测。

## 2026-12-23 水面波光粼粼贴图感（硬边密麻白点圆斑）与缺少 HDR 泛光（已修复待实机验收）

- **实机现象（用户 3 张对照截图）**：
  1. Caustica 旧版水面碎光（图 1）呈硬边、高密度、贴图感明显的平白小圆点堆砌，集中在一块生硬的亮斑圆盘内，缺少日间液面波峰丝滑连贯的高光带与夜间大小错落、柔和发光的星芒质感（参考 `Ray-0.1.0a0-75b70ab-nightly` 图 2/3）。
- **根因定位**：
  1. 管线缺乏 HDR 泛光（Bloom / 镜头 PSF）：高动态范围针尖亮星未经多尺度散射直接进入 AgX 色调映射，被硬截断为 1 像素平白方块，无法形成柔和光晕；
  2. 旧 `waterGlintResponse()` 在 6 组密集正弦波上叠加 `390×` 夜间倍率导致大面积过曝成片，且缺少与 3D 波形联动的平滑微毛细波峰高光层与稀疏长尾星芒分布。
- **修复（`bloom-glints-waves`）**：
  1. 新增能量守恒多尺度 HDR 泛光金字塔（`bloom_down.comp` + `bloom_up.comp` + `RtBloom.java` + `display.comp`，省略压暗针尖亮点的 Karis 加权，支持开关、强度 `0%–200%`、低/中/高 3 档质量实时调节）；
  2. 新增双层 `waterSparkleResponse()`（平滑微毛细风阵 Beckmann 液面波峰高光 + 4096 周期 2×2 无边缝世界锁定双相位长尾针尖星芒，保留原 `waterGlintResponse()` 供测试回归），同步新增「水波纹数量」（`0%–200%`）与「波浪起伏幅度」（`0%–250%`）两项独立实时设置。
  - 校验通过：JUnit **76/363**、`test_air_density.py` **100%**、PSR **230/230**、SPIR-V **68/68**，包 `caustica-0.5-mc26.3-bloom-glints-waves-20261223-214031.jar` 已部署待实机复测。

## 2026-12-23 HPWater 低仰角掠射倒影破碎偏脏 & 水底焦散亮纹面积过大/混沌（已实机验收通过）

- **实机现象（用户 2 张截图）**：
  1. **低仰角掠射倒影破碎偏脏（图 2）**：近水平小角度横看水面时，远中景木栈道、栏杆与白墙倒影被高频水波撕裂成大量暗色碎斑与横向锯齿噪点，观感杂乱偏脏；
  2. **水底焦散亮纹面积过大且混沌（图 1）**：水下沙底亮区成片铺开且边缘发散模糊、带有宽彩虹晕染，看起来类似光照不稳定的云团状明暗波动，缺乏聚焦窄亮的清晰丝网感。
- **逐项根因定位**：
  1. **掠射倒影破碎**：`world_primary.rgen.slang` / `world.rgen.slang` 将 `waterFootprint` 的 `cosTheta` 下限硬钳在 `0.2`，在 `2°–11°` 掠射视角下将像素透视足迹低估 `2–6×`，导致 3–5 档高频短波亚纹素剧烈混叠；同时未滤波的沿视线纵向波坡使 `10.65%` 掠射像素触碰 `waterReflectionNormal` 的断续夹紧/跳变分支（相邻像素在“夹紧暗地平线 / 跳变平面木栈道 / 高角度亮天空”三者间逐像素乱跳），叠加 1-SPP 零粗糙度镜面反射破坏 DLSS-RR/FG 时序稳定；
  2. **焦散宽糊混沌**：① 焦散直接复用包含 0–2 档 `2.7–22 m` 长涌浪的 6 档法线，在 2–5 m 水深制造 1–3 m 宽云块明暗斑；② `dEta = 0.036`（物理水色散 14 倍）将 RGB 三通道撕开 15–25 cm，把一条亮丝拆散成三团暗糊彩云；③ `CASCADE0_FORWARD_BIAS = 8 m` + `r0 < 0.28` 将玩家脚下水底前景挤出至 3× 粗糙的 Cascade 1（`9.375 cm/纹素`）；④ Mip 1 从 `1.5 m` 即介入模糊、À-trous 中心权重仅 `0.40` 且 `pow(raw, 1.12)` 无法压制 `1.0–1.3×` 宽肩部。
- **修复（`hpwater-lacy-grazing-v5`）**：
  1. **各向异性掠射滤波 + $C^1$ Smith 地平线软压缩**：`hpwater.slang` 新增 `hpWaterViewSurfaceGrad`（同步接入 Pass A/B 与 `guides.slang`），恢复真实掠射足迹 `rayConeWidth / max(cosTheta, 0.04)` 叠加 `grazT = smoothstep(0.40, 0.04, cosTheta)` 平滑预滤波，沿视线水平方向正交衰减（纵向 `1 - 0.58 * grazT`、横向 `1 - 0.28 * grazT`）并对背向斜率做 `0.86 * cos / (1 + sin)` `tanh` 软压缩，`waterReflectionNormal` 掠射夹紧/跳变率降至 `0.00%` 且俯视 `cosTheta ≥ 0.40` 100% 保持原立体细波；
  2. **高通窄亮丝网焦散**：`hpWaterCausticSurfaceGrad` 剔除 0–1 档大涌浪与过细毛细噪点、聚焦 `0.92 m` + `0.54 m` 多边形丝网（保留全部交互波纹与雨滴涟漪）；深度稳焦切平面投影锁定 `0.6–16+ m` 焦面；`dEta` 收紧至 `0.015` 保留白金高亮丝心与精致彩虹边；`hpwater_caustic_filter.comp.slang` 改为暗槽平滑（`0.25`）/ 亮丝锐化（`0.72`、`luminanceWeight = 4.2`）自适应核；`hpWaterShapeCaustic` 以零漂移曲线压宽肩、拉高窄亮丝峰至 `6.8×` 且 Mip 0 保真延至 `4.5 m`；Cascade 0 前移收至 `+4 m` + 纯 C0 半径扩至 `r0 < 0.38`，Cascade 1 提密至 `64×64 m @ 6.25 cm/纹素`。
  - 校验通过：JUnit **75/361**、`test_air_density.py` **100%**、PSR **230/230**、SPIR-V **66/66**，包 `caustica-0.5-mc26.3-hpwater-lacy-grazing-v5-20261223-205409.jar` 已部署待实机复测。

## 2026-12-22 HPWater `tropical-hd1024` 出水残帧、高空白色大正方形、泡沫方格感与波纹/深水焦散回归（已实机验证前版问题消除，后续优化见上条）

- **实机现象（用户 3 张截图）**：
  1. **出水残留一帧青色水下画面（图 1）**：关闭「动态水面」从水下浮出水面后，画面上方出现青色水下横带并叠加旧帧水下雾；
  2. **飞高后海面出现 64×64 白色大正方形（图 3）与近处泡沫方格贴图感（图 2）**：飞高脱离追踪带后下方整块 `64×64` 区域变纯白方块，近岸泡沫呈轴对齐方块网格与贴图感；
  3. **波纹单调且丢失整体 3D 上下起伏、深水焦散变宽/变快/混沌**：6 层解析正弦波压过了原 `waves.bin` 3D 傅里叶波场的有机滚浪与 3D 上下起伏，高速短波在深水多次交叉导致焦散过快混沌且过早衰减。
- **逐项根因与修复（`hpwater-fourier3d-v4`）**：
  1. **出水残帧**：`RtComposite.waterLight` 在 HPWater + 关「动态水面」时为 `true` 合成 `waterGlints`，但 `world_primary.rgen.slang:751` 仍要求 `(flags & 17) == 16` 未覆写 `waterHighlights`，导致上帧水下体积散射留在 `waterGlints` 中被继续合成。现对齐两处条件并在 `RtComposite` 监听 `cameraInWater` 跳变触发 `fgReset` 与 `waterShaftHistoryValid = false`；
  2. **高空大白块与方格泡沫**：高空 `fillObstacleMap` 找到 0 水格时全格为 `DRY_SENTINEL`，`computeShoreDistanceField` 将全盒距离写成 `0.0` 触发满屏白沫；且轴对齐 `hpWaterValueNoise` 呈方块网格。现高空全干盒直接填 `16.0` 并加 Shader 四点全干守卫，改为双旋转域扭曲梯度噪声与极轻柔 `0.32 m` 水线接触微沫，新增实时设置 `HPWater 岸边泡沫`（默认 `25%`，可设为 `0%` 关闭）；
  3. **波纹与深水焦散**：弃用解析正弦波，回归 Caustica `waves.bin` 3D 傅里叶波场（完整保留 `1.0×` 3D 上下起伏、波峰压缩与沿视线半格三角求交）并从同一 3D FFT 体积追加第 6 档自然频散细波（`1.35 m`）+ Band-3 局部高度起伏 + `0.62×` 有机浅滩折射；`hpwater_caustic.comp.slang` 引入切平面深度收敛焦距投影（`effT / effDispT`）收敛深水焦散宽度与混沌并设 Mip 上限 `1.75`，新增实时设置 `HPWater 焦散衰减距离`（`12–96` 格，默认 `48` 格）。
  - 校验通过：JUnit **75/361**、`test_air_density.py` **100%**、PSR **230/230**、SPIR-V **66/66**，包 `caustica-0.5-mc26.3-hpwater-fourier3d-v4-20261222-234646.jar` 已部署待实机复测。

## 2026-12-22 HPWater 首版水平飞行 64×64 矩形剧烈爆波、焦散矩形分层及关动态水面无焦散（爆波与矩形硬边已实机确认消除，焦散清晰度与浅滩观感已于 `hpwater-tropical-hd1024` 进一步升级）

- **现象（用户 4 张实机截图）**：
  1. **水平飞行剧烈爆波并限于矩形框，飞高一定高度立刻恢复（图 1 左下尖刺、图 2/3/4）**：在水面制造少量动静后飞离水面并水平左右移动，64×64 矩形内水面突然剧烈翻涌并出现半格三角尖刺（纯垂直向上飞不触发），飞高超过约 14 格后波动瞬间恢复平静；
  2. **焦散呈两层矩形且范围偏移（图 1 红线）**：高空俯视水面可见明显的内外两层 90° 矩形焦散边界，且内层精细焦散偏离画面中心、外层之外焦散突然截断消失；
  3. **关闭动态水面后交互波纹无焦散**：在关闭「动态水面」时，船、实体或雨滴打在水面上仍能看到 HPWater 物理涟漪，但水底焦散完全消失；
  4. **近远海浪观感差异**：开启「动态水面」时近处与远处水波质感不一致。
- **逐项根因定位**：
  1. **三缓冲波场环未独立记录世界原点导致平流不稳定爆波**：初版 `RtHpWater` 每帧仅向 `next` 写入新移位原点而未单独跟踪 `bufOrigin[0..2]`，连续水平移动时 `prev` 缓冲仍停留在前两帧旧原点（相对 `curr` 落后 1–4 纹素），却被传入与 `curr` 相同的单帧 `shift`，使时间导数 `uCurr - uPrev` 混入显式空间平流项 `-v·∂u/∂x`（在显式跳蛙波动方程中无条件 CFL 不稳定，数帧内即指数放大为 `±0.18` 棋盘尖刺填满 64×64 盒）；纯垂直飞时水平 `shift == 0` 故不触发；飞高超过 `camBlockY - 14` 时 `fillObstacleMap` 搜索不到水面将整盒写为 `DRY_SENTINEL`，瞬间清零爆波；
  2. **焦散级联锚定在浮空 `camY` + 方形边界 + 两级联尺度失配 + 无远景衔接**：`computeSunBasis` 将级联锚定在相机 `camY` 而非水面高度，飞高 18 格时沿 `sunUp` 偏移约 14 m；`hpWaterCausticLookup` 用 `max(|u|, |v|)` 硬切 90° 方形且仅有 7% 过渡带，Cascade 0/1 间额外毛细波频带/透镜增益失配，且 Cascade 1 外直接退回 `1.0`；
  3. **焦散与 3D 波面强绑定 `waterWaves` 标志位**：`RtHpWater.frameCaustics`、`world.rgen.slang` 两处焦散入口、`world_primary.rgen.slang` 3D 位移与 `RtComposite.waterLight` 均要求 `waterWaves == true`；
  4. **基础海浪缩放与毛细波叠加**：`HPWater` 仓库本身仅含交互二维波动方程与焦散/散射框架（需叠加在宿主引擎海浪基底上），初版对全局傅里叶波浪乘 `0.78×` 并叠加额外高频毛细波，加上 64×64 爆波导致近远割裂。
- **修复（`hpwater-fixes-v2`）**：
  - `RtHpWater` 为三缓冲环独立维护 `bufOriginX/Z[3]` 并按 `simTexel - bufOrigin[curr/prev]` 精确计算每子步移位，`hpwater_wave.comp.slang` 对新进入边界纹素锁零初速（`uPrev = uCurr`），并扩展 `fillObstacleMap` 在 `±64` 格高度差内持续追踪 `lastWaterHintY`；
  - 焦散级联锚定真实水面高度 `waterAnchorY` 并沿水平视线前移（`36×36 m / +8 m` 与 `108×108 m / +22 m`，起点 `96 m`），`hpwater.slang` 改用圆形径向宽渐变（`r0 ∈ [0.26, 0.47]`、`r1 ∈ [0.30, 0.48]`）并在外围无缝衔接远景解析 RGB 色散焦散 `hpWaterFarFieldCaustic`，`hpwater_caustic.comp.slang` 对齐两级联采样尺度与增益；
  - 解耦 `RtHpWater.frameCaustics`、`world.rgen.slang`、`world_primary.rgen.slang` 与 `RtComposite.waterLight` 对「动态水面」开关的硬依赖；
  - `hpwater.slang` 恢复完整 `1.0×` Caustica 全局傅里叶波浪作为无接缝基底，去除额外毛细波。
  - 新增 `RtHpWaterTest.horizontalFlightWaveRingStaysWorldLockedAndEnergyStable`（120 帧连续水平飞行 + 混合 1/2 子步能量稳定断言），JUnit **75 测试类 / 360/360**、PSR **230/230**、SPIR-V **66/66** 全通过，包 `caustica-0.5-mc26.3-hpwater-fixes-v2-20261222-215447.jar` 已部署待实机复测。

## 2026-12-22 雨天栅栏、铁围栏、石头柱子等非整格立柱下方方块保持干燥（已实机验收通过）

- **现象**：雨天露天地面的木栅栏（含顶部灯笼）、铁围栏（铁栏杆）、石头柱子（圆石/石砖墙等）正下方一整格（1×1）地面完全干燥，四周沙子/地面均已湿润反光，形成生硬的 1×1 干燥方块边界。
- **双处根因**：
  1. **原始 `MOTION_BLOCKING` 高度图把窄体非屋顶方块视作挡雨屋顶**：`RtSectionSnapshots.rainHeightAt()` 与 `RtRainField.capture()` 直接采用原版 `Heightmap.Types.MOTION_BLOCKING`，凡是 `blocksMotion() == true` 的方块（木栅栏、铁栏杆、玻璃板、圆石/石砖墙、灯笼、锁链、末地烛、避雷针、竹子、门、打开的活板门、栅栏门等）都会抬高整列雨高，导致其正下方露天地面的 `heights.at(0, 0) > airY` 被误判为“处于屋顶遮挡下”；
  2. **侧向借雨射线仅检测方格正中心 `0.5`**：进入遮挡分支后，`RtRainExposure.clearEdge()` 仅沿 `(0.5, y+0.05, 0.5)` 中心线做碰撞求交，而栅栏柱、铁栏杆、石头柱子均居中于 `(0.5, 0.5)`，导致 8 个邻格的侧向借雨全部被柱子本身拦截归零（且屋檐下的孤立廊柱也会因此抠出干燥方格）。
- **修复（`rain-narrow-blocks-fix`，2026-12-22 用户实机确认无问题）**：
  - `RtRainExposure` 新增基于几何水平投影的 `coversHorizontal(VoxelShape)`（复用 `RtFogExposureField.coversProjection(..., 1)`，带空/整格/XZ 包围盒/单盒 O(1) 零分配快路径）、`blocksRain(BlockState, BlockGetter, BlockPos)`（流体与整格/半砖/楼梯/闭合活板门/树叶/玻璃屋顶挡雨，栅栏/铁栏杆/石墙/灯笼/玻璃板等非满覆投影不挡雨）与 `columnRainHeight()`（从 `MOTION_BLOCKING` 起向下穿透窄体方块并 O(1) 跳过全空气段，99% 常规列首块即命中）；
  - `RtRainExposure.clearEdge()` 改为先测中心 `0.5` 再测两侧 `0.125 / 0.875`，使屋檐下孤立木柱/铁柱/石柱不再抠出干燥方格，同时实心墙、关着的门、连续玻璃板与连续石墙仍严格阻断室内侧向渗雨；
  - `RtSectionSnapshots` 在渲染线程维护按区块列缓存的不可变 `16×16` 有效雨高表（随 `invalidate(sectionKey)` 与 `clear()` 同步失效，且不缓存未加载区块），工作线程直接读不可变数组，同步消除原 `Region.rainHeightAt` 跨线程直读 `LevelChunk` 的隐患；`RtRainField` 同步改用 `columnRainHeight()` 使高铁栏杆/灯笼下方雨丝自然落下；
  - 新增 4 项 `RtRainExposureTest`（JUnit **74 测试类 / 355/355** 全通过），实机验收通过。

## 2026-12-21 多层玻璃光线优化与前景染色玻璃后方 DLSS-FG 补帧滞后/抖动（暂缓留档，优化暂保留）

- **实机反馈（2026-12-21～2026-12-22）**：`glass-multitir-grazing-floor-split` 与 `fg-behind-glass-fix` 两轮修复均已实机测试，用户确认两轮改善幅度有限（“效果一般”），决定先将两轮零显存/零局部数组改动暂保留在当前基线中，并将「多层玻璃/镜面交错组合的深层清晰度」与「前景染色玻璃后方目标（反光铁块、草丛后方、次级玻璃侧面）在 2× DLSS-FG 下的残余补帧滞后与抖动」归档暂缓，后续有更系统方案时再集中攻关。
- **已验证现象与根因留档**：
  1. **前景玻璃后方 FG 补帧滞后/抖动（关闭 FG 即正常）**：开启 2× DLSS-FG 透过前景染色玻璃墙观察高光铁块、后方草丛及玻璃后次级玻璃侧面时仍存在残余补帧滞后与抖动。已通过复用 `PackedPrimaryHit.surf1.y` 加入玻璃后镜面/掠射玻璃 `±2 px` 连续平面保护，并在穿过前景玻璃命中水体（草隙湖面）或进入回退次级玻璃时用 `directGlassGeometryEx()` 捕获折射后表面写入 FG（避免弹回 1 米近前景玻璃物理墙），回归 `scripts/test_psr_actual.py` **230/230**；后续若继续深挖需直接对真实生成帧（FG 帧）做离线光流/深度场读回对比，定位前景半透明叠层反射与折射运动在 NGX 光流估计中的权重冲突。
  2. **多层玻璃与镜面交错模糊/波动**：已在纯寄存器下完成 1–4 跳正交 TIR、16 格厚玻璃墙、贴地嵌入底面单界面斯涅尔位移、直视 `F < 0.70` 与镜中零死区能量主导选择、以及镜面→玻璃首层确定性分裂（0 额外显存、0 局部数组）。深层（≥2–3 层交错玻璃/镜子）清晰度的剩余瓶颈在于第 2..N 层 1-SPP 随机菲涅耳分裂方差以及多层不同深度虚像在单层 DLSS-RR Guide 中的表达上限，后续需从多分支缓存/降噪信号层而非单纯增加单像素 PSR 引导深度着手。

## 2026-12-21 镜中/直视玻璃角部多跳全反射、特定斜角突变模糊、玻璃底面贴地模糊与移动波动（实机效果一般，暂保留并归入上条留档）

- **实机现象（用户提供 7 张截图）**：
  1. **图 1（左红圈）**：镜中玻璃柱顶面全反射草皮带中间极清晰，唯独顶左角部模糊；
  2. **图 1（右红圈）、图 2/3、图 4/5**：玻璃侧面与镜中玻璃柱在某一视角区间清晰，略微转动角度即整片变糊，移动时更糊并伴随波动；
  3. **图 6（底红圈）**：镜中玻璃柱底部贴合地面的窄条同样模糊；
  4. **图 7**：近距离透过 1 格厚玻璃看到的垂直边缘/内部全反射分界线呈平滑弧线（已确认为 1 米厚实心 `IOR = 1.52` 玻璃块的三维斯涅尔定律真实物理现象，非 Bug）。
- **逐项根因定位**：
  1. **单跳 TIR 限制**：`IOR = 1.52 > √2` 的正交玻璃块内，光线撞击任意垂直侧面/顶面/底面 100% 发生全反射（TIR）；图 1 顶左角部光线先后经「顶面 + 左侧面」2 次 TIR 再由背面出射，原 `psr_glass.slang` 与 `guides.slang` 仅允许 1 次 TIR 即以 `PSR_GLASS_NORMAL` / `PSR_TIR_UNRESOLVED` 拒收；同时长玻璃墙沿长度方向受 `thickness <= 4.0` 截断；
  2. **`F > 0.25` 与 `filter <= 2*F` 角度死区**：`IOR = 1.52` 玻璃在 `74.5°` 处菲涅耳反射率跨过 `0.25`（图 1 顶右面实测约 `75.5°`，图 2/3 侧面恰跨 `73°↔76°`），而浅灰/染色玻璃因吸收叠加 `dot(filter) <= 2*F` 更在 `55°–69°` 就被提前拒收（图 4/5），导致直视玻璃关闭 `directGlass`、镜中玻璃退回平面镜体物理运动向量；
  3. **贴地玻璃底面被原版剔除**：`RtTerrainMesher` 遵循 `Block.shouldRenderFace()` 剔除与实心石地/墙面贴合的玻璃底面，玻璃内向下折射的光线直接命中不透明地板而非玻璃出口面，`psr_glass.slang:86` 直接返回 `PSR_GLASS_EXIT`（图 6），直视路径也跌落至未做折射位移的物理点；
  4. **镜中玻璃 1-SPP 菲涅耳随机分裂噪点**：直视玻璃在 Pass A 已确定性双路分裂反射与透射，但镜中玻璃在 Pass B 仍以 `rndf(seed) < F` 单样本抛硬币，斜角（`F = 0.20–0.50`）下把反射天空与透射场景逐像素混杂进 DLSS-RR，叠加缺失的虚像运动向量引发移动变糊与波动。
- **修复（`glass-multitir-grazing-floor-split`，纯寄存器 0 局部数组、0 额外显存）**：
  - `psr_actual.slang` + `psr_glass.slang` + `guides.slang` 落地寄存器内 1–4 跳正交 TIR 展开循环、`PSR_MAX_GLASS_THICKNESS = 16.0`、贴地/贴墙嵌入不透明表面的精确单界面斯涅尔位移（`psrGlassSlabShiftEx(..., allowEmbedded=true)`）、直视透射放宽至 `F < 0.70` 与镜中/二次玻璃零死区能量主导选择（`transLum >= F` 走透射，否则无缝切反射 PSR）；
  - `world.rgen.slang` 复用 Pass A 空闲 `splitRecord` 槽位对镜面→玻璃首层介质执行确定性双路分裂；
  - 新增 8 项 `scripts/test_psr_actual.py` 回归（227/227 全通过）、JUnit 351/351、SPIR-V 62/62（0 违规、0 新增局部数组），包 `caustica-0.5-mc26.3-glass-multitir-grazing-floor-split-20261221-230717.jar` 已部署待实机验收。

## 2026-12-20 阶段 2 统一平面光学链实验性能退化与深层清晰度无改善（已回退至阶段 1）

- **实机复测结论（`latest.log` `22:37–22:38`，`1485×818 → 2560×1411`）**：`psr-unified-optical-chain-v2` 画面正常（`DontInline + OpTraceRayKHR` 花屏已彻底消除），但：① `stage=primary` 升至 `4.10–4.30 ms`（`+1.6–2.0 ms`）、`stage=indirect` 升至 `11.87–14.83 ms`（`+3–4 ms`），整帧性能退化约 5 ms；② 多层玻璃、镜面交错与玻璃正侧面/角部清晰度未见明显提升。
- **根因定位**：① `PsrOpticalEvent[16]` 动态索引局部数组写在 `world_primary.rgen` / `world.rgen` 主体内，迫使全屏 121 万线程（包括 99% 普通像素）分配 Local Memory 溢出栈，叠加 24 弹射纯镜面预算拉长长尾 Warp；② 超过 2–3 层玻璃及玻璃角部/侧面清晰度的真正瓶颈不在引导深度，而在 **1-SPP 第 2..N 层随机菲涅耳分裂（`rndf(seed) < F`）带来的多路径方差**，以及 `0.25 < F < 0.75`（`PSR_GLASS_MIXED`）和多层吸光门限（`dot(filter) <= 2*F`）导致深层像素本就未进入引导。
- **处理**：按验收标准回退阶段 2 全部 Shader 与测试改动，本地测试目录已恢复启用经实机验收的阶段 1 `caustica-0.5-mc26.3-fg-glass-leaves-wedge-20261220-204444.jar`（`psr-unified-optical-chain-v2` 改为 `.jar.disabled` 保留）。

## 2026-12-20 阶段 2 首包全屏紫蓝噪点与黑块花屏（`DontInline + OpTraceRayKHR` 续体栈损坏，已定位并归档）

- **现象**：`psr-unified-optical-chain-20261220-215435.jar` 实机出现全屏紫蓝花屏噪点、镜面大面积黑块以及 `784×473` 下 `stage=primary` 暴涨至 `2.5 ms`。
- **根因**：`spirv-dis` 对比证实，阶段 2 首包在 `resolvePsrGlass`、`resolveTransmittedMirrorGuide`、`resolveTransmittedOpticalChain` 三个内部调用 `traceGuide`（`OpTraceRayKHR`）的函数上错误添加了 `[noinline]`（`DontInline`），并且将 `PsrOpticalChain`（`PsrOpticalEvent[16]`）按值传递形成多份大数组栈拷贝。在 NVIDIA Vulkan RT 驱动的续体（continuation）拆分器下，`DontInline` 函数内执行 `OpTraceRayKHR` 会破坏 RayGen 续体调用栈与 `payload` 帧，引发整条 Warp 级内存花屏（此前所有合法 `[noinline]` 函数均严格满足 `trace = False`，仅含纯数学或内联 `RayQuery`）。
- **修复（`psr-unified-optical-chain-v2`）**：① 移除所有含 `OpTraceRayKHR` 函数上的 `[noinline]`，改为仅对纯数学的 `solvePsrOpticalChain`（`trace = False`）保留 `[noinline]` 且以 `inout` 引用传递 `PsrOpticalChain`（0 数组拷贝）；② 将 `guides.slang` 内 3 处 `resolveTransmittedOpticalChain` 交接点收拢为 1 处共享调用点，缩减主射线 SPIR-V 体积与局部栈帧；③ 静态扫描全部 18 份 PSR `.rgen.spv` 确认 `DontInline + TraceRay` 违规数为 **0**。

## 2026-12-20 透过玻璃看多孔方块（树叶）及正面进侧面出（楔形/TIR）FG 补帧不稳定（阶段 1 实机验收通过）

- **现象**：开启 2× DLSS-FG 横向移动时，透过染色玻璃观察空隙多的方块（如树叶）以及从染色玻璃正面折射、侧面射出看到的像，出现补帧滞后、撕裂与闪烁（与历史单镜面 FG 问题同源）。
- **统一根因**：DLSS-FG 要求 `gFirstInterfaceDepth` 与 `gFgMotion` 保持同层配对且时空连贯，但原玻璃路径存在三处破坏：① `world.rgen.slang` 以 1-SPP 原始噪声亮度 `reflLum > max(transLum * 1.15, 0.015)` 决定玻璃 FG 层，无最低菲涅耳门限，白天透过玻璃看树叶暗部时 4% 天空反射亮度高于阴影叶片透射，导致相邻像素与相邻帧在“天空间隙 MV / 叶片透射 MV / 反方向天空反射 MV”三者间高频乱跳；② `guides.slang` 中 `resolveWedgeGeometry` 在树叶边缘或移动边界返回 `PSR_WEDGE_VISIBILITY` 时跌落至 `setTransmissionGuide(interfacePos)`，把偏折 30°–50° 的离轴三维点直接透视投影写入 `gDepth/gMotion` 并照抄给 DLSS-FG；同时 `PSR_TIR_PREVIOUS_PATH` 混配了虚像深度与物理玻璃面运动，且 `0.25 < F < 0.50` 斜角平行板/楔形完全未做光学视差保护；③ 玻璃外轮廓与 90° 正侧面折线缺少物理边界保护。
- **修复**：① 玻璃 FG 改用零噪声确定性光学主导策略（`F >= 0.50` 或暗吸光玻璃斜角切反射，常规角度锁定透射）；② 在 `guides.slang` 引入 `captureFgVirtualProjection()`，在 `PSR_WEDGE_VISIBILITY`、`PSR_TIR_PREVIOUS_PATH/VISIBILITY` 及 `0.25 < F < 0.50` 斜角平行板上为 FG 捕获严格配对的虚像深度与运动向量，并在无有效虚像投影的离轴折射分支上显式保持物理首界面深度/运动；③ 在 `fg_mirror_motion.slang` + `world_primary.rgen.slang` 通过 `PackedPrimaryHit.surf0` / `surf1.w`（零额外显存）实现 1 px 玻璃轮廓/折线边界保护（`writeFgGlassMotionWithDepth`）。

## 2026-12-20 多级镜面反射与多层染色玻璃透射模糊/噪点（已修复待实机复测）

- **实机验证单次反射与单层透过清晰后，多次反射与透过多个染色玻璃仍模糊**：
  - **根因 1（辐射度路径俄罗斯轮盘杀光线）**：`world.rgen.slang` 在介质界面（`bounce >= 2`）以及非主镜前缀后的镜面反射上均直接运行俄罗斯轮盘（`q = max(throughput)`）。透过 2–3 块染色玻璃或在玻璃后再走镜面反射时，每穿过 1 块染色玻璃就有 ~50% 像素被随机杀成纯黑 `(0,0,0)`、幸存像素乘以 2×–7×，给 DLSS-RR 输入严重黑白椒盐噪点导致整片模糊。
  - **根因 2（PSR 引导链硬编码单块玻璃上限）**：`resolveTransmissionGuide()` 在 `crossing == 1` 命中第 2 块染色玻璃时立刻清空 `slabClosed`，退回未视差修正的物理终点且无法继续调用镜面链；`resolvePsrGlass()` 与 `resolveTransmittedMirrorGuide()` 在穿过 1 块玻璃后一旦再遇到下一面镜子或下一块玻璃即直接返回 `PSR_ENDPOINT_DELTA` / `PSR_ENDPOINT_NONOPAQUE` 失败。
  - **修复**：① 在 `world.rgen.slang` 中沿纯镜面/平滑介质前缀（`showCelestial && rayConeSpread < 0.008`，仍受 `maxBounces` 与 `1e-4` 吞吐下限约束）推迟俄罗斯轮盘（无偏且不增加漫反射/室内 GI 开销），彻底消除多玻璃/多镜面黑点丢帧；② 在 `psr_actual.slang` 新增固定 4 槽寄存器版 `PsrSlabStack`（同轴同 IOR 连续玻璃自动合并，按从内到外依次施加视差位移）与 `appendPsrTirPlane()`；③ 将 `psr_glass.slang`（`resolvePsrGlass`）与 `guides.slang`（`resolveTransmittedMirrorGuide` + `resolveTransmissionGuide` 的 `allowStartGlass` 交接）全部升级为迭代光学链，统一支持 `Glass 1..K`、`Mirror 1..N`、单次内部 TIR 与终端 90° 楔形的任意交错组合。

## 2026-12-20 镜面内染色玻璃侧面模糊 & 透过玻璃看镜面反射染色玻璃模糊（单次反射/透过实机验收通过）

- **镜面内染色玻璃正面清晰但侧面模糊（图 1）**：
  - 根因：`psr_glass.slang` 的 `resolvePsrGlass()` 此前仅支持**平行板透射**（`dot(exitN, n) >= 0.9999`）与掠射正面反射（`mode == 2`）；而 90° 玻璃柱（`IOR = 1.52`，临界角 `41.14°`）侧面带绝大多数光线进入正面后会在垂直内侧面发生**单次内部全反射（TIR）**再从背面射出（或低 IOR/法线贴图下形成 **90° 楔形折射**），原先在 `dot(exitN, n) < 0.9999` 处直接返回 `PSR_GLASS_NORMAL`，退回粗糙镜面物理引导导致 DLSS-RR 严重模糊。
  - 修复：将 `glassProjectionEye`、`WedgePath`、`wedgeForward` / `wedgeResidual` / `wedgeInverse` / `wedgeSkyInverse` 与通用虚拟引导写入 `writeVirtualPsrGuides()` 抽入 `psr_actual.slang` 共享；在 `psr_glass.slang` 为 `resolvePsrGlass()` 补齐 **单次内部 TIR**（受 `glass-tir-psr` 位 512 门控，先跨 TIR 平面展开再跨 `chain` 展开并解平行板视差）与 **90° 楔形折射**（受 `glass-wedge-psr` 位 1024 门控，跨 `chain` 展开后在虚拟相机空间求解前/后帧楔形光路），同时同步写入 `fgReflectionMotion`。
- **透过染色玻璃看镜面反射的另一块染色玻璃模糊（图 2）**：
  - 根因：`guides.slang` 的 `resolveTransmittedMirrorGuide()` 在镜面反射命中另一块染色玻璃（`MATERIAL_DIELECTRIC`）时直接交由 `psrActualEndpointReason(MATERIAL_OPAQUE)` 判定失败，导致前景玻璃后的镜中玻璃区域退回物理镜面引导而模糊。
  - 修复：在 `resolveTransmittedMirrorGuide()` 镜面链循环内接入 `Glass 1 → 1..N Mirrors → Glass 2` 解析（受 `glass-psr` 位 32 门控），支持 Glass 2 的掠射正面反射（并入镜面链继续追踪）、平行板透射（先解 Glass 2 视差再叠加 Glass 1 视差）、单次内部 TIR 与 90° 楔形折射（含天空与不透明终点）。
- **待跟进记录（2026-12-20 实机反馈）**：
  - **高显存满载下按 F11 切全屏仍可偶发触发 `DLSS-RR` 降级**：实录 `latest.log`（`18:42:30`）显示游玩约 9 分钟后 `heap[0]` 在 `[old released]` 已达 `6553.83 / 6720.27 MiB`（仅余 `166 MiB`），切换 `2560×1411 → 2560×1440` 时重建 `DLSS-RR` 仍使 `stage=rr` 升至 `33.3–37.7 ms`（7 秒后 `18:42:37` 退回 `2560×1411` 即自动恢复 `6.5 ms`）。根本原因仍是 8 GiB 卡上非 VMA 显存长期驻留达 ~4.4 GiB 逼近 OS 预算天花板，后续可排查 DH/原版显存驻留或回收策略。
  - **光源方块掉落物未作为漫反射光源照亮环境（2026-12-21 已修复待实机验收）**：此前 `world.rgen.slang` 对 `PAYLOAD_ENTITY_EMITTER` 抑制了漫反射弹射并仅为手持光源补充 `RtHandLight` 解析点光，导致掉落的发光方块无法照亮周围环境。现已通过 `WorldPush.dynamicLights[16]` + `RtHandLight.sampleDroppedLights()`（含 0.45 格聚光与堆叠增亮）+ `RtEntities` 清除发光 `ItemEntity` 的 `MASK_HAND_SHADOW` 位（防自阴影）+ Pass B1/B2/粒子统一单阴影射线加权 RIS（支持镜面/玻璃后 `bounce <= 4` 可见与 1-bounce GI）落地修复，包 `caustica-0.5-mc26.3-dropped-item-lights-20261221-211315.jar` 已部署待实机验收。

## 2026-12-20 水面玻璃背后水体消失 & 雨天水下出现水滩（实机验收通过）

- **普通玻璃（`CUTOUT`）与染色玻璃（`TRANSLUCENT`）位于水面同层时背后水体不渲染**：
  - **普通玻璃根因**：`RtFluidMesher` 原先按真实碰撞形状 `getShape()` 剔除与相邻方块接触的水面，但普通透明玻璃 `minecraft:glass`（以及树叶、铜格栅、刷怪笼等 `canOcclude() == false` 且非 `BakedQuad.FLAG_TRANSLUCENT` 的镂空方块）内部像素在 `world.rahit.slang` 直接 `IgnoreHit()` 穿通为空气，并非体积介质；剔除紧邻水面后导致透过普通玻璃看不到任何水体界面。
  - **染色玻璃根因**：`RtFluidMesher` 为避免水下玻璃出现虚假双界面/空气膜全反射而剔除了贴合染色玻璃的水面；当玻璃位于水面同层（或水下建筑玻璃窗隔开室内空气与室外海水）时，光线从空气进入玻璃（`outer = AIR`）再从玻璃底面/侧面直接射出到水里，原介质栈直接 `mediumPop()` 退回 `AIR`，导致玻璃后整段水下路径缺失吸收、散射与水下雾；反向从水下透过玻璃看空气也会把 `WATER` 泄露到空气里。
  - **修复**：① `RtFluidMesher.occludesFluidFace()` 仅对实心不透明块（`canOcclude()`）和体积半透明块（`BakedQuad.FLAG_TRANSLUCENT`）剔除紧邻水面，对普通透明玻璃等非遮挡镂空块保留水面并按 `FLUID_CUTOUT_INSET = 2e-4` 向水体内部微缩防边框 Z-fighting；② `RtTerrainMesher` 在网格阶段为每个 `TRANSLUCENT` 面的外侧邻居打标 `TERRAIN_PRIM_OUTSIDE_WATER`（`aux0` 高 8 位存邻水高度、低 24 位存群系水色 RGB）或 `TERRAIN_PRIM_OUTSIDE_AIR`，`world.rchit.slang` 按面局部 Y 精确区分水面下/水面以上 `1/9` 干边缘后透传 `PAYLOAD_DIELECTRIC_OUTSIDE_WATER` / `PAYLOAD_DIELECTRIC_OUTSIDE_AIR` 与水色至 `medium.slang`、`world_primary.rgen.slang`、`guides.slang`、`world.rgen.slang` 与 `psr_glass.slang`，使 `空气→玻璃→水` 准确切入水介质（`IOR = 1.333`）且 `水→玻璃→空气` 准确切回空气。
- **雨天浅水（水深 1 格）水底出现雨打湿水滩**：
  - **根因**：`RtSectionSnapshots.rainExposureCorners()` 未过滤上方直接被水覆盖的浸没面；当水底位于 `y=61`、水面位于 `y=62` 时，`MOTION_BLOCKING` 高度为 `63`（正好等于 `airY + 1`），`RtRainExposure.groundCorners()` 允许向 1 格高邻列借雨且水面以上 `y=63` 空气无碰撞体，导致所有 1 格深浅水底被赋予 `1.0` 雨露暴露并生成雨滩与涟漪。
  - **修复**：`RtSectionSnapshots.rainExposureCorners()` 在 `pos.above()` 含流体时直接将 `submerged = true` 传入 `RtRainExposure.groundCorners()` 归零暴露（水面自身 `pos.above()` 为空气，仍保留雨滴涟漪）；`rainSideSamples()` 同步校验外侧非流体，`RtTerrainMesher` 对含水方块（waterlogged）浸没面亦关闭雨露暴露。

## 2026-12-20 路线 A（v3）：独立呈现硬件队列解耦 GPFIFO + 显存低谷优先创建 `DLSS-RR`（实机验收通过）

- **`fg-semaphore-pacer`（v2）开启节拍平顺时真实帧率反而腰斩（`45.9 → 22.3 FPS`、`2169×1110` 下 `71 → 35.8 FPS`）（已修复并实机验收通过）**：
  - 实录 `latest.log`（`16:11–16:16`）证实：`RtPresentPacer` 定时精度达 `±0.01 ms`（`targetSpacingMs = 21.05` / `actualHoldMs = 21.06`），无卡顿超时，但 `realFps` 精确满足 `T = T_gpu / (1 - 0.47)`（`earlyRel = 0`）。根因是 RenderPearl 的 `presentQueue` 与 `graphicsQueue` 共用 **Family 0 index 0 同一条 NVIDIA 硬件 GPFIFO 通道**，`vkQueuePresentKHR(real_N)` 在通道内等待 `pacedRealSem` 时把紧随其后的下一帧 `graphicsQueue` 渲染提交一并卡住 `hold` 毫秒。
  - 修复：`RtDeviceBringup.reservePresentQueue()` 在 Graphics 队列族预留独立硬件队列（RTX 4060 为 Family 0 `index=1`，该族共 16 条队列），`RtPresentPacer.resolvePresentQueue()` 将全部 `vkQueuePresentKHR` 统一切至该独立通道（彻底与 `graphicsQueue` `index=0` 解耦，且保留严格 FIFO 呈现顺序），交换链扩容至 `5` 图（受 `maxImageCount` 夹紧），同时在节拍平顺激活时于 `RtReflex.sleep()` 自动让出 CPU 睡眠（`MAX_SUBMITS_IN_FLIGHT = 2` 仍限制队列深度并允许 100% 硬件重叠）。
  - 实机复测（`17:23–17:26`，`2560×1411` 同机位开关对照）：`pacing=true` 下 `realFps = 41.5–42.9`、`totalPresentFps = 83.0–85.7`、`targetSpacingMs = 10.85–11.55 ms`、`actualHoldMs = 10.86–11.56 ms`（误差 `≤ 0.01 ms`）、`avgAcquireMs = 0.0 ms`、`avgRealPresentMs = 0.0–0.1 ms`、`earlyRel = 0`、`bpSkips = 0`；与 `pacing=false`（`41.6–42.9` / `83.2–85.7`）帧率完全一致（0 额外开销），用户确认画面丝滑流畅。
- **长时间游玩后缩窗放大再次触发 `7 FPS` 暴跌（已优化分配顺序并实机通过首轮复测）**：
  - 实录 `16:16:06` 显示：`ensureOutput()` 释放旧资源后 `heap[0]` 位于 `6756.86 / 6795.16 MiB`；随后先分配 `+289 MiB` 全屏 RT 目标（`priority = 1.0`）把占用推至 `7046.02 MiB`（超 OS 预算 `251 MiB`），最后才创建 `DLSS-RR`（驱动默认 `priority = 0.5`），导致 WDDM 将刚创建的 `DLSS-RR` 直接落入系统内存（`primary` 保持 `2.77 ms` 正常，而 `rr` 暴涨至 `62.36 ms`）。
  - 修复：`RtComposite.ensureOutput()` 改为在 `[old released]` 显存低谷（分配 `+289 MiB` 全屏 RT 目标之前）立即通过 `ctx.submitSync` 预创建 `DLSS-RR`，让 `DLSS-RR` 先落入本地显存，再由 `priority = 1.0` 全屏目标驱动 WDDM 优先换出 `0.15` 冷材质页。
  - 实机复测（`17:24:23–17:25:37` 连续多次缩窗/放大回 `2560×1411`）：`DLSS-RR feature created` 均落在 `[old released]` 与 `[new allocated]` 之间，`stage=rr` 稳定 `6.5–6.9 ms`（`usage=5547.50 / budget=6804.04 MiB`），未再复现帧率暴降。
- **全屏频闪最终定性（确认属未认证 G-SYNC Compatible 面板物理硬件问题，软件节拍无法绕开）**：
  - 即使本轮 `RtPresentPacer` 在 `80–87 Hz`（远高于 `48 Hz` LFC 阈值）持续输出 `±0.01 ms` 极稳间隔且零卡顿，开启 G-SYNC 下的 `HKC G24H2`（NVIDIA App 明确提示“所选显示器未被验证为 G-SYNC Compatible”）仍会复现全屏频闪与微弱 E 键背包残影；结合此前“录屏完全正常 + 失焦立刻停闪 + 关 FG 也闪 + 关 G-SYNC 或 FreeSync 任一即 100% 消除”，彻底确认属于该面板在窗口化/非认证 VRR 下的 Fast-IPS 极性反转失衡与暂时性液晶电荷残留。由于本轮节拍平顺已让固定 180 Hz + 垂直同步达到近 50/50 丝滑输出，推荐在 NVIDIA 控制面板中仅对 `javaw.exe` 设为「固定刷新」（或将 G-SYNC 改为“仅全屏模式”）即可同时获得零频闪与丝滑 2× FG。

## 2026-12-20 路线 A（v2）：独立队列 Timeline 信号量节拍平顺（`RtPresentPacer`，彻底绕开 `VK_EXT_present_timing` + NVIDIA G-SYNC/VRR 卡顿）

- **初版 `fg-present-pacing`（`VK_EXT_present_timing`）在开启 NVIDIA G-SYNC/VRR 或缩窗再放大后严重一卡一卡（已定位并替换实现）**：
  - 实录 `latest.log`（`14:04–14:20`）证实：GPU 渲染耗时全程稳定（`primary=3.1 ms`、`rr=6.1 ms`，真实帧率本应 `45–47 FPS`），显存未降级（`4768 / 7188 MiB`）；关闭 VRR 时或窗口小于全屏（未进入 Independent Flip）时 `VK_EXT_present_timing` 连续 76 秒稳跑 `44–47 FPS`；但只要交换链在 G-SYNC/VRR 开启状态下创建或缩窗放大重建进入 Hardware Composed Independent Flip（`>= 2417×1310`），NVIDIA 驱动既通过 `vkGetSwapchainTimingPropertiesEXT` 误报 `vrr=false`，又让 `VkPresentTimingsInfoEXT` 触发 `vkLatencySleepNV` 持续 `50–169 ms` 阻塞甚至 `200 ms` `VK_TIMEOUT`（`returned 2`）以及 `vkQueuePresentKHR` 偶发 `140–204 ms` 卡死，真实帧率直接腰斩至 `18–22 FPS`；同时确认关闭 VRR 后若游戏内未开垂直同步（`IMMEDIATE` 模式），生成帧会被真实帧 0.1 ms 内覆盖丢弃导致无流畅度提升。
  - 修复：彻底移除 `VK_EXT_present_timing` 扩展与 `VkPresentTimingsInfoEXT`，改为 **独立空闲硬件队列 + Vulkan 1.2 双 Timeline 信号量精确平顺（`RtPresentPacer`）**：
    - `RtDeviceBringup.reservePacerQueue()` 在设备创建时预留独立空闲 Transfer/Compute 队列，与图形/呈现队列和异步 BLAS 计算队列完全隔离；
    - 渲染线程在 `blitFromTexture` 尾部为 `graphicsQueue` 追加 `gpuReadyTimeline` 单调信号，`present()` 时立刻呈现 `gen[0]`（零额外延迟），并用 0 命令缓冲的 `vkQueueSubmit2KHR` 在 `pacerQueue` 消费原 `presentSemaphores[imgIdx]`、等待 `hostReleaseTimeline` 并触发专用 `pacedRealSemaphores[imgIdx]` 交给普通 `vkQueuePresentKHR`；
    - 后台高优先级守护线程 `Caustica-FG-Pacer` 等待 `gpuReadyTimeline` 获取物理 GPU 完成时刻 `tGpu`（消除 CPU 提交抖动），喂给 `RtFrameCadence` 后等待 `spacingNs`（若下一帧提前在 GPU 完成或发生 resize/关闭开关则通过 `vkWaitSemaphores(nextGroupSeq)` 立刻提前放行），亚 50 µs 精度释放 `hostReleaseTimeline`；
    - `VulkanGpuSurfaceMixin.destroySwapchain`（HEAD/TAIL）、`close` 以及 `RtContext.waitIdle` / `RtDlssFg` / `RtDlssRr` 在任何 `vkDeviceWaitIdle` 前同步调用 `releaseAllPending()` / `releaseAndWaitPacerQueue()` 并重建交换链二进制信号量，杜绝缩窗放大或 `OUT_OF_DATE` 死锁与信号量残留。
    - 保留视频设置「光线追踪 → 渲染与性能 → 帧生成节拍平顺」实时开关（默认开），并在 `[FG present-rate]` 新增 `avgRealPresentMs`、`actualHoldMs`、`earlyRel` 遥测。

## 2026-12-20 路线 A（初版已取代）：`VK_EXT_present_timing` 呈现节拍平顺

- **关 G-SYNC 固定 180 Hz 2× FG 画面不够丝滑，以及开 G-SYNC 下 2× FG 连发撞击 48 Hz LFC 悬崖（已落地实机候选待复测）**：
  - 根因：2× FG 每帧将生成帧与真实帧紧挨着连续提交到 FIFO 交换链，固定 180 Hz 下呈现节奏退化为 `1:3`（`5.56 ms / 16.67 ms`），G-SYNC 下则以 `180 Hz ↔ 33–55 Hz` 剧烈往返并频繁撞击 `HKC G24H2` 48 Hz LFC 阈值。
  - 修复：在已落地的 4 图交换链与 WDDM 显存优先级修复基础上，重新接入 `VK_EXT_present_timing` 相对呈现时间调度（`VulkanInstanceMixin` 启用 `VK_KHR_get_surface_capabilities2`、`RtDeviceBringup` 启用 `VK_EXT_present_timing` + `VK_KHR_present_id2` + `VK_KHR_calibrated_timestamps`、`RtPresentTiming` 自动识别 FRR/VRR 并在 FRR 下附加 `NEAREST_REFRESH_CYCLE` 而在 VRR 下直出连续相对间隔）。
  - 针对 2026-11-21 `56dd6` 顿挫回退根因重构 `RtFrameCadence`：5 帧滑动中位数过滤单帧卡顿 + 最近 2 帧上界加速响应升帧 + 非对称 EMA（升帧 `0.55` / 降帧 `0.30`）+ `94%` 保守裕度（2× FG 为 `0.47×T`）+ 满刷 `refreshDuration` 自动直通 + `25 ms` 延迟上限 + `vkAcquireNextImageKHR` 阻塞闭环退让（`>= 3 ms` 剔除等待时间并压低 EMA，`>= 8 ms` 单组跳过排空队列），并严格门控 `swapchainImageCount >= 4`。
  - 新增实时开关 `frame-generation.frame-pacing`（视频设置「光线追踪 → 渲染与性能 → 帧生成节拍平顺」，默认开），便于不重启直接对照开/关手感，同时在 `[FG present-rate]` 输出 `pacing / pacedGroups / targetSpacingMs / bpSkips / refreshHz / vrr`。

## 2026-12-20 全屏频闪（G-SYNC/VRR 硬件根因）与放大窗口 4 FPS 显存降级修复

- **放大窗口 4 FPS 显存降级与远古全屏频闪实机复测确认**：2026-12-20 用户实测 `vram-priority-resize-fix` 多次缩窗/放大未再复现 4 FPS 掉帧（实录 `2560×1411` 下 VMA 空洞由 `411–472 MiB` 降至 `63 MiB`，OS 预算余量 `~1.29 GiB`，`primary=3.1–3.3 ms`、`rr=6.1–6.3 ms`）；同时确认在 NVIDIA 控制面板或显示器 OSD 关闭 G-SYNC/FreeSync 任一开关后全屏频闪立即彻底消失。

- **远古全屏偶发频闪 + 微弱 E 键背包轮廓（已定位为显示器 VRR/LFC 极性反转，非渲染帧错误）**：
  - 实机验证：点击游戏外窗口（无需遮挡游戏）立即停止频闪；录屏画面完全正常无频闪、无背包轮廓；关闭 FG 及正常帧率均可触发。
  - 硬件核查：当前唯一活跃显示器 `HKC G24H2`（`2560×1440 @ 180 Hz` Fast-IPS）EDID 广播 VRR 范围 `48–180 Hz`（`maxFrameInterval = 20833 µs`），且直接查询 `nvapi64.dll` `NvAPI_DISP_GetAdaptiveSyncData(0x80061083)` 证实 **`bDisableAdaptiveSync = 0`（G-SYNC Compatible / Adaptive-Sync 实际处于开启状态）且 `bDisableFrameSplitting = 0`（LFC 低帧率倍频已开启）**。
  - 复现日志显示游戏帧率落在 `16–42 FPS`（FG 关）与 `33–60 FPS`（FG 开），长期在 `48 Hz` 下限附近反复触发 LFC 倍频跳变，在 Fast-IPS 面板上引发正负驱动极性直流偏置与暂时性液晶残影（对中灰 `#C6C6C6` 的 E 键背包 UI 最敏感）；失焦或缩窗退出窗口化 G-SYNC/Independent Flip 后锁回恒定 180 Hz 立即停闪。
  - 解决：在 NVIDIA 控制面板关闭 G-SYNC / G-SYNC 兼容或在 `HKC G24H2` OSD 中关闭 FreeSync / Adaptive-Sync（并确认 DIC 插黑帧为关）。
- **放大窗口导致帧率暴跌至 ~4 FPS（WDDM 显存降级，已落地代码修复待实机复测）**：
  - 实录日志显示在 8 GiB RTX 4060 Laptop 上从 `1314×762` 放大回 `2560×1411` 后，`RT.primary`（`3.5 → 34.5 ms`）、`RT.direct`（`1.8 → 17.2 ms`）与 `DLSS-RR`（`6.2 → 136.5 ms`）骤增 10×–22×，`realFps` 跌至 `4.1 FPS`。根因是旧 `RtContext` 未启用 `VK_EXT_memory_budget` / `VK_EXT_memory_priority` / `VK_EXT_pageable_device_local_memory`，VMA 默认 256 MiB 块滞留 `411–472 MiB` 碎片空洞、`ensureOutput()` 未在 `waitIdle()` 后立即冲刷 `RtGpuExecutor` 退役队列，且 `1,280 MiB`（20 页 `2048×2048`）冷材质页与热 RT 目标/NGX 共享默认 `0.5` 优先级，导致放大重建时 WDDM 将新分配的 RT Guide / `primaryHitBuffer` / DLSS-RR 降级到系统内存。
  - 修复：`RtDeviceBringup` 启用 `VK_EXT_memory_budget`、`VK_EXT_memory_priority` 与 `VK_EXT_pageable_device_local_memory`；`RtContext` 开启对应 VMA 标志并将大堆块缩小至 `64 MiB`、存储图像升级为 `AUTO_PREFER_DEVICE`；全部 resize 易变 RT 目标/`primaryHitBuffer`/`continuationQueue`/FG 图像改用独立分配（`DEDICATED`）+ `priority = 1.0`（释放即 100% 归还 WDDM），SHaRC 缓存标为 `priority = 0.85`，`RtMaterialPageTexture` 逐页独立分配并标为 `priority = 0.15`（低于 NGX 默认 `0.5`，优先换出未用冷材质页而非 DLSS-RR）；`ensureOutput()` 立即调用 `flushDestroysAfterDeviceIdle()`；`RtLodScene` 接入实时 `VK_EXT_memory_budget` 90% 压力门限。
- **同步与 FG 审计顺带修复**：
  - 修复 `RtReflex.suspendUncappedPacing()` 向 `vkSetLatencySleepModeNV` 传入 `null` 触发的 `NullPointerException`（改传 `lowLatencyMode=false` 结构体）；
  - `RtComposite.fgInterpolate()` 补齐 `RtUiOverlay.wasClearedThisFrame()` 守卫（防止空 GUI/F1 帧把过期 UI/菜单喂给 DLSS-FG `pUI`）、`evaluate()` 前显式全内存屏障、界面/失焦切换 `fgReset = true` 及 `fgHudless`/`fgInterp`/`RtWorldOverlay` resize `waitIdle()` 保护；
  - `VulkanGpuSurfaceMixin` 在启用 FG 时将交换链 `minImageCount` 提升至 `4`（受 `maxImageCount` 夹紧），并补齐 `RtFramePresenter` `OUT_OF_DATE` 处理。

## P3.8 FG 镜面 / 玻璃 / 水下倒影运动补偿

- 2026-12-20 **2× FG 下近距镜面、玻璃反射与水下倒映水底横移补帧滞后/不连续**：
  - **镜子**：`fg_mirror_motion.slang` 原按 `|reflectedMotion - physicalMotion| > 64` 截断并检查 `pixel ± offset` 同平面，贴近镜面（0.5~2 格）时物理镜面速度飙升至 100~350 px，直接导致整面镜子或大面积边缘回退物理运动；同时 `world.rgen.slang` 漏掉了镜中发光体（`PSR_APPLIED_EMISSIVE`）、多级镜面（`PSR_APPLIED_CHAIN`）、镜中玻璃及水体/混合终端。现改为约束 `reflectedMotion` 本身、仅保留紧凑 2 px 窄条边界保护，并对全部镜面终端（含非 PSR 终端直接按 `psrChain` 展开）及高光洁金属镜写入配对虚像深度与运动。
  - **水下倒映水底（TIR）**：Pass A `guides.slang` 在水下全反射（`F >= 1`）时按平水面几何法线 `(0, -1, 0)` 展开水底命中点计算不受高频水波抖动干扰的宏观虚像深度与运动，直接写入 `gFirstInterfaceDepth` 与 `gFgMotion`。
  - **玻璃反射 / 透射与水上表面**：Pass A 将平面展开的反射虚像深度/运动复用写入空闲的 `primaryHits[pixelIndex].meta`（保持 `surf1.z = 0`，0 额外显存），Pass B 根据反射分支与透射分支的实际渲染亮度及 Fresnel 权重，自动将视觉主导层（反射虚像或透射背景）的配对深度与运动提交给 DLSS-FG。

## P3.8 水面与水下细节修复

- 2026-12-20 **水下光束二轮优化（消除 43 m 尾段、4×4 Bayer 周期点阵与方形滤波印记）**：实机复测确认岸边黑缝与水下 Snell 窗已修复，但远景水下光束（6–40 m）仍可见 4.0 渲染像素周期点阵与层次感。根因是默认 Balanced 仅 2 样本按 `ext.y ≈ 0.15` 指数分段时，第一段仅占 `0–4.6 m`，第二段用单个二值样本硬扛 `4.6–48 m`（43.4 m），叠加 4×4 周期 Bayer 与边界权重未归零的 5×5 方形核形成网格印记。现升级为 `6/12/24` 采样 + `0.45*u + 0.55*u^2` 温和二次拉伸（48 m 下 Balanced 段长 `2.0–6.0 m`）+ Jimenez 跨帧坐标偏移非周期 IGN 蓝噪声 + `alpha = 0.0625..0.24` 3D 重投影时域累积 + `water_glint.comp` 连续双线性参考深度与 `r < 2.8` 对称圆形 `C¹` 归零核。
- 2026-12-19 **岸边水面交界水平黑缝**：`world_primary.rgen.slang` 的 `waterMeshOffset` 在波谷（`delta > 0`）沿视线将交点推入岸边实心方块内部，且 `reflectedOrigin` 仅垂直退回平水面而水平 `xz` 仍停留在方块内（波峰 `delta < 0` 时 `transmittedOrigin` 垂直回落同理），导致反射与折射起点进入实心方块内发黑。现用纯硬件 `RayQuery<RAY_FLAG_CULL_NON_OPAQUE>` 沿视线及水平近岸方向夹紧 `delta` 并等比缩放 `verticalMotion`，防止进入任何岸边实心块、台阶或船体。
- 2026-12-19 **水下阴影与体积光束分层/锯齿**：`water_volume.slang` 原按等距分段且仅每段跃变 `viewTransmission`，默认两段在 48 m 下段长 24 m；配合固定 4×4 静态序列、`waterHighlights.a` 写入未截断的 `-cameraDistance` 以及 `water_glint.comp` 忽略 `fract(uv)` 的整数 4×4 盒滤波，将水下斜影切成 16–32 层离散深度片。现改为全段指数光学深度等权分层 + 逐段精确连续 Beer-Lambert 解析积分 + 4×4 Bayer 黄金分割跨帧旋转 + 3D 光学重心重投影时域累积（绑定 19 历史缓存）+ `water_glint.comp` 双线性中心 5×5 高斯跨双边滤波，同时保持每像素 1/2/4 阴影射线预算不变。
- 2026-12-19 **水下 Snell 窗固定圆弧与漂浮暗斑**：水下出射（`!entering`）时，折射/TIR 沿用旧版低频 `waterRefractionNormal`（RMS ~0.35°），而 Fresnel 使用频谱波法线 `n`（RMS ~3.8°），法线脱节导致窗缘呈僵硬固定圆弧且窗内产生错位暗斑。现于 Pass A、Pass B 与 `guides.slang` 统一水下出射的折射、TIR 与 Fresnel 频谱波法线，并通过 `waterClampExitDirection` 保证大坡度波峰出射方向留在空气侧；空气入水（`entering`）仍保留原有低通折射清晰度。

## P3.8 分支整合

- 天空查找表和第一界面深度原本都使用绑定 13。深度仍用 13，天空移至 18。合并的 WorldPush 同时携带光照缓存、手持光、空气雾、水下和天体设置，序列化大小 1040 字节。
- 原性能分支在启用 PSR 时整帧跳过直接光计算与棋盘格 GI。当前版保留镜面原始命中及 FG 平面标记，其余符合条件的像素可走 B1。前景水面和分裂介质继续交由原路径处理。
- 固定室内回放中亮度波动均值下降，但个别像素的最大变化仍可超过旧版。多级透明光路、镜面边缘残影和偶发全屏闪烁继续跟踪。[数据](performance/stage4rb-sync.md)

- 2026-12-19 Git 可将波场文件识别为文本，有自动换行转换风险。已显式指定二进制属性，开启 `core.autocrlf=true` 检出并逐字节验证。原文件未发现损坏。

## P3.7 水面和着色

- 2026-12-19 旧版 2560×1411 下地物出现强烈黄绿色，切换 RR 预设 5、0 都出现，普通追踪对照正常。新版默认 SER 回放正常，底层指令级原因未确认。复发时可用 `-Dcaustica.rt.disableSer=true` 复核。
- 原有波纹重复排列且水面交点始终平坦。替换为五层傅里叶波场和主射线局部三角形求交。离开原水域轮廓的波峰仍受原加速结构限制。
- 平水水下全反射原本使用第一界面的普通引导，改用反射终点虚像。旧版测试未稳定复现截图中的严重模糊，保留动态验收。
- 水雾重复显示树冠硬边，源于每个区间固定取相同光学深度。分散采样并单独过滤散射后，在树叶测试中边缘明显减轻。[对照截图](weather/water-spectrum.md)

## 水波层次

- 2026-12-17 水面起伏单一，等强度的直线波交叉时出现规则菱形。改用不同尺度的弯曲波峰，让风区和长浪共同调节短纹。修正远处平静区短波变弱后高光过度集中的问题。极远处仍会将无法分辨的细纹合并为较平滑的反光。

## 水面碎光

- 2026-12-17 旧版使用独立漂移的雾噪声。改为用实际反射法线叠加短波，横向弯曲各组波峰以减少规则点阵。
- 高波幅下亮点形成持续暗斑。单关 FG 仍能复现，原生渲染未复现。改为独立缓存直接高光，在重建后校正抖动并合入 HDR。四组 170% 波幅回放均保留了亮点。[测试条件](weather/water-glints-2026-12-16.md)

## P3.4 西侧日落

- 2026-12-16 仅压低全图曝光仍会让朝西的白墙和部分树叶过亮。将低太阳角下的表面直射衰减同时用于常规材质、简化着色和叶片透光。另用背向太阳的机位统计大于 220 的高亮像素。

- 2026-12-15 高度接近地平线时，天空先压暗，自动曝光又抬升全图，导致落日地景超过正午亮度。固定曝光与禁用光束分别复测后，对西侧低太阳平滑调整自动测光目标与增益上限，夜间释放。无天光的封闭空间、水下和手动曝光不加此补偿。
- 低角度太阳的表面去色传入光束，光柱显白。对直射散射单独做光谱衰减，并限制高空大面积暖染。单一宽余晖改为远处薄弧和独立角向光晕。[对照与取样](weather/sundown-2026-12-15.md)
- 水面碎光与水波脱节，下一阶段先对照 Ray、iTRP 的水面法线、光源角度与遮挡响应，再处理。此版保留水面算法。

## P3.3 天空、雾和水面

- 2026-12-13 远处流动雾团投射到未加载区域。此前只按 512 格空气积分上限处理，未按可见区裁剪。改用相机相对水平距离淡出，在向下的未命中射线上抑制漂浮雾团。平滑空气薄霾仍可延伸到地平线。
- 2026-12-13 12800 刻场景发红，随后过暗再变亮。落日光晕曾参与漫反射间接照明，暮色权重在线性空间大幅压低环境亮度。限制直接可见余晖，降低西侧低角度太阳光染色，以曝光档位渐变，并让夜间底光独立。
- 2026-12-13 迎光雾中饱和色方块边界出现异色。候选按视线雾透射率调整不透明漫反射重建引导，不修改实际材质。用户红圈原机位仍需验证。
- 2026-12-13 开启水雾后，水下平视时全反射区域有动态亮点。仅固定体积采样不能消除近岸闪点。为水下全反射提供随水中光程渐入的散射引导，保持折射判定、反射运动和物理材质不变。

## 其他待查问题

- 2026-12-13 透明光路运动模糊与滞后。染色玻璃的反射及其后的透射内容、水面倒影、水下全反射、多层玻璃与镜面组合均可能发生。单镜面 FG 补偿未覆盖这些复合光路。后续用同一相机轨迹拆分 RR 真实帧、FG 插帧，逐像素对照首界面与虚像端点的深度、运动、遮挡、历史有效性和反射/透射能量占比。检查两层运动共用单一引导时的冲突，尚未证实统一根因。
- 2026-12-13 偶发全屏闪烁，强度不固定，退回主页面或重启游戏后恢复。单独跟踪，不与星光闪烁或水面局部噪点合并。复现时先保存当帧前后的曝光、RR 重置、交换链重建、FG 呈现日志，再对照关闭 FG、锁定曝光和重建历史。
- 2026-12-13 偶发全屏闪烁，强度不固定，退回主页面或重启游戏后恢复。**2026-12-20 已定位根因**：录屏干净、点游戏外失焦即停，且 `nvapi64.dll` 实测外接 `HKC G24H2`（`48–180 Hz`）开启了 G-SYNC Compatible / LFC，属于低帧率跨 48 Hz LFC 阈值导致的 Fast-IPS 极性反转频闪与暂时残影（见文首记录）。

## P3.2 空气与水下散射

- 2026-12-13 过宽的暮色和粉紫色来自大范围暖光及天空调色。改为以太阳方位限定橙红亮区，降低背景饱和度，新增独立的落日范围。正午只保留天光与近中性直射光。
- 2026-12-13 旧版在无云 FG 路径复现水底黄绿。旧水雾会在每次反弹中追踪阴影，水底直射光也缺少入水路径吸收。改为缓存材质并写完引导后只追踪相机水段，后续反弹用近似散射。空中光束也先计算采样权重，再追踪阴影。特定变体的偏色与着色器代码布局有关，未证实具体编译器或驱动原因。
- 2026-12-13 隔离回放有过进入世界前的原生异常退出（0xC0000005），重试可运行，原因未定。两个面向 0.4.x 的 PowerShell 静态检查与当前源码不兼容。参见[验证边界](weather/twilight-water-2026-12-13.md)。

## P3.1 帧生成与光学 Guide 兼容待验收

- 2026-12-12 用户反馈高速镜面 FG 已稳定很多，屏幕边缘仍能看到局部重叠。根因未定，保留 15×7 高速往返及边缘画块对照，后续继续检查。

- 2026-12-12 镜面视差超过 24 个内部像素或检查点离开屏幕时，FG 会切回镜面本体运动，起步前还会丢失虚像深度。放宽上限、检查可见边缘并保留静止虚像深度后，6 倍速画块 P95 均值从 22.86 降到 7.83。第 32 帧红花区域误差从 70.08 降到 5.43。满屏镜面两轮显示帧率中位数分别下降 6.0、1.3 FPS，性能代价待进一步定位。[分组对照](research/FG_MIRROR_HANDOFF_20261212.md)

- 2026-12-12 用户反馈镜面重影在快速移动时更明显，位置不固定。旧回放速度偏低，固定叶缘指标无法代表全屏动态观感。新增逐帧全屏分块定位，分别报告起步、匀速、反向、急停和停驻。渲染根因仍待验证。[记录](research/FG_MIRROR_HANDOFF_20261212.md)

- 2026-12-12 镜中树叶横移反向时，天空沿用镜面运动，叶片使用虚像运动但深度仍在镜面上。生成帧出现重复轮廓，旧的唯一匹配统计漏掉了这些区域。按同一像素同步更新 FG 深度与运动，并排除细窄反射面。原街景副本 14 帧叶缘平均误差由 6.24 降到 3.93，实机动态验收待确认。[对照](research/FG_MIRROR_HANDOFF_20261212.md)

- 2026-12-12 用户在原街景确认候选包仍有横移重影。自动回放中可匹配近叶的位置误差下降，未匹配区域需要跟踪。下轮沿原轨迹复现，镜前保持无遮挡。[交接](research/FG_MIRROR_HANDOFF_20261212.md)

- 2026-12-12 用户指出预试场景的镜前染色玻璃使结果混入复合光路。单镜面重采确认近处叶纹在横移生成帧中存在约 3 像素的局部错位尾部，转向较稳定。注入虚像运动的隔离诊断减轻该错位。生产版还需限制到可信镜面区域并实机验收。[单镜面回放](research/PSR_EXPERIMENTS.md#p31-单镜面与局部错位2026-12-12)

- 2026-12-12 用户确认 e-15 恢复设置后染色玻璃折射滞后消失。镜中近处树叶在移动时仍有纹理重叠。用户的 FG 开关对照仅在开启时复现。全屏尺寸修正和折射开关调整均已到位，镜面画质继续待验收。[街景实测记录](research/PSR_EXPERIMENTS.md#p31-街景实测回归2026-12-12)

- 2026-12-12 用户在原街景确认折射拖影复现，开启 FG 后移动视角时镜面图像局部不连贯。截图前后 FG 持续成功，RR 遮罩已提交。配置启用了优先级更高的边缘物理回退，e-15 的保留当前 Guide 分支因此挂起。还确认了全屏 NGX 宽度错传并修正。尺寸修复与镜面问题的关系待原场景移动对照。[街景实测记录](research/PSR_EXPERIMENTS.md#p31-街景实测回归2026-12-12)

- 2026-12-11 普通 26.3 实例可使用独立交付的 SDR 2× 实机候选，验证正常游玩时的玻璃和遮挡表现。HDR、3× 及以上帧生成和 DH 仍受原有兼容限制。

- 2026-12-11 P3.1b 发现采集标记与实际渲染位姿相差一帧，已重采参考并逐帧核对。校正后候选在简单场景无明显整体画质退化，法线贴图近遮挡位置误差略升且有未匹配区域。待大场景验收。[位姿和遮挡结果](research/PSR_EXPERIMENTS.md#p31b-生成帧中间位姿参考2026-12-11)

- 2026-12-11 隔离候选同时运行真 FG 与 RR 光学 Guide，平滑玻璃通过非零 e-15 遮罩提交检查。缩放后的首界面哈希在同版本对照中也有变化。待用中间位姿参考和遮挡镜头区分 RR 的重建变化与 FG 插值误差。[P3.1a 记录](research/PSR_EXPERIMENTS.md#p31a-帧生成与光学-guide-同时运行2026-12-11)

## P3.0 RR 提交顺序待验证

- 2026-12-11 P3.0b 收档跨进程逐位调查。首界面写入开启时的 RR 输出与同版本重复对照匹配。原图、续段、RR 输入和提交参数一致。已有 FG 通过真实呈现与资源重建回放，光学 Guide 与 FG 同时启用的画质进入 P3.1。[验收记录](research/PSR_EXPERIMENTS.md#p30b-物理首界面-gpu-资源2026-12-11)

- 2026-12-11 重建特性对照未复现同一轮的跨版本差异。原版的平滑场景和拆分版的法线贴图场景在跨轮对照中出现输出变化。单独设备等待对本轮同版本输出无影响，重建 RR 特性会改变同输入输出。较早差异的触发条件仍待复现。[特性重建与跨轮结果](research/PSR_EXPERIMENTS.md#p30-rr-特性重建对照2026-12-11)

- 2026-12-11 隔离回放中，原版和拆分版各自的常规提交、额外屏障与前置读回输出逐位一致。两版确认提交相同重置位后，仍有 62 帧在连续输入一致时输出不同。差异覆盖 13 个实际重置帧，排查转向 RR 求值状态。[分段重置结果](research/PSR_EXPERIMENTS.md#p30-rr-屏障与提前读回对照2026-12-10)

- 2026-12-10 普通提交下，Guide 和原始辐射读回相同仍可观测原版与拆分版 RR 输出差异。固定帧间隔、逐帧重置均未消除差异。同包复测的 133 帧同输入样本输出逐位一致。将输入读回置于 NGX 调用前之后，拆分对照的 141 帧同输入样本输出逐位一致。待用独立屏障对照区分同步依赖与传输时序影响。[对照记录](research/PSR_EXPERIMENTS.md#p30-第一阶段提交拆分2026-12-10)

## 地形半透明面内收后边角外伸

- 2026-12-07 `RtTerrainMesher.TRANSLUCENT_INSET` 沿法线向内平移整个四边形。相邻面各自内收时，切向顶点保留原边界，导致面仍伸过相邻内收平面。双平板实机回放确认 36 个额外边角命中。构网修正规划独立验证玻璃、冰、台阶、楼梯和现有面剔除，双层 Guide 先按实际命中验证并回退。[逐三角形证据](research/PSR_EXPERIMENTS.md#p25a-合法近面与边角额外命中2026-12-07)

## 双层玻璃近遮挡与普通 Guide 投影

- 2026-12-07 P2.5b 以真实四界面和遮挡验证双平板虚拟 Guide。快横移收益成立，但转向及停驻近遮挡的细节误差上升，候选留档，普通 Guide 投影偏差仍在。[画质对照](research/PSR_EXPERIMENTS.md#p25b-双层平行玻璃-guide2026-12-07)

- 2026-12-07 区分了 210 条合法侧面出射与 36 条边角额外命中。边角命中来自相邻面各自向内平移后仍保留原面切向边界。17 条边角命中的介质状态表面上一致，需要核对有限面和前一面的位置。生产处理待 P2.5 后续验证。[逐三角验证](research/PSR_EXPERIMENTS.md#p25a-合法近面与边角额外命中2026-12-07)

- 2026-12-07 P2.5a 证实第一片出射后的空气段会跳过低于 Guide 求交下限的近侧遮挡。隔离版对齐该段下限后，11,752 个近遮挡全部恢复。同一组其余三段仍有短命中差异，需识别合法近面和回撞后再决定生产策略。双层有限终点也存在普通 Guide 投影偏差，约化距离仅完成离线对照。[实验记录](research/PSR_EXPERIMENTS.md#p25a-两块平行玻璃的实际-bvh-光路2026-12-07)

## 法线贴图玻璃同面透射终点失配

- 2026-12-06 P2.4 结项后，法线贴图折射的普通 MV 仍可能低估运动。入口面候选改善三条轨迹的移动细节，慢速停驻末帧误差增加，留作隔离记录。[往返与停驻对照](research/PSR_EXPERIMENTS.md#入口面-mv-与结项)

- 2026-12-06 P2.4f 修正真实面与贴图光学法线的半空间冲突。混合场景中 Pass A 的 37,969 个、Pass B 的 56,936 个错侧方向消失。46 个未触发方向修正的合法近命中全部保留。RR 对缓慢移动的贴图折射仍可能低估运动。[生产验收](research/PSR_EXPERIMENTS.md#p24f-法线贴图玻璃生产验收2026-12-06)

- 2026-12-06 P2.4e 在折射与反射几何已对齐的平板上，发现普通 Guide 仍低估同终点的横向运动。入口面运动使可闭合样本误差降低，但整片玻璃画质收益有限，留作隔离候选。[历史对照](research/PSR_EXPERIMENTS.md#p24e-同终点历史与入口面运动2026-12-06)

- 2026-12-06 P2.4d 分离错侧反射方向和错侧起点。方向纠正后仍余 17,421 个此前已经方向合法的错侧起点，改为仅复核这些起点可全部纠正，原合法近命中保留。横移 RR 误差仍需验证贴图历史对应。[反射对照](research/PSR_EXPERIMENTS.md#p24d-已选反射与起点对照2026-12-06)

- 2026-12-06 P2.4c 确认单改真实面偏移会让错侧射线留在错误介质中。折射半空间校验恢复物理一致，实际错侧透射由 16,484 降至 0，保留原合法近命中。已选反射仍需几何侧复核，候选留在隔离版。[对照](research/PSR_EXPERIMENTS.md#p24c-几何半空间与起点偏移对照2026-12-06)

- 2026-12-06 P2.4b 对齐 UV 和出口法线后，仍有 7,558 个 Pass B 在 0.001 格以内的玻璃命中被 Guide 第二段跳过，其中 7,548 个回到原出口面。隔离版对齐第二段 TMin 后全部复现相同命中。生产修复待验证正确的几何出射半空间与偏移。[定位](research/PSR_EXPERIMENTS.md#p24b-定位贴图玻璃出口差异2026-12-06)

- 2026-12-06 P2.4a 发现，透明平板有 7,639 个贴图样本在两路命中几乎相同的出口位置时，仍产生大于 `0.05` 格的有限终点偏差。以实测 Pass B 出口法线重算可显著缩小出射差。下一步从出口 UV、采样 LOD 与精度传递定位来源。逐帧清空 RR 历史在同源辐射下未改善基线画质。[实验记录](research/PSR_EXPERIMENTS.md#p24a-法线贴图玻璃基线2026-12-06)

## 非平行玻璃遮挡边缘的终点失配

- 2026-12-05 P2.3c 合入修复。先判定有限斜面，单开非平行时仅在合资格路径复核队列方向，拒绝不同面或不同透射模式的命中。混合场景的平行、TIR、玻璃后镜面、近面路径逐像素回归一致，原斜体 3／2 个错配已恢复。保持原 TMin、遮罩和辐射规则。[回归](research/PSR_EXPERIMENTS.md#p23c-混合场景回归与虚拟深度2026-12-05)

- 2026-12-05 P2.3b 实读将问题分成出口法线精度与首段方向编码两项。只对齐法线后，同时开 TIR 的病例恢复，单开非平行仍剩两例。继续对齐首段方向而沿用原 mask 和 TMin 后，原始病例均恢复。待混合玻璃与近面裁剪复验，生产版尚未接入。[精度对照](research/PSR_EXPERIMENTS.md#出射法线的实际读回)

- 2026-12-05 P2.3b 在候选内显式打包解包出口法线后，原两处等首段路径的错配仍出现，且同类错配增多。保留病例，下一轮记录实际选用法线、折射方向及边缘命中，避免以静态转换指令推断运行结果。

- 2026-12-05 P2.3a 同时开非平行和 TIR 时，154,339 条同为双透射有限终点的样本有 2 条 Guide 命中远棋盘、Pass B 命中近棋盘。两条首段方向均相同，以实读出口法线作双精度反算可重现遮挡边缘两侧的命中。待 P2.3b 核对法线精度传递，保存该病例作回归。[实测](research/PSR_EXPERIMENTS.md#p23a-非平行出口玻璃2026-12-05)

## 光学 Guide 已开启但未进入 RR

- 2026-12-05 P2.2 修正状态推断。Shader 遮罩位可以在诊断视图生成预览，普通帧也可能因 RR 不可用而未评估。菜单从实际 NGX 评估结果显示「遮罩已提交」，并区分调试、原生 Shim 不支持及依赖或兼容性挂起。提交状态是帧级状态，单像素仍走 Shader 光路检查。

- 2026-12-05 按钮原先只显示配置值。RR 关闭、帧生成、远景、景深、动态模糊和玻璃 Guide 前置条件都可能使它未提交。视频设置增加只读状态，结合配置、运行条件和最近一帧 RR 提交。单个像素仍由 Shader 自行验证光路。

## 隔离状态测试退出时停在 NGX

- 2026-12-05 两次隔离 UI 测试均通过菜单和 RR 状态断言，退出后渲染线程停在 `NgxLibrary.shutdown()` 的原生调用。第二次先从存档退出到标题页，仍停在同一调用。两个隔离进程均已结束。旧包未跑相同退出序列，归因待查。线程栈保存在 `build/guide-status-verify/run`。

- P2.2 隔离菜单复验通过后，旧的 NGX 退出停滞再次出现。已保留 `build/p2.2-verify/run/shutdown-threads.txt` 并结束该测试进程。

## P1 同步后的玻璃验证

- 2026-12-02 e-15 的移动折射改善已有原包实机验收。P1 集成包需在同一原场景复核局部历史遮罩与停驻亮边。静止接缝光晕作为独立问题。

- 首次 1485×818 隔离启动遇到 Vulkan 信号量超时。960×544 的同条件对照中，原 P1 与集成包均完成移动截图并正常退出。

## TIR Guide 回退时的移动拖影

- 2026-12-02 e-15 处理原因 28。当前折射终点有效且旧接口路径失效时，现有遮罩标记历史失效。保留当前虚拟几何，运动回退至第一玻璃入射面。移动对照的局部断层减轻，个别机位无改善。

## TIR 重复求解相同光学输入

- 2026-12-01 静态或纯转向时，TIR 的有效眼点与终点可完全相同。e-12 复用当前帧的折射位移和平面验证。回归覆盖静止、纯转向、微小相机和终点位移、天空及遮挡。

## TIR 历史首段漏掉近侧面

- 2026-11-30 历史可见性检查在入口偏移后用 0.001 格的原距离下限，近侧面可能在求交前回退。e-11 对候选近面复用当前玻璃射线的求交约定。回归覆盖命中、遮挡、入口回击和较远侧面。

## 已修复：Stage 4-R A 步 Pass B1 `[noinline]` 导致 `+1.0–1.2 ms` 回退与 4 处残余 Firefly 根因（2026-12-19）

- **现象**：用户实机抓帧 [stage4r.ngfx-gputrace](file:///E:/NVIDIA%20Nsight%20Graphics/documents/stage4r.ngfx-gputrace) 后验证 Pass B2 暴降 `-1.863 ms (-27.3%)`，但 `stage=direct`（Pass B1）同步回退 `+1.012 ms`（Boost `1.682 → 2.694 ms`）/ `+1.232 ms`（Nsight `2.098 → 3.330 ms`），且画面仍存在零星残余 Firefly。
- **根因定位（Nsight CT + 源码审计实锤）**：
  1. **Pass B1 回退根因**：Stage 4-R A 步全局给 `risInitialWithBudgetAndContext` 与 `visibilityInline` 加 `[noinline]`，波及原本已稳居 L1 I-Cache（停顿仅 `1.02%`）的 [world_direct.comp.slang](../shaders/world/world_direct.comp.slang)。[lighting_ris.slang](../shaders/world/lighting_ris.slang#L421) `return r;` 按值返回 56 B `Reservoir` 结构体单行即占 `PASS_B1` `7.76%` 样本（`68%` `Branch Resolving`），令 `PASS_B1` `Stalled on Branch Resolving` 暴增 **`5.0×`**（`0.48 → 2.42`）、SM 发射指令增加 **`+40.5%`**（`157.5M → 221.3M`）、Occupancy 降 `38.7% → 33.1%`。同时 Pass B2 内 `risInitialWithBudgetAndContext` 的 ABI 返回也占 `8.02%`，且 [sharc.slang](../shaders/world/sharc.slang#L309) `sharcRecordSunVis` 重复 BDA 读取 `SharcConfig` + `1/4` 原子写入成为 Pass B2 新 #1 热点（`3.08%`，`65%` `Long Scoreboard`）。
  2. **残余 Firefly 根因 1（`sharpMirrorRay` 门限过宽）**：[world_core.slang](../shaders/world/world_core.slang#L89) `RAY_CONE_GLOSSY_SPREAD_SCALE = 0.35` 下，原 `rayConeSpread < 0.04` 门限把所有 `rough < 0.114` 的普通光滑建筑方块（中位 `rough ≈ 0.075`）误判为纯镜面，绕过了 [world.rmiss.slang](../shaders/world/world.rmiss.slang#L221) 星星门控、[world.rgen.slang](../shaders/world/world.rgen.slang#L421) 天空钳位、[world.rgen.slang](../shaders/world/world.rgen.slang#L703-L710) 夜间 `4.5`/稀疏自发光 `1.5` 钳位及 [world.rgen.slang](../shaders/world/world.rgen.slang#L678) 实体微光源衰减（仍保留 `78%`）。
  3. **残余 Firefly 根因 2（Bounce 0 RIS 无钳位与 `evalAcceptedSample` 除 `ndl`）**：`risVisProb >= 1.0` 时 Bounce 0 RIS 完全无上限，跨 16 格区块边界（`1/d⁴` 权重与 `±2` 格抖动）或贴近小光源时 `W` 放大叠 `GGX_D` 产生极端单帧亮斑；且 [lighting_ris.slang](../shaders/world/lighting_ris.slang#L75-L82) 直接写 `normalize(wi + v)` 且先除 `4 * ndv * ndl` 再乘 `ndl` 存在极小 `ndl` `Inf/NaN` 风险。
  4. **残余 Firefly 根因 3（Bounce ≥ 1 太阳/月亮 NEE 漏钳位）**：[world.rgen.slang](../shaders/world/world.rgen.slang#L861) 仅在 `sunVisProb < 1.0` 时钳位 `solarContribution`，高光首弹命中光滑受光面（`S→S` 未正则化）可产生无上限尖峰。
  5. **残余 Firefly 根因 4（手持光源抖动方向直接驱动点光源 GGX）**：`±0.08 m` 软阴影抖动（1 m 处张角 `~9°`）直接输入 `1°–4°` 窄 GGX 波瓣导致随机高光闪烁尖峰。
- **修复（Stage 4-R B 步）**：
  1. [build.gradle](../build.gradle) 新增仅对 Raygen 生效的 `-DCAUSTICA_OUTLINE_RAYGEN=1`，[shadow_query.slang](../shaders/world/shadow_query.slang) / [cloud_volume.slang](../shaders/world/cloud_volume.slang) / [cloud_nubis.slang](../shaders/world/cloud_nubis.slang) / [sharc.slang](../shaders/world/sharc.slang) 按宏门控 `[noinline]`，Pass B1 恢复单函数全内联（`funcs=1, calls=0`）；取消 `risInitialWithBudgetAndContext` 的 `[noinline]`，改为把 [world.rgen.slang](../shaders/world/world.rgen.slang) 冷 `MATERIAL_PARTICLE` 整体外提为 `shadeParticleVertex`（`main` 反降 `-300` ops）。
  2. [sharc.slang](../shaders/world/sharc.slang) 新增 `sharcLoadConfig` + `*Cfg` / `sharcRecord*VisAddr` 重载，Pass B1/B2 每顶点只读 1 次 `SharcConfig` 并复用 `visAccumAddr`，已收敛体素（`conf >= 64 && visProb >= 1.0`）刷新率降至 `1/16`（保持冷/裁剪体素 `100%` 实时快攻）。
  3. 同步落地 4 项 Firefly 根治：收紧 `sharpMirrorRay` / 星星 / 实体衰减门限至 `0.008`（`smoothstep(0.004, 0.012)`）；[lighting_ris.slang](../shaders/world/lighting_ris.slang) 同步安全半程向量与 `ndl` 解析约去并给 Bounce 0 RIS 加 `2.0×` 护栏；[world.rgen.slang](../shaders/world/world.rgen.slang) 补齐 `bounce > 0` 太阳/月亮 NEE 钳位与渐进 `S→S` 正则化（保护纯镜面与 PSR 链）；手持光源分离软阴影抖动与未抖动球心方向 + Karis 球面粗糙度展宽（`saturate(rough + R / max(2d, 0.1))`），Bounce 0 护栏收敛至 `1.5×`。

## 已修复：Stage 4 1D 流压缩无提速且引入 1D 哈希抖动 Firefly + Bounce 0 手持光高光未限幅（2026-12-19）

- **现象**：用户实机测试 Stage 4（`caustica-0.5-mc26.3-stage4-compact-b2-20261219-121706.jar`）反馈游玩帧率无提升，且画面重新出现零星 Firefly（虽很少，但稳定性下降）。
- **根因（Nsight CT + 稳态日志 + 代码审计实证）**：
  1. **性能负收益根因**：[stage3v6.ngfx-gputrace](file:///E:/NVIDIA%20Nsight%20Graphics/documents/stage3v6.ngfx-gputrace) vs [stage4.ngfx-gputrace](file:///E:/NVIDIA%20Nsight%20Graphics/documents/stage4.ngfx-gputrace)（锁频 `1920/8163 MHz`）及稳态日志（`lights > 40,000`，`1485×835 → 2560×1440`）显示：Stage 4 虽然把 Pass B2 发射 Warp 压掉 **`-33.0%`**（`2,091 → 1,401`），但 **`Active Threads/Warp` 反而下降 `53.1% → 51.9%`**、**`Stalled on No Instructions` 恶化 `11.64% → 13.00%`（占全部驻留 `13.08` Warp 的 `47.7%`！）**、`Register Limited` `39.74% → 40.84%`，并给 Pass B1 新增 `GroupMemoryBarrier` 等待（`0.00 → 0.85` Warp，热点 `4.02%`）；日志稳态 `indirect` p50 从 `6.413` 退至 **`6.958 ms`**（总帧 p50 `20.036 → 20.636 ms`）。Pass B2 瓶颈是极度 **L1 I-Cache 饥饿**（`9` 个 `OpTraceRayKHR` + `1` 个 SER `HitObject` + `3` 份重复内联 `cloud_volume`），而非空线程发射开销。
  2. **零星 Firefly 根因 A（1D 派发破坏 Any-Hit/Miss 哈希）**：[world.rahit.slang](../shaders/world/world.rahit.slang#L78)、[world_shadow.rahit.slang](../shaders/world/world_shadow.rahit.slang#L59) 与 [world.rmiss.slang](../shaders/world/world.rmiss.slang#L162) 仍使用 `DispatchRaysIndex().xy`；1D 压缩后变为 `(compactIdx, 0)` 且每帧随活跃像素数漂移，导致随机透明实体/树叶与阴影采样哈希失关联闪烁。
  3. **零星 Firefly 根因 B（Bounce 0 手持光高光未限幅）**：[world_direct.comp.slang](../shaders/world/world_direct.comp.slang) 与 [world.rgen.slang](../shaders/world/world.rgen.slang) 在 `bounce == 0` 对 `shadeHandLight*` 未施加温和上限，贴近光滑/湿润方块时抖动球光源击中 GGX 尖峰偶发单像素亮点。
- **修复（Stage 4-R A 步）**：完整回退 Stage 4 1D 流压缩（保留无偏 `<= 1.0e-5` 零吞吐提前终止），恢复 2D 派发与稳定 2D Any-Hit/Miss 哈希；在 Pass B1 与 Pass B2 `bounce == 0` 增加手持光温和上限（`2.5 × directFireflyLimit` / `2.5 × indirectContribLimit`）；将全部阴影 `OpTraceRayKHR` 切至共享 `[noinline]` `visibilityInline`（`world_near_ser.rgen.spv` `OpTraceRayKHR 9 → 1`、`RQ = 1`），并外提冷/重复函数缓解 I-Cache 停顿。

## 已修复：Stage 3-v5 抑制实体微光源后手持发光方块失去动态照明（2026-12-19）

- **现象**：用户实机测试 Stage 3-v5（`caustica-0.5-mc26.3-stage3v5-firefly-opt-20261218-220935.jar`）确认 Firefly 明显改善，但主手手持海晶灯等光源方块不再照亮周围环境（相当于失去移动光源）。
- **根因**：此前 Caustica 并无独立的动态手持光源 NEE；过去“手持发光”完全是漫反射/粗糙次级射线随机击中第三人称 `MASK_SECONDARY` 模型手中 `~0.25m` 无 MIS 发光小方块产生的副产物（同时也是全屏严重 Firefly 的根源）。Stage 3-v5 通过 `PAYLOAD_ENTITY_EMITTER` 抑制该随机采集后，噪声消失但移动照明也一并消失。
- **修复（Stage 3-v6）**：保留 Stage 3-v5 `PAYLOAD_ENTITY_EMITTER` 防 Firefly 抑制及主视角/水镜锐利反射 100% 亮度不变，新增真正的**解析球光源 NEE 动态手持光源**：
  1. [RtHandLight.java](../src/main/java/dev/comfyfluffy/caustica/rt/entity/RtHandLight.java)（受 `lights.handheld-light` / `caustica.rt.handheldLight` 控制，默认开启）：同时读取主手与副手（兼容第一人称与第三人称 F5），基于 `RtMaterialRegistry.Snapshot` + `BlockStateModel` 按 `(BlockState, materialEpoch)` 缓存真实线性发光颜色/强度/作用距离（`6 + 16 × L/15` m，强度 `strength × 0.55 × (L/15)^1.5`），内置岩浆桶/烈焰棒/下界之星/末影水晶/萤石粉/发光浆果/荧光墨囊等非方块发光物品颜色表，并使用 `level.clip(...)` 防止光源穿入墙面/门板。
  2. [world_common.slang](../shaders/world/world_common.slang) 在 `WorldPush` 尾部追加 `handLightPos`（偏移 `944`）与 `handLightColor`（偏移 `960`），`WorldPushData.BYTE_SIZE` 由 `944` 扩至 `976`（零填充）。
  3. [trace.slang](../shaders/world/trace.slang)、[shadow_query.slang](../shaders/world/shadow_query.slang)、[RtAccel.java](../src/main/java/dev/comfyfluffy/caustica/rt/accel/RtAccel.java) 与 [RtEntities.java](../src/main/java/dev/comfyfluffy/caustica/rt/entity/RtEntities.java)：新增专用阴影可见性位 `0x40`（`CULL_HAND_SHADOW` / `SHADOW_CULL_HAND` / `MASK_HAND_SHADOW`），挂载于地形、非自身实体与方块实体，排除玩家自身第三人称躯体、第一人称视图模型、粒子、雨丝与 DH 远景 LOD——兼顾真实方块/玻璃/水体/生物阴影与零自遮挡、零穿墙漏光。
  4. [world_direct.comp.slang](../shaders/world/world_direct.comp.slang) 与 [world.rgen.slang](../shaders/world/world.rgen.slang)：在 Pass B1（Bounce 0）与 Pass B2（Bounce ≤ 1 及粒子双面漫反射）执行带软阴影球抖动（`r = 0.08m`）与平滑距离窗衰减（`win^2 / (d^2 + 0.06)`）的确定性解析 NEE（含漫反射、GGX 高光与薄层 SSS），且**不写入 `directDiffuseIrrad` / SHaRC**，确保奔跑时无发光拖影残余。

## 已修复：手持光源方块（海晶灯等）引发全屏严重 Firefly 及空手残余 Firefly（2026-12-18）

- **现象**：用户实机测试 Stage 3-v4（`caustica-0.5-mc26.3-stage3v4-rgb9e5fix-f32sharc-20261218-212252.jar`）确认彩虹色块与 `0.5m` 方格彻底消失，但反馈主手拿着海晶灯等发光方块时夜晚场景出现明显白点 Firefly，即便空手仍有少量残余 Firefly。
- **根因定位（7 处机制叠加）**：
  1. **主手光源导致严重 Firefly 的主因**：[RtEntities.java](../src/main/java/dev/comfyfluffy/caustica/rt/entity/RtEntities.java#L774-L775) 为实现水中倒影/投影将第一人称玩家的第三人称模型以 `MASK_SECONDARY (0x01)` 放入 TLAS。当主手持有海晶灯/萤石等带 LabPBR `_s` 自发光的方块时，该 `~0.25m` 实体立方体贴近相机且正对视野内全部墙面/地面的余弦半球峰值方向，但所有实体均不在 `RtLightCollector` RIS 光源表中（`PAYLOAD_EMITTER_IN_LIST == 0`），致使每 `1/500–1/5000` 条漫反射与粗糙高光次级射线直接采集无 MIS 的 `5.0–20.0` 线性尖峰（夜间 `+3.5 EV` 放大 `11.3×`）并污染 SHaRC。
  2. **漫反射穿透玻璃/水体二次计数焦散 Firefly**：[world.rgen.slang](../shaders/world/world.rgen.slang#L471) 在 `MATERIAL_WATER || MATERIAL_DIELECTRIC` 分支无条件置位 `LOOP_SHOW_CELESTIAL`，但阴影射线（[shadow_query.slang](../shaders/world/shadow_query.slang) / [world_shadow.rahit.slang](../shaders/world/world_shadow.rahit.slang)）已穿透玻璃与水体完成了 Sun/Moon NEE 与 RIS NEE，导致漫反射光线穿过窗户击中室内灯具或天窗太阳圆盘时二次计数且失去 MIS。
  3. **Visibility-RR 门限过宽致室外夜间关闭 MIS 且无钳位 `8×` 尖峰**：[sharc.slang](../shaders/world/sharc.slang#L296-L301) 原 `< 0.08`（`8%`）门限在室外有大量被墙遮挡的室内灯时频繁触发 `risVisProb < 1.0`，同时令 `emitterMisActive = false` 关闭 Veach MIS 并放大幸存 RIS 样本达 `8×`（Pass B1 无钳位）。
  4. **掠射角固定 `F0` 波瓣概率放大 `1/ps` 达 `6–10×`**：[math.slang](../shaders/world/math.slang#L62-L66) `bsdfLobeProbability` 仅用 `F0 = 0.04` 而非视角相关 `fresnelSchlick(NoV, F0)`，在掠射角路面/墙面上令 `F / ps` 飙升至 `6–10×`。
  5. **缺少漫反射→光滑路径正则化**：次级漫反射击中低粗糙度表面产生经典 `D→S→L` 焦散 Firefly，且次级天空 Miss 未对粗糙/漫反射分支钳位。
  6. **夜晚星空未门控**：[world.rmiss.slang](../shaders/world/world.rmiss.slang#L214) `stars()`（亮度 `0.2`，为夜空背景 `100×`）无条件注入全部漫反射与粗糙高光天空 Miss。
  7. **昼夜未区分间接钳位上限**：静态 `MAX_INDIRECT_CONTRIB_LUM = 20.0` 在夜间 `+3.5 EV` 下对应 `226.0` 显示线性亮度，对稀疏非 RIS 地形自发光无单独上限。
- **修复（Stage 3-v5）**：
  1. [world_common.slang](../shaders/world/world_common.slang) / [world.rchit.slang](../shaders/world/world.rchit.slang) / [world.rgen.slang](../shaders/world/world.rgen.slang)：新增 `PAYLOAD_ENTITY_EMITTER`（bit 30，零额外字节，排除闪电）；保留主射线（手持外观）及水/镜/玻璃锐利反射（`showCelestial && rayConeSpread <= 0.015`）100% 全亮度，对漫反射与粗糙高光次级反弹（`rayConeSpread >= 0.05`）平滑衰减至 `0`。
  2. [world.rgen.slang](../shaders/world/world.rgen.slang)：在玻璃/水体界面保留原 `LOOP_SHOW_CELESTIAL`（不再对漫反射射线强行开启），消除穿窗二次计数焦散；在 `bounce > 0 && !showCelestial` 施加路径空间正则化（`rough = max(rough, 0.35); exactSpecular = false`）；实施昼夜自适应间接钳位 `lerp(4.5, 20.0, day)`（锐利镜面/水面反射首弹保持 `20.0`）、稀疏非 RIS 地形自发光 `lerp(1.5, 6.0, day)` 及粗糙/漫反射次级天空 Miss 与 SHaRC 沉积钳位。
  3. [sharc.slang](../shaders/world/sharc.slang) / [world_direct.comp.slang](../shaders/world/world_direct.comp.slang)：收紧 Visibility-RR 门限至 `< 0.015`（保持纯黑室内 100% 裁剪收益并恢复室外 `emitterMisActive`），对 `sunVisProb < 1.0` / `risVisProb < 1.0` 的 `1/p` 放大部分施加昼夜限幅。
  4. [math.slang](../shaders/world/math.slang)：新增视角相关 Fresnel `bsdfLobeProbability(diffAlb, F0, ndv, exactSpecular)`（完全无偏，令全视角两波瓣权重均 `<= ~1.8×`），在 Pass B1 与 Pass B2 同步启用。
  5. [world.rmiss.slang](../shaders/world/world.rmiss.slang)：将 `stars()` 移入 `if (showCelestial)` 且门控 `rayConeSpread < 0.04`，保留夜空与水面/镜面清晰星点同时消除漫反射/粗糙高光星点噪点。

## 已修复：`radiance_pack.slang` `packRgb9e5` 负数浮点转无符号整数 UB 致夜晚/暗部纯红绿蓝紫青彩虹斑块（2026-12-18）

- **现象**：用户实机测试 Stage 3-v3（`caustica-0.5-mc26.3-stage3v3-bilinear-sharc-gi-20261217-233731.jar`）反馈室内白墙、天花板与夜晚室外白墙满屏出现红/绿/蓝/品红/青/黄彩虹色斑块（同时此前 v1 楼梯下也已存在微弱黄/灰格色偏）。
- **根因（SPIR-V 实证锁定）**：[radiance_pack.slang](../shaders/world/radiance_pack.slang#L8) 原实现为 `uint(floor(log2(maxChannel))) + 16u`。当任意亮度 `< 1.0` 时，`floor(log2(maxChannel))` 为负数（`-16..-1`），反汇编实测 Slang 生成了 `OpConvertFToU %uint`（SPIR-V 未定义行为，NVIDIA GPU 硬件将其钳位为 `0u`），致使 `exponent` 恒卡死在 **`16`**（步长 `1/256 ≈ 0.00390625`）。夜晚中性灰 `(0.0019, 0.0020, 0.0019)` 在 `1/256` 步长下三通道各自圆整为 `0` 或 `1`（变成纯荧光绿/品红/青等 6 个 RGB 极值点），并在 `sharc_resolve` 帧间 EMA 中锁死成不动点（离线 100 帧复现色度偏差 **`100%`**）；经双线性插值后即呈现满墙彩虹斑块。同时该 Bug 还影响了全引擎暗部的 `packed.throughput`、`prevSharcDirectBits` 与 `currentExtinction`。
- **修复（Stage 3-v4）**：
  1. [radiance_pack.slang](../shaders/world/radiance_pack.slang) 改为先在有符号整型中加偏置再转无符号：`uint(max(int(floor(log2(maxChannel))) + 16, 0))`，`spirv-dis` 实测生成 `OpConvertFToS` + `SMax`，全动态范围 `[2⁻¹⁶..65408]` 相对误差降至 `0.096%`。
  2. 将 `indResolvedBuf` 从 `uint`（`rgb9e5`，2 MiB）升格为全精度 IEEE-754 `float3`（`uint4`，8 MiB，`.w` 自带 `count | (frame << 16)`，与主 `resolvedBuf` 同格式）：24-bit 尾数彻底杜绝任何微光 EMA 量化粘滞，且 [sharc.slang](../shaders/world/sharc.slang) 双线性查表每个采样点只需读 1 条 `uint4` 缓存行（替代原来读 `resolved` + `indResolved` 2 条缓存行并省去全部 `pack/unpack` 算术）。

## 已修复：Stage 3-v2 屏幕空间邻域克隆原始 1-spp 射线致全屏飞舞白点与稳定性下降（2026-12-17）

- **现象**：用户实机测试 Stage 3-v2（`caustica-0.5-mc26.3-stage3v2-bilateral-cb-gi-20261217-230434.jar`）后反馈 `0.5m` 方格消失，但白天与夜晚平滑路面/人行道出现大量 1-px 飞舞白色噪点，且整屏稳定性变差；`stage=indirect` 也仅降至 `7.07 ms`（劣于 v1 的 `5.95 ms`）。
- **根因**：`world_gi_fill.comp.slang` 将未降噪的 1-spp 原始 MC 射线结果跨相邻像素复用，尤其在低粗糙度路面（`ps ≈ 0.45`，近半邻域选高光）常只剩 1 个有效漫反射邻域，把单像素萤火虫全幅值克隆为 3–5 像素亮点簇，击穿 DLSS-RR 的单像素异常值剔除器并破坏每像素独立噪点假设。
- **修复（Stage 3-v3）**：移除 `world_gi_fill.comp.slang` 及 Pass B2 `surf1.zw` 写回，回归零萤火虫克隆的纯间接 SHaRC 缓存，并在 [sharc.slang](../shaders/world/sharc.slang) 实现 **4 点切平面双线性插值**（`sharcReadIndirectIrradBilinear`，5 级 LOD 跨体素边界 $C^0$ 跳变 `< 4.4e-5`，实心墙/台阶外空体素权重归零防漏光），同时将热身阈值由 `8` 提至 `24`、[sharc_resolve.comp.slang](../shaders/world/sharc_resolve.comp.slang) 衰减由 `0.95` 调至 `0.985` 以压平相邻体素色差。

## 已修复：Stage 3-v1 主命中查询未插值 SHaRC 体素致室内 `0.5m` 明显方格与不均匀色块（2026-12-17）

- **现象**：用户实机测试 Stage 3-v1（`caustica-0.5-mc26.3-stage3-checkerboard-gi-b1b2timing-20261217-223429.jar`）后反馈性能有明显提升（`indirect` 从 `8.04 ms` 降至 `5.95 ms`），但室内墙面、地面与楼梯底出现肉眼明显的 `0.5 × 0.5` 格方格边界与黄/灰不均匀色块。
- **根因**：Stage 3-v1 在 Bounce 0（主命中）直接按无抖动最近邻坐标 `floor(hitPos * 2.0)` 查 `0.5m` 世界空间 SHaRC 缓存。不同于 Bounce ≥ 1 经半球余弦积分自然平滑，主命中查表会让同一 `0.5m` 体素内全部像素拿到完全相同的常数辐照度，在每个 `0.5m` 边界产生硬阶跃（马赫带效应）并将楼梯附近暖木/冷墙间接光量化为离散色块，且因静止体素值帧间恒定被 DLSS-RR 当作真实纹理锁死。
- **修复（Stage 3-v2）**：弃用主命中 SHaRC 查询，改为零额外显存的**屏幕空间 1 像素双边棋盘格重建**：Pass B1 仅在 `ps < 0.5` 且 `±1 px` 存在同平面邻域时跳过 Pass B2；Pass B2 将已追踪漫反射像素的去反照率纯间接辐照度写入 `primaryHitBuffer[pixelIndex].surf1.zw`；新增轻量计算着色器 [world_gi_fill.comp.slang](../shaders/world/world_gi_fill.comp.slang) 从 4 个紧邻 `±1 px` 同平面正交邻居按世界空间点到平面距离（`planeDist < max(0.06, 0.003*dist)`）与法线夹角（`dot > 0.65`）双边重建（附 4 个骑士步次级邻域与 `<0.1%` 孤立像素兜底），彻底消除 `0.5m` 体素接缝并保留 1 像素楼梯/墙角接触阴影。

## 调查中：小概率单帧抽帧卡顿感（`[Reflex pacing] maxSleepMs = 50–85 ms`）（2026-12-17）

- **现象**：用户实机测试 Stage 2（`caustica-0.5-mc26.3-stage2-wavefront-direct-rq-debloat-20261217-213148.jar`）反馈整体帧率提升近 20% 且画面稳定，但偶发小概率“抽帧一顿”的感觉。
- **日志线索（`E:\Minecraft\.minecraft\versions\26.3-Fabric 0.19.5\logs\latest.log`）**：
  - GPU 各阶段在平稳时段（`21:38–21:41`）无突刺（`Spikes = 0`，`rr max = 7.57 ms`、`primary max = 4.22 ms`、`indirect p50 = 8.53 ms`）。
  - 但同期日志持续出现 **`[Reflex pacing] calls=36..45 avgSleepMs=1.4..6.4 maxSleepMs=50.3..84.8`**（几乎每数秒一次单帧 `vkLatencySleepNV` 睡眠高达 `55–85 ms`），此时运行配置为 `DLSS-FG + FIFO + Reflex Boost (minIntervalUs=0)`。
- **待查方向**：确认该 `maxSleepMs` 尖峰是 `Reflex Boost` + `DLSS-FG FIFO` 步调交互导致的既有现象还是 Stage 2 新引入（可在游戏内切 `Reflex = 关闭/开启` 快速对照），同时排查 `busySkipped/metadataSkipped` 与 Pass B1/B2 同步屏障。

## 已修复：`ngxshim_create_dlssd` 切回 `Auto (0)` 时共享 `g_capabilityParams` 预设粘滞（2026-12-16）

- **现象（代码审计拦截）**：在视频设置暴露 `DLSS-RR 模型预设` 热切换时发现，若玩家先选择显式预设（如 `Preset D = 4`），再切回 `Auto (0)`，实机将一直粘滞在旧预设而无法恢复 DLL 默认模型。
- **根因**：[ngx_shim.cpp](../native/ngx_shim/ngx_shim.cpp#L364-L380) 中 `ngxshim_create_dlssd` 复用全局共享参数块 `g_capabilityParams`，但仅在 `if (renderPreset != 0)` 时写入 `NVSDK_NGX_Parameter_RayReconstruction_Hint_Render_Preset_*`，导致 `renderPreset == 0` 跳过重置。
- **修复**：改为每次重建 DLSS-RR 实例时无条件将 `preset = renderPreset > 0 ? renderPreset : 0u`（`NVSDK_NGX_RayReconstruction_Hint_Render_Preset_Default`）写入全部 6 个质量档位预设键，并重新编译发布版 `ngxshim.dll`（86,528 B）。

## 调查中：夜晚画面逐渐变亮（2026-12-14）

- **现象**：用户实机测试 P1-A（`caustica-0.5-mc26.3-p1a-sharc-smooth-stoch-20261214-222556.jar`）后反馈“夜晚越来越亮”。
- **已识别风险点与先期防护（已在 P1-B 合入）**：
  1. **低流量体素遗忘滞后**：P1-A 将 `MAX_ACCUM_SAMPLES` 升至 `2048` 且无年龄衰减，日落转夜后远景/边缘体素（每帧仅 `1–4` 次次级命中）衰减速率低至 `~0.1%/帧`，会长时间残留白天日光。已在 P1-B 将 `MAX_ACCUM_SAMPLES` 收敛至 `512`、对 `age > 0` 加入 `0.95^age` 衰减，并在 [RtRadianceCache.java](../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtRadianceCache.java) 日夜切换点自动清空缓存。
  2. **高反照率无限次反弹过放大**：SHaRC 帧间递推等价于无限次反弹（`1/(1-ρ)`），在 `albedo > 0.9` 的浅色/白色方块上理论上限高于 8 反弹路径追踪。已在 [world.rgen.slang](../shaders/world/world.rgen.slang) `sharcDeposit` 中将传播反照率封顶为 `0.88`。
  3. **待实机确认**：仍需通过夜晚 P0-2 `sharc_on` vs `sharc_off` + `exposure` 实测数据确认是否还存在其他夜晚提亮来源（例如自动曝光上限 `RtNightLighting` `maxEv - 0.5 = 3.5` 在 SHaRC 消除暗部全黑像素后的交互效应）。

## 已修复：`SharcConfig` SPIR-V `std430` 对齐错位致 `VK_ERROR_DEVICE_LOST` 与 SHaRC 仅 5 槽失效（2026-12-14）

- **现象**：部署 `caustica-0.5-mc26.3-p0-indoor-diag-20261214-204047.jar` 后进入世界即发生 `VK_ERROR_DEVICE_LOST: Failed to wait for semaphore`（`Vulkan fault address[1]: address=0x49300000000`）。
- **根因**：[world_common.slang](../shaders/world/world_common.slang) 原 `SharcConfig` 在 3 个 `uint64_t`（24 B）后直接放置 `int4 worldOrigin`，SPIR-V `std430` 将其 16 字节对齐至偏移 `32`（`ArrayStride = 80`），而 [RtRadianceCache.java](../src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtRadianceCache.java) 仅分配并写入 64 B。结果：(1) `sharcDiagStatsAddr` 越界读取偏移 `64..71` 的未初始化显存垃圾指针 `0x49300000000` 并执行原子加导致 GPU 页错误；(2) `params.x`（`capacityMask`）此前一直错读为 `MIN_QUERY_SAMPLES = 4`，致使 512K 哈希表实际只用到 5 个槽位。
- **同步修复**：(1) 重排 `SharcConfig` 让全部 64-bit 指针连续置于头部（16 字节对齐，零隐藏 padding），并用 `spirv-dis` 实测核对成员偏移与 `ArrayStride`；(2) 修复 [RtComposite.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java) 中 P0-2 抓图 `finishPendingCaptureAfterSubmit()` 在延迟提交 `encoder.execute(cmd)` 同帧即销毁 staging buffer 的生命周期错误，移至下一帧 `composite()` 开头在上一帧提交后安全读回释放。

## 已修复：SHaRC 微光定点量化下溢（`1024×`）导致暗室变暗与偏橙（2026-12-14）

- **现象**：P0-1/P0-2 `dim_window_room` 中 `sharc_smooth` 虽将 Pass B 腰斩（`43.12 -> 20.36 ms`）且消除运动彩色暗纹，但墙面亮度由 `0.0029` 降至 `0.0010` 且色温偏橙。
- **根因**：[sharc.slang](../shaders/world/sharc.slang) `SHARC_RADIANCE_SCALE = 1024.0` 的 `round()` 将微弱蓝/绿通道（`< 0.00049`）截断为 `0`，仅保留稍亮的红通道；同时 `sharcUpdatePath` 在 `bounce >= 2` 也被提前终止，阻断深反弹能量灌入。
- **修复**：在 P1-A 中提升至 `32768.0` + 无偏随机舍入（单通道限幅 `32.0` 防溢出），并让 `12.5%` 训练路径贯穿全部反弹持续写入缓存。

## 已修复：微光室内移动/转视角出现大面积彩色油污暗纹与染色玻璃边缘亮纹（2026-12-14）

- **现象**：低照度室内转动视角或移动时，墙面与地面出现大片红/橙/蓝/绿彩色暗纹与模糊，越暗越明显；染色玻璃等透明方块边缘亦存在不稳定亮纹。
- **实证定位（P0-2）**：抓取 `dim_window_room` 静止与运动帧的 `pre_rr` / `post_rr` / Guide Buffers 证明，关闭 SHaRC 时 `pre_rr` 有 **`99.5%–99.6%` 像素为纯黑 `0.0000`**，仅 `0.4%` 侥幸击中门窗产生 `10–62` 高饱和孤点；运动失去时间历史后，DLSS-RR 空间插值被迫在稀疏高饱和孤点间抹出彩色油污斑块。原 SHaRC 因 `rough >= 0.35` 拒绝了室内 `90–96%` 光滑 LabPBR 墙面（`rough_p50 = 0.075`）。
- **修复**：P1-A 放开所有非金属非纯镜面的漫反射反弹 SHaRC 覆盖后，单帧 `pre_rr` 纯黑率由 `99.5%` 骤降至 `17.5%`，运动彩色暗纹几乎完全消失，实机反馈同时治愈了染色玻璃边缘不稳定亮纹。

## 已修复：DLSS 4.5 升级后帧生成失效（2026-12-13）

- **现象**：全量升级 DLSS 4.5（`310.9.16.0`）后开启帧生成帧率无提升、操作延迟升高且画面轻微撕裂。
- **根因与修复**：`nvngx_dlssg.dll` `310.9.16.0` 在当前提交链路上存在兼容回归，且 [RtFramePresenter.java](../src/main/java/dev/comfyfluffy/caustica/rt/RtFramePresenter.java) 存在交换链后缓冲尺寸对齐问题。在 [build.gradle](../build.gradle) 改为混合打包 `nvngx_dlssd.dll` `310.9.16.0` + `nvngx_dlssg.dll` `310.7.0.0` 并修正尺寸后，实机确认 FG 顺滑恢复。

## 已修复：发光方块高强度闪烁与高光亮斑搅动（2026-12-13）

- **现象**：夜晚及室内转动视角时，所有发光方块周围出现刺眼的高强度闪烁与亮暗光斑搅动。
- **根因与修复**：局部光源采样缺少 NEE↔BSDF MIS、帧级预采样池引入跨像素强相关、旧 LightGrid `1/d²` 权重使远区灯具稀释本房光源（本区仅 `11.8%`）。引入 Veach Power-Heuristic MIS、`1/d⁴` LightGrid（本区权重升至 `56.3%`）、默认关闭 `presample-pool` 及 `MAX_INDIRECT_CONTRIB_LUM = 20.0` 后，实机确认闪烁与光斑彻底修复。

## 已修复：开启远景光追后 `DhSurfaceCapture.resolveShaders()` `StackOverflowError` 致光追消失与近景短暂缺块（2026-12-07）

- **现象**：部署 `caustica-0.5-mc26.3-dh-itrp-opt-test-20261206-173223.jar` 后，在游戏内开启 `DISTANT_RAY_TRACING` 时全体光追效果立即消失并回退原生渲染，且加载距离内的前景区块有时无法显示。
- **实证定位**：
  - `E:\Minecraft\.minecraft\versions\26.3-Fabric 0.19.5\logs\latest.log`（L2045–L2049）与 `2026-12-06-7.log.gz` 在 `[DH surface] ... mode=mrt+lit` 后立刻抛出 `java.lang.StackOverflowError`（`DhSurfaceCapture.resolveShaders(DhSurfaceCapture.java:345)`），触发 `RT composite failed; reverting to vanilla path`。原因系 [DhSurfaceCapture.java](../src/main/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceCapture.java#L336-L357) 在判断 `if (!packed && !fastMat)` 前无条件递归调用 `resolveShaders(true, false, useRtOnly, false)` 求解 `base`。
  - 原生近景区块缺失由同一故障链路引发：`VanillaRenderController` 在此前帧保持 `LevelRenderer.render()` 取消，原版区块网格尚未完成编译与 GPU 上传（如 `latest.log` 在重入世界后才出现 `Chunk Sections Command Buffer 2 -> ... -> 2048` 扩容）；突发异常回退后，DH `overdrawPrevention` + `ditherDhFade` 在近景边界将 LOD 淡出，导致截图 `2026-12-06_18.00.35.png` 前景出现地面空洞。此外 `DistantHorizonsCompat.capture()` 原 `catch` 块未覆盖 `Error` 以清理 `ownsRenderFrame`，且 `CausticaClient` 调用 `resetFailureLatch()` 时未同步复位 `VanillaRenderController`。
- **修复与验证**：将 `!packed && !fastMat` 基础分支提前终止递归；在 `DistantHorizonsCompat.capture()` 捕获 `Error` 时释放 `ownsRenderFrame` 并重抛；在 `VanillaRenderController` 增加 `resetFailureLatch()` 供 `InvalidateRenderStateCallback` 同步清理；在 [DhSurfaceShadersTest.java](../src/test/java/dev/comfyfluffy/caustica/compat/dh/DhSurfaceShadersTest.java) 补充覆盖全部 16 种布尔组合的防递归测试。已重新构建部署 `caustica-0.5-mc26.3-dh-itrp-opt-test-20261207-214736.jar`，待实机复测确认。

## `scripts/test_lod_rt_shader.py` 第 71 行 `WorldPush` 尾字段断言过时（已知测试脚本滞后）

- 2026-12-06 基线验证实测 `python scripts/test_lod_rt_shader.py` 在第 71 行断言失败（预期末尾 4 字段为 `["lodTableAddr","lodCoverageAddr","lodCoverageOrigin","lodCoverageDims"]`），原因系既往提交（`af9a5f1`、`558be35`、`751b7db`）已在 `WorldPush` 末尾依次追加 `lightGlobalPoolAddr`、`primaryHitAddr`、`lightCellPoolAddr`（见 [WorldPush / world_common.slang](../shaders/world/world_common.slang)），而该独立回归脚本未同步更新，JUnit 与运行期反射本身正常。

## Pass B 同 SPIR-V 双态性能跳变

- 2026-12-06 Nsight 实测发现 Pass B（`world.rgen`）在同一份 SPIR-V 与固定 GPU 时钟（`gpc 1919.8 MHz` / `sys 1691.7 MHz` / `dram 8162.8 MHz`）下会出现离散双态（Mode A vs Mode B）：`26.3-p1-quad-single-test-20261202-225133` 两次重采的 Pass B `shaderHash` 逐字相同（`fd983ce18ccc2675`），第 1 次落入 **Mode B**（Pass B `10.553 ms`、整帧 `22.474 ms`、`No Instructions 3.92%`、`GCC 5.01%`、`reg_alloc 27.69%`、`world.rgen` `419,096` 样本），同包第 2 次落入 **Mode A**（Pass B `8.108 ms`、整帧 `19.247 ms`、`No Instructions 2.73%`、`GCC 3.01%`、`reg_alloc 25.52%`、`world.rgen` `244,421` 样本）。`11-30` 至 `12-06` 期间 `PassAB`/`UBO`/`Unroll`/`P1-ovlp`/`P0-E` 的 `10.55–12.77 ms` 样本均符合 Mode B 特征，因此单次抓帧停留在 `11 ms` 档不能直接判作源码回退，需结合 SPIR-V live-state 实测与多次抓帧形态归属共同判断。详情见 [2026-12-06 Pass B / RIS / SER 性能演进记录](performance/2026-12-06-passb-ris-ser-optimization.md)。

## 玻璃 TIR Guide 漏过近侧面

- 2026-11-30 首段 Guide 的 0.001 格距离下限会跳过 Pass B 在偏移后命中的玻璃侧面。TIR 实验开启时对齐该首段，隔离重放 207 个近面候选全部匹配，未见入口回击或近乎重合的后续命中。玻璃的 Guide 类型切换与 RR 残留位置误差另由 e-10 跟踪。

## 偶发左下角矩形乱码（2026-11-28）

- e-6-control 实测 29–30 FPS；含染色玻璃特定视角时左下矩形彩色噪点/碎纹理（截图 20.50.33、20.51.11），第三张 20.52.19 正常，重进游戏未复现。疑似资源/显示异常，玻璃因果未确认；与 WG-098 是否同源未知。重进后筛选日志 RR 创建/调用成功，未见相关报错；不能证明原异常已修复。待复现时保存日志、窗口及 RR/PSR 状态，先做 RR 开关对照，暂不改代码。

## OSHACRA 大窗口约 60 FPS

- 2026-11-27 固定镜头与光效后，26.3 同进程从仅垂直同步的 52.12 真实 FPS 降至重复图像双呈现的 39.42，正常补帧为 35.74。额外图像与实帧共用提交，增加交换链呈现与等待成本。将额外图像的 acquire 等待限于传输阶段无可重复收益。应用提交速率与显示器实际出帧间隔仍需分别验证。[补帧路径对照](performance/2026-11-26-port-and-fg-cost.md)
- 26.3 先跑、26.2 后跑的无同步与补帧复测中，两版分别为 45.23 和 47.08 真实 FPS。26.3 多约 1 ms 计时 GPU 工作，间接与 DLSS-RR 占主要差异。同一 26.3 包跨轮波动更大，85 FPS 对应条件仍待复现。[反向顺序复测](performance/2026-11-26-port-and-fg-cost.md#反向顺序的纯渲染复测)

- 2026-11-26 已保存镜头的隔离进程在 8 弹、2560×1411 和补帧开启时，前包与当前包的呈现提交中位数分别为 57.61 和 60.10 次每秒。当前包少约 0.85 ms 间接耗时。按历史 26.2 的实际状态关闭空气雾和动态水面，完整配对间接阶段少 1.65 ms，提交增约 4.4 次每秒。85 FPS 的其余条件仍待定位。[实机复查](performance/2026-11-26-oshacra-fps-recheck.md)

## SHaRC 对照时森林亮度变化

- 2026-11-24 用户看到森林对照场景的光线有波动。计时探针交错启停提前终止，省略了对应的间接辐亮度。两态截图的局部亮度绝对差 P95 为 6.10%。原安装包在同一固定镜头的 8 帧全画面亮度均值峰峰差为 0.095%，局部峰峰差 P95 为 1.41%。[对照与测试范围](performance/2026-11-24-sharc-primary-sources.md#实机对照)
- 2026-11-25 真实缓存原型在灯具移除后仍有亮度差。保留当前命中点的显式照明，采样区域均值的偏差由 6.93% 降至 5.65%，稳态局部差未见同步改善。以上来自固定镜头的隔离原型。[原型记录](performance/2026-11-24-sharc-primary-sources.md#2026-11-25-独立缓存原型)

## RIS 入选样本重复计算

- 2026-11-25 `risInitial` 与 `shadeReservoir` 在同一接收点重复计算入选样本贡献。已改为保留入选 RGB，沿用同一权重与遮挡查询。数值等价对照通过，室内与森林实测的间接阶段各省约 0.28 ms。[实机验证](performance/2026-11-25-orion-upstream-ris.md#rtx-4060-实机对照)

## 26.3 热开启补帧后仍用即时呈现

- 2026-11-24 复查用户复现日志，发现垂直同步关闭时补帧在 IMMEDIATE 交换链上继续提交。隔离测试在同一模式的采样窗口记录到 161 次生成帧提交。实际显示端采样受 Windows ETW 权限限制。[Vulkan 呈现模式说明](https://docs.vulkan.org/refpages/latest/refpages/source/VkPresentModeKHR.html)
- 让有效补帧需求参与交换链的呈现模式选择。隔离客户端在垂直同步选项为关时，两次开启补帧均使用 FIFO 并实际生成帧，关闭后回到 IMMEDIATE。用户体感和显示端节奏仍待复查。300 项 JUnit、34 份 Shader 和 3 份原生库已核验，新包已安装到 26.3 实例。

## DH 未探索区块缺少树木和建筑

- 2026-11-24 只读解码两个单人存档的 DH 缓存，远处大量列停在 SURFACE，已加载区域以 LIGHT 为主。当前实例使用 256 区块距离、地表优先再补区块的计划和 FEATURES 模式。FEATURES 的生成范围包含地物，完整结构由本地服务器生成模式处理。
- 用相同种子的两个 24 区块距离测试存档，在原生 DH 下对照现有模式和 CHUNKS_ONLY + INTERNAL_SERVER。前一组在小范围内补齐了地物，第二组的未到访村庄显示更完整。测试结束时，区域文件分别有 1276 和 5460 个区块记录。切换完整模式会写入新生成的区块，须由用户决定实际实例的模式与距离。
- 用户再次报告缺树后，从最新存档复制 DH 缓存，在 DH 3.3.2 原生客户端固定镜头复现。距镜头 320 方块外有 11621 个只有粗略数据的 64×64 区域。保持 256 区块和 FEATURES，两种生成计划都在 65 秒内将其中 162 个补入实际引用的树叶。原配置跑到 110 秒时补入 342 个，生成队列仍在运行。定点预生成命令在该单人副本返回未知或不完整命令。两次 65 秒对照在退出时触发 watchdog，SQLite 完整性检查通过。实际实例继续使用原配置。
- 用户补充验收要求是新远景首次出现时就带地物。用相同种子、镜头和空 DH 缓存复测 70 秒，26.2 的 DH 3.3.0 和 26.3 的 DH 3.3.2 都在地表优先计划下写出 SURFACE 列。26.3 改用 CHUNKS_ONLY + FEATURES 后 SURFACE 列归零，距镜头 128 方块外有完整列的 64×64 区域从 216 增至 439。当前 Caustica 包在 256 区块下复现了带树和部分村庄建筑的远景，SURFACE 列同样为零。已备份并切换 26.3 实例配置。既有 DH 缓存会随生成更新。
- 同种子村庄的完整服务器生成组显示更多房屋，其 Minecraft 区域文件包含 10316 个区块记录，FEATURES 组是 1276 个。实际实例采用 FEATURES。原版区域文件负责保存完整服务器生成的新增区块。 [DH 生成计划](https://distant-horizons-team.gitlab.io/distant-horizons/com/seibel/distanthorizons/api/enums/worldGeneration/EDhApiGeneratorPlan.html)

## 26.3 DH 远景切边与放大时缺地形

- 2026-11-23 用户报告远景左右出现直线截断，望远镜内缺少 DH 地形。独立世界复现后发现，光追跳过了 DH 从原版透明阶段读取视图的入口。DH 投影随放大更新，视图仍沿用旧值，转向和望远镜下矩阵差值达 0.819152。
- 捕获期间用当前光追视图更新 DH，并在捕获结束后恢复原状态。普通、转向、窄视角、望远镜与普通 DH 的矩阵对照均归零，复测截图确认远景恢复。300 项 JUnit、34 份 Shader 和 3 份 Windows 原生库已核验。

## 功能关闭后保留复杂光追路径的开销

- 2026-11-23 用相同的关闭雾与体积光设置进行同进程对照。编译期裁掉此路径令首遍和间接阶段分别少 0.25 ms 和 0.68 ms，实测渲染帧率增加约 8.7 FPS。该实验为后续管线裁剪提供了优先项。[同设置实验](performance/2026-11-23-indirect-optimization.md#质量设置与底层对照)

## 26.3 俯视镜头的间接光照开销

- 2026-11-23 间接段白天和夜间的空气雾消融均约省 5 ms。流动雾团的四点求积是测试镜头的主要开销来源之一，后续反弹会重复执行。第二遍两点积分研究版实测省 1.70 ms，正式验证需要覆盖阴雨、低空移动及光学分支。[GPU 与数值对照](performance/2026-11-23-indirect-optimization.md)

## 第一遍射线重复计算天空辐射

- 2026-11-22 平面云模式下，第一遍在未命中时执行完整天空着色，随后丢弃辐射值。复用轻量 guide miss 后，由第二遍统一着色。相机、手部与原生表面路由回放通过，近景、普通 DH 和远景光追已实机检查。[GPU 与帧间隔对照](performance/2026-11-22-orion-native-architecture.md)

## 26.3 地形捕获与界面管线初始化

- 2026-11-22 DH 桥接切到了 3.3.2，但 Mixin 仍以 3.3.0 为门槛。桥接与 Mixin 改为共用版本，普通 DH 实机恢复 Vulkan 地形绘制与颜色、深度捕获。
- 2026-11-22 RenderPearl 需要注册并编译界面合成管线。迁移至资源加载阶段并使用显式命名空间、颜色和深度附件，独立世界实测恢复出画。

## 26.3 驱动冷编译与 DH 退出

- 2026-11-22 首次切到远景光追时出现 84 至 92 秒停顿，渲染线程位于驱动的 `vkCreateRayTracingPipelinesKHR`，编译结束后继续出画。暖缓存复测切换可在同一秒完成。
- 2026-11-22 一次退出触发客户端 watchdog，线程栈显示 DH 世界生成线程仍在等待单人服务器的区块。使用已有 LOD 缓存完成后续图形验证，边生成边退出仍待单独复现。

## WG-134 DH 质量预设升档后回跳

- 2026-11-21 用户在 43c63 复现 High 跳回 Medium。逐帧抗锯齿 API 覆写触发 DH 配置监听，使待应用的预设被旧档位替换。f85d8 将抑制移到渲染读取点，实机确认 High 和 Medium 均能保存生效。[复测记录](compatibility/2026-11-21-dh-native-preset/README.md#wg-134-预设从-high-跳回-medium)

## WG-133 天空贴图描述符重叠

- 2026-11-21 b7325 已把普通和体积云 miss 的图集改到 binding 10。包内绑定测试与 RTX 4060 普通云模式管线校验通过。游戏内的日月表现待核对。[验证](performance/2026-11-21-version-performance-regression/near-only.md)
- 2026-11-21 `c2da9f7` 后保护图占用 set 0 binding 9，Java 的日月图集移到 binding 10，世界 miss 仍声明 binding 9。用包内 Shader 创建试验管线可复现校验错误。离线调整至 binding 10 后通过，实机影响待测。[管线校验记录](performance/2026-11-21-version-performance-regression/compiler-study.md#wg-133-天空贴图描述符重叠)

## WG-131 高提交帧率时转向仍感觉卡顿

- 2026-11-22 同进程 JFR 和 PresentMon 成功配对 711 组。生成帧调用到真实帧调用仅约 0.13 ms，显示时约 7.44 / 16.36 ms。长短间隔形成于 Vulkan 调用交接后，继续按图像就绪和交换链出队取证。[实机配对](compatibility/2026-11-22-fg-present-trace/README.md)
- 2026-11-22 当前包开启补帧时约 83.8 次显示更新每秒，显示间隔成对为 7.30 / 16.65 ms，提交侧已有近似间隔。关闭后更新约 51.7 次每秒，用户反馈更卡，已恢复开启。保持问题开放，下一步核对实际帧和生成帧的提交及显示时序。[同进程对照](compatibility/2026-11-22-fg-display-ab/README.md)
- 2026-11-22 核对 RTX Remix for Minecraft 由 Vulkan 运行时统一呈现。本机 RTX 实例保存了轻量补帧预设。下一轮需对齐 FG 开关下的实际显示间隔、acquire 与 Reflex 帧 ID，确认顿挫来源。[框架对照](performance/2026-11-22-caustica-rtx-remix-framework.md#2-用实际显示间隔定位补帧顿挫)
- 2026-11-21 a7bd7 晴天同路线默认/8 线程组的 CPU P99 约为 4.64/5.24 ms，实际帧率约为 33.66/27.03。8 线程上限未采用。雨天最慢样本的 CPU 帧包络约 57.92 ms，天气阶段约 51.30 ms，值得细化该阶段计时。[复测记录](performance/2026-11-21-worker-cap-ab/README.md)
- 2026-11-21 56dd6 激活调度后，用户反馈明显一顿一顿。12:28:37 交换链重建后统计窗口中补帧准备平均 176.7 ms，实际帧率约 3.5。已恢复 a7bd7，用户复测确认明显顿挫减轻。原先的高帧卡顿继续记录。[回退记录](compatibility/2026-11-21-dh-resolution-option/rollback-observation.json)
- 2026-11-21 2560×1411 性能档的 PresentMon 采样约 16 秒 377 次呈现。188 对相邻显示间隔的短、长中位数分别为 1.47 ms 和 81.83 ms。b0eb7 因仅有本地时间域而回退，56dd6 实机已发出带目标间隔的补帧组。[显示间隔](compatibility/2026-11-21-dh-resolution-option/display-cadence-baseline.json) · [实机调度记录](compatibility/2026-11-21-dh-resolution-option/local-clock-runtime.json)
- 2026-11-21 854×480 输出的实录区间中，真实帧约 84.9 FPS，生成加真实呈现提交约 170 FPS。用户报告高帧时仍觉得卡顿。现有代码连续提交两类画面，物理显示间隔与真实渲染长帧需在同场景核对。[帧呈现取证](compatibility/2026-11-21-dh-resolution-option/README.md#帧呈现)

## WG-132 DH 内部尺寸造成远景模糊

- 2026-11-21 用户确认 afaf4 的远景细节明显变糊。a7bd7 恢复输出尺寸默认值，以视频设置保留内部尺寸模式。实机查到关闭→开启→关闭的尺寸往返，用户确认关回后清楚。[本轮验证](compatibility/2026-11-21-dh-resolution-option/README.md)

## WG-130 新搭柱体离开加载距离后短时消失

- 2026-11-18 用户在树上搭的黑曜石柱进入 DH 渲染范围后，直接画面和倒影里均消失。同一远侧关闭远景光追后显示，重新开启后依然显示。确认该处 DH 能画出柱体。初次消失时的原生表面待取证，以定位 DH 数据更新或 Caustica 交接的具体阶段。[对照记录](compatibility/2026-11-18-dh-reflection-undersides/README.md#新搭柱体)

## WG-128 关闭 DH 后仍可见少量残留远景

- 2026-11-17 用户报告关闭 DH 模组的设置后，仍可见少量 DH 区块。具体开关、残留持续时间和几何退役状态待核对。状态为待复现。

## WG-129 关闭 DH 后性能仍低于适配前

- 2026-11-22 预采样候选池的探针对照完成。64 项在部分条件节省候选访存，并放大局部照度波动。256 项在 44,674 光源的分散命中条件耗时增加。当前方案暂缓，整体性能回退继续排查。[GPU 数据](performance/2026-11-22-ris-presampling.md)
- 2026-11-22 确认纯近景的续射阶段会再次追踪天空和普通不透明面的相机射线。历史探针指向次级命中的发光候选访存。先以保持提议概率的候选预采样复测当前成本。[框架对照](performance/2026-11-22-caustica-rtx-remix-framework.md#1-降低每个真实帧的次级光照工作)
- 2026-11-22 High 的不透明 Shader 精简在 26 个同几何窗口中未见稳定实机收益。普通 DH 约慢 0.23 ms，MRT 约快 0.11 ms。常规模式采用原始 Shader，保留对照开关和两种捕获接口的回归检查。[实测对照](compatibility/2026-11-22-dh-opaque-packing/README.md)
- 2026-11-22 同等 High 索引量在 RTX 4060 独立 GPU 测试中，合并重复位置和打包两个平坦传值使不透明阶段由 8.62 降到 6.39 ms，保留贴图且读回一致。缩小渲染区域在两种绘制顺序分别节省 0.20 和 1.11 ms。待实机同镜头回放。[研究记录](performance/2026-11-22-dh-opaque-gpu-study.md)
- 2026-11-21 用户报告 IterationRP 的 DH 档位差更小。核实其 Medium、High 参数一致，但本机 FSR2 约 2/3 宽高且 DH 参与统一升频。Caustica High 的原生不透明阶段每百万索引成本仍约为 Medium 的 3.08 倍。全尺寸路径的光照采样后移通过离线着色器及插值检查。[对照记录](performance/2026-11-21-iterationrp-dh-comparison.md)
- 2026-11-21 High 的原生不透明地形开销已做离线分解。High 把一格精度保留到约 563 格，Medium 约 384 格。同一缓存模型的横纵预设合计使层数指标为 3.56 倍。保留原索引的背面区间裁剪通过合成检查，实机收益仍待测。[几何复查](performance/2026-11-21-dh-native-geometry-study.md)
- 2026-11-21 扩展纯近景 Shader 到只开启普通 DH。f85d8 同包 2560×1411 对照中，Medium 与 High 分别为 44.5 和 23.8 真实 FPS。不透明 DH 地形相差 19.59 ms，间接光照阶段约 7.1–7.3 ms。[按阶段记录](compatibility/2026-11-21-dh-native-preset/README.md#同包预设实测)
- 2026-11-21 已启用 b7325。关闭普通 DH 的同包实测中，纯近景真实 FPS 由 34.4 升到 43.2，间接 GPU 耗时由 14.73 降到 9.70 ms。该场景此前 a7bd7 为 38.1 FPS，接入 DH 前 0.5 为 49.5 FPS。关闭 DH 的性能差距已缩小，仍低于接入前。[实机对照](performance/2026-11-21-version-performance-regression/near-only.md)
- 2026-11-21 关闭 DH 路径的离线裁剪使 RTX 4060 主光线与间接组栈分别少 96 B 和 224 B。单独裁去光照取证分支只减少 111 条间接 SPIR-V 指令。接入 DH 前已加入发光方块的 RIS 采样和两段派发。[源码与驱动取证](performance/2026-11-21-version-performance-regression/compiler-study.md)
- 2026-11-21 同一实例、镜头、驱动与内部尺寸复现。0.1.1 实际 62.8 FPS，接入 DH 前 0.5 为 49.5，关闭 DH 的 a7bd7 为 38.1。关闭路径跳过远景采集，仍加载含远景分支的光追 Shader。离线常量化四个空地址可减少主光线约 25.5%、间接约 23.4% 的 SPIR-V 指令，帧率效果待测。[复现记录](performance/2026-11-21-version-performance-regression/README.md)
- 2026-11-20 同镜头分开关闭两个开关。实际帧率 17.3→19.5→32.1，原生 DH 自身开关对应约 20.1 ms 每帧差。afaf4 对齐内部尺寸后表面附件约从 69 降到 17 MiB，实际仍为 16.6 FPS。长期低帧保持开放，后续按原生渲染阶段与绘制数定位。[本轮对照](compatibility/2026-11-20-dh-native-resolution/README.md)

- 2026-11-20 用户复测 de805 后反馈小幅改善，仍不可玩。切回 2560×1411 后 Reflex 平均等待达 60.9 与 74.2 毫秒，远景场景接近 200 万三角形。3d39a 收紧远景预算并对前台未限帧等待实施运行时保护，实际帧率及远处离屏倒影待对照。[记录](compatibility/2026-11-20-dh-pacing-budget/README.md)

- 2026-11-20 cb390 实机仍卡。2560×1411 性能档且 DH 三角形为 0 的采样中，呈现帧率中位数 39.4，间接光照 17.19 毫秒，随后稳定阶段为 24.8 FPS 和 28.06 毫秒。de805 用已有光照图完成原生远景的漫反射，实机效果待复测。关闭时记录 78,249,984 字节帧缓冲进入回收队列。[帧时间记录](compatibility/2026-11-20-dh-native-lightmap/README.md)

- 2026-11-20 用户报告 85 FPS 开远景光追后跌至 20 左右，关回后仍低。同一 2560×1411 性能档实录呈现 83.55→24.4 FPS，间接光照 9.9→26.06 ms。关后时段已切换平衡档，间接光照为 6.71 ms。cb390 收紧漫反射续射的几何范围并修复关后远景帧缓冲仍驻留，固定档位往返待测。[实录](compatibility/2026-11-20-dh-ray-budget/README.md)

- 2026-11-17 用户反馈游戏整体性能低，关闭 DH 后也未回到加入 DH 适配前的水平。相同场景及渲染设置的版本基线待测。状态为待复现。

## WG-113 调大窗口后持续低功耗与低帧率

- 2026-11-22 当前日志中 PBR 页占 1408 MiB，VMA 使用估算预算。换窗再次复现时需同时核对实际堆预算、NGX 状态和队列等待。[框架对照](performance/2026-11-22-caustica-rtx-remix-framework.md#3-给换窗和大场景保留显存余量)
- 2026-11-21 普通 DH 的旧包低帧样本记录到 43.3 ms 的 Reflex 等待窗口中位数。f85d8 将现有长等待保护覆盖普通 DH，升档时记录约 49.6 ms 并成功回退。换窗后的持续低功耗仍待独立对照。[记录](compatibility/2026-11-21-dh-native-preset/README.md)
- 2026-11-21 afaf4 实录 11:43:22 在输出调整后再次于 `NgxLibrary.createDlssg` 原生创建阶段触发访问异常，记录 `hs_err_pid34680.log`。旧修复的显存不足重试限制覆盖特定失败状态，这次创建前的触发条件仍待核对。

- 2026-11-19 用户确认 bf70b 缩回后基本恢复。1293×861 首次往返的呈现帧率中位数为 44.9 和 42.85。多次显存不足和重建后，最后一次缩回 1354×838 时在 `NgxLibrary.createDlssg` 原生调用中发生 0xc0000005，bf70b 已撤回。修改后显存不足只允许明显缩小后的单次恢复。2560×1411 性能档实测约 5.8 实际 FPS，仍待优化。[实机复测](compatibility/2026-11-19-rt-resize-recovery/README.md#实机复测)

- 2026-11-19 实录在 2560×1411 约 4 实际 FPS，NGX 补帧创建显存不足。旧版缩回 1541×913 后仍无补帧，前后呈现帧率中位数为 29.7 和 12.9。bf70b 修正该错误的恢复和旧图像的释放。主光线、重建和 Reflex 等待仍需同场景复测。[尺寸往返实录](compatibility/2026-11-19-rt-resize-recovery/README.md)

- 2026-11-17 用户补充，调大窗口会触发 GPU 功耗和帧率同时骤降，触发后缩小窗口也不会立即恢复。保持开放，尚待实际触发时收集恢复过程。

## WG-125

- 2026-11-18 用户确认 3c8e1 环带跳变减少，观感已可游玩。远处倒影缺底面仍可复现。[本轮实测](compatibility/2026-11-18-dh-reflection-undersides/README.md)

- 2026-11-18 3c8e1 候选在现有预算内优先保留仍就绪且符合当前权属的发布网格。以 3026、3062、3105 做同输入回放，两版构建目标一致，因排序和预算退出的就绪网格由 9 次降到 0 次。新包已启用，实机仍需复看移动时同一片岸坡的阴影与倒影。[本轮证据](compatibility/2026-11-18-dh-coverage-residency/README.md)

- 2026-11-18 df1b3高空广角移动复测仍有整体跳变。3026、3062与3105均无暂留实例，13次已发布网格退场中10次属于仍在目录且已就绪的网格。固定首锚点仍有目录及就绪变化引起的退场。中央裁片为开阔水面，实际画面与退场区域的对应仍待取证。[实机复测](compatibility/2026-11-18-dh-region-handoff/README.md#移动复测)

- 2026-11-18 df1b3候选处理同一覆盖范围的网格代际交接。上一份已发布且近景权属证明仍有效的网格，只在待建的新网格对应完全相同的原点与精细度时给反射和阴影承接。原版主视线按当前帧权属。实录目录模拟42个新网格暂未就绪，承接38处且未扩大预算。两帧原本的目标均已就绪，环带跳变还需移动实测。[回归与部署](compatibility/2026-11-18-dh-region-handoff/README.md)

- 2026-11-17 Radiance 源码对照说明，完整区块列所有权与整批就绪发布可以减少几何交接空档。当前 Caustica 的两帧非空目标均已就绪，环带跳变的实际触发帧仍待定位。回归仍需覆盖退役旧粗壳及新子块调度。[发布策略比较](compatibility/2026-11-17-radiance-dh-design/README.md)

- 2026-11-17 2c24e实机仍复现。原版加载距离外的环带可同屏出现good和bad区块，轻微转向或移动后局部快速来回切换。验收以同一块地形在运动中保持光照和倒影连续为重点。60135与67193相距5.82格、日照相同，45个已发布网格范围共用，其中3个generation token相同。按固定几何、就绪状态、位置和预算，仅重放17个发生变化的可见性标记，发布集保持一致。右侧实际跳变的逐帧触发条件仍待定位。[本轮取证](compatibility/2026-11-17-dh-ring-continuity/README.md)

- 2026-11-16 环带光照跳变仍待定位。5047与5924的547个匹配且有主表面天体测试的样本，均未跨过遮挡和无遮挡的分类阈值。两帧位置有28.24格位移和裁片差异，环带其余位置的阴影过渡待核对。[配对记录](compatibility/2026-11-16-dh-water-ray-probe/README.md)

- 2026-11-16 5f827实机仍在近环带出现岸坡光照变化。31333与33965日照、对应岸坡精细度一致。覆盖该岸坡的就绪网格只在好帧发布，两帧各约200万三角形。可见地块获有界优先份额后，两帧回放均发布岸坡。已启用5d910并禁用保留5f827。 远景粗LOD的细影衰减与望远镜提高细节有直接机制关联，实机全片无影的范围仍待核对。[近环带与放大机制](compatibility/2026-11-16-dh-shore-coverage/README.md)

- 2026-11-15 已启用5f827候选。两块沙坡存档列在原规则下各有833列和71列丢失最高区间内的叶片。两槽仍保留最长区间，并确保有最高实体区间，恢复2462个叶片格。完整原生主表面下，16格内沿用已提交的次级网格距离原点和优先范围，仍以当前地块及就绪状态发布。新增两项回归已通过，用户稍后复测树冠、沙坡和移动稳定性。[回放与验证](compatibility/2026-11-15-dh-shadow-stable-canopy/README.md)

- 2026-11-15 f3022复现沙坡移动后的投影变化及树冠少投影。实录39077/44294在相同太阳方向、平移约6格后匹配8910个直射样本，144个新增遮挡中137个来自同一就绪网格从预算外进入发布集。裁片可见树叶均为alpha255，相应列页按1格分辨率存储。两块树冠列数据另有存档对照。[沙坡配对](compatibility/2026-11-15-dh-water-optical-coverage/beach-blockers.json)

## WG-127：DH水底方块仍有细黑条和暗块（2026-11-15）

- 2026-11-19 用户复测 97499 后仍在放大视角下明显看见远处倒影缺面。本次游戏的性能异常窗口内新增反射补采请求为 0，当前优先处理 WG-113。倒影保持开放。[实录](compatibility/2026-11-19-rt-resize-recovery/README.md)

- 2026-11-19 97499 补采可见精细地块缺失的反射列页。旧提供器回归复现了三角形目标之外没有列请求的问题。修正版发布同代列材质且原始三角形快照占用为 0。8388 的 13 个合格页在离线回放中补到 173 个底面，远景倒影观感及补采耗时待实机对照。[反射补采](compatibility/2026-11-19-dh-reflection-column-capture/README.md)

- 2026-11-18 3c8e1 的帧 8388 中，18,659 条反射射线有 12,341 条来自屏内查询、5,956 条未命中，列数据命中的 345 条中有 165 条击中朝下的面。存档控制回放把路径内的精细列页从 14 页增至 29 页，原落空组找回 173 个底面交点。问题仍开放，优先核对反射列页在三角形目标之外的覆盖。[实录与回放](compatibility/2026-11-18-dh-reflection-undersides/README.md#远处倒影)

- 2026-11-17 用户在20.01.22和20.01.26截图指出，平视可见远山与倒影，低头后同方向倒影缺失。屏内深度查询受当前视域约束，远处对应地形的世界几何覆盖仍需对照。2c24e对准环带交界时实测列反射已生效，仍有和屏内来源来回转换。镜像投影对齐1358个候选，有38个原列命中在后帧落空，同一材质页token仍存在。此配对包含小幅位移，待进一步采样判定原因。[记录](compatibility/2026-11-17-dh-ring-continuity/README.md)

- 2026-11-17 2c24e列反射候选已启用。三角形和屏内反射都落空时尝试当前原生DH列。采用实际列RGB、材质和光级别，上行射线可命中未经裁短的底面或材质一致的侧面。沿原有列遍历和实体近景权属判断。15268离线回放在受控材质下补到3767条，其中859条命中朝下的面。游戏中的全环带表现待复测。[本轮回放](compatibility/2026-11-17-dh-column-reflection/README.md)

- 2026-11-16 c2a60实际首命中确认，这处环带破碎倒影的15841条样本中6656条反射落空，9185条只能取屏内表面。对应岸坡的光追网格在候选目录，主要地块8168未入选且未就绪。恢复帧有7202条DH三角形命中，其中2642条为朝下面。两帧保持同一太阳方向，位置相距约259格，原生水面alpha均为191。坏帧折射只落空22条。当前列数据回放找回3767条反射交点，其中869条是朝下的入射面。列中几何需要配套可靠颜色与材质，环带问题保持开放。[实际射线与回放](compatibility/2026-11-16-dh-water-ray-probe/README.md#实机首命中)

- 2026-11-16 5d910仍复现。用户确认范围是原版加载距离外的环带。5047与5924保持相同日照，匹配的14433个岸坡面在两帧都由同一已发布网格11599/1416覆盖。屏内反射平面回放的15111和13357个见证均位于各自已发布的网格范围内。当前包已加入两支射线的首命中与样本亮度记录，待同一环带任意一处实际触发后采集。[诊断入口](compatibility/2026-11-16-dh-water-ray-probe/README.md)

- 2026-11-16 岸边坏帧仍有海面和水下不透明层。好帧能看到树叶方块底面，且相同岸坡的就绪三角形网格入选。平水回放中，坏帧12152个可验证反射交点均在已发布网格范围外，好帧10215个验证交点均在范围内。近环带倒影以网格覆盖连续性为本轮修复目标，WG-127的薄片与更远的水面仍需验证。[同帧取证](compatibility/2026-11-16-dh-shore-coverage/README.md)

- 2026-11-15 f3022实录2985有完备的水下不透明层，98304个裁片内海面像素均为同一高度的DH水面。中央48×48个导向中，1767个只吻合直视回退，537个只吻合折射方向。两种方向交界的相邻像素指向相距中位21.17格的水下平面，支持薄片与茎秆错位来自逐像素回退。岸边倒影缺底面仍需补世界空间可反射几何或额外视图。[同帧水下导向](compatibility/2026-11-15-dh-shadow-stable-canopy/seaweed-guide-planes-2985.json)

- 用户报告1e879中稍远的DH浅水下，台阶和方块上有细黑条，水藻之间的水底也有成片暗块。原图`2026-11-15_17.10.29.png`、`2026-11-15_17.09.40.png`。阴影、折射命中缺口或其他光照路径待同帧区分。
- 35589实录成片黑块裁片最暗组6186个像素全部缺透射命中；60749实录细黑条最暗组4623个样本中3651个缺命中，均有DH原生不透明层。主要现象同源于折射漏底。
- 23097已启用，折射实际未命中且水下不透明面通过同帧平面/像素/近景权属核对时，导向和光照共同采用入射方向。用户反馈暗块减轻，关闭远景光追后远处海藻在普通DH完整。恢复远景光追并对准破碎海藻的85423有24576个水体分支，全部保留透射命中。最暗组4308/6144个面的法线背向日光。残留暗纹的反射贡献及海藻破碎机制仍未确定。[本轮取证](compatibility/2026-11-15-dh-underwater-dark-patches/README.md)
- 用户补充远处岸边倒影也出现类似海藻的破碎，原图`2026-11-15_20.29.47.png`。同一位置关闭动态水面后仍复现，采到静水帧15427。在18285条回放反射射线中，16972条经过屏内可验证的原生岸坡，交点都在同帧已发布DH三角形地块的范围之外。沿投影射线搜索的8点版本比旧种子采样再找回4151个反射交点。85423的平水折射试算再找回5420个水底交点，实际波纹和平水近似的差异待实测。
- f3022已启用。保留原有较快的命中，原生水面后续射线有缺口时沿屏内投影查找并验证实际不透明平面。273项JUnit、238组交点控制以及28份SPIR-V通过。用户在`21.15.19`看到倒影朝下的面仍缺，在`21.30.03`看到海藻上方有薄片。屏内查询只能恢复主视角有数据的面，遮住的底面需要世界空间几何。薄片当时尚缺同帧数据。[同帧和回放](compatibility/2026-11-15-dh-water-optical-coverage/README.md)

## WG-126：DH水下水藻呈黑柱或透明描边（2026-11-15）

- 用户原图`2026-11-11_20.00.11`、`2026-11-15_11.57.00`、`2026-11-15_12.00.15`。原版加载距离外的近环以透明和描边为主，更远的DH区域可见黑柱。
- 原包508d9实录32199，海面98304个像素均为材质12、alpha191，海面高度约62.888。水下不透明层有52096个材质12、alpha255的像素，原生无光颜色为绿色。用安装的DH JAR复核，水和含水的海带、水草状态共享材质12。Caustica此前对不透明的水标签同样启用水体折射及水面位移。
- 新版在原生材质附件和光追网格解码时识别完全不透明的水标签，按普通实面着色，透明水面仍进入水体路径。实录RGBA回归先红后绿。273项JUnit及28份SPIR-V通过，1e879已启用，508d9保留。用户确认原先黑柱和透明描边消失，17749验证原生不透明层无材质12误标。[实录与修复](compatibility/2026-11-15-dh-aquatic-interfaces/README.md)

## WG-098：全屏切到默认小窗口后持续错贴图（2026-10-24）

- 原始反馈：“从全屏换到我的世界默认的最小窗口渲染错乱，如图”；截图`2026-10-24_11.52.25.png`。
- 用户补充：持续，窗口调大（包括全屏）恢复；关闭FG后仍错乱。随后暂未复现，RR-off对照待饭后继续。
- 已确认缺口：同帧UI目标resize后仍沿用旧图像清空标志。实际生产方法重放由失败转通过，已保证替换图像使用前重新清空。
- 状态：构建和部署成功：`caustica-0.5-hand-rt-restore-test.jar`。该保护不等于已确认截图的唯一根因，原持续错乱待实机复测，不标记解决。详见 `first-person/2026-10-24/README.md`。

## WG-097：闪电本体呈紫色（2026-10-23）

- 原始反馈：“修复雷电渲染为紫色的问题”；用户确认是闪电本体，而非整屏雷光。
- 原因：原版RenderTypes.lightning没有Sampler0，只输出顶点颜色；旧custom-quad捕获仍进入普通贴图路径，无纹理时回退图集slot0，Shader会错误采样，且缺少专用自发光语义。
- 处理：按原版lightning单例独立捕获和标记，Shader在任何贴图/PBR读取前写入顶点色、自发光和运动；阴影忽略光束，finally恢复提交状态，避免其他实体继承标记。
- 构建和部署成功：`caustica-0.5-storm-lightning-test.jar`；真实原版几何/状态隔离回归及编译Shader无贴图分支检查通过，GPU实机颜色/亮度待确认。详见 `weather/storm-lightning-2026-10-23.md`。

## WG-096：屋檐与台阶旁露天地面干燥、湿地边界不自然（2026-10-23）

- 原始反馈：即使有的地方没有遮挡天空也是干的；希望湿地向遮挡处延伸一格，但封闭建筑不要延伸进去。用户补充：主要在屋檐和墙边，“即使只有一格的落差也会出现”。
- 已复现原因：四格天空样本平均会把自身露天面从1稀释到0.25；同高度取邻列时，高一格的地面也会压低结果。天空光可见还不能完整代表实际挡雨。
- 处理：直接露天优先；局部角点最大贡献形成一格渐退，用降雨高度图及真实碰撞形状检查横向通路，阻挡墙/门/玻璃和封闭转角。只读取已加载区块，缓存限于本次网格构建。
- 构建和部署成功：`caustica-0.5-storm-wet-shelter-test.jar`；露天台阶、开放屋檐及封闭建筑规则通过回归，原场景仍待实机确认。详见 `weather/storm-wet-shelter-2026-10-23.md`。

## WG-095：夜间整体亮度偏高（2026-10-22）

- 原始反馈：“再降低夜晚的亮度”。
- 调整：月光和夜空环境能量降低35%，夜间自动曝光上限平滑降低最多0.5EV，防止暗环境被完全提亮；白天、手动曝光、发光方块能量及现有配置保留。
- 构建和部署成功：`caustica-0.5-rain-ripples-night-test.jar`；实际夜间亮度待确认，详见 `weather/rain-ripples-night-2026-10-22.md`。

## WG-094：正式0.5雨滴落速及密度偏低（2026-10-21）

- 原始反馈：雨滴掉落速度以及密度还是有点低；速度参照现实掉落速度，密度调高一点。
- 原实现沿用原版UV时间偏移，雨纹重复率0.45，未按世界距离校准落速，也未提供雨纹竖向运动信息。
- 处理：独立雨动画时钟，按终端速度校准约6–9格/秒，重复率提高至0.60，并补充匹配的运动位移。
- 构建和部署成功：`caustica-0.5-rain-speed-density-test.jar`；实际速度、密度与拖影待确认。原始描述保留，详见 `weather/rain-speed-density-2026-10-21.md`。

- 追加（2026-10-21）：用户指出上述包仍为旧雨片；按要求切换至包含三维雨丝的 `d4d7b6c`。在该实现上把落速7–10调为8–10格/秒、空间间隔2.5缩至1.875格，增加约33%的独立雨丝。
- 本轮构建和部署成功：`caustica-0.5-rain-streak-speed-density-test.jar`；旧方案归档，雨天观感、运动稳定性及帧率待实机确认。详见 `weather/rain-streak-speed-density-2026-10-21.md`。

- 追加（2026-10-22）：按用户要求把三维雨丝落速再提高10%至8.8–11格/秒，数量维持上一轮。属于观感倍率，不声称所有雨滴在静止空气中都达到该速度；当前/历史顶点继续使用同一速度函数，实机待确认。

- 追加（2026-10-23）：用户要求雷暴雨更密。完整雷暴增加约50%的独立雨群，原普通雨的位置、速度与历史不变，额外覆盖随雷暴强度淡入；普通雨数量保持。雨量观感及额外几何开销待实机确认。

- 后续追加（2026-10-23）：按用户要求把额外雨群提升至100%，完整雷暴约为普通雨两倍；独立相位、强度淡入及原雨轨迹保持，实机雨量和开销待确认。

## WG-072：FG 开启时整屏高频微弱闪烁（2026-10-02）

- 用户复现：静止也闪，窗口/全屏均出现，HDR 关闭；关闭 FG 后消失。与 WG-063 已确认修好的相机抖动分开记录。
- 现场：日志显示 FIFO_RELAXED、SDR swapchain 格式 44、FG backbuffer 格式 37、最多生成一帧。后两者分别为 BGRA8_UNORM 和 RGBA8_UNORM，按输入资源格式创建 FG 并经普通 blit 转换符合 SDK，不据此认定颜色编码错误。
- 已确认集成缺口：生成/真实帧同批提交后连续 present，没有均匀间隔控制；SDK 310.7 印刷页 23 要求应用负责 pacing。尚未取得实际扫描时序/显示器亮度，不能认定 VRR 或该缺口为完整根因。
- 诊断：只替换生成槽显示源为本次真实图，仍运行 NGX，保持获取/同步/两次呈现不变。仍闪优先排查呈现与显示节奏；不闪优先排查生成图像/输入。正常构建默认关闭此诊断。
- 实机反馈：同图诊断不闪，但 FPS 计数增加而流畅度不变；两槽显示同图就是诊断的预期行为，并非 NGX 停止运行。0.1.3 为用户下载的其他 fork，当前聚焦本项目。该结果优先指向生成图像/输入，尚不排除节奏交互。
- 确认的输入缺口：RR 射线按 render 像素抖动，FG 的深度/运动纹理来自这些射线，但原生 opt.jitterOffset 恒为零；SDK 310.7 要求 clip-space offset 且相机矩阵不含 jitter。
- 处理：记录当帧 guide 的位移 -2×采样偏移/render 尺寸，单独传入 FG；无 RR/debug 时记录零，保留 RR 符号、运动缩放 1、相机矩阵及呈现模式。新增兼容旧 evaluate ABI 的 setter 并重建原生库；旧 shim 缺少接口时仅 FG 不可用，RR 仍可加载。
- 状态：恢复真实插值输出（duplicatePresent=false）；缺失传参回归先失败后通过，83 项 Java 测试、真实 DLL 的 FFM 浮点/清零/null 检查及完整构建通过。已部署 fg-guide-jitter-test.jar（包名和 SHA-256 见 PROJECT），同图诊断包禁用保留；用户于 2026-10-02 反馈“这下修复好了”，WG-072 已通过实机复测。均匀呈现控制作为独立集成事项保留，不再为本屏闪问题继续改动。

## WG-071：积水冲击不自然，真实水面没有雨环（2026-10-02）

- 原因：旧积水纹理每格一个固定中心永久振荡，缺少出生、传播与消散，格边换中心不连续；FluidCapture 未上传雨区/天空暴露，实际水面只使用基础水波。
- 处理：原创随机短寿命圆环及邻格累计；露天水面复用地形天空暴露，局部雨量/积水覆盖控制冲击。水面/积水都评价真实前帧相位，并在远处分辨率不足时低通，不改折射/焦散，不新增逐像素天空射线。
- 验证：79 项 Java 测试与完整构建通过，已部署雨距/涟漪测试包（完整包名和 SHA-256 见 PROJECT）。65536 个生产 Slang 样本，边界法线差降至 0.000094、最大坡度 0.085；出生消散、独立高度导数、邻格参考、无雨/屋檐、关水波、前帧与锚点回归通过。统计冲击场不逐滴追踪可见雨丝，前帧雨量使用当前值；实机涟漪/重建稳定性待验收。

- 追加（2026-10-22）：用户要求增加地面雨环密度/传播速度，并在水面显示雨环。核查确认水面已有共用路径；本轮事件格缩小、周期缩短，传播0.55→0.72格/秒，并单独增强水面法线梯度。保留原雨环坡度上限、3×3邻域、露天遮蔽及精确历史相位；数值检查通过，实际地面/水面可见度待验收。

- 后续反馈（2026-10-22）：“这涟漪动画还是一波一波的”。生产时间轴复现64窗中28窗全区域无新雨环；原因是每个格的出生虽随机，却都挤在全局周期前55%。改为覆盖完整周期后空窗为0，活跃数501–1024→718–766；出生节律已获数值验证，画面待实机确认。详见 `weather/continuous-transparent-rain-2026-10-22.md`。

## WG-070：雨量偏少且远处无雨（2026-10-02）

- 原因：原版 weatherRadius 为 3–10 格，旧快照没有远处雨列；每 3 m 一根且宽度仅 9–11 mm，远处变为亚像素，被重建压弱。
- 处理：独立 48 格 RT 雨区、近间隔 2.5 m，外圈稳定 LOD 和淡出；完整已加载元数据维持屋顶/干区裁剪，雪范围不改。真实像素支持宽度与前帧一起重算，视锥外及必定不可见的雨不建几何。LOD 采样独立于速度/风相位，避免只选中慢雨。
- 验证：旧范围/宽度回归失败，修正版通过；远雨存在、总体几何预算、不同像素宽度的前帧顶点、干天、缺失区域及速度分布检查通过。79 项 Java 测试、完整构建通过，已核验并部署 rain-distance-ripple-test.jar，旧版保留；实际远距可见度、屋檐边缘与 CPU/GPU 帧时待验收。

## WG-069：抬头雨覆盖条带、雨丝太白且同向（2026-09-30）

- 用户反馈（2026-10-02）：整体“效果还不错”；雨量/远雨不足及水面雨环转入 WG-070/071，帧时尚未实测。

- 现象：用户截图显示放射条带、大块空缺，雨丝过白，倾斜方向机械一致。
- 原因：每格只有两张宽 0.18 m 的固定交叉雨片，有限高度下顺雨流视线还会与载体近乎平行。增宽/随机种子只能改善部分位置，不能稳健修复。此前雨色也提得过亮。
- 处理：三维分布短雨丝、视向投影和有限端视雨点，中灰颜色；主风叠加局部稳定差异和慢摆动。自行实现轮廓和 hash，参考 ITRP 的外观思路而不复制代码。
- 连带边界：宽载体曾被复查发现可伸入相邻屋檐下，最终方案按整根短雨丝包围范围的所有网格及原版 bottom/top 裁剪；雨丝成本有界，但比旧载体几何多。
- 验证：原几何覆盖/风向测试复现失败；36 个世界/视角/时间样本验证空间分布及每根雨丝始终朝向相机；真实前帧顶点、相机高度变化、重基准、历史重置、屋檐和雪回归通过。1048576 个生产 Slang 遮罩样本通过。
- 状态：74 项 Java 测试、全 Shader/SPIR-V 验证及完整构建通过，已部署 rain-volume-test.jar（完整包名和 SHA-256 见 PROJECT），旧雨丝包禁用保留；实际抬头覆盖、灰度/倾斜、DLSS 拖影与 GPU 帧时待验收。

## WG-068：雨天移动拖影、静止雨点消失（2026-09-30）

- 现象：用户实机报告雨天移动时全画面发糊，静止时雨点几乎看不见。
- 原因线索：雨与雪共用 stochastic-alpha，雨轮廓每帧随机在前景/背景切换；雨纹理在滚动但纯雨帧不上传位移，且 Y 位移固定为零。核对 MC 原版负 vOffset 后确认当前正 Y→正 V 映射使雨向上移动。尚未读取 GPU 输出，不能据此声称已解释全部模糊。
- 处理：雨单独使用确定性 cutout，收窄并拉长亮灰雨丝；世界相位向下滚动，以 7–10 m/s 特征速度生成顺风 XYZ 位移并上传。现有雪、积水及水花保留；引用 ITRP 外观思路，自行实现，未复制其 shader。
- 验证：旧实现在静止下落和相位连续性测试失败，修正版通过；900 组纹理特征与历史位移匹配（包括相位绕回）、重基准及首次/时间异常回归通过。75 项 Java 测试、完整构建、全 Shader/SPIR-V 验证通过；已部署 rain-streak-test.jar，完整包名和 SHA-256 见 PROJECT。
- 状态：测试中；雨仍经过 RR，实际静止可见度、平移/旋转拖影、屋檐边缘、夜晚和 GPU 帧时待用户验收。

## WG-067：README 缺少英文版（2026-09-30）

- 问题：0.5 README 仅有中文，缺少优先展示的英文说明。
- 处理：补齐完整英文版并置于中文前，保留原作者声明及全部截图，加入语言跳转。
- 验证：检查英中章节、语言锚点和截图链接完整性。

## WG-066：发布包未随附完整 NVIDIA SDK 许可文本（2026-09-30）

- 问题：旧 JAR 只有第三方说明和许可链接，未包含构建所用 SDK 的完整许可文本。
- 处理：保存 SDK 原始 LICENSE.txt 至 docs/licenses，并随 Mod 打包到 META-INF；保留 LGPL 和原作者声明，增加 LIWED 修改日期，同版源码 ZIP 随 Release 提供。
- 验证：发布核验校对源码与 JAR 中的许可文本和原始 SDK 文件 SHA-256。

## WG-065：光追视频设置混排，功能定位不便（2026-09-30）

- 问题：44 个光追选项集中在一个无分类列表，曝光、景深、水体、雾、云和 DLSS 等设置混排。
- 原因：视频设置仅添加一次“光线追踪”标题，所有控件一次性传入 `addSmall`。
- 处理：增加 8 个同页分组，每组独立标题及双列控件，保留原视频页滚动、即时生效和离页保存；不增加二级页面。现有控件无删减，参数与配置键不变。
- 验证：44 个工厂调用的完整性/唯一性、8 组中英文组名检查通过，70 项现有 Java 测试与完整构建通过；已部署 `options-groups-test.jar` 并核对资源和 22 个 Shader，完整包名与 SHA-256 见 PROJECT。实际游戏内分组布局待查看。

## WG-064：云影低太阳角闪动与云密度硬跳变（2026-09-30）

- 现象：原 4000 格 reach 钳制只覆盖极低角度，中低太阳角仍快速扫过云团；云边界可能发生整段明暗切换。
- 原因：`heightDelta / sunY` 的导数发散，且低/高层各自触发硬钳制；另有 `body < threshold - 0.13` 提前退出，与细节/湿度最大增量及 mask 下界不匹配。生产 Slang 的旧公式回归测得漏掉密度最高 `0.5209445`，60 Hz、`d(sunY)/dt=0.005/s` 时单帧透射率差最高 `0.9999162`。
- 解决：按细节和湿度的保守上界提前退出；投影分母用 `sqrt(sunY² + 0.15²)`，两层共享连续角度响应；阴影细节低角度渐退，边缘同步软化。每层仍一次密度采样，沿用未抖动主光方向，不增加云影历史或视线 raymarch。
- 代价：低角度云影的水平投影距离缩短，与可见云的严格几何对齐存在偏差；本方案是低成本稳定性近似，不宣称实现太阳圆盘物理半影。现有可见云绘制路径未替换。
- 验证：`python scripts/test_cloud_temporal.py --legacy` 复现旧公式失败；修正版直接执行生产 Slang 的 524288 个晴天静态云样本，密度漏检为零、单帧透射率最大差 `0.0310704`（旧版 `0.9999162`），另有 64 组开关、云层上方、世界重基准/相机/帧号与 NEE 抖动不变性检查通过。67 项 Java 测试、全部 Shader/SPIR-V 验证、完整构建和独立复查通过；已部署 `cloud-temporal-test.jar`（完整包名及 SHA-256 见 PROJECT）。此回归不等同 GPU、天气过渡或全屏 jitter 验收，游戏内日出/日落、天气与帧时尚未确认。

## WG-063：全屏持续细微 jitter/shimmer（2026-09-30）

- 状态：用户于 2026-09-30 在 FG 相机输入修正版部署后反馈“好了”，标记为实机复测已解决。下列未验收说明是修复过程中保留的历史验证边界。
- 现象：任意场景包含室内、地下及夜晚，全屏持续轻微高频蠕动；历史版本已存在，景深默认关闭。
- 已核验：报告的“射线与 RR 同号”不符合当前源码；`worldPush.jitter` 是射线采样位置偏移，RR evaluate 传的是 `-jitterX/-jitterY`。NGX 要求 render 像素、左上原点、X 向右/Y 向下的投影位移；两者反号符合反投影关系。Guide 深度实际为 HW reversed-Z（非线性），原生创建参数也声明 HW depth；motion 为 render 像素、current→previous，不声明 MVJittered。
- 处理：保留已符合约定的符号，补充注释与多分辨率/四种轴符号数值回归。云密度硬跳变另见 WG-064，可增加输入噪声，但尚无证据证明其解释全部场景的全屏抖动。
- 数值回归：render 宽度 `1920/1280/960/640`、display 宽度 `1920`、64 帧 Halton 与四种轴符号组合下，逆投影采样与反号投影回到存储像素位置，静态 MV 为零（浮点容差内）；生产传参契约通过。未读取实际 GPU guide buffer，不据此宣称运行时 RR 输入或全屏抖动已修复。
- 实机定位：云影测试包未消除抖动。窗口模式正常，进入世界后全屏与 ESC 设置背景抖动，退出世界正常；保留 RR、关闭 FG 后停止；重新开启 FG、关闭 VSync 仍抖。已缩小到 FG 插帧/呈现路径，尚无证据确认菜单文字自身发生位移。
- 已确认输入缺陷：`updateMotion` 推进 `mvPrevProjView` 后，FG 再拿它与当前 VP 生成变换，导致历史变换退化为 identity；另有当前投影与逆投影经 Java 传 NULL，native 收到全零矩阵。修正为 `mvPushMatrix` 保留的历史快照、同 guide 的相机位移及实际投影/逆矩阵。静态相机的历史变换本来就是 identity，故不单凭历史覆盖问题解释静态全屏抖动。
- 单位核对：本地 DLSS-FG Programming Guide 310.7（印刷页 19/21）明确 motion 为资源像素单位，scale=1 正确；SDK header 的 normalize 注释与手册冲突，保留原缩放。native FG `jitterOffset` 仍为零，其具体对齐/单位，以及连续 generated/real present 的显示节奏需进一步验证，本轮未凭猜测改动。
- 验证与状态：新增回归先复现旧历史传参失败，修正版覆盖独立世界点投影、相机平移/旋转、FOV/宽高比变化及首帧/静态；完整构建与独立复查通过。FG 输入修正版待游戏内全屏重新开启 FG 复测，不宣称静态 jitter 已修复。
- 交付：70 项 Java 测试与完整构建通过，`fg-camera-test.jar` 已部署并核验 22 个打包 Shader；完整包名、SHA-256 与旧版禁用记录见 PROJECT。保留云影修正版及用户已有功能改动。
- 依据：NVIDIA DLSS Programming Guide 3.6/3.7，及 NVIDIA `nvpro-samples/vk_streamline` 的投影 jitter 与无 jitter motion 示例；未复制第三方 shader 代码。

## WG-062：云影移动时呈"一顿一顿"的跳动

- 现象：云层移动时，从地面的云影看是不连续的"一抽一抽"，而不是平滑滑动。与雷暴雾气、天气亮度层次同轮反馈，后两项已修复。
- 已排查（均未定位）：`cloudTime` 在 Java 侧由 `(level.getGameTime() + partial) / 20.0 % 3600.0` 得到，含子 tick 插值，理应连续；`cloudAnchor.w` 只是 `CLOUD_SPEED` 设置；云影的密度场只用世界坐标与 `cloudCoordinates`，且以 `viewDetail = false` 调用，不含任何相机相关项，因此本身是纯世界空间场、应当平滑。
- 本轮（凑巧可能相关）：云影求交平面由云层基底改为层中点。若跳动源自"天气驱动的云层高度"（`EnvironmentAttributes.CLOUD_HEIGHT` → `weatherColor.w`）变化时采样位置滑动，此改动会减轻它。
- 其他怀疑：`cloudTime % 3600.0` 的 wrap（每 3600 秒游戏时间跳一次，与"频繁跳动"的现象不符）；`cloudAnchor.xy` 随地形 rebase 跳变（代码注释称已保证跨 rebase 连续）。
- 待用户确认：跳动频率（每秒几次、是否与 20 Hz 游戏 tick 同步）、是否只在特定天气、是否随视角或所在位置变化。
- 用户复测：抽动暂未复现，用户要求先搁置。上一轮已顺带把云影改为按层中点平面求交，若成因是天气驱动的云层高度变化，该改动即已消除它。状态改为待复现，优先级低于其它云相关项。

## WG-061：远景微缩模式的景深边缘闪烁未解决

- 现象：开启"远景微缩"（固定焦距）模式后，树叶等高频几何的边缘仍有明显闪烁与噪点；同场景切到准星自动对焦模式后明显改善。用户判定"还是不行"，先登记为未解决项。
- 已确认的事实：两种模式共用同一套采样、权重与时间累积代码，差异只在弥散圆响应公式；远景微缩的半径上限按显示短边缩放（`12 px @ 1080p`、近处 2 倍，2560×1440 下即 32 px），盘更大而采样数量相同，因此盘内采样密度明显低于自动对焦模式。
- 怀疑方向（未验证）：焦平面附近的像素真实弥散圆只有亚像素，但扩散搜索会把盘半径拉到远处失焦物的值，于是半径在 `0.56 px` 与上限之间跳变；这些像素本应清晰，噪声因此最刺眼。与用户观察到的"越接近聚焦位置闪烁越严重"一致。
- 待办（按代价从低到高）：让扩散半径随距离连续增长；把扩散判定从硬 max 改为按覆盖程度加权；引入基于模糊结果自身的邻域颜色钳制（需要独立 pass，当前只能借用清晰输入的范围，对模糊区偏松）。
- 状态：未解决，尚无修复。时间累积已在 WG-052 下改动两轮（运动矢量重投影 + 邻域钳制），处理本条时需与那里的结论一并评估，避免混淆归因。

## WG-060：真体积云一层也严重降帧，云形单调

- 现象：用户实测仅开启一层体积云，帧率仍比上一版明显下降，云形也不理想。
- 原因：视线与地表阴影均多次采 3D FBM/Worley，空气及水下散射又重复调用逐点云影；多层体积自遮挡进一步放大像素成本。
- 解决：仅保留两层可选解析平面云，低云/高云各一次求交，短程确定性光照探测按质量档限量；地表云影用同一世界空间覆盖场投影，不含相机位置。移除体积 marching、细胞噪声和空气/水下重复云影采样。启用键改为 `planar-clouds`，默认开启；旧 `volumetric-clouds` 配置留存但忽略。
- 验证：完整构建、Shader 编译及 65 项 Java 测试通过；实际 FPS、云形与地表云影稳定性需实机对照。

- 新功能追加（2026-10-27）：按用户要求重新提供可选体积云；独立纹理密度、主视线有界积分、次级天空缓存及粗云影，平面模式继续保留。未复制ITRP源码/资产；最终核验与实机成本、云形和运动稳定性待确认，不覆盖上述旧实现反馈或宣称性能问题已解决。详见`weather/volumetric-clouds-2026-10-27.md`。
- 交付追加：构建和部署成功：`caustica-0.5-volumetric-clouds-test.jar`，旧包保留；待晴/雨/夕阳、穿云及平面/体积成本实机验收，本项性能结论不变。
- 用户反馈追加：“现在的体积云还是太薄了，并且感觉云所在高度都在同一高度，有点不自然。”
- 云形处理追加：扩大体积范围，原天气纹理通道驱动局部云底/云顶和厚度，调整垂直密度、遮光及局部云内判定，采样预算不变。构建和部署成功：`caustica-0.5-cloud-depth-variation-test.jar`，旧包保留；实际云形和性能待确认，见`weather/cloud-relief-2026-10-27.md`。
- 用户反馈追加：“不行，这云看起来一层一层的，你不是看了itrp怎么实现的吗？模仿但是不要照搬”；对应22.05三张截图。云形加厚未解决水平条带。
- 积分修正追加（2026-10-28）：完整Shader复现确认固定高度采样与粗区间非线性衰减偏差；加入原创逐像素/逐帧偏移、成对密度积分及贡献点照明。构建和部署成功：`caustica-0.5-cloud-stratified-quadrature-test.jar`；图像回归通过，游戏运动稳定性和GPU成本待验收，原反馈不改，见`weather/cloud-banding-2026-10-28.md`。

- 实机追加（2026-10-28）：用户反馈当前云“还不错”并要求提交；云画面改善已获认可，历史性能差距未重新测量。

## WG-059：云影随玩家移动，远处地表错误地一起变暗或变亮

- 现象：玩家在云下时整片地面受云影，走出云下后仍在云下的地表却受直射日光。
- 原因：之前只从玩家位置计算一次云透射率，写入全局直射光；固定采样高度仅消除了飞越云顶时的亮度翻转，没有形成地表逐地点云影。
- 解决：体积云模式移除 CPU 全局局部云遮挡；地表、粒子、空气/水体散射的直射光由各自世界坐标沿光照方向积分同一云密度场。视线积分仅负责云外观；平面云模式维持原路径。多层风切变和独立采样设置见更新日志。
- 验证：65 项 Java 测试、Shader 编译及完整构建通过；玩家移动时云影位置、雨天亮度与 GPU 帧时待实机验证。

## WG-056：移动时反射与暗处光照收敛缓慢

- 2026-11-28 P2.1e-6-control：30 FPS 与 25 FPS 两次观察均对开关不敏感，不能直接归因新分支；已恢复 e-5 字节一致的运行时供对照，保留说明，等待同条件 FPS/GPU 指标。TIR 拖影仍未修复。

- 2026-11-28 P2.1e-6：高光分离无收益，用户报告 30→25 FPS 且关闭不恢复。可能涉及静态 Shader 资源开销或 RR 档位/分辨率变化，未实测 GPU 指标；需 e-5/e-6 同设置重启 A/B，确认后回退运行时、保留说明。TIR 拖影未修复。

- 2026-11-28 P2.1e-6：单独恢复 TIR 成功像素的首玻璃界面高光 Guide，保留普通虚拟几何，验证共用透射 MV 的影响；可能增加高光探测开销。实机拖影、亮边及 FPS 待对照，尚未确认修复。

- 2026-11-28 A/B/C：关闭 TIR 或直视 Guide 后滞后消失，DLAA 仍存在；主要嫌疑为 TIR Guide（高光所有权/虚拟几何待独立验证），亮边变化未报告。暂关闭 TIR，后续独立诊断，不宣称已修复。

- 2026-11-28 P2.1e-5 实测：重置请求及遮罩提交成功，但滞后仍在、亮边扩大且波动增强。单纯历史拒绝/重置未见收益，转向独立光学 Guide 与分辨率对照及 MV/深度/辐射匹配诊断，尚未修复。

- 2026-11-28 P2.1e-5：添加同分辨率 RR 每帧重置诊断及实际遮罩提交日志，区分时域累积与当前帧重建；全局重置会影响降噪，仅用于定位。尚未实机确认或修复。

- 2026-11-28 RR 关闭时正常画面折射滞后消失、亮边疑似消失（噪点影响），调试全黑符合虚拟 Guide 门控。提示 RR 重建相关，但分辨率与 PSR 同时变化；下一步同分辨率历史重置诊断及 MV/深度连续性定位，尚未修复。

- 2026-11-28 P2.1e-4 实测：白色候选遮罩匹配失配窄边，但折射滞后与微亮边仍在。RR 初始化成功不代表局部遮罩生效；优先关闭 RR 对照并验证正常模式遮罩提交和 Guide 连续性，不盲目扩大遮罩。未修复。

- 2026-11-28 P2.1e-4：MinGW 链接 NVIDIA MSVC 静态库缺安全/异常处理符号；已安装官方 MSVC/CMake，Native Release 链接、导出、依赖及实际加载验证通过，部署完整遮罩测试包。折射拖影及亮边仍未确认修复，NGX Evaluate 与实机收益待测。

- 2026-11-28 P2.1e-3 实测：边缘折射滞后与微亮边仍存在，物理首界面回退未见收益；橙色确认前帧 TIR 光路校验失败。优先验证 NGX 局部遮挡变化输入；尚不能排除真实高光与其他 RR 误差，未修复。

- 2026-11-28 P2.1e-3：原 PSR_GLASS_PROJECTION 细分，新增前帧光路失配时保留真实首玻璃 Guide 的对照开关。该替代不能保证 RR 拒绝历史，可能牺牲局部透射清晰度；实际遮罩尚未接入，边缘亮边和拖影待实测。

- 2026-11-28 P2.1e-2：截图 RGB/AgX 比对显示滞后窄边为 PSR_GLASS_PROJECTION，宽带为 TIR 成功；共用失败码未区分前帧拓扑或投影。下一步细分并研究可靠历史失配处理，仍未确认亮边根因或非平行修正收益。

- 2026-11-28 P2.1e-2：针对非平行玻璃旧 Guide 的前帧命中距离近似，新增静态两界面逆解及有限面/终点当前场景验证。失败仍回退旧路径，无法直接拒绝历史；常见直角玻璃 TIR、多层透明及动态法线未覆盖，亮边与滞后待实测。

- 2026-11-28 P2.1e-1 反馈：边缘微弱亮边、侧面折射滞后仍在。旧回退使用当前 hitT 与近似上一帧方向，可能导致时域错误；截图不能区分真实光学高光与历史残留。回退诊断视图非正常 RR 输出。优先非平行逆解，待 RR 正常画面对照及回退颜色，未修复。

- 2026-11-28 P2.1e-1：旧透射 Guide 在 TIR 界面提前终止；新增一次内部反射后的有限探测与两帧光学校验，复杂出口/透明终点回退。真实前帧遮挡未验证，玻璃边缘亮纹是否改善待实测，不能认定已修复。

- 2026-11-28 P2.1d 实测有效，玻璃后镜面实体/天空清晰；玻璃后玻璃边缘仍有亮纹。现有 TIR Guide 提前终止、非平行出口及第二层玻璃回退是待验证候选，尚未区分真实高光与 RR 误差；P2.1e 优先诊断及有界内部反射。

- 2026-11-28 P2.1d：针对玻璃后 bounce+1 镜面续段未覆盖，采用有界的确定性 Guide 探测，单平行板与镜面链组合生成终点 Guide，保留原辐射及回退。混合双层辐射、非平行/TIR、后续透明终点及亮纹成因仍待实测，不标记已修复。

- 2026-11-28 P2.1c-1 实测：法线平滑有部分收益（正面清晰），侧面和镜面/透明组合仍模糊，边缘亮纹未消失。确认 PSR 不覆盖玻璃后的 bounce+1 续段；侧面回退类别及亮纹来源未确认，优先单板透射后确定性镜面链实验，不宣称已修复。

- 2026-11-28 P2.1c-1：Normal Map 隔离开关与回退原因细分已实现，默认保留原画质。待 A/B 验证是否能改善凹凸染色玻璃；透明后方金属高光、复杂透明层及真实亮纹尚未解决。

- 2026-11-28 材质包对照提示 Normal Map 与染色玻璃模糊相关。确认玻璃 payload.normal 为扰动法线，平行板出口判定也使用它；尚未确认每种回退原因。直视中心黑色仅代表新版未应用，旧透射 Guide 仍存在。透射后金属/透明层亮纹待区分实际高光与 RR 历史误差。

- 2026-11-28 P2.1b：染色玻璃仍模糊，镜中诊断图品红与青绿混杂；普通玻璃基本正常。疑吸收后的亮度阈值或界面限制导致回退，但当前颜色合并多个分支，不能确认根因。P2.1c 优先细分诊断，再做染色光路权重优化。

- 2026-11-28 P2.1b：直视染色玻璃原 Guide 使用真实透射终点及近似运动；新增可独立测试的两帧表观位置修正，复用原探测。强吸收/混合光路仍可能使透射 Guide 与总辐射不一致，待实机对照，不标记已修复。

- 2026-11-28 性能复测：P1.1 全开 30 FPS、全关 30–31 FPS，P2.1a 开关均基本一致。未复现版本间明显性能下降，暂缓 Shader 变体拆分；先前 34→29 FPS 原因仍未确定，染色玻璃模糊仍未解决。

- 2026-11-28 P2.1a：染色玻璃移动时直接与镜中均模糊，天空交界/斜视稳定、颜色正常。直接玻璃 Pass A 未采用新平行板模型，镜中强吸收玻璃可能回退；待调试确认。FPS 34→29 且运行时关闭未恢复，疑间接 Shader 固定成本或反弹/场景差异；静态 SPIR-V 指令增多不等于实测 GPU 开销，先对照旧包再定位。

- 2026-11-28 用户实测最大反弹 4→8 后黑色倒影移向更深层，支持预算截断解释；保留预算策略。P2.1a 针对玻璃随机光路导致的潜在 Guide 跳变，独立探测稳定主导光路并保持原辐射估计，复杂光路回退；画质/帧时待实测。

- 2026-11-28 P1.1 实测有效；多次镜面反射后全黑，源码在最大反弹预算处停止继续追踪，纯 delta 镜面可能没有局部辐射贡献。当前为合理解释而非已复现实机结论；建议提高反弹次数并对照 PSR 关闭。用户确认 P0.5 后原镂空问题消失，P0.4b 不再作为必要修复，保持默认关闭。

- 2026-11-28 P1 实测有效，反射级数多时仍不稳定。P1.1 提供多级开关与可调级数，保留深链回退；针对发光终点的原有回退增加独立实验开关，不将 HDR 辐射写入 albedo。玻璃/水与真实轮廓走样仍待研究。

- 2026-11-28 P0.5 用户反馈明显改善。镜中镜、玻璃和自发光方块仍波动。P1 优先修正确定性多镜面链的终点回退及轮盘赌随机终止；发光与透明终点独立处理，不将当前改动视为完整修复。

- 2026-11-28 P0.4b 用户实测：覆盖率过滤差别不大，天空背景下方块、树叶轮廓波动更强。P0.5 尝试消除实体与天空终点之间不必要的物理镜面 Guide 回退，使用方向无穷远天空 Guide；真实遮挡、动态云和时域画质仍待验证。实验记录见 docs/research/PSR_EXPERIMENTS.md。

- 2026-11-27 P0.4b：地形 any-hit Mip 0 单点阈值可能导致植物亚像素镂空跳变；实验用 ray cone 足迹四点二值覆盖率，默认关闭，禁止与 OMM 同时生效（OMM 会绕过 any-hit）。拒绝全图集/无效 UV，阴影仍原判定。16 组覆盖率及既有回归通过；随机可见性可能增加噪声、成本或边缘色偏，真实轮廓走样不会由此消除，仍待实测。

- 2026-11-27 P0.4a 实测：植物反射明显改善，仅方块轮廓轻微波动；暂不将真实亚像素走样标为已修复。

- 2026-11-27 用户反馈 P0.3 普通方块轮廓细微闪烁无明显改善，SPP/质量档对照也无明显收益。P0.4a 修正薄片 SSS 被一律拒绝的限制；现对真实不透明终点保留同一表面 Guide，新增成功黄绿色。已确认地形 any-hit 始终 Mip 0 硬阈值，closest-hit 使用 ray cone LOD；植物镂空边缘走样及覆盖率过滤仍待独立实验，不能据 CPU 测试认定画质修复。

- 2026-11-27 P0.3：独立反射 Guide 探测与实际着色光路存在射线方向量化、起点及命中差异，尤其可能影响远处边缘。PSR 改用 Pass B 的实际确定性镜面反弹及终点 payload，一次提交六项 Guide，异常终点保留原值；22+12 组 Slang CPU 检查及 796 组 DH Guide 回归通过。该修正不消除真实亚像素遮挡、SSS、透明和镜面链回退，仍待游戏动态 A/B 验证。

- 2026-11-27 P0.2 用户实测：普通倒影移动稳定性改善且优于 PSR 关闭，回退视图大面积绿色；远处方块边缘及反射植物、玻璃、镜中镜仍强烈波动。亚像素遮挡、镂空/SSS、透明与多级 delta 回退为待验证原因；未确认整项修复，优先继续光路一致性诊断。

- 2026-11-27 用户实测：P0 开启后移动时镜中图像波动增大，静止清晰，遮罩黑白混杂跳动。旧终点粗糙度/金属度硬阈值及独立 Guide 与辐射光路差异为待验证原因；P0.1/P0.2 增加拒绝原因视图并放宽阈值、对齐探测参数。静态数值检查不等同于画质验证，仍需同镜面同轨迹 A/B；P0.3 共享真实路径命中待定。

- 2026-11-27 PSR P0：原普通 Guide 描述金属镜面而非反射虚像，可能造成倒影历史匹配错误。现仅对单次纯金属 delta 镜面与有效粗糙非金属终点替换 Guide，投影异常、玻璃、水、天空、镜面链等回退。共享物理 Guide 的其他功能启用时禁用实验路径。19 组 Slang、796 组 DH Guide、4 个 SPIR-V 变体通过；尚无实机拖影或性能改善结论。

- 2026-11-27 26.3 反射 Guide 子问题：探测 hitT 相对于偏移起点，原重建遗漏偏移；天空用百万格有限点会引入虚假视差。修正为实际命中点的两帧虚像重投影，天空用 w=0 方向；无效投影及 RG16F 溢出返回零。10 组 Slang 数值和 796 组 DH Guide 回归通过。旧 DH 接口平面脚本在前置 LOD ABI 断言处失败，尚未验证该组；未确认 WG-056 整体修复，折射与暗部仍待实机排查。

- 现象：水面倒影、透明物体后的场景和暗处局部光照在移动时发糊或变化，静止片刻后清晰；提高每像素采样数主要增加负载。
- 已确认：当前主视线及其 DLSS 运动 Guide 固定为每像素一次，采样数只重复后续路径；本机配置关闭景深、使用手动曝光，启用 DLSS 光线重建与帧生成。既有玻璃拖影见 WG-006。
- 诊断：视频设置增加光线重建和帧生成开关，供同场景分别排除生成帧与时间重建；修正采样数说明。关闭光线重建时会用原生分辨率显示未降噪的光追画面，不能当作推荐画质设置。
- 用户反馈：关闭光线重建后噪点严重，无法正常游玩；此开关仅保留诊断用途。后续统一排查反射/透射运动 Guide、透明物输入和暗部局部采样，再考虑可调的运动场景画质档。暂不添加无法真正控制 DLSS 历史权重的滑杆。
- 验证：65 项 Java 测试、Shader 编译与 SPIR-V 验证通过，诊断包已部署；水面运动 Guide、折射 Guide 和低照度重建各自的贡献待游戏内对照，尚未声称修复画质。

## WG-058：飞到云层上方后地面日照突然增强

- 现象：地面站立时云遮太阳呈阴天；飞过云顶后，云下地形立即变亮。
- 原因：全局直射光的云层透射率从相机位置朝太阳采样；相机在云顶上方时光线不穿云，地面却复用该结果。
- 旧版缓解：曾改为从固定云底下方高度采样，消除飞越云顶时的亮度翻转；仍是全局值，未解决 WG-059。现已被 WG-059 的逐着色点云影取代。
- 验证：完整构建和 65 项 Java 测试通过，游戏内天气与高度切换待复测。

## WG-057：体积云分层且俯视地形时漏绘

- 现象：斜视云层呈水平薄片；飞到云层上方看向地形时云消失。
- 原因：初版在固定高度轮廓中只用 8/12/16 个等间距样本；云仅写在 sky-miss 着色器中，地形先命中时不会绘制云。
- 修正：大型云形固定于世界 X/Z，云顶高度随云团密度变化；倾斜视线自适应增加采样并淡出远处云层。相机到地形首段也积分同一云介质，按透射率合成到地形前。
- 验证：完整构建和 65 项 Java 测试通过，游戏内分层、云顶和帧时待复测。

## WG-055：自动景深被准星前的雨丝瞬间拉焦

- 现象：雨丝经过准星时，景深会突然聚焦到近处；额外的 X 缩放复位键与 C 键的切换行为重复。
- 原因：自动景深只读取准星中心一个深度值，近处雨丝可占据该像素。
- 调整：使用中心及四个对角邻点的深度中值，抑制孤立近处雨丝；雨柱半宽再从 `0.20` 收到 `0.12` 格，移除重复的 X 键绑定。雨丝覆盖整个采样区域时仍可能拉焦。
- 验证：65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；雨天跳焦与雨丝外观待游戏内复测。

## WG-054：雨丝近看呈宽而长的矩形条

- 现象：雨点近看像较宽的长方形雨条。
- 原因：每个雨柱由半宽 `0.35` 格的交叉面组成，雨纹理高度坐标每格仅变化 `0.25`，原版雨纹理中的亮纹被放大。
- 调整：只对雨收窄到半宽 `0.20` 格，并将纵向纹理密度提高到 `0.45`；雪的几何与动画保持不变。
- 验证：更新雨雪几何回归断言，65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；实机外观待验证。

## WG-053：远景微缩背景过糊、近景轮廓生硬

- 现象：固定焦距不易对准远处目标，整片树林与天空失焦过强；改变原有采样质量，轮廓观感差别仍小。
- 原因：对数距离差持续增大远景模糊半径；单次同深度采样会排除前后景混色，但无法让近处失焦物体的弥散圆覆盖自身轮廓外。
- 调整：用有界逆距离响应控制远景模糊，单独采样更近且失焦的邻近表面，增加可调的前景扩散质量；提供缩放键＋Shift＋滚轮对焦。
- 验证：65 项 Java 测试、Shader 编译与 SPIR-V 验证通过；视觉效果和帧时待实机验证。

## WG-052：景深物体边缘出现闪烁噪点

- 现象：前后景交界的细边和角落出现颗粒，镜头运动时闪烁；远景微缩模式更明显。
- 原因：原模糊盘每像素仅 `8/16/24` 次随机角度采样，且只排除远景样本，允许前景颜色混入失焦背景；显示分辨率颜色与渲染分辨率深度在轮廓处也可能错位。
- 缓解：采样改为固定的成对对称圆盘，双向筛除大深度差样本；提供 `32/48` 次高采样档位。尚不能排除深度分辨率差异造成的全部细边伪影。
- 本轮改动（2026-09-29，由 Reasonix 实施）：按本条目原因重写 `display.comp` 的景深采样与权重——颜色/反向深度改为逐样本双线性、加入亚像素弥散圆下限、模糊半径改由邻域扩散弥散圆驱动、权重改为相对弥散圆的平方双边权重加自采样能量补偿、采样核改为逐像素哈希的黄金角螺旋。对称圆盘与深度差阈值筛选均被替换。因该 pass 在 DLSS-RR 之后没有时间累积，采样核保持时间固定；静止画面应稳定，运动时的残余表现与新引入的过渡区空间颗粒待实机判定。
- 本轮追加（2026-09-29，由 Reasonix 实施）：用户实机反馈"边缘仍闪烁，但过渡好转"。定位到残余闪烁主因是扩散搜索对薄几何的漏检——叶片/草丛只占搜索圆盘面积约 2%，旧的双线性稀疏搜索经常完全采不到它，模糊半径因此在 `0.56 px` 与最大半径之间逐帧跳变（"软化判定"实测无效，因为漏检时样本自身的 CoC 也是背景的小值）。改为最近深度纹素单次读取（`sceneDepthNearest`），同开销下把扩散档位加密到 `16/32/64/96/256/480` 次；合成场景亚像素平移测得极端帧间差 `0.0882→0.0460`、p90 `0.0270→0.0202`。同时修正"远景微缩"的弥散圆上限：原硬编码 `12/24` 像素与显示分辨率无关，换分辨率或窗口尺寸会单纯改变微缩强度，现按显示短边缩放（`12 px @ 1080p`，近处 2 倍）。
- 本轮修复（2026-09-29，由 Reasonix 实施）：用户进一步反馈"大于聚焦距离处调高景深采样可缓解轮廓内噪点、但仍有边缘闪烁；低于聚焦距离处边缘闪烁严重，另有一圈噪点轮廓、轮廓内一层薄膜，以及薄膜与外圈之间的分割线，拉高采样也不能缓解"。定位为深度 guide 的采样方式：DLSS-RR 下 guide 是渲染分辨率，一个纹素覆盖多个显示像素；gather 的中心深度若用最近纹素，近景失焦轮廓内会有连续一段像素继承到背景纹素深度、被判为合焦并返回未模糊的原色，从而形成薄膜与硬分割线，并随镜头逐帧跳变——这与采样数无关，正是"拉高采样无效"的原因。中心深度改用双线性读取；0.5 倍渲染分辨率的合成场景实测帧间差平均 `0.0121→0.0033`、极端 `0.2476→0.0791`。扩散搜索保持单纹素读取：实测其采样方式与密度（单纹素 32 次、双线性 8/16/32 次）对帧间差没有影响，瓶颈在主盘 gather。
- 本轮实现（2026-09-29，由 Reasonix 实施）：用户确认中心深度双线性后"稍微软了点但很微小，边缘还是噪点+闪烁"，要求上时间累积。按本条目早先的判断实施独立历史累积：采样核改为逐帧旋转（黄金比 + R2 低差异序列；固定核会让噪声冻结在画面上，累积将完全无效），与重投影后的上一帧历史按 `0.1` 权重混合。重投影复用世界着色器生成运动矢量的同一构造（上一帧 view-projection × 当前 clip 位置 + 相机位移项），历史只在重投影越界、落到相机之后、或逆距离相对差 `>0.08`（换到别的表面）时丢弃。`RtComposite` 新增两张显示分辨率 `RGBA16F` 乒乓历史图（rgb=颜色，a=解析时用的中心深度），每帧交换并刷新绑定；`RtDisplayPipeline` 的 push constant 由 40 字节扩到 128 字节，描述符由 5 个绑定扩到 7 个。0.5 倍渲染分辨率的合成场景实测帧间差平均 `0.0140→0.0043`，历史接受率 `99.3%`（深度拒绝在轮廓处不过度激进，依赖的正是双线性中心深度）；抖动经核对逐帧去相关。
- 本轮修复（2026-09-29，由 Reasonix 实施）：用户报告"移动时严重拖影、静止转动视角正常"，另有一条规律"越接近聚焦位置边缘闪烁越严重"。按用户要求先做网络调研，TAA 综述指出纯旋转的重投影与深度无关、平移则完全依赖深度/位移，任何误差都会变成错误的历史取样——正好对应"只有平移出问题"。复查代码后确认重投影存在数学错误：反投影结果 `h = inv(curViewProj)·clip` 是齐次点，真实位置为 `h.xyz/h.w`，先前把相机位移加在齐次点上再乘 view-projection，等于把位移项乘了 `1/h.w`（即乘上距离）。解析验证：2 格处历史错位约 `38` 像素、5 格约 `61`、20 格约 `72`、100 格约 `75`，1 格处 `h.w = 1` 恰好抵消、纯旋转位移项为 0——与用户观察完全一致。改为分两步计算（反投影 → 透视除法 → 加位移 → 乘上一帧 view-projection），修正后误差 `0.0000` 像素。"越接近焦平面越闪"另有原因（焦平面附近真实弥散圆仅亚像素，但扩散搜索会把它拉到远处失焦物的半径，盘半径在 0.56 与最大值之间跳变），尚未处理，待修复拖影后重新评估。
- 本轮修复（2026-09-29，由 Reasonix 实施）：用户报告"两种模式拖影都减轻但仍不能正常游玩，夜晚尤其差"，并建议参考 ITRP。核对 ITRP 的架构：它的 DOF 并不自行累积，而是把结果交给下游自研 TAA 统一累积整幅画面，因此天然具备含物体运动的运动矢量、邻域颜色钳制与深度拒绝三样；我们受 NVIDIA 约束把 DOF 放在 DLSS-RR 之后、无法借 RR 的历史，只能做"DOF 专属历史"，此前只用相机运动重投影，完全没有动态物体补偿。本轮补齐两点：(1) 重投影改用 `gMotion`（与 RR 同一张图、含 `gv_motionObjDisp` 物体位移、与 RR 输出天然对齐），push constant 由 192 缩回 56 字节、描述符增至 8 个绑定；(2) 加入 5 点邻域颜色钳制，抑制"每帧固定偏差被累积成条带"。混合权重由 `0.1` 提到 `0.2`（约 5 帧有效窗口）以优先保证移动可用。夜晚更差的原因尚未确证，怀疑与低对比画面下点光源被拉伸更醒目、以及夜间 RR 本身收敛更慢有关，建议实测时用视频设置里的帧生成开关做对照。
- 验证：65 项 Java 测试、全 Shader 编译及 SPIR-V 验证通过；`caustica-0.4.4-dof-motion-temporal-test.jar` 已部署，SHA-256 `2D6E7D258523AF603869387836FECAAA43CBF29323CC398EEEB81BCA4EA493C4`（旧版 `dof-gather`、`dof-spread-fix`、`dof-center-bilinear`、`dof-temporal`、`dof-reproject-fix` 均已禁用）。移动拖影、夜晚表现、远景微缩表现、焦平面附近闪烁与帧时仍待游戏内验证，本条目尚未声称修复。

## WG-051：远处景深几乎看不出失焦

- 现象：准星自动对焦时，远景的景深非常弱，无法形成固定远处焦平面的微缩画面。
- 原因：反向 Z 深度在远处高度压缩，直接比较深度差得到的模糊半径过小。
- 解决：增加可选的固定远景对焦模式；由当帧投影计算焦点与远平面深度，再用去除远平面偏移后的深度比例控制失焦。原自动模式保持不变。
- 验证：65 项 Java 测试、全 Shader 编译与打包核对通过；实机效果与性能待验证。

## WG-050：连接纹理伸出源方块后仍保持干燥

- 现象：雨天实体地面已湿，向邻块延伸的连接纹理边缘仍干燥。
- 原因：雨水着色跳过所有 CUTOUT 层，地形露天采样又将外伸顶点限制在源方块范围内。
- 修复：允许实体块上的 CUTOUT 覆盖层参与湿膜与顶面积水；外伸顶点按所在邻块重新采样，不对植物或玻璃套用。
- 验证：65 项 Java 测试、完整构建与打包 Shader 核对通过；测试包已部署，游戏内画面待验证。

## WG-049：露天方块侧面完全干燥

- 现象：露天顶面已有水光，直接受雨的垂直侧面仍为干材质。
- 原因：地形露天标记与雨水着色都只允许朝上三角形。
- 修复：侧面以外侧相邻空间的天空可见性取得渐变湿润度，湿膜强度低于顶面；只在顶面计算积水和涟漪。用户指出侧面还应有雨水下流，现补充仅在降雨时向下移动的细雨痕。
- 验证：相邻侧面共享边界测试、65 项 Java 测试、完整构建通过；雨痕游戏内观感待验证。

## WG-047：ESC 暂停后出现残留模糊块或错位纹理

- 现象：暂停后返回世界会出现大块错误纹理和纯黑/紫色区域。2026-09-28 17:14 的修复版截图再次复现，缩放窗口可立即恢复；不再以“只能重启”作为复现条件。
- 原因：仍未定位。先前发现图像重建时可能复用 Vulkan 句柄、跳过描述符重绑，但修补此路径后仍会复现，不能将其认定为完整根因。
- 已尝试：设备空闲后强制失效显示、曝光、HDR 合成描述符缓存；HDR 菜单图像替换前等待旧图像使用完成并重新绑定。
- 状态：未解决；重建顺序测试和完整构建通过，但游戏内复现否定了修复结论。窗口缩放可作为临时恢复方式，后续需检查暂停/恢复时的图像绑定与同步。

## WG-048：雨天地面干湿分界呈方块硬边

- 现象：露天与遮挡处的地面湿润度在方块边界突变，形成明显干湿分区。
- 原因：地形构建时只为整个方块记录一个 `canSeeSky` 布尔值；遮挡边缘的湿膜、粗糙度与积水因此同时跳变。
- 修复：对方块角点共享的 2×2 天空可见性采样求平均，在三角形内插值露天程度，再统一缩放湿膜、积水和涟漪强度；不增加逐像素天空射线。
- 验证：共享边界和角点编码测试、64 项 Java 测试、完整构建及打包 Shader 核对通过；测试包已部署，用户反馈当前雨天过渡效果可接受。

## WG-046：浅水焦散偏弱、深水过强且水纹规则

- 现象：浅水底部亮纹不明显，深水处更抢眼；焦散呈重复网格，水面纹路和水色不够自然。
- 原因：焦散聚焦随投射深度增强，而旧浅水补偿不足；短波摆动和解析域变形幅度偏小；基础吸收与雾色偏绿。
- 修复：强化浅水聚焦但对深水偏离中性值做有界收敛，增加短波弯曲和焦散域变形；调整红/蓝吸收及水雾青色比例，不增加光追采样。
- 验证：1 格焦散峰值由约 `1.3` 升至 `1.65–1.70`，5 格峰值约 `1.97–2.09`；周期自相关由约 `0.27` 降至 `0.11`。61 项 Java 测试、全 Shader 编译、打包及单包部署通过；游戏画面与 GPU 帧时待复测。

## WG-045：雪花向上飘且过白、过实

- 现象：雪花随时间向上移动，尺寸偏大，颜色偏亮且缺少轻透感。
- 原因：雪柱把低处顶点映射到较低 V 值，与原版雪列的顶点到纹理坐标映射相反；原雪宽、亮度和随机可见率偏高。
- 修复：仅对雪反转纵向 UV 并提高 20% 纹理密度，半宽 `0.5→0.4`，近/远可见率 `0.8/0.5→0.62/0.38`，颜色调为中性灰 `(0.43,0.45,0.47)`；雨天不变。
- 验证：61 项 Java 测试、Shader 编译、实际打包 SPIR-V 与测试目录单包校验通过；游戏内观感待复测。

## WG-044：雪花沿固定平面下落且颜色纯白

- 现象：侧看雪花沿两张笔直的交叉平面移动，路径单一，白色雪片与场景光照脱节。
- 原因：每列雪仅有两张全高直立四边形，只有纹理纵向滚动；雪纹理的 RGB 直接用于着色。
- 修复：按高度将雪柱分为最多三段，借鉴 ITRP 的世界位置与时间扰动，使用各列独立相位产生连续的 X/Z 弯曲漂移；上传雪片逐顶点运动向量，保留雨柱和原纹理透明轮廓；雪色改为随光照变化的淡灰蓝。
- 验证：雪柱接缝、重基准、运动与雨柱不变性的聚焦测试，完整 60 项 Java 测试、Shader 编译与打包核对通过；实机雪天画面/帧时待验证。

## WG-043：体积光没有独立的吸收率控制

- 现象：空气及水下光束已有可见效果，但默认对比仍偏弱；现有雾强度和水体透明度滑杆会同时改变非光束画面，无法单独调节光束传播。
- 原因：定向体积散射中的视线与入射光衰减均使用固定系数，没有单独传入可持久化的吸收参数。
- 解决：新增 `0–200%`“体积光吸收率”，默认 `100%` 精确保留上一版；只调节空气/水下定向光束的散射份额与传播衰减，复用 `WorldPush.waterTuning.w`，不改变 ABI 或其他雾与水体透光参数。
- 验证：双语文本解析、58 项 Java 测试、全 Shader 编译、生成 ABI 偏移与打包后的两种介质着色器检查通过；实机画面和帧时待检查。

## WG-042：空气和水下丁达尔光束不明显

- 现象：体积光开启后，树叶/建筑间的空气光束及水下丁达尔效应均难以辨认。
- 原因：空气体积光意外受大气雾开关限制；天空射线的四次遮挡采样平均分散到 512 格，近处遮挡覆盖不足。空气和水下的定向散射系数偏低，受光与阴影区域对比弱。
- 调整：体积光独立于大气雾开关；保持四次空气遮挡采样，但按平方分层覆盖近处 96 格，远处大气雾仍完整解析积分；增强两种介质的定向散射，不提高采样次数。水下仍由水体雾气选项控制。
- 验证：58 项 Java 测试、全 Shader 编译与实际打包 SPIR-V 核对通过；游戏内树叶/窗缝、晴雨和水下光束的画面/帧时待检查。

## WG-041：水花测试包中积水不可见

- 现象：用户报告水花测试包中连先前可见的少量积水都消失；上一版湿地云层测试包曾看到积水。
- 排查：两包的实际积水 SPIR-V 相同，水花改动只在粒子路径；不能仅由包差异确定实机消失的唯一原因。现有积水路径在湿润度为零时完全跳过，低湿润度时阈值也偏高；客户端时间回拨还会清零已积累的湿润度。
- 修复：降雨即恢复原有少量积水斑块，湿润度继续驱动斑块扩展到全覆盖；时间回拨只忽略该次负增量，不清零同一地图的湿润度。保持水花与云层修正。
- 验证：新增时间回拨测试；58 项 Java 测试、全 Shader 编译及实际打包 SPIR-V 核对通过。修复包已部署；游戏内效果尚待复测。

## WG-040：雨水落地水花仍呈不透明蓝色方块

- 现象：雨丝已变灰，但地面偶尔出现明显蓝色像素块，与湿地画面不协调。
- 原因：原版雨天 `WaterDropParticle` 与水花共用 `rain/splash` 蓝色贴图，原粒子使用不透明图层；此前改色仅覆盖天气雨柱，普通粒子仍按贴图 RGB 着色。
- 修复：仅在下雨时标记水滴/水花粒子，保留贴图 Alpha 轮廓，以中性灰着色并通过现有 any-hit 随机透明度降至 30% 可见率；不改雨丝、雪片和其他粒子。
- 验证：57 项 Java 测试、全 Shader 编译及打包校验通过；修复测试包已部署，雨天实机画面和运动稳定性待验证。

## WG-039：阴雨云层无法遮住太阳

- 现象：雨天画面中的太阳圆盘仍呈完整明亮的白色方块，与周围灰云不一致。
- 原因：视线云层虽在最后合成，但太阳圆盘 HDR 亮度很高，仅乘一次云透射率后仍会被显示映射成白色。
- 修复：先单独累积太阳/月亮圆盘辐射，再按同方向云透射率的四次方合成；普通大气和云层本身继续使用原透射率，云隙中的圆盘保持可见。
- 验证：全 Shader 编译与打包检查通过；云层遮挡边缘的实机过渡待验收。

## WG-038：地面积水稀少且像贴图

- 现象：持续下雨后积水仍是少量固定斑块；地面局部只是变暗、降低粗糙度，缺少连续湿膜和明显反射。
- 原因：积水强度直接取当前雨强乘固定阈值噪声，未累计降雨时间；原法线和 `0.065` 粗糙度保留过多干燥材质特征。
- 修复：按游戏 tick 累积地表湿润度，持续大雨约 75 秒全湿、停雨约 120 秒干燥，切换地图重置；先让露天地面整体湿润，再降低积水阈值直至全覆盖。积水层进一步平整法线、降低粗糙度并保留雨时涟漪；复用 `WorldPush.waterTuning.z`，ABI 大小不变。
- 验证：新增持续降雨、停雨、重复帧和切换地图测试；57 项 Java 测试与全 Shader 编译通过。雨开始/全湿/停雨阶段的画面与 GPU 帧时待实机验证。

## WG-037：雨天进入世界后 Vulkan 设备丢失

- 现象：雨天测试包进入已有地图后连续闪退，重新进入仍复现。三份 2026-09-27 崩溃报告中两份为 `VK_ERROR_DEVICE_LOST`，另一份在地形 BLAS compacted-size 查询时收到设备丢失；GPU fault 还报告无效读取。服务端日志显示各维度区块保存完成，未发现存档损坏证据。
- 定位：问题随新增雨天地表路径出现；该路径在 closest-hit 中对积水候选像素发起内联向上光追查询。GPU fault 无法精确归因到单条 Shader 指令，因此将其作为首要嫌疑路径隔离，不能据此断言驱动根因。
- 修复：先停用崩溃包并恢复已知可用的 FPS 测试包；随后移除 closest-hit 内联查询，改由地形构建时 `canSeeSky` 标记雨区露天地面。附近屋顶变动后的下方积水可能要等下方地形重建才更新。
- 验证：修复包通过 55 项 Java 测试、全 Shader 编译与 SPIR-V 验证；打包着色器不含 RayQuery 指令，已进入地图取得雨天画面。该包现已禁用保留；后续稳定性仍需继续观察，存档未修改。

## WG-036：雨点偏蓝且露天地面缺少积水

- 现象：雨柱沿用原版雨纹理 RGB，在光追场景中呈蓝色、过密；降雨只改变天气照明和空气雾，地面仍保持干燥材质。
- 原因：雨片 closest-hit 将 `rain.png` 的颜色直接当作辐射率；实体地形命中没有消费降雨强度或检查头顶遮挡。
- 修复：雨片保留原纹理 Alpha 形状，改用中性灰、较窄交叉片和更低的近远处可见率；降雨生物群系的实体不透明朝上表面，按地形构建时的天空可见性产生世界锚定的积水斑块、反射和细微波纹。雪片、降雪生物群系不变。
- 验证：首版因 WG-037 设备丢失已禁用；后续稳定版雨天画面暴露 WG-038 湿地问题。当前 `caustica-0.4.4-rain-wet-cloud-test.jar` 通过 57 项 Java 测试与全 Shader 编译，雨天户外/屋檐下画面、运动稳定性和帧时待实机检查。

## WG-035：DLSS/窗口切换后持续低帧，POM 版本基线帧率偏低

- 现象：切换 DLSS 或调整窗口后帧率骤降；恢复原设置后仍可持续低于正常值超过 10 秒。用户报告关闭雾气后，同设置较原版约低 20 帧。
- 证据：2026-09-27 历史日志在 2560×1440 切换质量模式后连续约 30 秒为 9–10 实际渲染帧/秒；切回先前模式仍未立即恢复。新 DLSS 特性在该窗口大小仅创建一次，未见逐帧重建循环。
- 已处理：重建时 10 张图像由逐张提交并等待改为一次批量布局初始化，针对切换瞬间停顿；增加 Reflex 和 FG 的分段耗时统计以定位持续低帧。画质不变。
- 已确认的窗口路径缺陷：新交换链可能复用旧句柄，原 Reflex 缓存只按句柄比较，会跳过新对象的睡眠模式设置；现已在成功创建交换链后使缓存失效，修正版已部署，待实机验证。
- 实机复现：2560×1410 DLAA 持续约 3–5 实际帧/秒，GPU 100%、显存 7664/8188 MiB，FG 获取与插帧准备持续耗时均很小；关闭 Reflex 后仍约 90 秒保持 4 帧，排除其为该场景主因。切换前未释放旧 NGX 特性会抬高新图像分配时的峰值显存，已改为待机后先释放旧特性，效果待验证。
- 修正版复现（2560×1440）：首次均衡约 38.7 帧，质量约 14.5 帧，第二次均衡约 34.8 帧；再次进入质量及 DLAA 后，切回质量、均衡、性能分别约 6.7、11.8、16.9 帧。新包仍有高档位后无法恢复的现象，原因未确定；正在采集同一轮显存曲线。此前 7664/8188 MiB 是整机显存读数，不可直接归因于 Caustica。
- 同步采样（Windows 进程专用显存）：DLAA 2560×1410 时游戏约 6380 MiB、实际约 11 帧；20:09:18 切回质量后，前约 10 秒游戏仍约 6460 MiB、实际约 19–21 帧；20:09:30 后显存降至约 5860 MiB，帧率回升至约 25 帧。另一轮 2560×1440 也观察到切回后约 300 MiB 的短暂高位。低帧时 GPU 利用率约 100%、核心频率约 2500 MHz，故不能据此归因 Reflex 等待或明显降频；显存占用与帧率相关，但尚未证明具体驻留方或物理显存耗尽。
- 新增每次输出重建的 VMA 显存快照，分别记录旧 RT/NGX 特性释放后和新 RT 图像分配后；下次复现可与进程专用显存比较，判断是 Caustica 活跃分配还是 NGX/驱动驻留。持续低帧与基线约 20 帧差距的最终根因仍待确认。
- 验证：FPS 显存诊断包已编译并部署，55 项 Java 测试、离线 `assemble` 通过；现已禁用保留，新雨天测试包仍包含该诊断。

## WG-034：视差缝隙侧壁呈薄片堆叠

- 现象：近距离斜视高低起伏材质时，砖缝边缘出现重复台阶；侧壁像平面纹理逐层叠放。
- 原因：固定最多 `32` 步的首交点搜索会跨过高分辨率纹素；交点虽偏移 UV，着色法线仍来自平面法线贴图，未表达高度图的陡壁。
- 修复：根据 UV 射线穿越的高度纹素自适应到最多 `128` 步并增加交点细化；从交点高度梯度和真实 UV 度量计算侧壁法线，陡壁处优先使用它参与光照。
- 验证：生产 Slang `35/35`、全 Shader 编译、材质聚焦 JUnit 和 `assemble` 通过；仍需游戏内动态画面与 GPU 帧时确认。POM 不改变方块几何轮廓。

## WG-033：POM 砖缝闪纹、发白且缺少内部阴影

- 现象：移动时砖边出现细密闪纹；亮处砖缝发白、深度感弱，内部阴影不足。
- 原因：高度通道随材质页使用最近邻采样，造成视差步进的高度跳变；命中点只偏移 UV，没有高度图对主光源的遮挡或微凹陷遮蔽。
- 修复：材质页单独使用线性采样器；在命中点沿当前主光源步进高度图，遮挡值只作用于直射光，并对深缝施加有界遮蔽。颜色图采样、几何和射线拓扑保持不变。
- 证据与状态：生产 Slang 数值检查 `28/28`、全部 Shader 编译、材质聚焦 JUnit 通过；新测试 JAR 已部署，游戏内运动画面、直射光阴影及 GPU 帧时待复测。

## POM-001：资源包高度通道未产生视差

- 现象：带 LabPBR 高度图的砖石等方块只改变法线，倾斜观察仍缺少纹理凹凸深度。
- 原因：CPU 已保留 `_n` Alpha 及其 mip，但命中 Shader 未用高度修正采样坐标。
- 解决：在不透明实体地形的颜色/材质采样前执行有界 POM，按三角形 UV 导数还原视线，采用首个交点细化；共用偏移坐标并对三线性过滤的最高参与 mip 加边界保护。
- 控制：持久化开关及深度滑杆；关闭、零深度、无贴图、远处和掠射角回退；不改变玻璃、水和 cutout 的 alpha/介质交叉。
- 自动验证（2026-09-22）：`23` 项直接 Slang 数值检查覆盖平面、斜坡、首次遮挡、镜像/旋转/缩放 UV、退化几何、深度与图集边界；`29/29` 材质/POM JUnit、Java/全 Shader 编译、独立代码复查通过。全量 Java `75` 项中 `11` 项仍因既有焦散缺失 API/冻结候选失败。
- 状态：2026-09-22 测试 JAR 已部署到 `caustica_test/mods`，旧版已禁用；游戏内轮廓接缝、运动/DLSS 与 GPU 性能待验证。既有 WG-032 的未完成测试不属于此项。

## WG-031：深水过度透明且缺少独立透明度控制

- 现象：Water Fog Strength 同时改变直达透射与散射雾气，无法独立调节水底能见度；默认深水仍过度透明。
- 原因：`waterEffectiveExtinction()` 将 Water Fog 的散射系数直接加入直达消光，且 `WorldPush.waterTuning.y` 尚未发布独立透明度参数。
- 解决：新增持久化 Water Transparency `0–200%` 滑杆，通过 `waterTuning.y` 发布；水体额外消光按 `0.14 × (1 - clamp(transparency × 0.5, 0, 1))` 计算，Pass A、Pass B 与 Transmission Guide 共用该结果；Water Fog 仅控制翠绿/青蓝散射与丁达尔光束。
- 自动证据：契约先 RED 后 GREEN，锁定配置/UI/双语文本/ABI/三个消费者及 `5m/10m` 数值锚点；聚焦水体 JUnit、两份源码契约和强制真实 Shader 编译通过，ABI 保持 `672` 字节及 `384/388/392/396/400` 偏移。
- 状态：最小修复与自动验证已完成；透明度 × 深度 × 水雾的游戏内画面和 GPU 帧时仍待验证。

## WG-030：Water Fog 强度滑条未参与有效消光

- 现象：Water Fog Strength 滑条已发布，但 `waterEffectiveExtinction()` 忽略其数值，深水水底辐亮度仍占主导。
- 原因：有效消光无条件返回基础吸收，未在水体雾气开启时叠加钳制后的散射消光。
- 解决：仅在 water+fog 启用时，将 `WATER_SCATTERING_COEFFICIENT × clamp(strength, 0..2)` 加入基础吸收。
- 自动证据：波前水体/玻璃契约覆盖 helper 分支、`0..2` 钳制、透射锚点与距离/强度单调性；0.4.4 完整 JUnit `51/0/0/0`、强制 Shader 编译与完整离线构建通过。
- 状态：最小修复已实现；水雾 `0/100/200%`、深水有效透射、水色、生物群系、运动画面和 GPU 帧时仍待游戏内验证。

## WG-029：夜间仍显示水下焦散

- 现象：夜间由月亮作为 active light 时，水下焦散仍然可见。
- 原因：`waterCaustic()` 只依据焦散强度和掠射角计算，没有消费现有的太阳昼夜因子；因此 active moon 仍会驱动焦散乘数。
- 解决：钳制 `worldPush.sunDir.w` 作为太阳焦散权重；夜间权重为零时返回中性 `1.0`，仅以该权重调制最终焦散偏离，不改变月亮辐亮度、可见性或完整 NEE 项。
- 自动证据：波前水体/玻璃契约约束太阳权重、夜间中性返回、最终焦散调制，并禁止将昼夜权重乘入月光辐亮度或可见性；0.4.4 完整 JUnit `51/0/0/0`、强制 Shader 编译与完整离线构建通过。
- 状态：最小修复已实现；昼夜过渡、夜间焦散、月光照明、运动画面和 GPU 帧时仍待游戏内验证。

## WG-027：普通船内部出现紫色矩形

- 状态：用户于 2026-09-30 反馈“可以了”，船紫块修正已通过实机复测。

- 现象：普通船和箱船内部出现规则的淡紫色平面；船体其他部分基本正常。
- 原因：Minecraft 额外提交的 `RenderTypes.waterMask()` 仅用于栅格深度/水面遮罩，没有颜色纹理；RT 实体捕获却将其作为普通可见模型处理，无纹理时回退到 slot 0 方块图集并在 closest-hit 中显色。
- 修正（2026-09-30）：旧测试包按纹理路径 water_mask 判断，但 MC 26.2 的遮罩没有 Sampler0，过滤永不命中；BoatRenderer 实际调用 RenderTypes.waterMask()，并未删除此 API。现直接按该单例排除模型提交，消费 pendingOrder，避免污染下一次提交。
- 验证：真实 RenderTypes.waterMask() 提交回归在旧实现失败、修正版通过，遮罩不解析材质、不发射几何、不改变实体轮廓；71 项 Java 测试及完整构建通过，已部署 boat-water-mask-fix-test.jar，完整校验信息见 PROJECT。用户已确认船紫块修正有效；若后续复现船舱漏水，再考虑专用 RT 水面排除语义。
- 状态：根因已确认，待修复。

## WG-026：第一人称手臂和手持物品未参与光追

- 现象：手臂与手持方块仍呈现原版栅格效果，整体灰暗，与光追世界的照明、曝光和材质表现不一致。
- 原因：当前 `GameRendererMixin` 明确在世界 RT composite 完成后，将整个 `renderItemInHand` 重定向到 RGBA8 `RtUiOverlay`；该几何不进入 BLAS/TLAS，也不接受路径追踪、RT 阴影或世界曝光。
- 后续：建立独立 RT Viewmodel 层，复用原版同一次手持提交捕获姿态，以 HUD 投影和独立运动信息渲染 HDR 透明结果；RT 失败时保留原版回退。
- 状态：根因与推荐架构已确认，待设计批准和实施。

- 恢复追加（2026-10-24）：用户要求修复以前做过的手持渲染问题。历史bdf3ba6中的camera-only手持修复曾获用户确认，但在正式版回退时撤下；本次单独恢复真实姿态、HDR材质、发光状态和双手作用域，保留失败/特殊效果回退，同时带回配套法线/太阳BRDF数值修正。
- 验证追加：构建和部署成功：`caustica-0.5-hand-rt-restore-test.jar`。路由、材质隔离、投影和数值回归通过；当前分支实机手持外观与FPS待复测，原始描述保留。详见 `first-person/2026-10-24/README.md`。

## WG-025：水面波动、折射扰动与近岸焦散不足

- 现象：非倒影区域几乎看不出水波；水下物体没有明显随水面波动产生的自然折射扭曲；近处水底缺少焦散亮纹。
- 原因：0.4.2 焦散只复用偏长的基础十二层波，缺少能在水底形成细密、交织脊线的独立短波结构；Jacobian 差分尺度又与 LOD footprint 共用，无法分别控制聚焦估计和远距过滤。
- 解决：0.4.3 保留水面十二层波和折射八层波，另加六层仅供焦散使用的短波细节谱与解析二维 warp；基础/细节梯度先合并再统一限幅，并将 Jacobian `0.06` 与 LOD `0.06..0.28` 分离。固定 CPU 镜像回归约束脊线宽度、峰间距、密度、方向、能量、连续性和重基准不变性。
- 0.4.2 实机验收（截图观察）：失败；水底焦散仍由规则、稀疏且近似平行的亮纹/亮带构成，未形成参考图中自然、细密且交织的焦散纹理。截图本身仅证明该可见现象；上述根因由后续源码与数值分析确认。
- 状态：0.4.3 自动契约、数值回归和强制 Shader 编译通过；参考图视觉、运动稳定性和 GPU 帧时待游戏内验证。

## WG-024：水面透射与反射缺少明显深度层次

- 现象：浅水与深水区域的表面透明度接近；深水仍过度显示水底，没有像参考效果那样随光学深度增加而让反射在视觉上占主导。
- 原因：0.4.2 的 `(0.120, 0.095, 0.105)` 对绿/蓝通道吸收过强；Water Fog Strength 还把中性浑浊消光叠加到直接吸收，使水体变暗并削弱翠绿/青蓝层次。
- 解决：0.4.3 将基础吸收校准为 `(0.118, 0.052, 0.058)`；Water Fog Strength 只调节有能量上界的翠绿/青蓝散射，直接吸收保持不变。Pass A、Pass B 与 Transmission Guide 继续共享有效消光。
- 0.4.2 实机验收（截图观察）：失败；水体整体偏黑且失色，缺少参考图的翠绿至青蓝水色层次。截图本身仅证明该可见现象；上述根因由后续源码与数值分析确认。
- 状态：0.4.3 自动透射锚点、源码契约和强制 Shader 编译通过；同机位水色、生物群系与 `0/100/200%` 截图仍待游戏内验证。

## WG-023：大气雾与体积光基础标定过弱

- 现象：大气雾 `100%` 几乎不可察觉，`200%` 才勉强形成距离感；体积光柱基本不可见。
- 需求：提高合理的基础雾密度，并新增独立的“体积光强度”设置，避免用同一滑杆同时承担远景消光与光柱亮度。
- 天气与时间：清晨、雨雪和雷暴应更浓且偏灰；正午晴天应更稀薄，保持通透。
- 状态：已记录，待重新标定密度、散射强度及天气/太阳高度调制。

- 反馈追加（2026-10-24）：“当前雾气很单调并且不明显，没有雾气的感觉”，希望参考ITRP扩展。当前为单一宽高度梯度，无局部雾层/雾团；按测试配置推导，Y64晴天正午水平100格的背景透射仍为98.53%，不等于最终屏幕亮度实测。
- 源码诊断追加：雾消光包含强度×基础×天气×时段，光柱密度输入仅含天气×时段，遗漏前两项；当前参数只造成约3%差异，并非单调观感的全部原因。建议统一密度后分离基础远雾和低空层，扩展晨雨变化与局部遮蔽；尚未实施，详见 `research/fog-improvement-options-2026-10-23.md`。

- 实现追加（2026-10-24，第一批）：统一雾和光柱的两层密度，加入基准能见度、独立低空层及晨/昏/夜控制，雨雾按游戏时间平滑变化；保留四次遮挡预算，局部室内遮蔽仍待后续。
- 验证追加：构建和部署成功：`caustica-0.5-layered-fog-test.jar`。数值积分、开关及天气状态检查通过，真实雾感和FPS尚待实机验收，不将WG-023标记为视觉已解决。详见 `weather/layered-fog-2026-10-24.md`。

- 第二批反馈追加（2026-10-24）：用户认可第一批“还不错”，要求继续第二批，并“顺便加强一下夕阳的红晕”；未提供第一批同场景FPS数据。
- 第二批实现追加：可开关的世界锚定低频雾团，以及基于局部空气连通性的室内抑雾；连续角点不跨墙/玻璃混合，保留窗外雾，静止缓存复用。夕阳额外红晕可独立调节。
- 第二批状态追加：构建和部署成功：`caustica-0.5-fog-patches-shelter-sunset-test.jar`。数值与边界检查通过，整体雾感、门窗行为、运动画面和FPS待实机验收；详见 `weather/fog-phase2-2026-10-24.md`。

## WG-022：雨雪呈现规则、突兀并伴随拖影

- 雪：逐方块天气柱暴露一格间距网格，交叉 quad 与世界方格边平行；雪花过亮，应改为低对比度灰白，并打散位置、角度、尺寸、速度和摆动相位。
- 雨：原版蓝色贴图感过强、颜色突兀且遮挡视野；光追时间重建下出现拖影。目标是较细、半透明、灰白且融入阴天环境的雨丝。
- 状态：已记录，待分别检查生成分布、材质 alpha、运动信息和时间重建响应。

- 追加（2026-10-22）：用户仍觉得雨不够自然。对照本地ITRP Alpha0.8.15源码，其雨以独立遮罩低透明度合成；当前cutout的alpha只决定轮廓命中，命中后仍遮住背景并参与RR首命中。该路径差别是突兀感的优先候选，尚未通过实机消融确证；后续优先研究保留背景透射的雨层，不把降低alpha或本次调速当作已经解决。证据见 `research/itrp-rain-system-2026-10-22.md`。

- 实现追加（2026-10-22）：按用户要求参考ITRP设计，新增相机射线的受限透明雨查询：背景主命中忽略雨丝，雨查询累积软覆盖/环境色，最多混合15%，RR仍使用背景材质信息。没有复制第三方源码或贴图；尚非独立RR后雨层，移动观感和性能待实机确认。构建和部署成功：`caustica-0.5-continuous-transparent-rain-test.jar`。

- 用户反馈追加（2026-10-23）：认可上一透明雨候选整体效果（“还不错”）；本轮调整雷暴雨量与湿地边界，透明混合路径保留。

## WG-021：空气环境缺少自然高度雾与遮挡体积光

- 现象：陆地空气始终近似完全透明，远景缺少高度和距离层次；建筑遮挡太阳/月亮时也没有连续光柱。
- 原因：原路径只积分水介质，空气段没有解析消光与单次散射，且没有受限的主光可见性采样。
- 解决：0.4.1 为空气介质加入解析指数高度雾；只在首个相机空气段执行四层分层遮挡采样，使用路径 bit11 防止 Pass B、SPP 和后续反弹重复积分。大气雾、强度和体积光均由视频设置即时控制。
- 状态：契约与 Shader 编译通过；等待游戏内检查雾密度、室内外光柱、运动稳定性和 GPU 帧时。

## WG-020：RT 取消 vanilla world renderer 后雨雪不可见

- 现象：RT 接管世界渲染时，vanilla 天气绘制随 `LevelRenderer.render()` 一起被取消，雨雪完全消失。
- 原因：天气柱只存在于可变 `WeatherRenderState`，既未在取消点复制，也未进入 RT 的 mesh、BLAS 与 TLAS。
- 解决：仅在确认取消前生成不可变快照；每帧转换为重基准交叉 quad，复用粒子上传/BLAS 生命周期，使用独立 rain/snow 纹理、primary-only mask 和 stochastic any-hit alpha。
- 精度修正：逐柱 alpha 镜像 vanilla 的半径平方距离淡出，rain/snow 分别使用 `1.0`/`0.8` kind factor，柱体总宽约一方块。
- 状态：focused JUnit、天气契约、Java 与 Shader 编译通过；游戏内遮挡、视觉密度和性能待验证。

## WG-019：天气参数未改变天空与照明

- 现象：雨、雷和闪电不影响天空、天体、星空或 active sun/moon 直射光，且没有动态云层。
- 原因：`WorldPush.weather` 与 `weatherColor` 已发布，但 miss shader 和 CPU 光源强度尚未消费这些数据。
- 解决：0.4.1 Task 3 增加重基准云高、三 octave 非规则厚云和共享天气透射公式；`weather.z` 来自尊重隐藏闪电选项的真实 flash countdown。独立全值 `cloudAnchor` 保持重基准连续，CPU 镜像局部云透射以统一 NEE 与天体圆盘遮挡，并平滑淡出近水平及超远交点。
- 状态：契约、ABI 生成、Java 主代码和 Shader 编译通过；JUnit 因离线缓存缺失待验证，游戏内视觉确认待执行。

## WG-017：单点水雾遮挡把陆地树木投成水下硬剪影

- 现象：从水下观察时，陆地上的树会以完整、锐利的二维轮廓出现在水雾中，不像连续的阳光遮挡或体积光柱。
- 原因：0.3.8 对整段水体只在中点执行一次二值 `visibility()`，再把该结果乘到整段方向散射；单个遮挡点因此代表了全部水体积分。
- 0.3.9 遗留问题：三点平均仍会把同一遮挡物显示为三个错位轮廓，无法形成沿视线连续延伸的光束。
- 解决：0.4.0 改为 8 层、最大 48 方块的逐段散射积分；每层独立计算可见性和入水光程，并用逐帧分层抖动消除固定阶梯。
- 状态：契约测试、Shader 编译与独立审查修正通过；等待原场景游戏内复测和帧时测量。

## WG-018：水雾强度只增亮散射，水底仍过度可见

- 现象：0.3.9 即使水雾强度设为 `200%`，远处水底仍清晰；深水颜色偏单调蓝色。
- 原因：滑杆只乘散射辐亮度，不参与介质透射；基础吸收的蓝通道又过低。方向散射还只使用主光亮度平方根，丢失实际光色并放大弱月光。
- 解决：0.4.0 让滑杆线性增加近中性浑浊消光，统一用于 Pass A、Pass B、Transmission Guide 和太阳/月亮水下光程；基础吸收改为红最强、蓝略强于绿，散射仅来自浑浊项并保留实际主光 RGB。
- 状态：自动验证通过；等待浅水、深水、正午、月光和 `0/100/200%` 游戏内对比。

## WG-001：Pass B 天空段未经过当前介质吸收

- 现象：深水视线逃逸到天空时仍可能显示为过度透明。
- 原因：Beer-Lambert 衰减只在有限命中后执行，未命中分支提前累加天空。
- 解决：在命中/未命中分支前，以命中距离或有限 10000 方块视距统一衰减。
- 状态：已修复，待游戏内验证。

## WG-002：Transmission Guide 未按传播段衰减

- 现象：透过水和染色玻璃的重建 Guide 与实际 radiance 不一致。
- 原因：Guide walker 只在玻璃入口乘界面颜色，没有累计当前介质的距离吸收。
- 解决：每次 Guide trace 后、发布终点和更新介质栈前应用当前介质 Beer 衰减，并移除界面 tint。
- 状态：已修复，待游戏内验证。

## WG-003：动画水面法线直接扰动折射方向

- 现象：透过水体观察时出现剧烈流动、拖影和类似墨水搅动的视觉。
- 原因：高频动画法线同时参与 Fresnel、反射和 Snell 折射，给透射 Guide 与 radiance 注入时间不稳定方向。
- 解决：水体 Snell 折射使用几何法线；波浪法线保留给 Fresnel、反射和焦散。
- 状态：已修复，待游戏内验证。

## WG-004：新底座初次构建缺少本地依赖

- 现象：离线 JUnit 无法解析 5.12.2，完整构建缺少目标目录的 NGX shim。
- 原因：新底座不复制构建缓存和生成产物。
- 解决：生成目标目录 NGX shim，并完成在线依赖解析。
- 状态：已解决，完整构建通过。

## WG-005：零距离命中可能被当作天空段吸收

- 现象：介质内 `hitT == 0` 的有效命中会被按 10000 方块传播距离衰减。
- 原因：传播距离使用 `hitT > 0` 判断，而真正的 miss 哨兵是负值。
- 解决：仅在 `hitT < 0` 时使用有限天空距离，零距离保持为零。
- 状态：已修复并加入契约测试。

## WG-006：染色玻璃在移动时出现明显拖影

- 现象：静止观察时画面清晰；移动视角时，透过染色玻璃的内容出现明显拖影。
- 初步判断：玻璃透射 Guide、运动向量与 DLSS-RR 时间重建之间仍存在不一致；水体稳定折射修复没有完全覆盖玻璃路径。
- 处理：本阶段暂不修改，后续结合游戏内录像和 Guide 输出单独诊断。
- 状态：已确认存在，待修复。

## WG-007：双层水波参数尚未完成游戏内调校

- 风险：宏观轮廓和微观高光的相对强度只能通过实际画面判断，纯编译测试无法确认是否接近目标风格。
- 当前处理：微观斜率低于原短波，并保留 footprint LOD 与稳定几何折射。
- 状态：Shader 编译通过，等待游戏内静止/移动画面确认后再调参。

## WG-008：0.3.3 焦散视觉参数尚未完成游戏内调校

- 风险：三层亮纹与物理聚焦相乘后，浅水局部可能偏亮或图案密度不符合目标风格。
- 当前处理：焦散限制为 `0.35–4.0`，随水深和低太阳/月亮角度淡出，且不再由逐帧抖动方向移动图案。
- 状态：契约测试、完整构建和独立复审通过，等待浅水/深水及移动画面确认。

## WG-009：焦散前后表面路径使用了不一致的距离语义

- 现象：初版 0.3.3 的背面 SSS 路径会重复推进焦散坐标，主路径也会把抖动射线的斜距直接用于稳定方向。
- 原因：`waterCaustic` 从“水面点＋斜距”改为“接收点＋距离”后，两条调用路径没有同时转换为统一语义。
- 解决：两条路径均先以 `waterHitT × sampledLightDir.y` 恢复垂直水深，再由稳定主光方向重建水面位置。
- 状态：已修复并加入前后表面契约测试。

## WG-010：0.3.3 水下焦散呈现规则网格

- 现象：水底出现容易辨认的均匀周期网格，遮盖自然水波层次。
- 原因：三层 `sin(a)+sin(b)` 亮纹均由规则交叉波组成，再与物理 Jacobian 相乘后周期结构被放大。
- 解决：0.3.4 删除整个人工网格，只保留经过深度过滤、幂曲线柔化和限幅的物理焦散。
- 状态：自动验证通过，等待游戏内确认。

## WG-011：0.3.4 水下焦散呈现平行弯曲亮带

- 现象：俯视水面时，物理焦散形成近似平行的一条条弯曲亮带，规律感明显。
- 原因：四组宏观波方向都集中在主风向附近，Jacobian 聚焦被同向长波褶皱主导。
- 解决：0.3.5 使用两组近风向波和两组交叉涌浪，保持其他水体参数不变。
- 状态：自动验证通过，等待游戏内视觉确认。

## WG-012：0.3.5 水下焦散仍呈现会波动的规则网格

- 现象：交叉涌浪改变了亮纹方向，但大面积水底仍能辨认出整体移动和变形的规则网格，视觉单调。
- 原因：宏观波仍只有四个固定方向，微观波只使用两组交叉方向，所有波长按 `1.5` 等比递减；物理 Jacobian 会放大这些周期交点。
- 解决：0.3.6 以统一的 12 层非谐波频谱替换两个规则方向族，并为每层加入独立二维波峰弯曲及完整解析导数。
- 状态：契约测试和 Shader 编译通过，等待游戏内视觉确认。

## WG-013：短波在长帧间隔下的一阶时间回推失真

- 现象：卡顿后最短波可能跨越数弧度，一阶 Taylor 回推得到错误的上一帧法线，增加运动向量跳变和拖影风险。
- 原因：原逻辑对最长 `0.25` 秒间隔始终使用线性回推，没有考虑短波的高角频率。
- 解决：0.3.6 仅在不超过 `0.05` 秒时使用解析导数回推；更长但有效的间隔精确求值上一帧频谱。
- 状态：契约测试与完整构建通过，等待游戏内卡顿场景验证。

## WG-014：近处浅水缺少水底焦散亮纹

- 现象：中远距离焦散自然且性能可接受，但一至三格浅水的近处沙地几乎没有亮纹。
- 原因：`0.22m` 的浅水有限差分范围会过滤 0.37–0.73m 短波，同时很浅的折射映射接近单位 Jacobian。
- 解决：0.3.7 将近岸采样降至 `0.08m`，并有限增强浅水聚焦相对中性值的偏离。
- 状态：契约测试与完整构建通过，等待游戏内视觉确认。

## WG-015：水体只有单一 Beer 吸收色相

- 现象：浅水近乎完全无色，深度增加后仅向单一颜色衰减，缺少隐约绿色、温暖浅水和蓝青深水的层次。
- 原因：介质只乘 Beer-Lambert 透射，没有水段散射返回；吸收系数也主要由生物群系颜色线性反相得到。
- 解决：0.3.7 使用清水光谱吸收基线和低权重生物群系修正，并从被吸收能量中返回最多 4% 的琥珀至蓝青环境散射。
- 状态：契约测试与完整构建通过，等待游戏内视觉确认。

## WG-016：水体缺少可选距离雾与遮挡光束

- 现象：水体虽然具有深度吸收颜色，但观察水下远处时仍过于通透，且太阳/月亮入水后没有可被建筑截断的可见光束。
- 原因：0.3.7 只有无方向、无遮挡的轻量环境散射，没有视频开关和前向散射相函数。
- 解决：0.3.8 增加默认开启的水体雾气选项；复用水段透射状态，以单次中点可见性查询控制有界前向散射，同时永久保留深水吸收。相机已在水中时，Pass A 消耗的首段散射作为单次像素前缀交给 Pass B，避免朝水面观察时漏算。
- 状态：契约测试、Shader 编译与完整构建通过；等待游戏内雾密度、光束边缘和性能验证。
