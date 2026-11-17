# mclhr 2.0 计划：加载器驱动（loader-driver）架构

> 状态：**v0 / v1 / v2 已完成**（2026-11，2.2.0）
> 目标版本：`mclhr 2.2.0` / `mclhr-ld-spi 2.2.0`
> 关联文档：`README.md`、`DESIGN.md`、`../docs/MCLHR-MINECRAFT.md`

## 1. 定位（不变）

**mclhr 只负责「拼接」：决定加载器的输入是什么，以及这些输入是否存在、是否完好、是否重复。**
加载器内部怎么加载、依赖怎么求、mod 之间怎么隔离，全部由加载器自己负责。

由这条定位推出四条硬规则：

1. 驱动是 **加载器家族** 的适配器，不是单个 mod 的补丁；
2. 驱动只能向共享模型 **贡献**，不能替换流程、不能否决；
3. 预检只做 **制品完整性**（存在 / 可读 / 损坏 / 声明类缺失 / 同加载器内类重复），
   不做依赖、side、能力、mod id 判定；
4. 嵌套 jar（JarJar / JiJ / Connector 内嵌 loader）永远不摊平。

## 2. 关键决策（已确认）

| # | 决策 |
|---|---|
| D1 | 驱动 = mclhr 定义接口的具体实现，挂载到 **类型化操作总线**；mclhr 通过驱动完成操作 |
| D2 | 预检只报「包/类缺失、包/类重复、包损坏」，不解析依赖 |
| D3 | 重复 mod id 不做任何处理（加载器自有判断）；只有「同一类加载器可见集合内的类重复」才报错 |
| D4 | 驱动隔离一次做到底：每个驱动独立 ClassLoader，父加载器只暴露 `com.hibernet.mclhr.ld.*` 与 JDK |
| D5 | 模块与包命名：`mclhr-ld-spi`（mclhr loader-driver api），包 `com.hibernet.mclhr.ld.*` |
| D6 | 主版本号 2.0.0：总线 + 驱动 API + 预检属于重大 API/功能变更 |
| D7 | 日志：`MclhrLog` 统一出口；宿主 sink → SLF4J（反射）→ stderr；扫描 / 加载路径必须可见，不允许静默阻塞 |

## 3. 总线语义

```
core ──dispatch(Operation<R>, DriverContext)──▶ bus ──priority 顺序──▶ driver handlers
                                                        │
                                                        └─▶ 共享 result（builder）
```

- `Operation<R>`：core 定义（`id()` + `newResult()`）；v0 只有 `ComposeLaunch`。
- `OperationHandler<R>`：驱动实现，签名 `handle(DriverContext, R)`。
- `subscribe(OperationType, priority, handler)`：驱动在 `mount(MclhrBus)` 时注册。
- `dispatch`：按 `(priority, driverId)` 排序执行，共享结果对象；返回合并结果。
- 驱动**不能** veto / 替换流程 / 跳过其他驱动；只能贡献或抛 `DriverException`。
- 失败策略：默认 fail-fast，异常携带 `driverId + operationId`。
- `handles(OperationType)` 供 core 判断是否需要驱动；没有驱动时走内置 fallback。

## 4. 预检语义（制品完整性）

输入：拼好的启动模型（classpath / modulePath / natives / mainClass / 声明类）。

| 检查 | 规则 |
|---|---|
| 存在 | 每个条目是 regular file |
| 可读 | 能被 `ZipFile` 打开 |
| 损坏 | central directory / entry 读取失败；`--deep` 做全量读取（CRC） |
| 声明类缺失 | mainClass、`META-INF/services/*` 实现类、驱动声明的类，在 classpath 并集里不存在 |
| 类重复 | **只在 classpath 内部**建索引；同名 `.class` 出现两次即报错 |

**不比较**（环境隔离）：classpath ↔ modulePath、mod jar 之间、mod jar ↔ classpath、
`META-INF/versions/**`、`module-info.class`、natives jar、平台分类 jar
（`-linux-*` / `-windows-*` / `-osx-*` / `-aarch_64` 等）。

