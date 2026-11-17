# mclhr — multiver class loader handle runtime

> 通用的 JVM 库解析 / 启动计划组装 / 加载器驱动运行时。
> 名称：**m**ulti**v**er **c**lass **l**oader **h**andle **r**untime（mclhr）。
> 协议：LGPL-2.1（见 `LICENSE`）。

mclhr 只做一件事：**决定加载器的输入是什么，并保证这些输入完整、可读、不重复。**

- 库：坐标 → 文件（扁平仓 / Maven 仓，可混排）；
- 启动计划：版本 JSON、安装器 args 文件、classpath / 模块路径 / JVM 环境；
- 加载器差异：由独立的 **loader-driver** 以 jar 形式提供，挂载到类型化操作总线上；
- 预检：启动前检查制品完整性（缺失 / 重复 / 损坏 / 声明类不存在）。

**不做**：加载器内部的类加载、依赖求解、remap、mixin 应用、单个 mod 的兼容补丁。
这些属于加载器自己。

## 模块

```
mclhr-ld-spi            驱动契约 + 类型化操作总线 + DTO + 日志 API（零依赖，独立版本）
mclhr                   core：总线实现、驱动注册与隔离、完整性检查、ext.minecraft、agent、CLI
mclhr-driver-fabric     加载器驱动：Knot / intermediary / fabric.addMods
mclhr-driver-forge      加载器驱动：libraryDirectory（Forge 无 fml.modFolders）
mclhr-driver-neoforge   加载器驱动：libraryDirectory / fml.modFolders
```

core jar 内嵌 `mclhr-ld-spi`，保证 `-javaagent:mclhr.jar` 单文件可用；
驱动运行时由 core 的父类加载器提供契约类。

## 特性

- **多 store**：扁平仓 `group_artifact_version[-classifier].jar` 与 Maven 仓
  `group/path/artifact/version/...` 按优先级混排；
- **Minecraft 扩展**：版本 JSON（rules / natives / inheritsFrom）、安装器 args 文件、
  四代启动契约、模组扫描（fabric.mod.json / mods.toml / JarJar / JiJ）；
- **加载器驱动**：两相类型化操作总线——`ComposeLaunch`（启动器进程：主类 / 库 / 属性 / 参数）
  与 `ApplyJvm`（游戏 JVM premain：属性 / opens / extra classpath）；
  驱动只能贡献数据、不能替换流程；
- **额外 mod 目录**：`--mod-dir`，由驱动翻译成加载器认可的形态
  （Fabric `fabric.addMods` 目录、NeoForge `fml.modFolders` jar 列表；Forge 无等价属性）；
- **驱动隔离**：每个驱动独立 ClassLoader（child-first），父加载器只暴露 `com.hibernet.mclhr.ld.*` 与 JDK；
- **完整性预检**：`mc check`，只报缺失 / 重复 / 损坏，不解析依赖；
- **日志**：内置 `MclhrLog`；宿主可桥接任意日志框架；classpath 有 SLF4J 时自动桥接，
  没有时退化到 stderr；可用 `-Dmclhr.log.level=DEBUG` 打开明细；
- **零第三方依赖**，JDK 17+。

## Java API

```java
Mclhr mclhr = Mclhr.builder()
        .store(Path.of("instance-libraries"))                 // 扁平仓，优先级最高
        .maven(Path.of("instance/libraries"))                 // Maven 仓
        .store(Path.of("shared-libraries"))                   // 全局扁平仓
        .build();

List<Path> jars = mclhr.resolveCoordinates(List.of("org.example:engine:1.0"));
String classpath = mclhr.classpath(MclhrManifest.parse(json));
```

加载器驱动（`mclhr-ld-spi`）：

```java
public final class MyDriver implements Driver {
    @Override public DriverDescriptor descriptor() {
        return DriverDescriptor.of("my-loader", "My Loader", "1.0.0", 100, "示例");
    }
    @Override public void mount(MclhrBus bus) {
        bus.subscribe(ComposeLaunch.class, 100, (context, draft) -> {
            if (!context.input().mainClass().startsWith("com.example.loader")) return;
            draft.mainClass("com.example.loader.ServerMain");
            draft.property("my.loader.home", context.instanceRoot().toString());
            draft.artifact(ArtifactRef.optional("com.example", "loader-runtime", "1.0"));
        });
        // agent 相位：premain 里改运行中的 JVM
        bus.subscribe(ApplyJvm.class, 100, (context, draft) -> {
            if (context.jvm().modDirectories().isEmpty()) return;
            draft.property("my.loader.extraMods", join(context.jvm().modDirectories()));
        });
    }
}
```

注册：`META-INF/services/com.hibernet.mclhr.ld.Driver`。

