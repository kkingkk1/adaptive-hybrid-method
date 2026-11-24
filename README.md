# Adaptive Hybrid Method

以 AutoHyb 6D 代码为研究底座，探索多卫星成像任务调度中的自适应混合方法。现有混合配置包含六个字段。

```text
{parent1, parent2, update1, update2, operationOrder, survivor}
```

## 快速构建

需要 JDK 21 和 Maven。调度运行复用同级 `../Scene` 数据目录，也可通过 `AUTOHYB_SCENE_ROOT` 指定数据位置。

```powershell
mvn -q -DskipTests compile
mvn -q test
```

已知测试差异见[来源与复制范围](vault/Knowledge/Source-Provenance.md)。

## 运行入口

完成快速构建后，可以用固定 6D 配置运行一次小预算检查。

```powershell
$SceneRoot = $env:AUTOHYB_SCENE_ROOT
if (-not $SceneRoot) { $SceneRoot = (Resolve-Path "..\Scene").Path }
$SceneDir = Join-Path $SceneRoot "500-5-0-0-24"
$MavenRepo = Join-Path $env:USERPROFILE ".m2\repository"
$MathJar = Join-Path $MavenRepo "org\apache\commons\commons-math3\3.6.1\commons-math3-3.6.1.jar"
$JavaOptions = @(
    "-Dtuning.config.path=tuning.properties"
    "-Dautohyb.sceneRoot=$SceneRoot"
    "-cp"
    "target/classes;$MathJar"
)
$SmokeOptions = @("-Devaluation.seedTable.source=native290002", "-Devaluation.perRunStart=0")
java @JavaOptions @SmokeOptions main.RunSingleHybridConfig true true $SceneDir 500 5 "2,9,0,0,0,2" 1 16 32
```

Hybrid 按场景目录名读取固定 seed 表。`-Devaluation.seedTable.source` 选择表，`-Devaluation.perRunStart` 选择起始索引。详细约定见[主调度模块说明](src/main/java/main/AGENTS.md)。

自动设计搜索入口为 `main.MainMFEAMOPHOA`。在同一 PowerShell 会话中可用下列命令启动。

```powershell
java @JavaOptions main.MainMFEAMOPHOA
```

## 文档导航

- [项目地图与开发约定](AGENTS.md)
- [研究资料首页](vault/00-Hub.md)
- 新运行的日志和中间产物保存到 `outputs/`。
