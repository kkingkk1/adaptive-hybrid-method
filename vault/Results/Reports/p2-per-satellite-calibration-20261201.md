---
type: results-report
status: active
evidence_package: Results/Evidence/p2-per-satellite-calibration-20261201
linked_experiments:
  - Plan/mechanisms/P0-P2-自适应父算法选择验证.md
---

# P2 退出校准逐星择优

## 研究问题

最终任务分配已固定时，逐星采纳校准结果能否避免好坏变化抵消，提高终局收益？

## 发现

- **同一批校准候选的三次影子对照分别多保留 15、24、74 分。** 100 星例中，整批候选因总收益下降而被拒绝，逐星合并保留了 22 颗星的改进。
- **正式链路四组配对为 3 胜 1 平。** 20 星增加 18、0 分，40 星增加 35、35 分。两场等权终局收益率提高 0.1205 个百分点。
- **正式链路每对使用相同的真实评估。** 8 份最终排程合法，配对的选臂轨迹、初始签名、重分配轮数和迁移次数一致。

## 限制

逐星合并依赖同一任务分配、同星局部约束和可加收益。测得的收益对应已有校准候选的选择。正式配对只覆盖两场各两个 seed。

## 决策

保留逐星择优，使用 `-Dcoord.perSatelliteExitCalibration=true` 显式启用。整批规则作为同期对照和默认路径。

## 下一步

已完成同执行器强单臂复核，后续沿用逐星择优的开关消融。 [强单臂复核](p2-fixed-arm-calibration-20261201.md)

## 证据

[可行性条件、配对合同与逐次数据](../Evidence/p2-per-satellite-calibration-20261201/evidence.md)
