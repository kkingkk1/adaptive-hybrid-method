---
type: results-report
status: active
evidence_package: Results/Evidence/p2-progressive-pool-expansion-20261127
linked_experiments:
  - Plan/mechanisms/P0-P2-自适应父算法选择验证.md
---

# P2 首批均匀池逐臂扩库

从含 ACO 和 ABC 的五臂池出发，每轮检验新增一个候选能否提高整场合法收益。四场各五对 seed，迁移上限 12。

- **三臂先后带来正向增益。** 固定种群 SHADE、DE/rand/2 和 DE/rand-to-best/1 相对各自当轮对照的四场等权终局增幅为 +0.0505%、+0.2506% 和 +0.2057%。
- **八臂相对起始五臂在四场均提分。** 10、20、40、60 星的终局均值分别多 7.2、41.6、114.0、74.2 分。20 对为 18 胜 2 负，四场等权相对增幅 +0.5068%。
- **八臂的进程 CPU 随场景变化。** 相对起始五臂，10 和 20 星多 0.4% 和 8.9%，40 和 60 星少 0.2% 和 5.5%。
- **在八臂基础上追加 VND、OX、DE/current-to-best/1 或 DE/best/2 的等权收益均下降。**

每场五对用于筛选。保留八臂作为第二批扩库对照，并用另一批固定 seed 复验保留臂。 [逐场统计、数据与复现清单](../Evidence/p2-progressive-pool-expansion-20261127/evidence.md)
