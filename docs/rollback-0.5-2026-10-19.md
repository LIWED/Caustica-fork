# 恢复正式0.5

2026-10-19，按用户要求停止当前ReSTIR和性能实验，恢复开发ReSTIR之前发布的正式版本。

- 当前分支：`codex/caustica-0.5-release`
- 基线标签：`v0.5`
- 提交：`54c3adcba4136dedaed8e77d088ea08346e883f2`
- 原始发布JAR：`caustica-0.5.jar`
- SHA-256：`AFD17B2E9CBF30F9BE43F0F6328A40158138D6D6F1CAC5CBE3760EBC358340E7`
- 来源：GitHub LIWED/Caustica-fork的v0.5正式Release，重新下载并与历史SHA及发布校验文件核对；非新编译替代包。

已核对版本、ZIP完整性、原生库和22个Shader。测试实例仅启用原始0.5，旧RIS测试包disabled保留，其他Mod未动。游戏设置保持原样并已备份。`build/libs/caustica-0.5.jar`同步恢复原始发布包；没有运行gradle clean。

归档位置：`F:\mygit\test\Caustica_n\rollback-backups\2026-10-19-caustica-0.5`。

- 原开发分支 `codex/water-caustics-0.4.4` 保留在bdf3ba6。
- 项目范围内的修改与新增文件共761项，已保存并校验 `development-wip.zip`，另有Git二进制diff。
- Git stash保存为 `d7bf3b59a8bc16a03e9cf94d74feef64f7939f09`，由分支 `archive/restir-wip-2026-10-19`保护；包含未跟踪文件。
- 旧build整体保存在 `build-before-rollback`，保留测试JAR、原生构建及诊断证据，避免新目录混入过期构建输出。
- `.reasonix`、`.vscode`及其他worktree未改。
- 原Bug描述和实验记录保存在归档中；回退不是对这些问题的修复。

完整文件清单、哈希、发布包验证和部署记录分别为归档内的 `manifest.json`、`release-verification.json`、`deployment.json`。

仅追加本回退说明及PROJECT/CHANGELOG/BUGS状态记录，生产源码与v0.5一致；未提交或推送到远端。需要恢复ReSTIR开发时，先保留此分支的新修改，再切回原开发分支并 `git stash apply --index archive/restir-wip-2026-10-19`，保留归档引用不删除。
