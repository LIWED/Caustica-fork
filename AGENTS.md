# Caustica 26.3 本工作区的试玩实例

2026-12-27 用户将 `Caustica-guide-status` 和 `Caustica-sodium` 的本地构建部署和回放来源切换到
`E:\Minecraft\.minecraft\versions\26.3-caustica-gpt`。以前的
`26.3-Fabric 0.19.5` 留给 Gemini 做性能对照，后续不再向该实例部署或同步配置。

沿用上级目录的构建、校验、禁用备份与回滚约定，部署路径换成新实例的 `mods`。使用
`scripts/deploy_test_mod.py` 的默认目标。自动场景回放使用新实例的存档副本。

实机测试避开其他会话的 Minecraft 客户端。启动前检查游戏进程，运行中如发现重叠，只退出自己的测试副本，弃用重叠样本。
