---
type: results-report
status: active
evidence_package: Results/Evidence/p2-exit-eda-holdout-20261201
linked_experiments:
  - Plan/mechanisms/P0-P2-自适应父算法选择验证.md
---

# P2 完整 EDA 退出校准的留出验证

## 研究问题

保留 U10 初排、重分配与逐星接受后，将退出阶段全部原预算交给 EDA，能否在未用于选择 EDA 的场景提分？

## 发现

- **四个触发退出校准的配对均提分。** 20 星提高 32、18 分，80 星提高 114、48 分。两场等权增益为 0.2041 个百分点。
- **原定 20 星的两对均未触发校准，收益持平。** 保留这两个结果后，三场等权增益为 0.1360 个百分点。
- **12 次最终排程均合法。** 所有配对的初排轨迹、重分配统计、退出起点和实际评估次数一致。正式链路重放四对，逐项复现归档结果。

## 限制

每场两个 seed。补充 20 星以是否触发校准为依据加入。两个 20 星场景实际 seed 重复，开发样本和留出样本分别报告。

## 决策

保留阶段分工。使用 `-Dcoord.exitCalibrationEda=true` 配合 `-Dcoord.perSatelliteExitCalibration=true` 和 `-Dhybcec.parentSelection=UNIFORM_POOL` 启用。旧方式继续作为默认基线。

## 下一步

冻结同约束的外部算法对照，比较整条调度路径的合法收益和时间成本。

## 证据

[全部留出单元、种子映射及计费审计](../Evidence/p2-exit-eda-holdout-20261201/evidence.md)
