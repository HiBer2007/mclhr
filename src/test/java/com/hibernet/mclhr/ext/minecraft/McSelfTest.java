package com.hibernet.mclhr.ext.minecraft;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 无依赖自测：版本 JSON 合并、规则、native、参数占位符、
 * Forge args 文件、模组扫描与信雅互联诊断。
 */
public final class McSelfTest {
    private McSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("mclhr-mc-test");
        try {
            testVersionMergeAndClientPlan(root.resolve("instance"));
            testArgsFile(root.resolve("args-instance"));
            testMods(root.resolve("mods-instance"));
            System.out.println("mclhr mc self-test OK");
        } finally {
            deleteRecursively(root);
        }
    }

    // ------------------------------------------------------------------
    // 版本 JSON / 客户端启动计划
    // ------------------------------------------------------------------

    private static void testVersionMergeAndClientPlan(Path instance) throws Exception {
        Path versions = Files.createDirectories(instance.resolve("versions"));
        Path vanillaDir = Files.createDirectories(versions.resolve("1.20.1"));
        Files.writeString(vanillaDir.resolve("1.20.1.json"), """
                {
                  "id": "1.20.1",
                  "type": "release",
                  "mainClass": "net.minecraft.client.main.Main",
                  "assets": "5",
                  "assetIndex": {"id": "5"},
                  "javaVersion": {"majorVersion": 17},
                  "libraries": [
                    {"name": "com.example:core:1.0",
                     "downloads": {"artifact": {"path": "com/example/core/1.0/core-1.0.jar"}}},
                    {"name": "com.example:maconly:1.0",
                     "rules": [{"action": "allow", "os": {"name": "osx"}}]},
                    {"name": "com.example:native:1.0",
                     "natives": {"windows": "natives-windows"},
                     "downloads": {"classifiers": {"natives-windows":
                       {"path": "com/example/native/1.0/native-1.0-natives-windows.jar"}}}}
                  ],
                  "arguments": {
                    "game": ["--username", "${auth_player_name}"],
                    "jvm": ["-Dexample.root=${library_directory}", "-Dexample.version=${version_name}"]
                  }
                }
                """);
        Files.writeString(vanillaDir.resolve("1.20.1.jar"), "");

        Path forgeDir = Files.createDirectories(versions.resolve("1.20.1-forge-47.4.29"));
        Files.writeString(forgeDir.resolve("1.20.1-forge-47.4.29.json"), """
                {
                  "id": "1.20.1-forge-47.4.29",
                  "inheritsFrom": "1.20.1",
                  "mainClass": "cpw.mods.bootstraplauncher.BootstrapLauncher",
                  "libraries": [
                    {"name": "cpw.mods:bootstraplauncher:1.1.2"},
                    {"name": "net.minecraftforge:forge:1.20.1-47.4.29:universal"}
                  ],
                  "arguments": {
                    "game": ["--launchTarget", "forgeclient"],
                    "jvm": ["-p", "${library_directory}/cpw/mods/bootstraplauncher/1.1.2/bootstraplauncher-1.1.2.jar",
                            "--add-modules", "ALL-MODULE-PATH",
                            "-cp", "${classpath}",
                            "-Djava.library.path=${natives_directory}",
                            "-DignoreList=bootstraplauncher,securejarhandler"]
                  }
                }
                """);
        Files.writeString(forgeDir.resolve("1.20.1-forge-47.4.29.jar"), "");

        Path libraries = instance.resolve("libraries");
        touch(libraries.resolve("com/example/core/1.0/core-1.0.jar"));
        touch(libraries.resolve("com/example/native/1.0/native-1.0.jar"));
        touch(libraries.resolve("com/example/native/1.0/native-1.0-natives-windows.jar"));
        touch(libraries.resolve("com/example/maconly/1.0/maconly-1.0.jar"));
        touch(libraries.resolve("cpw/mods/bootstraplauncher/1.1.2/bootstraplauncher-1.1.2.jar"));
        touch(libraries.resolve("net/minecraftforge/forge/1.20.1-47.4.29/forge-1.20.1-47.4.29-universal.jar"));

        LaunchPlanner planner = new LaunchPlanner(instance);
        VersionMeta meta = planner.version("1.20.1-forge-47.4.29");
        check("1.20.1-forge-47.4.29".equals(meta.id()), "合并后的 id 错误: " + meta.id());
        check("cpw.mods.bootstraplauncher.BootstrapLauncher".equals(meta.mainClass()), "mainClass 未被子版本覆盖");
        check(meta.javaMajor() == 17, "父版本 javaVersion 未继承");
        check(meta.libraries().size() == 5, "库合并数量错误: " + meta.libraries().size());
        check(LoaderKind.detect(meta.mainClass(), meta.libraries()) == LoaderKind.FORGE_MODERN,
                "加载器识别错误");

        LaunchRequest request = new LaunchRequest()
                .versionId("1.20.1-forge-47.4.29").checkIntegrity(false)
                .gameDir(instance)
                .platform("windows")
                .placeholder("auth_player_name", "Tester")
                .addProgramArg("--demo");
        PlanResult result = planner.planDetailed(request);
        LaunchPlan plan = result.plan();

        List<String> classpath = plan.classpath().stream().map(path -> path.getFileName().toString()).toList();
        check(classpath.contains("1.20.1-forge-47.4.29.jar"), "缺少客户端 jar: " + classpath);
        check(classpath.contains("core-1.0.jar"), "缺少普通库: " + classpath);
        check(classpath.contains("bootstraplauncher-1.1.2.jar"), "缺少 bootstraplauncher: " + classpath);
        check(!classpath.contains("maconly-1.0.jar"), "osx 限定库不应出现在 Windows 计划里");
        check(plan.natives().size() == 1, "native 数量错误: " + plan.natives().size());
        check(plan.natives().get(0).jar().getFileName().toString().equals("native-1.0-natives-windows.jar"),
                "native jar 错误");
        check(plan.programArgs().contains("--username") && plan.programArgs().contains("Tester"),
                "game 参数未展开: " + plan.programArgs());
        check(plan.programArgs().contains("--launchTarget") && plan.programArgs().contains("--demo"),
                "程序参数错误: " + plan.programArgs());
        check(plan.jvmArgs().contains("-cp"), "缺少 -cp: " + plan.jvmArgs());
        int cpIndex = plan.jvmArgs().indexOf("-cp");
        String cpValue = plan.jvmArgs().get(cpIndex + 1);
        check(!cpValue.contains("${"), "-cp 的占位符未被替换: " + cpValue);
        check(cpValue.split(java.util.regex.Pattern.quote(java.io.File.pathSeparator)).length
                        >= plan.classpath().size(),
                "-cp 条目数少于 classpath: " + cpValue);
        check(plan.jvmArgs().stream().noneMatch(arg -> arg.contains("${")),
                "JVM 参数里仍有未替换的占位符: " + plan.jvmArgs());
        check(plan.jvmArgs().stream().anyMatch(arg -> arg.startsWith("-Dexample.root=")
                        && arg.contains("libraries")),
                "占位符未展开: " + plan.jvmArgs());
        check(plan.jvmArgs().contains("ALL-MODULE-PATH"), "缺失 Forge 的 --add-modules 参数");
        check(result.warnings().stream().noneMatch(warning -> warning.contains("未解析")),
                "不应有未解析占位符: " + result.warnings());

        // macOS：规则生效 + 没有 windows native
        PlanResult mac = planner.planDetailed(new LaunchRequest()
                .versionId("1.20.1-forge-47.4.29").checkIntegrity(false).platform("osx"));
        check(mac.plan().classpath().stream().anyMatch(path -> path.getFileName().toString().equals("maconly-1.0.jar")),
                "macOS 计划应包含 osx 限定库");
        check(mac.plan().natives().isEmpty(), "macOS 计划不应有 Windows native");
    }

    // ------------------------------------------------------------------
    // Forge 安装器 args 文件
    // ------------------------------------------------------------------

    private static void testArgsFile(Path instance) throws Exception {
        Path argsDir = Files.createDirectories(
                instance.resolve("libraries/net/minecraftforge/forge/1.20.1-47.4.29"));
        Path argsFile = argsDir.resolve("win_args.txt");
        Files.writeString(argsFile, """
                -p libraries/p1.jar;libraries/p2.jar
                --add-modules ALL-MODULE-PATH
                --add-opens java.base/java.util.jar=cpw.mods.securejarhandler
                -DlegacyClassPath=libraries/c1.jar;libraries/c2.jar
                -DlibraryDirectory=libraries
                cpw.mods.bootstraplauncher.BootstrapLauncher
                --launchTarget forgeserver
                """);
        touch(instance.resolve("libraries/p1.jar"));
        touch(instance.resolve("libraries/c1.jar"));

        LaunchPlan plan = ArgsFile.read(argsFile, instance, ";", List.of("nogui"));
        check("cpw.mods.bootstraplauncher.BootstrapLauncher".equals(plan.mainClass()),
                "main class 解析错误: " + plan.mainClass());
        check(plan.modulePath().size() == 2, "模块路径数量错误: " + plan.modulePath());
        check(plan.modulePath().get(0).isAbsolute(), "模块路径应被绝对化: " + plan.modulePath());
        check(plan.classpath().isEmpty(), "args 文件没有 -cp，classpath 应为空");
        check(plan.programArgs().equals(List.of("--launchTarget", "forgeserver", "nogui")),
                "程序参数错误: " + plan.programArgs());
        String legacy = plan.jvmArgs().stream()
                .filter(arg -> arg.startsWith("-DlegacyClassPath="))
                .findFirst().orElseThrow();
        check(legacy.contains(instance.toAbsolutePath().toString().replace("\\", "\\\\")) || legacy.contains(instance.toAbsolutePath().toString()),
                "legacyClassPath 未绝对化: " + legacy);
        String libraryDirectory = plan.jvmArgs().stream()
                .filter(arg -> arg.startsWith("-DlibraryDirectory="))
                .findFirst().orElseThrow();
        check(libraryDirectory.equals("-DlibraryDirectory=" + instance.toAbsolutePath().resolve("libraries")),
                "libraryDirectory 未绝对化: " + libraryDirectory);
        check(plan.argFileText().contains("ALL-MODULE-PATH"), "argfile 输出缺少参数");
    }

    // ------------------------------------------------------------------
    // 模组扫描 + 信雅互联
    // ------------------------------------------------------------------

    private static void testMods(Path instance) throws Exception {
        Path mods = Files.createDirectories(instance.resolve("mods"));

        Map<String, String> fabricEntries = new LinkedHashMap<>();
        fabricEntries.put("fabric.mod.json", """
                {"schemaVersion":1,"id":"testmod","version":"1.0.0","name":"Test Mod",
                 "environment":"*","entrypoints":{"main":["com.test.Test"]},
                 "jars":[{"file":"META-INF/jars/nested.jar"}]}
                """);
        fabricEntries.put("META-INF/jars/nested.jar", "");
        writeJar(mods.resolve("test-fabric-mod.jar"), fabricEntries, Map.of());

        Map<String, String> forgeEntries = new LinkedHashMap<>();
        forgeEntries.put("META-INF/mods.toml", """
                modLoader = "javafml"
                loaderVersion = "[47,)"
                license = "MIT"

                [[mods]]
                  modId = "testforge"
                  version = "1.0.0"
                  displayName = "Test Forge Mod"
                """);
        forgeEntries.put("META-INF/jarjar/metadata.json", """
                {"jars":[{"identifier":{"group":"com.example","artifact":"nestedlib"},
                  "version":{"range":"[1.0,2.0)","artifactVersion":"1.0.0"},
                  "path":"META-INF/jarjar/nestedlib-1.0.0.jar","isObfuscated":false}]}
                """);
        forgeEntries.put("META-INF/jarjar/nestedlib-1.0.0.jar", "");
        writeJar(mods.resolve("test-forge-mod.jar"), forgeEntries, Map.of());

        Map<String, String> connectorEntries = new LinkedHashMap<>();
        connectorEntries.put("META-INF/jarjar/Connector-1.0.0-mod.jar", "");
        writeJar(mods.resolve("Connector-1.0.0.jar"), connectorEntries, Map.of(
                "Automatic-Module-Name", "org.sinytra.connector",
                "Specification-Title", "Connector",
                "Specification-Vendor", "Sinytra",
                "Implementation-Version", "1.0.0",
                "Fabric-Loader-Version", "0.19.3"));

        Map<String, String> ffapiEntries = new LinkedHashMap<>();
        ffapiEntries.put("META-INF/mods.toml", """
                modLoader = "javafml"
                loaderVersion = "[47,)"
                license = "Apache-2.0"

                [[mods]]
                  modId = "fabric_api"
                  version = "${file.jarVersion}"
                  displayName = "Forgified Fabric API"
                provides = ["fabric", "fabric-api"]
                """);
        writeJar(mods.resolve("forgified-fabric-api.jar"), ffapiEntries,
                Map.of("Implementation-Version", "0.92.6+1.20.1"));

        List<ModInfo> modsList = ModScanner.scan(mods);
        check(modsList.size() == 4, "模组数量错误: " + modsList.size());

        ModInfo fabric = findByFile(modsList, "test-fabric-mod.jar");
        check(fabric.kind() == ModInfo.Kind.FABRIC, "Fabric 模组识别错误");
        check(fabric.nestedJars().contains("META-INF/jars/nested.jar"), "Fabric JiJ 未识别");
        check(fabric.entrypoints().contains("com.test.Test"), "Fabric entrypoint 未识别");

        ModInfo forge = findByFile(modsList, "test-forge-mod.jar");
        check(forge.kind() == ModInfo.Kind.FORGE, "Forge 模组识别错误");
        check(forge.jarJar().size() == 1 && "com.example".equals(forge.jarJar().get(0).group()),
                "JarJar 元数据未解析: " + forge.jarJar());

        ModInfo connector = findByFile(modsList, "Connector-1.0.0.jar");
        check(connector.isConnector(), "Connector 未识别");
        check("0.19.3".equals(connector.embeddedFabricLoaderVersion()), "内嵌 Fabric Loader 版本未识别");

        ModInfo ffapi = findByFile(modsList, "forgified-fabric-api.jar");
        check(ffapi.isForgifiedFabricApi(), "FFAPI 未识别");
        check("0.92.6+1.20.1".equals(ffapi.version()), "FFAPI 版本替换错误: " + ffapi.version());

        ConnectorSupport.Report report = ConnectorSupport.analyze(modsList);
        check(report.connectorPresent() && report.forgifiedFabricApiPresent(), "Connector/FFAPI 检测失败");
        check(report.fabricModCount() == 1, "Fabric 模组计数错误: " + report.fabricModCount());
        check(report.healthy(), "不应有告警: " + report.warnings());

        // 缺 FFAPI：应当告警
        Path broken = Files.createDirectories(instance.resolve("mods-noffapi"));
        Files.copy(mods.resolve("Connector-1.0.0.jar"), broken.resolve("Connector-1.0.0.jar"));
        Files.copy(mods.resolve("test-fabric-mod.jar"), broken.resolve("test-fabric-mod.jar"));
        ConnectorSupport.Report missing = ConnectorSupport.analyze(broken);
        check(!missing.healthy(), "缺少 FFAPI 时应告警");
        check(missing.warnings().stream().anyMatch(warning -> warning.contains("FFAPI")),
                "缺少 FFAPI 的告警文案不对: " + missing.warnings());
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    private static ModInfo findByFile(List<ModInfo> mods, String fileName) {
        return mods.stream()
                .filter(mod -> mod.fileName().equals(fileName))
                .findFirst()
                .orElseThrow(() -> new AssertionError("找不到模组: " + fileName));
    }

    private static void writeJar(Path target, Map<String, String> entries, Map<String, String> manifest)
            throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
            String manifestText = "Manifest-Version: 1.0\r\n"
                    + manifest.entrySet().stream()
                    .map(entry -> entry.getKey() + ": " + entry.getValue() + "\r\n")
                    .reduce("", String::concat)
                    + "\r\n";
            zip.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zip.write(manifestText.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        Files.write(target, buffer.toByteArray());
    }

    private static Path touch(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        return Files.writeString(file, "");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        List<Path> paths = new ArrayList<>();
        try (var stream = Files.walk(root)) {
            stream.forEach(paths::add);
        }
        paths.sort(Comparator.reverseOrder());
        for (Path path : paths) {
            Files.deleteIfExists(path);
        }
    }
}
