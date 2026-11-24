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
updated: 2026-11-24
---

# Adaptive Hybrid Method

## 页面职责

代码结构与开发约定见根目录 [AGENTS.md](../AGENTS.md)。来源项目的计划、设计决策和阶段结论见 [[01-Plan|AutoHyb 6D 研究记录]]。

## 项目任务

以 AutoHyb 6D 混合元启发式框架为基础，研究多卫星成像任务调度中的自适应混合方法。现有 6D 搜索和固定配置运行入口可用于建立后续对照。

## 核心索引

- [[Knowledge/Source-Provenance|项目来源与复制范围]]
- [[01-Plan|AutoHyb 6D 研究记录]]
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

- `Plan/` 保存研究计划，包含继承的 MFEA 搜索与测试方案。
- `Knowledge/` 保存架构、来源和机制边界。
- `Results/` 保存实验证据与报告，已复制条目来自源项目。
