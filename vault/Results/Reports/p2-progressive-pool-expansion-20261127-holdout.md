---
type: results-report
status: active
evidence_package: Results/Evidence/p2-progressive-pool-expansion-20261127-holdout
linked_experiments:
  - Plan/mechanisms/P0-P2-自适应父算法选择验证.md
---

# P2 保留池的新种子复验

在原四场各换五个实际 seed，按筛选顺序比较四至十臂的整场合法收益。各组初排单星额度相同，迁移上限为 12。

- **ABC 的第五臂收益在新 seed 上重复。** 五臂相对含 ACO 四臂，10、20、40、60 星终局均值分别多 8.6、12.0、37.2、1.4 分，四场等权增幅 0.1936%，20 对为 13 胜 7 负。各场整段进程 CPU 变化为 −1.4% 至 +2.4%。
- **十臂相对五臂四场均提分。** 终局均值分别多 14.2、37.4、34.2、216.0 分，四场等权增幅 0.5834%，20 对为 17 胜 3 负。整段进程 CPU 多 2.8% 至 13.2%。
- **五个新增臂的边际收益有三项保持为正。** DE/rand/2、DE/rand-to-best/1 和偏置随机键交叉在各自加入位置保持正值。固定种群 SHADE 和排名采样的等权边际增幅转为 −0.0418% 和 −0.0639%。

继续保留 ABC 和十臂组合。每场五对，结果反映这四个场景换 seed 后的重复性。逐臂结论对应各自加入时的对照池。 [逐场结果、配对差和复现清单](../Evidence/p2-progressive-pool-expansion-20261127-holdout/evidence.md)
