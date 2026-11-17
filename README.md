# mclhr — multiver class loader handle runtime

> 通用的 JVM 库解析 / 共享库仓 / classpath 组装运行时。
> 名称：**m**ulti**v**er **c**lass **l**oader **h**andle **r**untime（mclhr）。
> 协议：LGPL-2.1（见 `LICENSE`）。

mclhr 不绑定任何启动器、游戏或框架：它只做一件事——
**把「库坐标」解析成文件路径，并组装 classpath / 启动计划**。

适合：

- 多实例启动器（多个实例共用同一份库）；
- 带共享缓存/私有覆盖的 Java 应用；
- HMCL、Lunar 类启动器的可复用基础设施；
- Minecraft 的 Fabric / Forge / NeoForge 启动链路（见「Minecraft 扩展」）。

## 特性

- **多 store**：按优先级从多个库仓查找，实例私有可覆盖全局共享；
- **两种布局**：扁平仓 `group_artifact_version[-classifier].jar` 与 Maven 仓
  `group/path/artifact/version/artifact-version[-classifier].jar`，可混排；
- **坐标传参**：API 直接传 `group:artifact:version[:classifier]`，CLI 用 `--library`；
- **清单**：`mclhr.json` 支持 modules / libraries，含 SHA-1 与 optional；
- **classpath**：直接输出平台分隔符拼接的 classpath；
- **Minecraft 扩展**：版本 JSON、安装器 args 文件、模组扫描、信雅互联诊断；
- **Java Agent**：同一个 jar 也能以 `-javaagent` 运行，在 premain 应用
  classpath / 系统属性 / JPMS opens、exports；
- **零第三方依赖**，JDK 17+。

## Java API

```java
Mclhr mclhr = Mclhr.builder()
        .store(Path.of("instance-libraries"))                 // 扁平仓，优先级最高
        .maven(Path.of("instance/libraries"))                 // Maven 仓
        .store(Path.of("shared-libraries"))                   // 全局扁平仓
        .build();

// 方式 1：坐标字符串
List<Path> jars = mclhr.resolveCoordinates(List.of(
        "org.example:engine:1.0",
        "org.openjfx:javafx-base:17.0.13:win"));

// 方式 2：清单
List<Path> fromManifest = mclhr.resolve(MclhrManifest.parse(json));

// 方式 3：直接构造库对象
Path engine = mclhr.resolveCoordinate("org.example:engine:1.0");

// classpath
String cp = mclhr.classpath(MclhrManifest.parse(json));
```

坐标格式：`group:artifact:version[:classifier][@sha1][?optional]`。

## CLI

```bash
# 传坐标
java -jar mclhr.jar resolve --library org.example:engine:1.0 --store ./libraries
java -jar mclhr.jar classpath --library org.example:engine:1.0 --store ./libraries

# 传清单
java -jar mclhr.jar resolve --manifest mclhr.json --store ./libraries

# JavaFX 扩展（可选）
java -jar mclhr.jar javafx --store ./libraries --hmcl-home %APPDATA%\.hmcl

# Minecraft 扩展
java -jar mclhr.jar mc info   --instance <dir>
java -jar mclhr.jar mc plan   --instance <dir> --side server --print desc
java -jar mclhr.jar mc run    --instance <dir> --side server --extra-arg nogui
java -jar mclhr.jar mc mods   --instance <dir>
java -jar mclhr.jar mc doctor --instance <dir>
```

`--store` 可重复，顺序即优先级；`--allow-missing` 跳过缺失库。

## 清单格式

```json
{
  "modules": [
    {
      "id": "game",
      "libraries": [
        {"group": "com.example", "artifact": "engine", "version": "1.0"},
        {"group": "com.example", "artifact": "extra", "version": "1.0", "optional": true},
        {"group": "com.example", "artifact": "native", "version": "1.0",
         "classifier": "win", "sha1": "..."}
      ]
    }
  ]
}
```

兼容顶层 `"libraries": [...]`（视为 `default` 模块）。

## 两种仓布局

扁平（共享库 / 旧 HMCL 缓存迁移）：

```
group_artifact_version[-classifier].jar
```

例如 `org.openjfx:javafx-base:17.0.13:win` →
`org_openjfx_javafx-base_17.0.13-win.jar`。

