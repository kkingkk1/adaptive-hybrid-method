---
type: experiment-evidence
experiment_id: planutils-prefilter-multiseed-20261125
date: 2026-11-25
---

# 单星窗口预筛移除的两场景配对复测

比较删除 `PlanUtils` 单星窗口预筛前后的整场优化目标值。两份运行快照的生产 Java 源文件、Maven 配置、运行配置和种子表中，只有 `PlanUtils.java` 存在差异。使用固定配置 `{2,9,0,0,0,2}`、`GREEDY` 和确定性模式。配对单位为同一场景的同一实际种子，每个 JVM 跑一次。

两场景都取 `native290002` 的 `perRun=0..4`。先核对首尾实际种子和预算，再跑中间三个索引。4000/40 的首对复用已核对的上一轮实跑，另外九对是本轮新跑。20 次运行的种子和退出状态均与记录相符。

| 场景 | 名义单星预算（种群 / FE） | 目标值均值 ± 样本标准差 | 改后胜 / 平 / 负 |
|---|---:|---:|---:|
| `4000-40-0-0-6` | 403 / 40,250 | 改前、改后均为 14,625.2054 ± 25.1833 | 0 / 5 / 0 |
| `10000-100-0-6-12` | 1,873 / 187,250 | 改前、改后均为 18,931.8151 ± 51.5141 | 0 / 5 / 0 |

目标值包含任务收益与姿态转换余量奖励。两场景的五个配对差均精确为 0，配对差均值和样本标准差也均为 0。平均收益率分别为 66.9407% 和 34.3148%，改前改后逐 seed 一致。两个场景的非零配对数均为 0，因此汇报观测差值，不计算符号检验。

单星构造回归在 4000 项时，排入任务数从 1 增为 2，整数收益从 1 增为 11。整场复测记录的是最终目标值和收益率。单星预筛触发次数和调度轨迹未采集。前期各版本先后运行，后续两份隔离快照并行运行，耗时用于描述现场运行。

- [逐 seed 数据](data.csv)与[运行清单](manifest.json)
- [种子预检](../../../../outputs/planutils-prefilter-multiseed-20261125/preflight.json)、[命令与退出记录](../../../../outputs/planutils-prefilter-multiseed-20261125/commands.jsonl)和[运行索引](../../../../outputs/planutils-prefilter-multiseed-20261125/runs.json)
- [单星边界回归](../../../../src/test/java/utils/PlanUtilsLimitedInsertionTest.java)和[批次后 Maven 验证](../../../../outputs/planutils-prefilter-multiseed-20261125/maven-after.log)