**不做**：依赖求解、side 过滤、能力缺口、mod id 重复、版本范围、mixin 目标、加载顺序。

## 5. 驱动隔离

- 每个驱动一个 `DriverClassLoader`（child-first）；父加载器只放行
  `com.hibernet.mclhr.ld.` 前缀与 `java/javax/jdk/sun/org.w3c/org.xml`。
- 驱动看不到 core 实现类（`com.hibernet.mclhr.bus` / `.check` / `.ext` 等）。
- 驱动之间不共享静态状态；贡献对象必须是 `ld-spi` 里的类型。
- `DriverDescriptor.apiVersion` 与 `Ld.API_VERSION` 不一致 → 拒绝加载。
- 发现顺序：`-Dmclhr.drivers=<dir;dir>` → `<instance>/.mclhr/drivers` → `<mclhr-home>/drivers`；
  注册方式 `META-INF/services/com.hibernet.mclhr.ld.Driver`。

## 6. 模块布局

```
mclhr-ld-spi            驱动契约 + 总线接口 + DTO（零依赖，独立版本）
mclhr                   core：总线实现、注册/隔离、完整性检查、ext.minecraft、agent、CLI
mclhr-driver-fabric     参考驱动（v0）
mclhr-driver-forge      v1
mclhr-driver-neoforge   v1
```

core jar 内嵌 `ld-spi` 类，保证 `-javaagent:mclhr.jar` 单文件可用；
驱动 jar 只依赖 `mclhr-ld-spi` 编译，运行时由 core 的父加载器提供。

## 7. 里程碑

### v0（已完成）
- [x] `mclhr-ld-spi`：`Driver` / `DriverDescriptor` / `DriverException` /
      `MclhrBus` / `Operation` / `OperationHandler` / `ComposeLaunch` /
      `Side` / `ArtifactRef` / `LaunchInput` / `LaunchDraft` / `DriverContext` /
      `MclhrLog` / `MclhrLogger` / `LogSink` / `LogLevel`
- [x] core：`DefaultMclhrBus` / `DriverRegistry` / `DriverClassLoader`（child-first 隔离）
- [x] core：`IntegrityChecker` + `mc check`（默认随 `plan` / `run` 执行）
- [x] `mclhr-driver-fabric` 参考驱动 + `--drivers` opt-in
- [x] 验收：`build.ps1 -RunTests` 通过（含 `BusSelfTest`）；无头矩阵 **9/9 通过**
      （新增 `fabric-26.3-jij-driver` 驱动模式）

### v0 实施记录（2026-11）
- 总线：`ComposeLaunch` 单操作；`priority + driverId` 排序；fail-fast 带驱动归因。
- 隔离：`DriverClassLoader` child-first，父加载器只放行 `com.hibernet.mclhr.ld.*` 与 JDK。
- 预检：`classpath` 内部查重；`module path` 只索引声明类（Forge 的主类在模块路径上，
  不能按 classpath 判定缺失）；平台分类 jar 排除重复比较；service 实现缺失降为 WARN
  （Fabric Loader 的 tiny-remapper CLI provider 在未安装依赖里，但主路径不需要）。
- 日志：`MclhrLog` 三段落（宿主 sink → SLF4J 反射 → stderr）；扫描逐项 DEBUG、汇总 INFO。
- 验证：`fabric-26.3-jij-driver` 与内置路径产出一致（KnotServer + intermediary + 62 项 classpath）。

### v1（已完成，2.1.0）
- [x] `ApplyJvm` 操作：agent 相位走驱动（属性 / opens / exports / 额外 classpath）
- [x] `mclhr-driver-forge`：`libraryDirectory` + 额外 mod 目录的明确结论（无 `fml.modFolders`）
- [x] `mclhr-driver-neoforge`：`libraryDirectory` + `fml.modFolders`（目录展开为 jar）
- [x] 驱动默认发现：`<instance>/.mclhr/drivers` 自动加载；`--no-drivers` 回退内置
- [x] 额外 mod 目录：`mc ... --mod-dir <dir>`（Fabric / NeoForge 实跑验证，Forge 告警）
- [x] 验收：`build.ps1 -RunTests` 通过；无头矩阵 **12/12 通过**