Maven（Minecraft `libraries/`）：

```
net/minecraftforge/forge/1.20.1-47.4.29/forge-1.20.1-47.4.29-universal.jar
```

`MavenStore` 同时支持按版本 JSON 里的 `downloads.artifact.path` 查找，
因为个别库（Forge 的 `server-<version>-extra.jar`）路径与坐标推导结果不同。

## Minecraft 扩展

包 `com.hibernet.mclhr.ext.minecraft`，不引入任何 Minecraft 依赖：

| 类 | 职责 |
| --- | --- |
| `Rule` / `RuleContext` | Mojang 规则：`os.name/arch/version`、`features`；有 rules 时默认不允许、最后匹配者胜出 |
| `LibraryEntry` | 库坐标 + `downloads.artifact.path` + `natives` + `extract.exclude` |
| `VersionMeta` | 版本 JSON 解析与 `inheritsFrom` 合并 |
| `Placeholders` | `${library_directory}` `${classpath}` `${natives_directory}` 等；缺失项会被记录而不是静默拼错 |
| `LaunchPlanner` | 版本 JSON → `LaunchPlan`（jvm 参数、主类、程序参数、classpath、模块路径、native 解压计划） |
| `ArgsFile` | Forge/NeoForge 安装器的 `win_args.txt` / `unix_args.txt` 解析与相对路径绝对化 |
| `NativeExtractor` | 按 `extract.exclude` 解压 native（防 zip slip） |
| `ModScanner` / `ModInfo` | 只读解析 `fabric.mod.json`、`mods.toml`、`neoforge.mods.toml`、JarJar metadata |
| `ConnectorSupport` | 信雅互联（Sinytra Connector）兼容性诊断 |

支持的四代启动契约：原版/Fabric 的 `-cp`、Forge 1.17–1.21 的 `-p` 模块路径、
Forge 26 的 `-jar shim`、NeoForge 26 的 `-classpath` + `net.neoforged.fml.startup.Server`。

原则：**只解析，不加载**。模组由 Fabric Loader / FML 自己从 `mods/` 扫描，
mclhr 不会把模组或 JarJar / JiJ 嵌套 jar 塞进 classpath——那会破坏加载器的隔离与版本选择。

## Java Agent

同一个 jar 同时是 agent：

```bash
# 生成计划
java -jar mclhr.jar mc plan --instance <dir> --side server --print agent --out plan.json

# 用 agent 应用 classpath / 属性 / opens
java -javaagent:mclhr.jar=plan.json -p <modules> --add-modules ALL-MODULE-PATH \
     cpw.mods.bootstraplauncher.BootstrapLauncher --launchTarget forgeserver nogui
```

agent 在 `premain` 做四件事：

1. `System.setProperty`（`ignoreList`、`libraryDirectory` 等，早于加载器读取）；
2. `appendToSystemClassLoaderSearch` 追加 jar；
3. 改写 `java.class.path`（`-DlegacyClassPath` 会折叠进来）；
4. `Instrumentation.redefineModule` 应用 `--add-opens` / `--add-exports`。

这样启动器不必在命令行上拼几百个参数；Forge 1.20.1 + 信雅互联的实测命令行可以缩到
`-javaagent` + `-p` + 主类 + 5 个程序参数。

## 其他扩展

`com.hibernet.mclhr.ext.javafx.JavaFxSupport` 提供 JavaFX 解析（共享库仓优先，
旧 HMCL 缓存回退），并给出三个标准模块的坐标。核心不依赖 JavaFX。

## 构建

```powershell
.\build.ps1 -RunTests     # 需要 JDK 17+
```

或 Gradle：

```bash
./gradlew build
```

产物：`build/mclhr.jar`（CLI + Agent 同一个 jar）。

## 使用方

- FLFHMCL：Agent 通过 `JavaFxSupport` 解析 JavaFX，并在 premain 注册；
  新增的 `LaunchPlanner` / `MclhrAgent` 用于 Minecraft 启动链路；
- FLFHMCLauncher：启动器把共享库/JavaFX 放入 `.flfhmcl/libraries`，
  实例库放在 `<instance>/libraries`（Maven 布局），两者可混排解析。

这些只是使用示例，mclhr 本身独立于它们。
