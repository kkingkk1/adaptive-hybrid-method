---
type: results-report
status: active
evidence_package: Results/Evidence/p2-uniform-aco-de-current-rand-expansion-20261127
linked_experiments:
  - Plan/mechanisms/P0-P2-自适应父算法选择验证.md
---

# 加入 DE/current-to-rand/1 的五臂均匀筛选

在 EDA、GA、DE/rand/1、ACO 四臂均匀池加入 DE/current-to-rand/1。原四场各用五个配对 seed，迁移上限为 12。

- **终局均值四场均下降。** 10、20、40、60 星分别少 9.8、64.8、87.2、162.0 分。20 对为 3 胜、17 负。
- **初排均值已下降。** 两组共享初始分配和种群签名，初排、退出校准的实际评估量逐对一致。
- **CPU 变化随场景不同。** 40 星整段进程 CPU 少 3.6%，其余三场整段 CPU 在 −0.5% 到 +2.5% 之间。

每场五对。加入新变体后两个 DE 的合计选择概率升至 40%，结果适用于本轮等概率池。扩库对照用含 ACO 的四臂。 [逐次结果、阶段 CPU 和复现入口](../Evidence/p2-uniform-aco-de-current-rand-expansion-20261127/evidence.md)
