# 项目来源与复制范围

2026-11-24 从同级 AutoHyb 6D 项目 `6D_dynamic_version_mfea - 副本 - 副本 (2)` 派生。复制时，来源分支为 `main`，HEAD 为 `7f9f4e17f4c6f65b86ae070501b5733011e64bfc`。新项目使用当时的工作树，包含尚未提交的研究计划、证据和报告。

## 复制范围

- 复制 Java 源码和测试、Maven 配置、运行参数、实验脚本、VS Code 配置，以及 `vault/` 中的计划、知识笔记、证据和报告。
- 原项目保留其 Git 历史、原始运行目录 `outputs/`、构建目录 `target/`、旧论文目录 `vault/Writing/` 和本地 agent 状态。继承的报告若引用旧运行现场或论文，请从原项目查阅。
- 新项目有独立的本地 Git 仓库。场景数据继续使用共享的 `../Scene`。

## 固定 seed 表

工作树已有的 `native200042` 和 `native410000` 表按原内容复制。根目录缺失的 `native290002` 和 `native270342` 表取自原项目的 `outputs/github-public-20261120/` 本地发布快照。两份文件逐字节匹配来源 Git 提交 `eded3396de26e3188173ac9d83252f40ad779e8f` 的对应文件。

`EvaluationHybTest.runSeedLogIncludesSourceTableScenePerRunAndSeed` 有一处继承的测试差异。对于场景 `500-5-0-0-24` 的 `perRun=1`，`native410000` 表中的 seed 为 `1103879922877097674`，测试断言期望 `1103879922877097654`。
