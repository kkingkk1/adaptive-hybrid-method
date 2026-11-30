---
type: results-report
status: active
evidence_package: Results/Evidence/p2-uniform-aco-pso-expansion-20261127
linked_experiments:
  - Plan/mechanisms/P0-P2-自适应父算法选择验证.md
---

# ACO 和 PSO 的四臂均匀筛选

在 EDA、GA、DE/rand/1 三臂均匀池中，分别加入 ACO 或 PSO。原四场各用五个配对 seed，迁移上限为 12。比较退出校准后的合法收益和整段进程 CPU。

- **ACO 三场平均提分。** 20、40、60 星分别多 46.0、48.4、30.4 分，分别赢 4、4、3 对。10 星初排多 5.6 分，终局少 4.0 分。
- **ACO 增加 CPU。** 四场整段 CPU 多 3.2% 至 14.1%。增量主要落在初排。
- **PSO 四场均值下降。** 20 对仅赢 1 对，60 星平均少 332.6 分。

每场五对，精确符号检验的 Holm 校正 p 值均至少为 0.50。结果对应本次共享种群和全局 Top-N 的接入方式。继续用三臂均匀作统一对照，保留 ACO 为第四臂复验候选，暂缓当前 PSO 配置。 [逐次结果、阶段 CPU 和复现入口](../Evidence/p2-uniform-aco-pso-expansion-20261127/evidence.md)
