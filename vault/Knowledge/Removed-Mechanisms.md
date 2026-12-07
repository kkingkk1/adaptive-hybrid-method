---
type: knowledge
title: 已移除机制
project: 6d-dynamic-version-mfea
updated: 2026-12-02
---

# 已移除机制

本页记录已从主线移除、但后续容易误恢复的机制。根 `AGENTS.md` 只写当前行为；删除理由、证据入口和恢复条件放在这里。

## 内置 native410000 种子来源

- Java 入口和批处理脚本已移除该种子表选项。当前默认表为 `native290002`，内置备选表为 `native270342` 和 `native200042`。
- 复现旧实验时，使用相应的历史代码和种子表，或通过 `evaluation.seedTable.path` 指定已核验的完整历史表。种子来源与 6D 调度配置 `{4,1,0,0,0,0}` 各自独立。见[同种子配对记录](../Results/Evidence/410000-native290002-perrun0-4-20260731/evidence.md)。

## D 的整场等评估量试验

撤回 ID3 试验的 `sceneFesBudget` 开关、预算截停和末尾补足。D 恢复此前的重分配停机和校准路径。若需复核历史试验，使用[等评估量证据与当时源码](../Results/Evidence/feedback-ol-equal-fes-id3/evidence.md)。

## 3D OA1-only 单算法入口

- 已移除：`RunSingleParentConfig` 的 `{algorithmIndex,updateRatioCode,survivorStrategy}` 配置、`HybCec.singleParentMode` 和 OA1-only 执行路径。
- 当前行为：入口只接收 `{algorithmIndex}`；`TaskAllocationCoordinator` 保留动态重分配，并直接调用 `SingleAlgorithmOptimizer.optimize()`；候选使用一对一 greedy replacement。
- 证据入口：旧 OA1-only 调参与配对结果保留在 `vault/Results/Reports/` 和 `vault/Knowledge/Source-Inventory.md`，只解释历史决策，不作为新 1D 路径的收益基线。
- 恢复条件：若需要复查旧结果，应使用独立历史 checkout；不要在当前入口恢复多维兼容解析或 `singleParentMode`。

## 重分配历史中的轮换策略标签

- 已移除按迭代编号轮换 `MaxWindowLength`、`MinTaskCount`、`Random` 等标签的策略池。历史记录中的这些名称来自轮换规则，旧批次不能用此字段归因迁移成效。
- 接受迁移的轮次统一记录 `Reassigned`。实际迁移类型的效果应依据对应试探和接受记录核查。

## 初始分配按任务数切换策略

- 单配置和单算法入口原先对命令行声明的 500 项及以下任务用策略 7，其余用策略 8。移除该分支后，两个入口和 Hybrid warmup 都使用策略 8（`CompositeWithCapacity`）。
- 500 任务 / 5 星的同 seed 实跑中，有效种群均为 270，名义评估额度均为 27,000。策略 7 的收益率为 99.6365%，策略 8 为 99.4184%。这是一个种子下的观测。 [策略 7](../../outputs/initial-assignment-strategy8-20261125_205342/strategy7.properties) · [策略 8](../../outputs/initial-assignment-strategy8-20261125_205342/strategy8.properties)
- 恢复门槛前需在相同搜索额度下分别验证初始分配的影响，并查看不同种子和任务规模上的收益差。

## 初始卫星搜索按 500 项任务切换次数

- 旧规则在实际加载任务数不超过 500 时，默认每颗有任务的卫星独立搜索两次并取较优结果。已移除任务数门槛、`coord.initialEnsembleSize` 和 `autohyb.coord.adaptiveEnsemble`。
- 现在每颗有任务的卫星只做一次初始搜索，混合算法和独立单算法共用该规则。单星种子与旧版第一趟相同，为 `config.seed + satellite.getId()`。收敛记录的 `ensembleIndex` 固定为 `0`。见[协调器实现](../../src/main/java/main/TaskAllocationCoordinator.java)。
- 恢复前需用相同场景和种子，在相同总评估预算下比较多次搜索与单次搜索的收益和耗时。

## 固定混合入口单次输出重解码

- 旧版单次运行会为最终输出重解码，并将姿态转换余量计入收益。多次运行汇总评估器返回的分数。
- 已移除评估器中长期关闭的 `ENABLE_OPTIMAL_REEVAL` 和它的终局重解码分支。评估器继续使用终局排程的既有评分。
- 固定入口直接累加每次最终排程的已排任务优先级。多次运行在这些整数收益上取平均和最高值。`--record-baseline` 只计算收益口径、运行上下文和实际 seed 序列均一致时的差值。
- 复查含余量的历史记录时使用对应版本与评分口径。见[固定混合入口](../../src/main/java/main/RunSingleHybridConfig.java)。

