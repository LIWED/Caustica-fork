# Radiance 的 DH 远景几何与 Caustica 的稳定性设计

源码基准为 Radiance `v0.1.6-alpha`、Minecraft 1.21.4 Fabric，Java 提交 `948b29a35328ee812b9aa566fc8de2789100291a`。该分支依赖的 Modrinth 版本 `jdqxJVAy` 对应 DH 3.3.1。DH 发布提交 `f0cefb7a994a670ca653e3dd52ff345275018724` 的 `coreSubProjects` 固定为 `b0a5f3506364485eb9e4cd94b5343304adb6c88c`，也是 DH Core 的 `3.3.1` 标签。以下源码证据对应这一版本组合。 [Radiance 发布记录][radiance-release] · [构建依赖][radiance-dh-dependency] · [DH 发布包][dh-release] · [DH 发布树][dh-tree] · [DH Core 标签][dh-core-tag]

原生侧核对 MCVR 0.1.6 的公开发布提交 6719d74e48e9073b5462a60b8779430150e36070。Caustica 对照为本地 codex/dh-integration 的 032a09d 及测试包 2c24e，运行在 Minecraft 26.2 和 DH 3.3.0。两款 Mod 的同场景画面和帧率尚未实测。 [MCVR 源码][mcvr-build]

## Radiance 如何从 DH 获取地形

- Radiance 在 DH 的渲染 API 初始化时绑定自己的 Vulkan wrapper，并取消 DH 的 `renderLodLayer` 和两个 fade pass。世界渲染入口调用 `Vista.render`，由 `DistantHorizonsSupport.render` 更新 DH 的渲染参数、触发兼容事件并收集地形。 [API 绑定][bind] · [地形和过渡 pass 接管][raster] · [世界渲染入口][entry] · [DH 渲染参数与事件][params]
- 网格由 DH 的 `ColumnRenderBufferBuilder.makeLodRenderData` 生成。Radiance 给同一份 `ColumnRenderSource` 提取 `VistaTerrain` 边界柱，等异步上传结束后把它挂到 `LodBufferContainer`。不足 16 格宽的柱仅提取接触 16 格网线的范围，粗柱保留完整跨度。DH 的每个四边形仍有四个顶点，wrapper 将每顶点从 16 字节转为 40 字节 PBR 数据，保留颜色、材质、光照和方向，水顶点采用固定高度偏移。 [区段构建与上传钩子][section-mixin] · [边界柱提取][columns] · [顶点转换][vertex-convert]
- 地形选择直接复制 DH 四叉树的启用节点。Radiance 对每个 enabled、已上传且带边界柱描述的容器，收集不透明和透明 VBO。提交包含 `worldVersion`、VBO 唯一 ID、区段世界原点和宽度、顶点及边界柱。VBO ID 排序后，选择变化才调用 `updateRenderList`。相机的视图和投影矩阵用于 DH 的渲染参数和事件。地形收集本身只读取区段与容器状态。 [地形选择与收集][selection] · [提交 ABI][jni] · [渲染参数与事件][params]
- Java 每个 world version 首次提交成功后复用该 VBO，失败则后续收集继续尝试。ID 收集可先于原生 BLAS 就绪。区段替换或关闭后，wrapper 释放转换副本并通知原生 invalidate。换世界、DH 渲染开关变化及资源 reload 通过 `worldVersion` 重置原生状态。DH 上传了新容器却尚无边界柱描述时，Radiance 会等它就绪再发新列表。 [wrapper 生命周期][vbo-life] · [容器替换及关闭][dh-container] · [worldVersion 重置][reset] · [列表提交条件][selection]

## DH 如何选择与切换 LOD

- 四叉树以玩家块坐标或相机整数 XZ 为中心，取决于质量衰减设置。普通视角下，它根据区段中心的 XZ 距离决定细节。启用相机缩放时，和 zoom cone 相交的区段可使用放大后的细节。DH 光栅路径对同一份启用列表再运行 `frustum.intersects`，Radiance 地形在这个裁剪之前取列表。由此推断，普通视角原地转动，且世界位置、活动区段与上传进度稳定时，视锥进出不会改动 Radiance 提交的地形 ID。 [四叉树 tick 输入][dh-tick] · [距离与缩放细节][dh-distance] · [DH 光栅视锥][dh-frustum] · [Radiance 地形选择][selection]
- DH 细分时递归检查四个子区的可渲染覆盖。可绘制的非根父节点在子区未完全覆盖时继续占有该区域，四个子区都覆盖时才让位。合并时选可绘制的父节点，再在发布后停用或删除后代。DH 在锁内交换 enabled 列表，读者在锁内复制的是区段引用，后续仍依各区段 `renderBufferContainer` 状态收集。该就绪门槛读的是 DH 已上传容器，切换至 GPU 可追踪实例还经过 MCVR。 [父子覆盖决策][dh-handoff] · [列表交换与删除][dh-swap] · [复制 enabled 列表][dh-list] · [DH 容器就绪][dh-ready] · [Radiance 地形选择][selection]

