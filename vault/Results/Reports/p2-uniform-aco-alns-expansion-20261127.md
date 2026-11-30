---
type: results-report
status: active
evidence_package: Results/Evidence/p2-uniform-aco-alns-expansion-20261127
linked_experiments:
  - Plan/mechanisms/P0-P2-自适应父算法选择验证.md
---

# 保留 ACO 后加入 ALNS 的整场筛选

在 EDA、GA、DE/rand/1、ACO 四臂均匀池加入 ALNS。四场各五个配对 seed，迁移上限为 12，单星初排和退出校准按相同父算法评估额度比较。

- **四场终局均值都下降。** 10、20、40、60 星依次少 21.0、103.2、120.8、332.4 分，20 对中只有 10 星的一对获胜。
- **整段进程 CPU 四场均增加。** 增幅为 7.8% 至 16.5%。重分配 CPU 在三场减少。
- **收益差从初排开始。** ALNS 每个起点最多执行 3 步实际评分，返回的缓存分数通过标准复评。

每场五对，用于筛选这版等概率五臂配置。扩库对照保留含 ACO 的四臂。下一个不同机制的候选是 SA，按每个实际退火步评分扣费。 [配对结果、阶段 CPU 和复现入口](../Evidence/p2-uniform-aco-alns-expansion-20261127/evidence.md)
