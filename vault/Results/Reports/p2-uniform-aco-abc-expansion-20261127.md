---
type: results-report
status: active
evidence_package: Results/Evidence/p2-uniform-aco-abc-expansion-20261127
linked_experiments:
  - Plan/mechanisms/P0-P2-自适应父算法选择验证.md
---

# ABC 作为第五臂的整场筛选

比较 EDA、GA、DE/rand/1、ACO 四臂均匀与加 ABC 的五臂均匀。四场各五对 seed，迁移上限为 12。

- **三场终局均值提高。** 10 星多 25.2 分，20 星多 14.2 分，60 星多 60.6 分。60 星五对全胜。
- **40 星均值少 4.8 分。** 该场整段进程 CPU 少 5.0%。20 星和 60 星整段 CPU 分别多 7.8% 和 2.5%。
- **10 星的计时需看逐对结果。** 整段 CPU 均值少 2.2%，其中两对的初排 CPU 波动较大。

首批共 14 胜 6 负。另换五个实际 seed 后，五臂相对四臂在四场均提分，等权增幅 0.1936%，13 胜 7 负。ABC 已保留为第五臂。 [筛选配对与 CPU 证据](../Evidence/p2-uniform-aco-abc-expansion-20261127/evidence.md) · [新种子复验](p2-progressive-pool-expansion-20261127-holdout.md)