## MCVR 怎样发布和追踪远景

- **新列表全部就绪后切换光追场景。** C++ 分开维护期望 ID 列表、待建任务、已建 BLAS 和上一次发布的对象集合。GPU 构建与内存屏障记录在本帧命令中，期望列表的每个 ID 都进入已建集合后，才整体替换发布列表。删除某个旧 ID 的缓存条目时，上一份已发布列表仍持有该几何的引用。切换前可以继续追踪上一份完整的远景。换世界会清空这些状态。 [构建与整批发布][mcvr-publish] · [撤销缓存与更新目标][mcvr-queue] · [世界重置][mcvr-reset]
- **近景整列接管，交点共用所有权判定。** 一个 XZ 区块柱在各个 Y section 都有可用的原版光追几何或已知为空时才取得近景所有权。CPU 可以剔除被完全覆盖的远景几何，部分覆盖则由 any-hit 逐交点判断。不完整的近景柱有远景覆盖时，GPU 把该柱的近景实例 mask 置零。完整近景柱与远景柱相邻时，还会用两侧的边界跨度生成接缝面并屏蔽重复面。 [近景就绪][mcvr-near] · [近景实例 mask][mcvr-near-mask] · [交点所有权][mcvr-vista-shader] · [接缝生成][mcvr-borders]
- **主视线、反射和阴影共享已发布的世界几何。** Vista 将 DH 四边形制成三角形 BLAS，和原版几何一道加入顶层加速结构（TLAS）。内置 Advanced 的镜面路径直接追踪这个 TLAS，反射距离取原版和远景渲染距离两者的较大值，再扣掉已有路径长度。视距末端用 16 格范围淡出。只要山体仍在已发布场景、反射距离允许，主相机转向后也可以命中它的离屏面。阴影 any-hit 复用相同近远所有权规则。 [BLAS 构建][mcvr-build] · [合入 TLAS][mcvr-tlas] · [反射路径与淡出][mcvr-specular] · [淡出参与着色][mcvr-specular-fade] · [阴影交点][mcvr-shadow]
- **构建配额和场景大小分开。** 这里的 128 MiB 限制待建顶点队列，8 MiB 是逐帧收取构建任务的停止阈值。当前发布列表由全部就绪的选择 ID 组成，上一份列表还能持有已从缓存撤销的资源。整体等待的代价是更久的旧远景停留和新旧几何并存所需的空间。 [队列配额][mcvr-queue] · [逐帧上传和引用生命周期][mcvr-publish]

## 与 Caustica 这次环带跳变的关系

Caustica 的完整 DH 主表面可以由原生颜色、法线和深度给出。反射和阴影的世界空间三角形从当前目录单独挑选，发布上限为 200 万三角形和 2048 个实例，DH 几何内存上限为 384 MiB。当前 token 退出目录后，RtLodScene 把其几何移出候选驻留，RtLodCut 发布当帧就绪的子集。反射还可能命中屏内平面，落空后可以查询带材质的列。因此同一片水面的着色可能随可用几何和屏幕投影改变。 [当前代码与预算][caustica-budget] · [列反射路径][caustica-column] · [实机配对][caustica-turn]

Radiance 的结构能减少环带里一类切换。启用的 DH 区域在新几何就绪前仍有世界空间覆盖，主视线、镜面和遮挡读到同一次交接的几何。普通视角时视锥进出也无需改几何名单。Caustica 的 60135 和 67193 两个采样端点里，非空目标均已就绪，分别发布约 199.7 万三角形，目录中非空候选则约 4900 万估算三角形。只替换 17 个可见性标记的回放保持了同一发布集，同一反射材质页还出现命中变化。这两帧支持继续追踪几何交接以及屏内与世界空间命中间的变化，右侧跳变的逐帧触发条件仍待定位。 [实机配对][caustica-turn] · [可见性变量隔离][caustica-isolation]

