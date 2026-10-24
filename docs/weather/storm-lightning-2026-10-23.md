# 双倍雷暴雨与闪电材质（2026-10-23）

用户要求暴雨雨丝增加到100%，修复紫色闪电，并确认是闪电本体。继续使用 `codex/caustica-0.5-rain-streaks` / `d4d7b6c`，保留透明雨、连续雨环、湿地边界和夜间调整；未提交或推送。

## 雷暴雨量

- 额外雨群间隔改为与普通雨群相同，保持独立hash与强度淡入；完整雷暴约为普通雨两倍（相对普通雨额外100%）。原普通雨轨迹及雪不变。
- 实测测试网格：879→1765根；48格测试12223→24421根（视锥剔除前），保持普通雨14000根预算，雷暴预算为28000根。几何数量不是FPS测量。

## 闪电路径

- Minecraft26.2真实LightningBoltRenderer提交RenderTypes.lightning，其RenderSetup无Sampler0，使用冷白偏蓝顶点色与alpha；旧通用custom-quad路径把无贴图回退到block atlas slot0，再按UV采样，不能正确表达闪电。
- 在通用拓扑/贴图解析前匹配原版lightning单例，标记primitive bit26，不解析纹理或PBR。保留顶点RGB/alpha，按12×alpha编码HDR自发光；沿原有实体运动缓冲插值。
- any-hit/closest-hit在贴图读取前识别该标志。普通相机/反射可见，阴影射线忽略光束；Payload和primitive ABI不变，无新增纹理/图像/射线。
- finally恢复flags、aux、材质、纹理slot、几何桶和order。真实原版几何回调及故障回调检查验证标记不会残留到后续提交。
- 本轮沿用实体光追及全局雷光路径；顶点alpha控制发光强度，未单独模拟原版光栅多层壳的精确加法混合。实际光束外观/亮度需实机确认。

## 验证与部署

- 原版RenderType无Sampler0元数据检查通过。纯JUnit中旧通用入口受未织入Mixin访问器阻挡，旧提交检查失败；新增专用入口绕过该依赖，真实几何的顶点色、alpha、正自发光及状态恢复断言通过。这不是GPU紫色画面的离线复现。
- 完整离线构建、99项Java测试、全部22个Shader编译/SPIR-V验证通过；生产雨层和雨环检查继续通过。
- 已遍历编译SPIR-V的闪电分支：any-hit与closest-hit各4个控制块均无图像查询/采样，分支在返回或IgnoreIntersection结束；核验记录在shader-audit.json。
- 包内285个类和22个Shader与构建输出逐字节一致，版本/语言/许可/原生库及真实FG标记已核验；无原生源码改动。
- 已执行codegraph index，MCP读者锁阻挡重建；安全sync已更新新增和修改文件，未停止MCP或删除索引。
- 构建和部署成功：`caustica-0.5-storm-lightning-test.jar`；SHA-256 `F68686E24BE2B9DE51EF5F692964A105402C466628A076BC917358F83FF6F6F4`。只禁用保留旧Caustica，其他Mod/设置保持，未自动启动游戏。
- 修改前快照在 `F:\mygit\test\Caustica_n\branch-backups\2026-10-23-storm-lightning`，证据集中在 `storm-lightning-2026-10-23/`。

待实机验收：闪电本体是否恢复冷白发光、亮度与轮廓是否合适、其他实体是否正常，以及普通雨/暴雨密度差和实际FPS。构建与静态Shader核验不替代这些视觉结果。
