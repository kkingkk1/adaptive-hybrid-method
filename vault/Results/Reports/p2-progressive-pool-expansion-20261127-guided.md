---
type: results-report
status: active
evidence_package: Results/Evidence/p2-progressive-pool-expansion-20261127-guided
linked_experiments:
  - Plan/mechanisms/P0-P2-自适应父算法选择验证.md
---

# P2 第三批均匀池定向算子筛选

在当前十臂池上分别加入优先级前移、窗口稀缺前移和禁忌搬移。原四场各五对实际 seed，沿用相同单星额度和迁移上限 12。

- **两种任务前移在四场都降分。** 优先级前移等权终局收益变化为 −0.4816%，4 胜 16 负。窗口稀缺前移为 −0.5274%，2 胜 18 负。
- **禁忌搬移仅在 20 星提分。** 该场终局均值多 4.0 分，四场等权终局收益变化为 −0.3672%，6 胜 14 负。
- **整段进程 CPU 随候选和场景变化。** 优先级前移少 0.7% 至 3.3%。窗口稀缺前移和禁忌搬移在部分场景耗时上升。

三项均未达到正收益入池条件，保留十臂。结果适用于本批每场五对的筛选和这三种实现。 [逐场收益、计费和证据](../Evidence/p2-progressive-pool-expansion-20261127-guided/evidence.md)
