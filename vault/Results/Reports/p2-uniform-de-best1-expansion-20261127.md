---
type: results-report
status: active
evidence_package: Results/Evidence/p2-uniform-de-best1-expansion-20261127
linked_experiments:
  - Plan/mechanisms/P0-P2-自适应父算法选择验证.md
---

# 加入 DE/best/1 的四臂均匀对照

在原 P2 四场中，各用五个配对 seed。比较三臂均匀与加入 DE/best/1 后的四臂均匀，按退出校准后的合法收益和进程 CPU 评估。迁移固定上限为 12。

- **40 星均值提高。** 四臂平均多 39.6 分，3 胜 2 负，整段 CPU 少 2.8%。
- **其余三场均值下降。** 10 星、20 星、60 星分别少 6.0、20.2、77.4 分。60 星 1 胜 4 负。
- **CPU 变化依场景而异。** 四场整段 CPU 在 −5.2% 至 +3.7% 之间。20 星同时降分和增加 CPU。

每场配对收益差的经验区间跨零。这次调整也把 DE 家族的总选择概率从三分之一提高到二分之一。当前统一对照采用三臂均匀。

[逐次收益、阶段 CPU 与复现入口](../Evidence/p2-uniform-de-best1-expansion-20261127/evidence.md)
