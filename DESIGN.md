# mclhr 设计

## 定位

mclhr 只负责「拼接」：决定加载器的输入是什么，并保证输入完整、可读、不重复。

```
坐标 / 版本 JSON / 安装器 args  +  多个 store  →  启动模型（classpath / module path / JVM 环境）
                                                →  完整性预检
                                                →  加载器执行（驱动适配）
```

不负责：加载器内部的类加载、依赖求解、remap、mixin、单 mod 补丁。这些由加载器自己完成。

## 分层

```
mclhr-ld-spi     驱动契约（Driver）、操作总线接口（MclhrBus / Operation）、DTO、日志 API
      ▲
      │ 只依赖 ld-spi
mclhr-driver-*   每个加载器家族一个独立 jar（fabric / forge / neoforge …）
      │
mclhr (core)     总线实现、驱动注册与隔离、完整性检查、ext.minecraft、agent、CLI
```

## 组件

| 类 | 职责 |
|----|------|
| `MclhrLibrary` | 坐标 → 扁平文件名 / Maven 路径；`parse(...)` 支持字符串传参 |
| `MclhrModule` / `MclhrManifest` | `mclhr.json`（modules / libraries，sha1、optional） |
| `MclhrStore` | 库查找 SPI（`FlatStore` / `MavenStore`，可自定义） |
| `MclhrResolver` | 按 store 优先级查找、SHA-1 校验、缺失策略 |
| `Mclhr` | 门面：Builder、resolve、classpath |
| `ext.javafx.JavaFxSupport` | JavaFX 解析（共享库仓优先，旧 HMCL 缓存回退） |
| `ext.minecraft.*` | 版本 JSON、args 文件、启动计划、模组扫描、JarJar/JiJ 读取 |
| `bus.DefaultMclhrBus` | 类型化操作总线：按 `(priority, owner)` 执行处理器 |
| `bus.DriverRegistry` | 扫描驱动目录、隔离加载、挂载、失败归因 |
| `bus.DriverClassLoader` | child-first；父加载器只放行 `com.hibernet.mclhr.ld.*` 与 JDK |
| `check.IntegrityChecker` | 制品完整性：存在 / 可读 / 损坏 / 声明类 / 类重复 |
| `agent.MclhrAgent` | `-javaagent`：classpath、属性、JPMS opens/exports |
| `MclhrCli` / `ext.minecraft.McCli` | 命令行 |

## 总线语义

- `Operation<R>`：core 定义（`id()` + `newResult()`）。
- `ComposeLaunch`：启动器进程，产出命令行（主类 / 库 / 属性 / 参数）；
  `ApplyJvm`：游戏 JVM 的 premain，产出系统属性 / opens / exports / 额外 classpath。
- `OperationHandler<R>`：驱动实现，签名 `handle(DriverContext, R)`。
- `subscribe(OperationType, priority, handler)`：驱动在 `mount` 时注册。
- `dispatch`：按 `(priority, driverId)` 排序，共享结果对象；返回合并结果。
- 驱动只能贡献或抛 `DriverException`；不能 veto / 替换流程 / 跳过其他驱动。
- 失败默认 fail-fast，异常携带 `driverId + operationId`。
- `DriverContext` 按相位持有 `LaunchInput` 或 `JvmInput`（另一侧为 `null`）。

## 额外 mod 目录

`--mod-dir` 只是「输入」，如何让加载器看见由驱动决定：

| 加载器 | 机制 | 形态 |
| --- | --- | --- |
| Fabric / Quilt | `fabric.addMods` | 目录列表 |
| NeoForge | `fml.modFolders`（`InDevFolderLocator` 读，按 `File.pathSeparator` 切分） | **jar 文件**列表（驱动把目录展开成 jar） |
| Forge | 无 | 只能物化/链接到 `mods/`（驱动显式告警） |

