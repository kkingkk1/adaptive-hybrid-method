---
type: results-report
status: active
evidence_package: Results/Evidence/p2-reassignment-cap-sensitivity-20261126
linked_experiments:
  - Plan/mechanisms/P0-P2-自适应父算法选择验证.md
---

# 三臂均匀的迁移上限 8、12、16 对照

在既有的四个非饱和场景上，对每场五个同 seed 的三档运行比较最终合法收益和进程 CPU。

- **8 在 10 星省 CPU。** 相对 12 平均多 5.4 分，4 胜 1 平，整段调度 CPU 少 6.3%。20 星收益和成本接近 12。
- **8 在大场以收益换 CPU。** 40 星和 60 星的终局均值分别少 34.8 和 133.2 分，整段调度 CPU 少 6.6% 和 8.5%。60 星五对全负。
- **16 的提分幅度小。** 20、40 和 60 星分别多 17.6、12.4 和 17.4 分。整段调度 CPU 分别多 4.2%、7.2% 和 7.6%。

八项收益符号检验经 Holm 校正后最小 `p=0.50`。以 12 作为三臂跨场景的统一默认。

[逐次收益、阶段 CPU 与复现入口](../Evidence/p2-reassignment-cap-sensitivity-20261126/evidence.md)