对 Caustica 可迁移的是将**目标、构建完成、当前发布**分开，再按世界区域交接。某一区域由已有可用几何覆盖时，等覆盖同一范围的新一批几何就绪并满足预算后，再作为一组更新反射和遮挡所用的场景。近景主视线继续按当前可验证的所有权。11 月 2 日的本地旧粗父试验〔工作区 docs/compatibility/2026-11-02-dh-current-leaf/README.md〕曾出现粗壳抢主视线及子块无法调度，这两个故障可作为交接方案的回归用例。按区域能控制每次交接的规模，整份约 4900 万估算三角形的目录仍需做覆盖取舍。 [预算实录与配对][caustica-turn]

[radiance-release]: https://github.com/Minecraft-Radiance/Radiance/releases/tag/v0.1.6-alpha
[radiance-dh-dependency]: https://github.com/Minecraft-Radiance/Radiance/blob/948b29a35328ee812b9aa566fc8de2789100291a/build.gradle#L289-L294
[dh-release]: https://modrinth.com/mod/distanthorizons/version/jdqxJVAy
[dh-tree]: https://gitlab.com/api/v4/projects/18204078/repository/tree?ref=f0cefb7a994a670ca653e3dd52ff345275018724&per_page=100
[dh-core-tag]: https://gitlab.com/distant-horizons-team/distant-horizons-core/-/tags/3.3.1
[bind]: https://github.com/Minecraft-Radiance/Radiance/blob/948b29a35328ee812b9aa566fc8de2789100291a/src/main/java/com/radiance/mixins/mod_support/distant_horizons/DependencySetupMixins.java#L10-L17
[raster]: https://github.com/Minecraft-Radiance/Radiance/blob/948b29a35328ee812b9aa566fc8de2789100291a/src/main/java/com/radiance/mixins/mod_support/distant_horizons/ClientApiMixins.java#L9-L17
[entry]: https://github.com/Minecraft-Radiance/Radiance/blob/948b29a35328ee812b9aa566fc8de2789100291a/src/main/java/com/radiance/mixins/vulkan_render_integration/WorldRendererMixins.java#L203-L217
[params]: https://github.com/Minecraft-Radiance/Radiance/blob/948b29a35328ee812b9aa566fc8de2789100291a/src/main/java/com/radiance/client/mod_support/distant_horizons/DistantHorizonsSupport.java#L97-L138
[section-mixin]: https://github.com/Minecraft-Radiance/Radiance/blob/948b29a35328ee812b9aa566fc8de2789100291a/src/main/java/com/radiance/mixins/mod_support/distant_horizons/LodRenderSectionMixins.java#L26-L44
[columns]: https://github.com/Minecraft-Radiance/Radiance/blob/948b29a35328ee812b9aa566fc8de2789100291a/src/main/java/com/radiance/client/mod_support/distant_horizons/DistantHorizonsColumns.java#L14-L55
[vertex-convert]: https://github.com/Minecraft-Radiance/Radiance/blob/948b29a35328ee812b9aa566fc8de2789100291a/src/main/java/com/radiance/client/mod_support/distant_horizons/DistantHorizonsVertexBuffer.java#L14-L79
[selection]: https://github.com/Minecraft-Radiance/Radiance/blob/948b29a35328ee812b9aa566fc8de2789100291a/src/main/java/com/radiance/client/mod_support/distant_horizons/DistantHorizonsSupport.java#L139-L179
[jni]: https://github.com/Minecraft-Radiance/Radiance/blob/948b29a35328ee812b9aa566fc8de2789100291a/src/main/java/com/radiance/client/proxy/world/VistaProxy.java#L9-L35
[vbo-life]: https://github.com/Minecraft-Radiance/Radiance/blob/948b29a35328ee812b9aa566fc8de2789100291a/src/main/java/com/radiance/client/mod_support/distant_horizons/DistantHorizonsVertexBuffer.java#L102-L120
[reset]: https://github.com/Minecraft-Radiance/Radiance/blob/948b29a35328ee812b9aa566fc8de2789100291a/src/main/java/com/radiance/client/mod_support/distant_horizons/DistantHorizonsSupport.java#L70-L115
[dh-tick]: https://gitlab.com/distant-horizons-team/distant-horizons-core/-/blob/b0a5f3506364485eb9e4cd94b5343304adb6c88c/core/src/main/java/com/seibel/distanthorizons/core/level/ClientLevelModule.java#L113-126
[dh-distance]: https://gitlab.com/distant-horizons-team/distant-horizons-core/-/blob/b0a5f3506364485eb9e4cd94b5343304adb6c88c/core/src/main/java/com/seibel/distanthorizons/core/render/QuadTree/LodQuadTree.java#L1207-1234
[dh-frustum]: https://gitlab.com/distant-horizons-team/distant-horizons-core/-/blob/b0a5f3506364485eb9e4cd94b5343304adb6c88c/core/src/main/java/com/seibel/distanthorizons/core/render/RenderBufferHandler.java#L206-237
[dh-handoff]: https://gitlab.com/distant-horizons-team/distant-horizons-core/-/blob/b0a5f3506364485eb9e4cd94b5343304adb6c88c/core/src/main/java/com/seibel/distanthorizons/core/render/QuadTree/LodQuadTree.java#L648-741
[dh-swap]: https://gitlab.com/distant-horizons-team/distant-horizons-core/-/blob/b0a5f3506364485eb9e4cd94b5343304adb6c88c/core/src/main/java/com/seibel/distanthorizons/core/render/QuadTree/LodQuadTree.java#L372-452
[dh-list]: https://gitlab.com/distant-horizons-team/distant-horizons-core/-/blob/b0a5f3506364485eb9e4cd94b5343304adb6c88c/core/src/main/java/com/seibel/distanthorizons/core/render/QuadTree/LodQuadTree.java#L197-217
[dh-ready]: https://gitlab.com/distant-horizons-team/distant-horizons-core/-/blob/b0a5f3506364485eb9e4cd94b5343304adb6c88c/core/src/main/java/com/seibel/distanthorizons/core/render/QuadTree/LodRenderSection.java#L395-406
[dh-container]: https://gitlab.com/distant-horizons-team/distant-horizons-core/-/blob/b0a5f3506364485eb9e4cd94b5343304adb6c88c/core/src/main/java/com/seibel/distanthorizons/core/render/QuadTree/LodRenderSection.java#L357-375
[mcvr-build]: https://github.com/Minecraft-Radiance/MCVR/blob/6719d74e48e9073b5462a60b8779430150e36070/src/core/render/vista.cpp#L309-L371
[mcvr-queue]: https://github.com/Minecraft-Radiance/MCVR/blob/6719d74e48e9073b5462a60b8779430150e36070/src/core/render/vista.cpp#L415-L452
[mcvr-publish]: https://github.com/Minecraft-Radiance/MCVR/blob/6719d74e48e9073b5462a60b8779430150e36070/src/core/render/vista.cpp#L470-L542
[mcvr-reset]: https://github.com/Minecraft-Radiance/MCVR/blob/6719d74e48e9073b5462a60b8779430150e36070/src/core/render/vista.cpp#L376-L401
[mcvr-near]: https://github.com/Minecraft-Radiance/MCVR/blob/6719d74e48e9073b5462a60b8779430150e36070/src/core/render/vista.cpp#L691-L718
[mcvr-near-mask]: https://github.com/Minecraft-Radiance/MCVR/blob/6719d74e48e9073b5462a60b8779430150e36070/src/shader/world/ray_tracing/chunk_render_state.comp#L75-L101
[mcvr-vista-shader]: https://github.com/Minecraft-Radiance/MCVR/blob/6719d74e48e9073b5462a60b8779430150e36070/src/shader/util/vista.glsl#L18-L60
[mcvr-borders]: https://github.com/Minecraft-Radiance/MCVR/blob/6719d74e48e9073b5462a60b8779430150e36070/src/core/render/vista.cpp#L563-L650
[mcvr-tlas]: https://github.com/Minecraft-Radiance/MCVR/blob/6719d74e48e9073b5462a60b8779430150e36070/src/core/render/modules/world/main_render/submodules/world_prepare.cpp#L1013-L1051
[mcvr-specular]: https://github.com/Minecraft-Radiance/MCVR/blob/6719d74e48e9073b5462a60b8779430150e36070/src/shader/world/ray_tracing/internal/advanced/path/indirect/specular.glsl#L28-L58
[mcvr-specular-fade]: https://github.com/Minecraft-Radiance/MCVR/blob/6719d74e48e9073b5462a60b8779430150e36070/src/shader/world/ray_tracing/internal/advanced/path/indirect/specular.glsl#L131-L145
[mcvr-shadow]: https://github.com/Minecraft-Radiance/MCVR/blob/6719d74e48e9073b5462a60b8779430150e36070/src/shader/world/ray_tracing/internal/advanced/lighting/shadow/visibility.rahit#L19-L35
[caustica-budget]: ../../../src/main/java/dev/comfyfluffy/caustica/rt/RtLodScene.java
[caustica-column]: ../2026-11-17-dh-column-reflection/README.md
[caustica-turn]: ../2026-11-17-dh-ring-continuity/README.md
[caustica-isolation]: ../2026-11-17-dh-ring-continuity/visibility-input-isolation.json