## 跨星迁移模板

- 已移除从其他卫星的历史任务顺序构造额外种群个体的分支。旧分支只在测试里启用。正式种群继承本星上一轮的解，并保留原有随机个体位置。见[种群初始化回归](../../src/test/java/main/TaskAllocationCoordinatorMigrationTemplateRegressionTest.java)。
- 若重新考虑跨星继承，在正式调度路径用同种子、同预算比较最终整数收益和耗时。

## 重分配停滞后的二次机会

- 已移除停滞后的额外全量重算和次数控制。达到[当前早停条件](#重分配零迁移稳定窗口)时结束重分配，随即按[当前退出规则](Codebase-Overview.md#运行时开关)判断校准。
- ID3 在种子 `1138252824073983`、配置 `{2,9,0,0,0,2}`、种群 270 和名义额度 27,000 下做了一次配对检查。循环记录从 13 轮降到 10 轮，接受迁移的轮次和计数一致。最终收益从 2692 降到 2691，排入任务数从 405 降到 404。
- 恢复前需验证额外重算的收益与成本，并核对返回方案和最优分配快照。

## 重分配零迁移稳定窗口

- 已移除零迁移次数、近五轮最优收益波动和未调度数极差组成的稳定窗口，以及 `coord.zeroMigrationEarlyStopThreshold`。
- 各规模的多卫星场景统一在连续两次实际尝试重分配未刷新最优总收益时退出。刷新最优时清零，等待重分配的轮次不计入。校准时机仍按现有规则处理。见[协调器实现](../../src/main/java/main/TaskAllocationCoordinator.java)。
- 恢复前需在相同场景、种子和评估预算下比较最终收益、实际重分配轮数和耗时，验证旧窗口的独立贡献。

## 迁移试探回退到局部 HybCec

- 已移除快速修补未返回方案时调用单星 HybCec 的回退，以及该路径专用的局部额度和涨幅早停。
- 有锚点且快速修补开启时，按增量修补结果评分。其他试探直接按当前任务顺序解码评分。初始评估和完整校准使用单星优化器。见[试探评估](../../src/main/java/main/AssignmentDeltaEvaluator.java)和[无锚点回归用例](../../src/test/java/main/AssignmentDeltaEvaluatorTest.java)。
- 恢复前需选取实际会触发旧回退的输入，在同种子下比较最终收益、迁移接受结果和计算成本。

## 单星 HybCec 完整搜索的涨幅早停

- 已移除整场任务数达到 4000 后启用的单星早停。旧规则以估算代数的 20% 为窗口，最少 5 代，窗口内最优适应度涨幅小于 0.05% 时提前退出。
- 各规模的 `HybCec.run()` 统一按已有评估预算执行。见[单星搜索循环](../../src/main/java/core/HybCec.java)。
- 恢复前需在触发旧规则的场景中配对比较实际评估次数、耗时和整场最终收益。

## 迁移快修读取旧的单星排程

- 旧快修从上次保存的 `SatelliteState.bestPlan` 取序列和锚点。连续接受迁移时，旧序列可能漏掉刚迁入且仍归属目标星的任务。
- 现在按当前已接受的工作排程和试探分配构造候选序列。仍归属目标星的任务继续参与试排，移出任务的原位置也从工作排程取得。是否接受试探继续按净收益判断。见[连续迁移回归用例](../../src/test/java/main/AssignmentDeltaEvaluatorTest.java)。
- 恢复旧锚点前需证明连续迁移不会漏项，并用同种子试排和整场收益数据比较两种起点。

## 校准无条件覆盖已有排程

- 已移除即时校准和退出校准后无条件替换排程的处理。
- 校准按相同的已排任务总收益与原排程比较。提分时采纳校准排程和新单星状态，同分或降分时保留原排程与校准前的单星状态。待校准时保存最优排程及对应分配。见[协调器实现](../../src/main/java/main/TaskAllocationCoordinator.java)。
- 如需恢复无条件采纳，须在曾发生校准降分的同种子用例上验证完整调度的最终收益和返回排程所对应的分配。

## 大规模任务中途校准触发

- 已移除 `profitGain > bestTotalProfit * 0.005` 和累计最优刷新次数两类触发。旧累计次数阈值超过默认重分配轮数。
- 已移除 `4000` 任务门槛、中途校准和其专用的 `autohyb.coord.calibrationRacing`。所有规模都只在退出时校准，触发条件见[当前退出规则](Codebase-Overview.md#运行时开关)。
- 旧版退出 EDA 在迁移留下一份待校准的最优分配后，为所有有任务的卫星运行一次。当前 EDA 按历史最优分配中仍未排的已分配任务选星。复查旧版整场对照时使用归档对应的执行版本和配置。 [旧版整场对照](../Results/Reports/p2-external-comparison-20261201.md) · [定向退出 EDA](../Results/Reports/p2-no-migration-eda-probe-20261202.md)
- [仅退出校准复测](../Results/Reports/final-only-calibration-20261126.md)中，1000/10 的三对种子平均少 19.67 分，4000/40 的三对持平。旧触发规则见[历史校准消融](../Results/Reports/2026-05-19-plan-stage-details-archive.md#阶段性回答重分配校准策略消融)。
- 如需恢复中途校准，先用同场景、同种子与名义单星额度复核最终整数收益和完整运行耗时。

## 局部插入候选参数按规模和轮次切换

- 已移除 `coord.deltaFastRefineMaxCandidatePositions` 和按整场任务数与重分配轮次覆盖该值的分支。普通插入和锚点插入统一传 `3`，实际位置由基础候选和锚点合并去重后确定。
- [回归用例](../../src/test/java/main/DeltaFastRefinerTest.java)覆盖普通插入和锚点插入。恢复切换前需用相同的候选与种子验证收益和耗时。

## 重分配剪枝按场景规模开启

- 已移除目标星优先剪枝和邻接交换的 `4000` 任务门槛。`coord.reassignmentPruningEnabled` 默认关闭，仅控制目标星未提分时是否提前结束多星试排。邻接交换在所有场景按新增任务的首尾位置和前后半径定界，两个半径默认均为 `5`。见[运行配置](../../tuning.properties)。
- [多星试排回归](../../src/test/java/main/AssignmentDeltaEvaluatorTest.java)覆盖开关两态，[邻接交换回归](../../src/test/java/main/DeltaFastRefinerTest.java)核对半径内的尝试次数、排程与收益。重新引入规模门槛前，用同场景同种子验证最终合法收益与耗时。

## 单星有限候选插入的窗口预筛

- 已移除单星基础序列加待插入任务达到 4000 时的窗口预筛。旧规则在新增任务的窗口没有足够长的空档时直接将任务放到序列尾部。
- 普通插入和锚点插入均评估各自的有限候选位置。边界回归覆盖 3999 和 4000 项，并验证重新排序可以把原任务移到另一个窗口。见[回归用例](../../src/test/java/utils/PlanUtilsLimitedInsertionTest.java)。
- 恢复前需验证预筛能覆盖重新排序带来的窗口变化，并在实际触发的输入上比较合法收益与耗时。

## Delta Fast Refine 额外插入候选

- 已移除：6D 专属的额外 limited insertion 候选位置通路。
- 当前行为：delta fast refine 的 limited insertion 使用基础候选位置，以及 replacement/swap 原任务位置附近的锚点候选。
- 证据入口：`vault/Results/Reports/2026-05-19-plan-stage-details-archive.md` 和 `vault/Knowledge/Source-Inventory.md`。
- 恢复条件：作为独立 opt-in 实验分支重新引入，并重新检查 8D 语义对齐。

## 候选星卫星侧 B_j

- 已移除：候选星排序中的卫星侧 `B_j` 通路。
- 当前行为：cheap rank 使用任务-卫星配对特征和任务侧条件项；`k_sat(i,s)` 读取 `clip01(baseScore(i,s)+feedbackDelta(i,s))`。
- 证据入口：`vault/Results/Reports/2026-05-19-plan-stage-details-archive.md` 和 `vault/Knowledge/Source-Inventory.md`。
- 恢复条件：新证据证明卫星侧条件项能改善跨场景结果，且不破坏 6D/8D 语义对齐。

## 重分配 tabu 机制

- 已移除：`eval.tabuTenure`、tabu 表、blocked-history 指标、目标星回迁过滤和 tabu 写回。
- 当前行为：候选目标星选择不做 tabu 过滤。
- 证据入口：`vault/Results/Reports/2026-05-19-plan-stage-details-archive.md` 和 `vault/Knowledge/Source-Inventory.md`。
- 恢复条件：可比固定基线批次观测到 no-tabu 明确回退。

## Delta Fast Refine eligibility guards

- 已移除：新增任务数、单轮变化比例和累计变化比例 eligibility guard。
- 当前行为：这些 eligibility guard 不参与当前主线行为；相关运行时键不属于当前主线配置。
- 证据入口：`vault/Results/Reports/2026-05-19-plan-stage-details-archive.md` 和 `vault/Knowledge/Source-Inventory.md`。
- 恢复条件：guard-on vs guard-off A/B 显示稳定收益，或能阻止已确认的失败模式。