Fabric 的目录、NeoForge 的 jar 列表均已用真实服务端验证（见 `docs/MCLHR-MINECRAFT.md` §7）。

## mod 目录 catalog

`ModCatalog` 是「物化视图」：把任意来源目录投影到 `<instance>/mods/`，
解决 Forge 这类只扫描固定位置的加载器。

- 来源：`mods.json` + CLI 目录，优先级降序，先到先得；
- 方式：硬链接（默认）→ 失败退回复制；`copy` / `symlink` 可选；
- 去重：同名先到先得；modId 重复保留第一个并记录（不报错，符合 D3）；
- 状态：`.mclhr/materialized.json`（name / source / sha256 / mode）；
- prune：只删自己创建且哈希未变的目标；用户改过的保留；
- 幂等：同源同哈希 → `EXISTING`，不重写。

## 驱动分发与校验

- core jar 内嵌 `mclhr/drivers/*.jar` + `index.txt`；CLI / agent 默认加载内嵌驱动；
- 顺序：`--drivers` → `<instance>/.mclhr/drivers` → 内嵌；`--no-drivers` 走内置 fallback；
- 每个驱动记录 size + sha256，`mc drivers --write-hashes/--verify` 做清单校验。

## 驱动隔离

- 每个驱动一个 `URLClassLoader`（child-first）。
- 父加载器只放行 `com.hibernet.mclhr.ld.`、`java/javax/jdk/sun/com.sun/org.w3c/org.xml/org.ietf`。
- 驱动之间不共享静态状态；贡献对象必须是 ld-spi 中的类型。
- `DriverDescriptor.apiVersion` 必须等于 `Ld.API_VERSION`。
- 发现：`-Dmclhr.drivers` / `<instance>/.mclhr/drivers` / `<mclhr-home>/drivers`，
  通过 `META-INF/services/com.hibernet.mclhr.ld.Driver` 注册。

## 完整性预检

只比较「同一系统类加载器可见集合」：

- classpath 内部：同名 `.class` 出现两次 → ERROR；
- module path：只做存在 / 可读 / 声明类索引，**不参与**类重复比较；
- 平台分类 jar（`-linux-*`、`-windows-*`、`-aarch_64` 等）、`META-INF/versions/**`、
  `module-info.class`、natives 一律排除；
- 声明类（主类、服务实现）在 classpath ∪ module path 中查找；服务实现缺失只告警
  （加载器常把 CLI 专用 provider 放在未安装依赖里）。

不做依赖求解、side、能力缺口、mod id 重复。

## 日志

- `MclhrLog.get(...)` 返回 `MclhrLogger`，支持 SLF4J 风格 `{}` 占位符。
- 解析顺序：宿主 `setSink` → SLF4J（反射桥接）→ stderr。
- 级别：`-Dmclhr.log.level=TRACE|DEBUG|INFO|WARN|ERROR|OFF`，默认 INFO。
- 扫描 / 加载路径全程输出（DEBUG 逐项、INFO 汇总），不允许「既不报错也不输出」。

## 设计取舍

1. **布局可插拔**：扁平共享仓与 Maven 实例仓按优先级共存。
2. **核心/扩展/驱动三层**：核心不含加载器知识；驱动是独立 jar，可独立发布。
3. **只解析不加载**：classpath 注入方式由宿主决定。
4. **不碰嵌套 jar**：JarJar / JiJ 由加载器运行时解析，mclhr 只读元数据。
5. **驱动窄接口**：只有「贡献 + 抛错」，没有 `launch()` / `RuntimeHook`。
6. **预检只做制品**：语义判断留给加载器。

## 后续

- [ ] store 索引缓存、并行 SHA-1
- [ ] catalog 的覆盖 / 禁用规则与启动器 UI 展示
- [ ] 驱动真实签名（当前是 SHA-256 清单校验）
- [ ] `ApplyJvm` 支持更多相位（例如客户端启动后的资源包注入）