## CLI

```bash
# 库
java -jar mclhr.jar resolve   --library org.example:engine:1.0 --store ./libraries
java -jar mclhr.jar classpath --manifest mclhr.json --store ./libraries
java -jar mclhr.jar javafx    --store ./libraries --hmcl-home %APPDATA%\.hmcl

# Minecraft
java -jar mclhr.jar mc info   --instance <dir>
java -jar mclhr.jar mc plan   --instance <dir> --side server --print desc
java -jar mclhr.jar mc run    --instance <dir> --side server --extra-arg nogui
java -jar mclhr.jar mc check  --instance <dir> --side server --deep
java -jar mclhr.jar mc mods   --instance <dir>
java -jar mclhr.jar mc doctor --instance <dir>

# 驱动
java -jar mclhr.jar mc drivers --drivers <dir>
java -jar mclhr.jar mc plan    --instance <dir> --side server --drivers <dir>
java -jar mclhr.jar mc run     --instance <dir> --side server --drivers <dir> \
     --mod-dir <dir> --no-check
```

`--store` / `--drivers` / `--mod-dir` 可重复，顺序即优先级；`--allow-missing` 跳过缺失库。
不传 `--drivers` 时，会自动使用 `<instance>/.mclhr/drivers`（若存在）；`--no-drivers` 强制内置 fallback。

## 驱动矩阵

| 加载器 | ComposeLaunch | ApplyJvm | 额外 mod 目录 |
| --- | --- | --- | --- |
| Fabric / Quilt | KnotServer、intermediary、`fabric.gameJarPath` | `fabric.addMods` | ✅ 目录（`fabric.addMods`） |
| NeoForge 20.x / 26.x | `libraryDirectory` | 同左 | ✅ 目录展开为 jar（`fml.modFolders`） |
| Forge 1.17–26.x | `libraryDirectory` | 同左 | ❌ 无等价属性（只能物化到 `mods/`） |

驱动也可以只做「观察者」：例如 Forge 驱动在收到额外 mod 目录时会明确告警，而不是静默忽略。

## 日志

```java
MclhrLogger log = MclhrLog.get("my-driver");
log.infof("扫描 {} 个 jar", count);
```

宿主可以接管输出：

```java
MclhrLog.setSink((name, level, message, error) -> myLogger.log(level, "[" + name + "] " + message, error));
```

解析顺序：宿主 sink → SLF4J（反射桥接，Minecraft 环境通常有 log4j-slf4j2-impl）→ stderr。

## 完整性预检

`mc check`（或 `plan` / `run` 默认执行）只做制品级检查：

| 检查 | 行为 |
| --- | --- |
| 存在 | classpath / module path / natives 条目必须是文件 |
| 可读 | 能被 `ZipFile` 打开 |
| 损坏 | central directory / entry 读取失败（`--deep` 全量读取） |
| 声明类缺失 | 主类、`META-INF/services/*` 实现类必须在 classpath ∪ module path 中 |
| 类重复 | 只在 classpath 内部比较；平台分类 jar、`META-INF/versions/*`、module path 不参与 |

**不检查**：依赖、side、能力缺口、mod id 重复、版本范围。

## Java Agent

同一个 jar 同时是 agent：

```bash
java -jar mclhr.jar mc plan --instance <dir> --side server --print agent --out plan.json
java -javaagent:mclhr.jar=plan.json -p <modules> --add-modules ALL-MODULE-PATH \
     cpw.mods.bootstraplauncher.BootstrapLauncher --launchTarget forgeserver nogui
```

agent 在 `premain` 应用：系统属性、`appendToSystemClassLoaderSearch`、`java.class.path`、
`Instrumentation.redefineModule`（opens / exports）。

## 仓库布局

扁平（共享库 / 旧 HMCL 缓存迁移）：

```
group_artifact_version[-classifier].jar
```

Maven（Minecraft `libraries/`）：

```
net/minecraftforge/forge/1.20.1-47.4.29/forge-1.20.1-47.4.29-universal.jar
```

## 构建

```powershell
.\build.ps1 -RunTests     # 需要 JDK 17+；会同时构建 build/drivers/*.jar
```

或 Gradle：

```bash
./gradlew build           # 含 :ld-spi 与 :drivers:fabric
```

产物：`build/mclhr.jar`、`build/drivers/mclhr-driver-fabric.jar`。

## 文档

- [PLAN.md](PLAN.md)：2.0 的驱动架构、总线/预检/隔离语义、里程碑；
- [DESIGN.md](DESIGN.md)：组件与设计取舍；
- `../docs/MCLHR-MINECRAFT.md`：Minecraft 四代启动契约与无头验证矩阵。
