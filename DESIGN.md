# mclhr 设计

## 定位

通用、无框架依赖的 JVM 库解析运行时：

```
坐标 (group:artifact:version[:classifier])  +  多个 store  →  jar 路径 / classpath
```

不负责：下载、版本约束求解、Mixin、模块热加载。这些由使用方组合。

## 组件

| 类 | 职责 |
|----|------|
| `MclhrLibrary` | 坐标 → 扁平文件名 / Maven 路径；`parse(...)` 支持字符串传参 |
| `MclhrModule` | 清单中的模块（id + 库列表 + optional） |
| `MclhrManifest` | 解析 `mclhr.json`；兼容顶层 `libraries` |
| `MclhrStore` | 库查找 SPI（`FlatStore` / `MavenStore`，可自定义） |
| `MclhrResolver` | 按 store 优先级查找、SHA-1 校验、缺失策略 |
| `Mclhr` | 门面：Builder、`resolveCoordinates` / `resolveManifest` / `classpath` |
| `MclhrRuntime` | 兼容旧调用方的静态入口（deprecated） |
| `ext.javafx.JavaFxSupport` | 可选扩展：JavaFX 解析 + 旧 HMCL 缓存回退 |
| `ext.minecraft.*` | Minecraft 扩展：版本 JSON、args 文件、启动计划、模组扫描、信连诊断 |
| `agent.MclhrAgent` | `-javaagent` 入口：应用 classpath / 属性 / JPMS opens、exports |
| `MclhrCli` / `ext.minecraft.McCli` | 命令行：resolve / classpath / javafx / mc |

## 查找与优先级

```
store[0]（实例私有） → store[1]（组） → store[N]（全局）
```

- 第一个存在的文件即命中；
- `sha1` 非空时校验失败直接抛异常；
- `optional=true` 或 `--allow-missing` 时跳过缺失。

两种布局：

- `FlatStore`：`group_artifact_version[-classifier].jar`（共享库、Lunar ichor 风格）；
- `MavenStore`：`group/path/artifact/version/artifact-version[-classifier].jar`
  （Minecraft `libraries/`），并支持版本 JSON 的 `downloads.artifact.path` 优先。

## 设计选择

1. **布局可插拔**：启动器可能同时有「扁平共享库」和「Maven 实例库」，
   store SPI 让二者按优先级共存，而不是逼迫上游统一布局。
2. **核心/扩展分离**：JavaFX、Minecraft 属于使用方领域，放 `ext` 包，核心不引入依赖。
3. **只解析不加载**：classpath 如何注入（`Instrumentation`、自定义 ClassLoader、命令行）
   由宿主决定，mclhr 不绑死加载策略。
4. **坐标传参**：命令行与 API 都支持直接传坐标，适合脚本化启动器。
5. **不碰嵌套 jar**：JarJar / Fabric JiJ 的嵌套 jar 由加载器在运行时解析；
   mclhr 只读元数据（`ModScanner`），不摊平、不改名。
6. **agent 作为「补齐层」**：有些加载器在 `main` 之前就读 `java.class.path`、
   系统属性和 JPMS 开放规则；agent 可以在 premain 原子地应用这些，
   避免启动器在命令行上拼几百个参数。

## 与 ichor 的差异

- ichor 是 Lunar 闭源的类加载/模块运行时，含 Mixin 分层与类烘焙；
- mclhr 是开源、通用的「库解析 + classpath」层，可与任意加载器组合。

## Minecraft 契约（见 docs/MCLHR-MINECRAFT.md）

四代启动方式：

| 形态 | 关键点 |
| --- | --- |
| 原版 / Fabric | `-cp` + 主类；版本 JSON 自带 `-cp ${classpath}`，必须替换 |
| Forge 1.17–1.21 | 安装器 args 文件：`-p` 模块路径、`-DlegacyClassPath`、`-DignoreList`、`-DlibraryDirectory` |
| Forge 26 | `-jar forge-<ver>-shim.jar` |
| NeoForge 26 | `-classpath` + `net.neoforged.fml.startup.Server` |

## 后续

- [ ] store 索引缓存（避免每次全目录扫描）
- [ ] 并行 SHA-1 校验
- [ ] 版本约束 / 冲突检测
- [ ] `mclhr.json` 的 schema 校验与错误定位
- [ ] 可选下载器接口（缺失库补全）
- [ ] `McCli plan` 输出 launch4j / systemd 等更多宿主格式
- [ ] JarJar 版本范围与实际嵌套 jar 的一致性检查（只报告，不介入）
