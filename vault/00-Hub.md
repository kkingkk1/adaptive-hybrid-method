---
type: project
title: Adaptive Hybrid Method
project: adaptive-hybrid-method
status: active
tags:
  - research/project
  - satellite-scheduling
  - metaheuristic
  - optimization
updated: 2026-11-26
---

# Adaptive Hybrid Method

## 页面职责

代码结构与开发约定见根目录 [AGENTS.md](../AGENTS.md)。研究入口见下方核心索引。

## 项目任务

以 AutoHyb 6D 混合元启发式框架为基础，研究多卫星成像任务调度中的自适应混合方法。现有 6D 搜索和固定配置运行入口可用于建立后续对照。

P2 首轮整场扩库对照已完成。 [P2 对照报告](Results/Reports/p2-parent-pool-factorial-20261126.md)

## 核心索引

- [[Knowledge/Source-Provenance|项目来源与复制范围]]
- [自适应混合方法主计划](Plan/自适应混合方法主计划.md)
- [项目进展](项目进展.md)
- [[Knowledge/Codebase-Overview]]
- [[Knowledge/Source-Inventory]]
- [[Knowledge/Architecture-Deep-Dive]]
- [[Knowledge/Removed-Mechanisms|已移除机制与防回退边界]]

## 关键入口

| 场景 | 类 |
|---|---|
| 自动设计主入口 | `main.MainMFEAMOPHOA.main()` |
| 单配置复现实验 | `main.RunSingleHybridConfig.main()` |
| 多卫星协调调度 | `main.TaskAllocationCoordinator.scheduleWithReassignment()` |
| 单卫星优化器 | `core.HybCec.run()` |

## 模块依赖链

```text
main → core → strategy → algorithm → operator → common → model/utils
```

## 文件布局

- `Plan/` 保存唯一主计划及阶段和专项计划。
- `项目进展.md` 记录已试方案、效果与依据。
- `Knowledge/` 保存架构、来源和机制边界。
- `Results/` 保存实验证据与报告，已复制条目来自源项目。