### v1 实施记录（2026-11）
- agent：`-Dmclhr.drivers=<dirs>` → premain 加载驱动 → `ApplyJvm` → 合并进 `AgentPlan` 后应用；
  `AgentPlan` JSON 增补 `instanceRoot/versionId/side/mainClass/modDirectories` 上下文。
- NeoForge：`fml.modFolders` 实际接受 **jar 文件**（`InDevFolderLocator` 直接按文件处理），
  驱动把目录展开为其中的 `*.jar`；实跑 `[MCLHR-TEST] neoforge-mod loaded from external directory`。
- Fabric：`fabric.addMods` 接受目录；实跑外部目录中的模组（含 JiJ 嵌套）。
- Forge：1.20.1 与 26.3 的 fmlloader 都没有 `fml.modFolders`/`modFolders`，
  驱动对 `--mod-dir` 明确告警「只能物化到 mods/」，不静默忽略。
- 属性去重：驱动补充的 `-Dkey=value` 若命令行已有同名属性则不重复添加。

### v2（已完成，2.2.0）
- [x] mod 目录 catalog / 物化视图：`mc mods sync`、`--materialize`、link/copy/symlink、
      优先级、同名/重复 id 处理、状态文件、`--prune`、`--dry-run`
- [x] 驱动校验：size + SHA-256、`mc drivers --write-hashes/--verify`
- [x] 内嵌驱动：core jar 打包三个驱动（`mclhr/drivers/*.jar` + `index.txt`），
      CLI 与 agent 默认使用；内置 `LoaderKind` 分支降级为 `--no-drivers` 逃生
- [x] 验收：`build.ps1 -RunTests`（5 个自测）；无头矩阵 **14/14 通过**

### v2 实施记录（2026-11）
- catalog：Forge 1.20.1 外部目录 → 硬链接进 `mods/` → JarJar 嵌套库正常解析（实跑）。
- 状态文件 `.mclhr/materialized.json`；prune 只删哈希未变的、由 mclhr 创建的目标；
  用户改过的文件保留并告警；重复 modId 保留第一个（不做强处理）。
- 驱动默认：`--drivers` → `<instance>/.mclhr/drivers` → 内嵌；`--no-drivers` → 内置 fallback
  （矩阵新增 `forge-1.20.1-builtin` 验证逃生路径）。
- 驱动校验：内嵌驱动解压后同样计算 SHA-256，清单格式 `sha256  jar 名`。

## 8. 验收标准

- `mclhr` / `mclhr-ld-spi` / 三个驱动均为 `2.2.0`；
- `build.ps1 -RunTests` 通过（`SelfTest` / `LoaderSelfTest` / `McSelfTest` /
  `BusSelfTest` / `CatalogSelfTest`）；
- `scripts/verify-mclhr-minecraft.ps1` 14/14 通过
  （Fabric / Connector / Forge / NeoForge / 驱动 / agent+驱动 / 外部 mod 目录 / 物化 / 内置 fallback）；
- 驱动隔离可验证：驱动被隔离加载、只看到 `ld-spi` 契约；
- 预检可验证：重复类 / 损坏 jar / 主类缺失都能报错，平台分类 jar 不误报；
- 额外 mod 目录可验证：Fabric 目录、NeoForge jar 列表、Forge 物化都能真实加载；
- 文档：`README.md`、`DESIGN.md`、`../docs/MCLHR-MINECRAFT.md` 同步。

## 9. 风险

| 风险 | 缓解 |
|---|---|
| 驱动 API 过早固化 | `Ld.API_VERSION` 整数 + 拒绝不兼容驱动 |
| 隔离导致调试困难 | 异常与日志统一带 `driverId + operation` |
| 预检误报（平台分类 jar） | 明确排除规则 + `--no-check` 逃生 |
| core 内嵌 ld-spi 与独立 jar 类型身份冲突 | 父加载器只委派 `com.hibernet.mclhr.ld.*`，驱动 jar 不打包 ld-spi |
