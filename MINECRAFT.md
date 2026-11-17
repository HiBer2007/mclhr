# mclhr 用于 Minecraft 的可行性研究

> 研究对象：`mclhr`（multiver class loader handle runtime）
> 目标场景：用 mclhr 承担 Minecraft 启动链路里的「库解析 + classpath / 启动计划组装」，
> 覆盖 Fabric、Forge（旧版与 1.17+ 模块化）、NeoForge、JarJar / Fabric JiJ 嵌套 jar，
> 以及信雅互联（Sinytra Connector）。
>
> 结论均来自 2026-11 在 Windows 11 + 无头服务端上的实测，命令与日志见
> [§7 验证矩阵](#7-无头验证矩阵) 与 `scripts/verify-minecraft.ps1`。

---

## 0. 结论摘要

| 能力 | 结论 | 说明 |
| --- | --- | --- |
| 原版 / Fabric 库解析与 classpath 组装 | ✅ 可行 | 需要「Maven 布局 store + 版本 JSON + rules + natives + 占位符」，已在 mclhr 中实现 |
| Forge 1.16 及更早（LaunchWrapper） | ⚠️ 部分 | 与普通版本 JSON 同类；1.12 需要 Java 8，本次未实测 |
| Forge 1.17–1.21（Bootstraplauncher + 模块路径） | ✅ 可行 | 必须能解析安装器生成的 `win_args.txt` / `unix_args.txt`，并把相对路径绝对化 |
| Forge 26.x（shim jar） | ✅ 可行 | 服务端启动契约退化为 `java ... -jar forge-<ver>-shim.jar` |
| NeoForge 20.x–21.x（Bootstraplauncher 分支） | ✅ 可行 | 与 Forge 同类，库前缀 `net.neoforged` |
| NeoForge 26.x（FancyModLoader + `startup` 主类） | ✅ 可行 | 纯 classpath + `-DlibraryDirectory`，无需模块路径 |
| 模组（mods/）组装 | ❌ 不应该做 | Fabric Knot / FML 自己扫描 `mods/` 并构造隔离类加载器；启动器把模组塞进 classpath 会破坏隔离 |
| 模组元数据扫描 / 冲突诊断 | ✅ 可行 | 只读解析 `fabric.mod.json`、`mods.toml`、`neoforge.mods.toml`、`META-INF/jarjar/metadata.json` |
| JarJar（Forge/NeoForge 嵌套 jar） | ✅ 兼容（前提：不摊平） | 嵌套 jar 由 FML 在运行时挂载；启动器只需保证 classpath 与 `-DlibraryDirectory` 正确 |
| Fabric JiJ（`fabric.mod.json` → `jars`） | ✅ 兼容（前提：不摊平） | 嵌套模组由 Fabric Loader 解压到 `.fabric/processedMods/` |
| 信雅互联（Sinytra Connector） | ✅ 可行 | Connector 自身就是「JarJar 包一层 Fabric Loader」的胖 jar；启动器只要原样放进 `mods/`、配好 FFAPI |
| Java Agent 作为启动器补丁层 | ✅ 有价值 | 可在 premain 应用 classpath / 系统属性 / JPMS opens、exports，把 Forge 的命令行从 200+ 参数缩到 3 个 |
| 作为「通用下载器 / 版本约束求解器」 | ❌ 当前不具备 | mclhr 只解析本地文件，不下载、不解析 POM、不做传递依赖 |

一句话：**mclhr 适合做 Minecraft 启动器的「库与启动计划层」，不适合也不应该做「模组加载器」；
JarJar / JiJ / 信雅互联都要求启动器保持「不碰嵌套 jar、不碰 mods/ 内部结构」的克制。**

---

## 1. mclhr 当前是什么

本仓库 是一个零第三方依赖、JDK 17+ 的库：

```
坐标 (group:artifact:version[:classifier]) + 多个 store → jar 路径 / classpath
```

核心只有五件事：

1. `MclhrLibrary`：坐标 → 文件名（扁平命名 `group_artifact_version[-classifier].jar`）；
2. `MclhrManifest`：`mclhr.json`（modules / libraries，支持 `sha1`、`optional`）；
3. `MclhrResolver`：按 store 优先级查找、SHA-1 校验、缺失策略；
4. `Mclhr`：门面（Builder / resolve / classpath）；
5. `MclhrLoader`：解析 + 把 jar 交给宿主（`JarConsumer`，例如 Agent 的 `appendToSystemClassLoaderSearch`）。

明确不负责：下载、传递依赖、版本约束求解、Mixin、模块热加载。

这套模型对「JavaFX 共享库」够用，但对 Minecraft 有四个硬缺口：

| 缺口 | 说明 |
| --- | --- |
| 只有一个扁平目录布局 | Minecraft 的 `libraries/` 是 Maven 布局（`net/minecraftforge/forge/1.20.1-47.4.29/...`） |
| 没有版本 JSON | 库带 `rules`（OS / features）、`natives`、`downloads.artifact.path`、`extract.exclude` |
| 没有启动参数 | `${library_directory}`、`${classpath}`、`-p`、`-DlegacyClassPath`、`--add-opens` |
| 没有「安装器视角」 | Forge/NeoForge 的服务端契约写在 `win_args.txt` / `unix_args.txt` 里 |

本研究把这些缺口做成了 mclhr 的扩展，而不是另起一个启动器。

---

## 2. Minecraft 启动契约：四代形态

Minecraft 的启动方式在过去十年换了四代，启动器必须「按代适配」，否则 classpath 一定错。

### 2.1 原版 / Fabric：`-cp` + 主类

- 版本 JSON 的 `libraries` 描述所有库；启动器把它们（外加客户端/服务端 jar）拼成 `-cp`；
- `arguments.jvm` 里**本来就有一条 `-cp ${classpath}`**，启动器必须把 `${classpath}` 换成真实值
  （这是本次实测踩到的第一个坑：占位符没换，Forge 的 agent 计划里出现了字面量 `${classpath}`）；
- Fabric 的 profile（`https://meta.fabricmc.net/v2/versions/loader/<mc>/<loader>/profile/json`）
  `inheritsFrom` 原版，`mainClass` 是 `net.fabricmc.loader.impl.launch.knot.KnotClient`；
  服务端则要换成 `KnotServer`，并补 `net.fabricmc:intermediary:<mc>`。
  注意 26.3 的 intermediary jar 只有 25 字节（空 mappings，Fabric meta 报 `0.0.0`），
  仍然要放进 classpath，但不要指望它做重映射。

实测的 Fabric 26.3 服务端命令行（由 mclhr 生成）：

```
java -Dfabric.gameJarPath=<server.jar> -cp <62 项> net.fabricmc.loader.impl.launch.knot.KnotServer nogui
```

### 2.2 Forge 1.17–1.21：Bootstraplauncher + 模块路径

安装器把「JVM 参数」写进 `libraries/net/minecraftforge/forge/<ver>/win_args.txt`：

```
-p libraries/cpw/mods/bootstraplauncher/1.1.2/bootstraplauncher-1.1.2.jar;...（8 项）
--add-modules ALL-MODULE-PATH
--add-opens java.base/java.util.jar=cpw.mods.securejarhandler
--add-opens java.base/java.lang.invoke=cpw.mods.securejarhandler
--add-exports java.base/sun.security.util=cpw.mods.securejarhandler
--add-exports jdk.naming.dns/com.sun.jndi.dns=java.naming
-DignoreList=bootstraplauncher-1.1.2.jar,securejarhandler-2.1.10.jar,...
-DlibraryDirectory=libraries
-DlegacyClassPath=libraries/...;...（一长串）
cpw.mods.bootstraplauncher.BootstrapLauncher
--launchTarget forgeserver
--fml.forgeVersion 47.4.29 ...
```

要点：

- 路径是**相对安装根目录**的，`run.bat` 依赖「当前目录 = 安装根」；
- `-DlegacyClassPath` 与 `-DlibraryDirectory` 都是路径，启动器必须绝对化（或保证 CWD）；
- `-DignoreList` 是**文件名**匹配（FML 拿它过滤 classpath 里的条目），所以启动器如果自己拼 `-cp`，
  要保证 ignoreList 与实际文件名一致——HMCL 为此在 `MaintainTask` 里把 ignoreList 重写成绝对路径；
- 客户端版本 JSON 里没有 `-DlegacyClassPath`，FML 会退回读 `java.class.path`；
  也就是说「客户端用 `-cp` 全量库」和「服务端用 `-DlegacyClassPath`」是同一件事的两种写法。

### 2.3 Forge 26.x：shim jar

26.3 的 `win_args.txt` 只剩一行：

```
-Djava.net.preferIPv6Addresses=system -XX:+UseCompactObjectHeaders -XX:StackShadowPages=32 -jar forge-26.3-66.1.8-shim.jar
```

启动器的工作量骤降：`-p` / `-DlegacyClassPath` / `ignoreList` 全部由 shim 自己算。

### 2.4 NeoForge 26.x：普通 classpath + `startup` 主类

`libraries/net/neoforged/neoforge/26.3.0.103/win_args.txt`：

```
--add-opens java.base/java.lang.invoke=ALL-UNNAMED
--add-exports jdk.naming.dns/com.sun.jndi.dns=java.naming
-Djava.net.preferIPv6Addresses=system
-DlibraryDirectory=libraries
-classpath libraries/...（66 项）
net.neoforged.fml.startup.Server
--fml.neoForgeVersion 26.3.0.103 --fml.mcVersion 26.3 --fml.neoFormVersion 1
```

NeoForge 21.x 时代仍走 Bootstraplauncher，所以「NeoForge」不是一种契约，而是两种（按版本分）。

---

## 3. 逐项可行性分析

### 3.1 库与 classpath 组装：✅（需要补齐 4 个模型）

mclhr 本次新增（`com.hibernet.mclhr.ext.minecraft`）：

| 类 | 职责 |
| --- | --- |
| `Rule` / `RuleContext` | 复刻 Mojang 规则语义：无 rules → 允许；有 rules → 默认不允许，最后一条匹配者胜出；支持 `os.name/arch/version` 与 `features` |
| `LibraryEntry` | `group:artifact:version[:classifier][@ext]`、`downloads.artifact.path`、`natives`、`classifiers`、`extract.exclude` |
| `ArgEntry` | `arguments.jvm/game` 的字符串或 `{rules, value}` 形式 |
| `VersionMeta` | 解析 + `inheritsFrom` 合并（库按 `组:名[:classifier]` 去重、子版本覆盖） |
| `Placeholders` | `${library_directory}` / `${classpath}` / `${natives_directory}` / `${version_name}` 等；未解析的记入 `unresolved` 而不是静默拼错 |
| `LaunchPlanner` | 版本 JSON → `LaunchPlan`（jvm 参数、主类、程序参数、classpath、模块路径、native 解压计划） |
| `ArgsFile` | 安装器 args 文件解析：`-p` / `-cp` / `-DlegacyClassPath` / `--add-opens` 解析 + 相对路径绝对化 |
| `NativeExtractor` | 按 `extract.exclude` 解压 native（防 zip slip） |

核心侧只加了两件事，且保持向后兼容：

1. `MclhrStore` 抽象 + `FlatStore`（原行为）+ `MavenStore`（Minecraft 布局），`Mclhr.Builder` 可混排；
2. `MclhrLibrary.mavenPath()`，并让 `Json` 解析器成为公开 API。

### 3.2 模组（mods/）组装：❌ 启动器不应该做

三类加载器都不需要启动器把模组放进 classpath：

- Fabric：`ModDiscoverer` 扫 `mods/`，构造 `KnotClassLoader`，按 `fabric.mod.json` 解析依赖；
- Forge/NeoForge：`ModDiscoverer` 扫 `mods/`，`SecureJar` 挂载，模块层隔离；
- 旧版 Forge（1.7–1.12）：`ModClassLoader` 也自己加载 `mods/`。

启动器唯一需要做的是：**保持 `mods/` 原样**（文件名 `.jar`、不要解包、不要重命名成 `.jar.disabled` 之外的怪名字），
把「用户装了哪些模组」当作数据报告，而不是 classpath 输入。

例外：`jar mods`（1.12 的 OptiFine 之类）确实要进 classpath，这属于「启动器可选功能」而不是加载器契约。

### 3.3 JarJar（Forge/NeoForge）：✅ 兼容，但不能摊平

`META-INF/jarjar/metadata.json` 的结构：

```json
{"jars":[{"identifier":{"group":"org.sinytra.adapter","artifact":"runtime"},
          "version":{"range":"[1.0.0,)","artifactVersion":"1.0.0+1.20.1"},
          "path":"META-INF/jarjar/runtime-1.0.0+1.20.1.jar","isObfuscated":false}]}
```

FML 的 `JarInJarDependencyLocator` 会：

1. 扫描每个 mod jar 的 `META-INF/jarjar/metadata.json`；
2. 用 `JarJarSelector` 按版本范围选择嵌套 jar（多个提供者时选最高版本）；
3. 通过 `JarJarFileSystems` 把嵌套 jar 挂成 NIO 文件系统；
4. 只把选中的 jar 加进对应 mod 的类加载路径。

因此启动器如果「贴心地」把嵌套 jar 解压到 `libraries/` 或 `-cp`：

- 版本选择逻辑被绕过（范围约束失效）；
- 同一份类可能出现两次（`ignoreList` 只按文件名过滤，挡不住）；
- 模块层（Bootstraplauncher 时代）会因为多出来的 jar 直接崩。

**实证**（`test-forge-mod.jar`，JarJar 嵌套 `nestedforge-1.0.0.jar`）：

```
[ne.mi.fm.lo.mo.JarInJarDependencyLocator/]: Found 1 dependencies adding them to mods collection
[MCLHR-TEST] forge-mod constructed
[MCLHR-TEST] jarjar-nested ok: nested-forge-lib-v1 @ union:/.../mods/test-forge-mod.jar%23111_/META-INF/jarjar/nestedforge-1.0.0.jar%23172!/
```

mclhr 侧的正确做法：只读解析 metadata（`ModScanner` / `JarJarDependency`），用于展示与冲突检查，
绝不参与 classpath。

### 3.4 Fabric JiJ：✅ 兼容，同样不能摊平

`fabric.mod.json` 的 `"jars": [{"file": "META-INF/jars/nested.jar"}]` 由 Fabric Loader 处理，
嵌套模组有独立的 mod id/版本，参与依赖解析；生产环境下 Loader 会把它们解压/重映射到
`.fabric/processedMods/`。

**实证**（`test-fabric-mod.jar`，JiJ 嵌套 `mclhrtest-nested`）：

```
[MCLHR-TEST] fabric-mod initialized
[MCLHR-TEST] jij-nested ok: nested-lib-v1 @ file:/.../.fabric/processedMods/mclhrtest-nested-1.0.0-950e23497e1034f1.jar
```

### 3.5 信雅互联（Sinytra Connector）：✅ 可行，前提是「别帮倒忙」

Connector 1.0.0-beta.49（Forge 1.20.1）的实际结构：

```
Connector-1.0.0-beta.49+1.20.1.jar
├─ META-INF/MANIFEST.MF      （Automatic-Module-Name: org.sinytra.connector，Fabric-Loader-Version: 0.19.3）
├─ META-INF/jarjar/Connector-1.0.0-beta.49+1.20.1-mod.jar   ← 真正的 mod（有 mods.toml，modId=connectormod）
├─ reloc/...                  ← 重定位的依赖
└─ adapter_data/...           ← 映射/补丁数据
```

内层 mod 的 `META-INF/jarjar/metadata.json` 又嵌了 3 个 jar：

```
io.github.llamalad7:mixinextras-forge
org.sinytra.adapter:runtime
dev.su5ed.sinytra:fabric-loader:999.999.999   ← Connector 自带的 Fabric Loader
```

结论：

- Connector 自己就是「JarJar + 自带 Fabric Loader」的胖 jar，**启动器完全不需要为它做特殊 classpath**；
- 需要的只是三件事：
  1. `mods/` 原样（不解包、不把 `META-INF/jarjar/*` 摊到 classpath）；
  2. 放 **Forgified Fabric API**（FFAPI，`mods.toml` 里 `modId = "fabric_api"`，`provides = ["fabric","fabric-api"]`），
     而不是原生 Fabric API；
  3. Forge 的 classpath / 模块路径正确（否则 Connector 的 Mixin 插件加载不起来）。

**实证**（Forge 1.20.1 + Connector + FFAPI + 自写 Fabric 模组 + Forge 模组同时存在）：

```
[MCLHR-TEST] fabric-mod initialized
[MCLHR-TEST] jij-nested ok: nested-lib-v1 @ union:/.../mods/.connector/test-fabric-mod$nested_mapped_srg_1.20.1.jar%23227!/
[MCLHR-TEST] forge-mod constructed
[MCLHR-TEST] jarjar-nested ok: nested-forge-lib-v1 @ ...
[Server thread/INFO]: Done (2.337s)!
```

注意中间那行：Connector 把 Fabric 模组重映射成 SRG 并写到 `mods/.connector/`，
JiJ 嵌套 jar 也一起被映射。这进一步说明启动器**不能**提前把 Fabric 模组解包/重命名/摊平。

### 3.6 Java Agent：✅ 值得做，而且能把命令行缩到最小

Forge 1.17–1.21 的启动命令行有 200+ 个参数、大量 `--add-opens`/`--add-exports`。
这些完全可以搬到 agent 里，在 `premain` 用 `Instrumentation` 应用：

| 启动器要做的事 | Agent 对应 API |
| --- | --- |
| `-cp` / `-DlegacyClassPath` | `appendToSystemClassLoaderSearch` + 改写 `java.class.path` |
| `-DignoreList` / `-DlibraryDirectory` | `System.setProperty`（premain 早于 FML 读取） |
| `--add-opens` / `--add-exports` | `Instrumentation.redefineModule`（实测有效） |

**实证**：同一条 Forge 1.20.1 + Connector 组合，命令行只剩：

```
java -javaagent:mclhr.jar=plan.json -p <8 个 jar> --add-modules ALL-MODULE-PATH \
     cpw.mods.bootstraplauncher.BootstrapLauncher --launchTarget forgeserver ... nogui
```

classpath（56 项）、`-DlegacyClassPath`、`-DignoreList`、`-DlibraryDirectory`、2 个 opens、2 个 exports
全部由 agent 在 premain 应用，服务器正常 `Done (2.337s)`，Connector 正常加载 Fabric 模组。

甚至 Fabric 26.3 可以做到**命令行完全没有 `-cp`**：

```
java -javaagent:mclhr.jar=plan.json net.fabricmc.loader.impl.launch.knot.KnotServer nogui
```

agent 在 premain 追加 62 个 jar 后，JVM 仍能加载主类并启动。

> 实现注意：`Instrumentation.redefineModule` 的参数顺序是
> `(module, extraReads, extraExports, extraOpens, extraUses, extraProvides)`。
> 本次第一版把 exports/opens 传反了，现象是「agent 报告 opens 2/2，但 FML 仍然
> `InaccessibleObjectException`」——这类问题必须用 `module.isOpen(pkg, target)` 自检。

---

## 4. 关键坑清单（按踩坑顺序）

1. **`-cp ${classpath}` 必须替换**：Mojang 的 `arguments.jvm` 自带 `-cp ${classpath}`，
   启动器只「追加自己的 `-cp`」会导致 JVM 用到字面量路径；正确做法是替换该选项的值。
2. **规则默认值**：有 `rules` 时默认 **不允许**，最后一条匹配者胜出
   （`[{"action":"allow"},{"action":"disallow","os":{"name":"osx"}}]` 才是「除 macOS 外都允许」）。
3. **`natives` 有两种形态**：老式 `natives` 映射（主 jar 进 classpath + 单独 native jar 解压）、
   新式 `natives-windows` 分类条目（**不进** classpath）。混在一起会导致 Windows 上加载 Linux 原生库。
4. **args 文件是相对路径**：`-p`、`-DlegacyClassPath`、`-DlibraryDirectory` 都相对于安装根；
   启动器必须绝对化，否则只能靠「CWD = 安装根」这种脆弱假设。
5. **路径分隔符随平台**：`win_args.txt` 用 `;`，`unix_args.txt` 用 `:`；
   Windows 路径自带 `C:`，跨平台解析 unix args 时不能盲目按 `:` 切。
6. **`-DignoreList` 按文件名匹配**：启动器如果自己拼 `-cp`，`[mc-1.20.1.jar]` 之类的条目可能挡住游戏 jar。
7. **Forge 26 与 NeoForge 26 是两种契约**：前者 `-jar shim`，后者 `-classpath` + `net.neoforged.fml.startup.Server`。
8. **服务端主类 ≠ 客户端主类**：Fabric 要 `KnotServer`、NeoForge 26 要 `startup.Server`；
   版本 JSON 里只有客户端主类。
9. **Java 版本**：1.20.1 要 17、26.3 要 25；服务端与启动器自身可以用不同 JVM（本次启动器跑 21、游戏跑 17/25）。
10. **嵌套 jar 一律不要动**（JarJar / JiJ / Connector 自带 Fabric Loader）。

---

## 5. mclhr 的改动

### 5.1 核心（保持零依赖、向后兼容）

```
MclhrStore（新）          库查找 SPI
├─ FlatStore              group_artifact_version[-classifier].jar（原行为）
└─ MavenStore             group/path/artifact/version/artifact-version[-classifier].jar
MclhrLibrary.mavenPath()  Maven 相对路径
MclhrResolver             改为接受 List<MclhrStore>，新增 resolve(library, relativePath)
Json                      公开 parse/write（供扩展解析版本 JSON / mod 元数据）
```

### 5.2 `ext.minecraft`

```
Rule / RuleContext / ArgEntry / LibraryEntry / VersionMeta / VersionProvider
DirectoryVersionProvider / Placeholders / LaunchPlan / LaunchRequest / PlanResult
LaunchPlanner / ArgsFile / NativeExtraction / NativeExtractor / LoaderKind
ModInfo / ModScanner / JarJarDependency / Toml / ConnectorSupport
McCli                      info | plan | run | check | drivers | mods | doctor
```

`McCli run` 同时是「无头验证器」：读子进程输出，命中 `--stop-on` 标记后向 stdin 写 `stop`，
让服务端自行优雅退出——这比 `timeout`/`kill` 更接近真实启动。

### 5.3 `agent`

```
AgentPlan       classpath / properties / opens / exports 的 JSON 计划
MclhrAgent      premain：redefineModule + appendToSystemClassLoaderSearch + setProperty
```

同一个 jar 既是 CLI 也是 agent（manifest 里同时有 `Main-Class` 与 `Premain-Class`）：

```
java -jar mclhr.jar mc plan --instance <dir> --side server --print agent --out plan.json
java -javaagent:mclhr.jar=plan.json -p ... cpw.mods.bootstraplauncher.BootstrapLauncher ...
```

### 5.4 加载器驱动（2.0 / 2.1 / 2.2）

2.0 把「加载器差异」从 core 的 if/else 里抽成独立 jar；2.1 补齐 agent 相位；2.2 内嵌驱动并补齐物化 / 校验：

```
mclhr-ld-spi              Driver / MclhrBus / Operation / ComposeLaunch / ApplyJvm / DTO / MclhrLog
mclhr-driver-fabric       KnotServer / intermediary / gameJarPath / fabric.addMods
mclhr-driver-forge        libraryDirectory（无额外 mod 目录属性）
mclhr-driver-neoforge     libraryDirectory / fml.modFolders
mclhr (core)              DefaultMclhrBus、DriverRegistry、DriverClassLoader、IntegrityChecker
```

- 两相总线：`ComposeLaunch`（启动器进程产命令行）+ `ApplyJvm`（游戏 premain 改 JVM）；
- 驱动只能「贡献数据 + 抛错」，不能 veto / 替换流程；
- 驱动隔离：child-first ClassLoader，父加载器只暴露 `com.hibernet.mclhr.ld.*` 与 JDK；
- 驱动默认：`--drivers` → `<instance>/.mclhr/drivers` → core 内嵌驱动；内置路径只在
  `--no-drivers` 时作为逃生路径；
- `mc check`（默认随 plan/run）做制品完整性：缺失 / 重复 / 损坏 / 声明类，
  不做依赖、side、能力、mod id 判定。

**额外 mod 目录**（`--mod-dir`）：

| 加载器 | 机制 | 已验证 |
| --- | --- | --- |
| Fabric | `fabric.addMods`（目录） | ✅ 外部目录模组 + JiJ 嵌套 |
| NeoForge | `fml.modFolders`（jar 列表；驱动把目录展开成 jar） | ✅ 外部目录模组打印标记 |
| Forge | 无等价属性 → `mc mods sync --materialize` 物化进 `mods/` | ✅ 硬链接 + JarJar 嵌套库解析 |

> NeoForge 注意：`fml.modFolders` 接受的是 **jar 文件路径**（`InDevFolderLocator` 直接按文件处理），
> 传目录会得到 `is not a valid mod file`；驱动已处理该差异。
>
> 物化（2.2）：`mc mods sync --instance <dir> --mod-dir <dir> [--mode link|copy|symlink] [--prune] [--dry-run]`；
> `--materialize` 让 `plan` / `run` 先同步再启动。状态在 `<instance>/.mclhr/materialized.json`，
> 只清理 mclhr 自己创建且未被修改的文件。

---

## 6. 接入方建议

1. **启动器侧**：把「版本 JSON + libraries/」交给 `LaunchPlanner`，由它产出 `LaunchPlan`；
   共享库（JavaFX 等）保持原有 store，只把实例库换成 `MavenStore` 混排。
2. **共享库**：启动器自己的共享库用扁平布局；实例 `libraries/` 用 Maven 布局，两者可以同时挂到
   `Mclhr.Builder.storesOf(...)` 上，实例优先。
3. **JavaFX**：`JavaFxSupport` 目前用正则扫 `javafx-*.jar`，建议改成坐标解析（`org.openjfx:javafx-<module>:<ver>:<classifier>`），
   避免多版本混载；`ext.javafx` 已有 `coordinates()`，只差一个「按 JVM feature 过滤」的调用点。
4. **Agent**：接入方如果已经用 `-javaagent` 做字节码拦截，可以串联 `MclhrAgent`（先应用计划，
   再做字节码拦截），这样启动器不必在命令行上拼 `--add-opens`。
5. **信雅互联**：启动器的「模组」页面可以直接调用 `ConnectorSupport.analyze(mods)`，
   在用户只装了 Connector 没装 FFAPI 时给出明确提示，而不是等游戏崩。
6. **禁止事项**：
   - 不把 `mods/*.jar` 加进 classpath；
   - 不解包 `META-INF/jarjar/*` / `META-INF/jars/*`；
   - 不修改 mod jar 的文件名（Connector 会按自己的规则重映射到 `.connector/`）。

---

## 7. 无头验证矩阵

脚本：`scripts/verify-minecraft.ps1`（默认测试根 `K:\MCLHR-MC-TEST`）。

| # | 场景 | 期望标记 | 结果 |
| --- | --- | --- | --- |
| 1 | Forge 1.20.1（args 文件 + 模块路径） | `Done (` | ✅ 24.1s |
| 2 | Forge 1.20.1 + JarJar 嵌套库 | `[MCLHR-TEST] jarjar-nested ok` | ✅ 23.5s |
| 3 | Forge 1.20.1 + Connector + FFAPI + Fabric 模组 | `[MCLHR-TEST] jij-nested ok` | ✅ 27.0s |
| 4 | 同上，但用 agent 应用 classpath / 属性 / opens | 同上 | ✅ 25.8s |
| 5 | Fabric 26.3（版本 JSON + Maven 布局 + JiJ） | `[MCLHR-TEST] jij-nested ok` | ✅ 10.3s |
| 6 | Fabric 26.3，agent-only（命令行无 `-cp`） | 同上 | ✅ 10.6s |
| 7 | Fabric 26.3，驱动模式（`mclhr-driver-fabric` 独立 jar） | 同上 | ✅ 10.7s |
| 8 | NeoForge 26.3（FancyModLoader + `startup.Server`） | `Done (` | ✅ 13.5s |
| 9 | Forge 26.3（shim jar） | `Done (` | ✅ 15.8s |
| 10 | Fabric 26.3 + 外部 mod 目录（`fabric.addMods`） | `[MCLHR-TEST] jij-nested ok` | ✅ 9.7s |
| 11 | NeoForge 26.3 + 外部 mod 目录（`fml.modFolders`） | `[MCLHR-TEST] neoforge-mod loaded from external directory` | ✅ 20.0s |
| 12 | Forge 1.20.1 + agent + 驱动（`ApplyJvm`） | `Done (` | ✅ 23.0s |
| 13 | Forge 1.20.1 + 外部目录物化进 `mods/` | `[MCLHR-TEST] jarjar-nested ok` | ✅ 23.9s |
| 14 | Forge 1.20.1 + 内置 fallback（`--no-drivers`） | `Done (` | ✅ 24.7s |

**14/14 通过**（单场景 10–28s；日志在 `<Root>/logs/<场景>.log`）。

环境：Windows 11、JDK 17.0.4 / 21.0.5 / 25.0.3；Minecraft 1.20.1 / 26.3；
Forge 47.4.29 / 66.1.8；NeoForge 26.3.0.103；Fabric Loader 0.20.1；Connector 1.0.0-beta.49+1.20.1；
FFAPI 0.92.6+1.11.15+1.20.1。

测试模组（`testmods/`，由 `scripts/build-testmods.ps1` 用 `javac + jar` 直接构建，
不依赖 ForgeGradle / Fabric Loom）：

- `test-fabric-mod.jar`：`fabric.mod.json` + `ModInitializer`，JiJ 嵌套 `mclhrtest-nested`；
- `test-forge-mod.jar`：`mods.toml` + `@Mod`，JarJar 嵌套 `nestedforge-1.0.0.jar`；
- `test-neoforge-mod.jar`：`neoforge.mods.toml` + `@Mod`，用于外部目录验证（JDK 25 编译）。

> 说明：本次没有实测 Forge 1.12（需要 Java 8）与 Quilt；两者的契约分别接近「LaunchWrapper」与「Fabric」。

---

## 8. 未覆盖与风险

| 项 | 说明 |
| --- | --- |
| 客户端 | 无头环境没有 GL，未做客户端实跑；`planClient` 的 classpath / natives 逻辑只做了单元测试与 Fabric 服务端复用验证 |
| Forge 1.12 / Legacy | LaunchWrapper 的 `--tweakClass` 契约未实测 |
| Quilt | 未实测；`LoaderKind` 已识别 `org.quiltmc.loader` |
| 下载 | mclhr 不下载；`plan` 只报「缺哪个库」，不补全。生产接入需要启动器自己的下载器（或后续加 `MclhrDownloader` SPI） |
| 版本约束 | 不做 Maven 版本范围求解；JarJar 的版本选择交给 FML |
| 非 Windows | args 文件已区分 `win_args` / `unix_args`，但只在 Windows 上跑过 |
| Connector 2.x/3.x | 未实测；结构（JarJar 包裹 + 自带 Fabric Loader）预计一致 |

---

## 9. 附录：实测命令

```powershell
# 1) 生成启动计划（不执行）
java -cp mclhr.jar com.hibernet.mclhr.ext.minecraft.McCli plan `
  --instance K:\MCLHR-MC-TEST\installs\forge-1.20.1 --side server --print desc

# 2) 直接启动（命中标记后发 stop）
java -cp mclhr.jar com.hibernet.mclhr.ext.minecraft.McCli run `
  --instance K:\MCLHR-MC-TEST\installs\forge-1.20.1 --side server `
  --java "C:\Program Files\Microsoft\jdk-17.0.4.101-hotspot\bin\java.exe" `
  --extra-arg nogui --stop-on "Done (" --timeout 240

# 3) agent 模式（命令行只留模块路径与主类）
java -cp mclhr.jar com.hibernet.mclhr.ext.minecraft.McCli run `
  --instance K:\MCLHR-MC-TEST\installs\forge-1.20.1 --side server `
  --agent build\mclhr.jar `
  --extra-arg nogui --stop-on "[MCLHR-TEST] jij-nested ok" --timeout 300

# 4) 模组体检 / 信雅互联诊断
java -cp mclhr.jar com.hibernet.mclhr.ext.minecraft.McCli mods   --instance <dir>
java -cp mclhr.jar com.hibernet.mclhr.ext.minecraft.McCli doctor --instance <dir>

# 5) 驱动模式 + 外部 mod 目录（Fabric）
java -cp mclhr.jar com.hibernet.mclhr.ext.minecraft.McCli run `
  --instance K:\MCLHR-MC-TEST\installs\fabric-26.3 --side server `
  --version fabric-loader-0.20.1-26.3 `
  --drivers build\drivers `
  --mod-dir K:\MCLHR-MC-TEST\shared-mods `
  --java "C:\Program Files\Microsoft\jdk-25.0.3.9-hotspot\bin\java.exe" `
  --extra-arg nogui --stop-on "[MCLHR-TEST] jij-nested ok" --timeout 240

# 6) 驱动模式 + agent 相位（Forge）
java -cp mclhr.jar com.hibernet.mclhr.ext.minecraft.McCli run `
  --instance K:\MCLHR-MC-TEST\installs\forge-1.20.1 --side server `
  --agent build\mclhr.jar `
  --drivers build\drivers `
  --java "C:\Program Files\Microsoft\jdk-17.0.4.101-hotspot\bin\java.exe" `
  --extra-arg nogui --stop-on "Done (" --timeout 300

# 7) 完整性预检
java -cp mclhr.jar com.hibernet.mclhr.ext.minecraft.McCli check `
  --instance <dir> --side server --deep

# 8) 外部 mod 目录物化（Forge）
java -cp mclhr.jar com.hibernet.mclhr.ext.minecraft.McCli mods sync `
  --instance <dir> --mod-dir <外部目录> --mode link --prune
java -cp mclhr.jar com.hibernet.mclhr.ext.minecraft.McCli run `
  --instance <dir> --side server --mod-dir <外部目录> --materialize `
  --extra-arg nogui --stop-on "Done (" --timeout 300

# 9) 内嵌驱动与校验
java -cp mclhr.jar com.hibernet.mclhr.ext.minecraft.McCli drivers --instance <dir>
java -cp mclhr.jar com.hibernet.mclhr.ext.minecraft.McCli drivers `
  --instance <dir> --write-hashes drivers.sha256
java -cp mclhr.jar com.hibernet.mclhr.ext.minecraft.McCli drivers `
  --instance <dir> --verify drivers.sha256
```

---

## 10. 参考

- Mojang 版本清单与版本 JSON：<https://piston-meta.mojang.com/mc/game/version_manifest_v2.json>
- Fabric Loader profile API：<https://meta.fabricmc.net/v2/versions/loader/26.3/0.20.1/profile/json>
- Forge 安装器 / 元数据：<https://maven.minecraftforge.net/net/minecraftforge/forge/>
- NeoForge 安装器 / 元数据：<https://maven.neoforged.net/releases/net/neoforged/neoforge/>
- 信雅互联（Sinytra Connector）：<https://github.com/Sinytra/Connector>
- Sinytra 文档：<https://moddedmc.wiki/project/connector/latest/docs/introduction>
