---
type: results-report
status: active
evidence_package: Results/Evidence/p2-uniform-aco-sa-expansion-20261127
linked_experiments:
  - Plan/mechanisms/P0-P2-自适应父算法选择验证.md
---

# 保留 ACO 后加入 SA 的整场筛选

比较 EDA、GA、DE/rand/1、ACO 四臂均匀与加入 SA 的五臂均匀。四场各五个配对 seed，迁移上限为 12。

- **四场终局均值都下降。** 10、20、40、60 星依次少 14.8、113.2、205.6、389.4 分。20 星及以上共 15 对全部降分。
- **差距从初排出现。** 四场初排收益均值已低于四臂。SA 内部每步按实际评分扣费，尾批和缓存复评分通过预检。
- **整段进程 CPU 多 4.1% 至 8.1%。** 四场重分配阶段的进程 CPU 均值下降，整段成本仍增加。

每场五对，用于筛选本次短链 SA 的等概率接法。扩库对照保留含 ACO 的四臂。 [逐次结果、阶段 CPU 和复现入口](../Evidence/p2-uniform-aco-sa-expansion-20261127/evidence.md)
