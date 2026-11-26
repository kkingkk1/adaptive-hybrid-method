---
type: results-report
status: active
evidence_package: Results/Evidence/id3-parent-selection-de-rand1
linked_experiments:
  - Plan/mechanisms/P0-P2-自适应父算法选择验证.md
---

# ID3 的 DE/rand/1 扩池筛选

## 研究问题

在 EDA/GA 池中加入 DE/rand/1，再用适应度信用选择父算法，能否提高固定分配下的 10 星合法收益？扩池后，信用相对同池均匀抽样还有多少收益？

## 发现

- 扩池后用信用选择，10 星合法收益均值为四组最高的 2,482.6。相对原两臂均匀高 26.4 分，4 胜、1 负。
- 均匀组加入 DE/rand/1 后，10 星合法收益均值从 2,456.2 增至 2,481.4，提升 25.2 分，4 胜、1 负。
- 信用组加入 DE/rand/1 后，均值从 2,465.4 增至 2,482.6，提升 17.2 分，3 胜、1 平、1 负。
- 三臂池内，信用组比均匀组高 1.2 分，3 胜、2 负，经验区间为 [−17.8, +17.0]。信用在同池中的额外收益仍待复核。

## 局限

五个 seed 共用 ID3 初始分配。每颗卫星独立求解已分配的任务，收益范围限于这次固定分配和单星预算。

## 决定

保留 EDA/GA/DE-rand/1 加适应度信用作为联合候选，三臂均匀作为同池对照。

## 下一步

若继续验证该方向，在同预算留出场景上比较联合候选、三臂均匀和原两臂基线。

## 证据

[DE/rand/1 配对证据](../Evidence/id3-parent-selection-de-rand1/evidence.md)
