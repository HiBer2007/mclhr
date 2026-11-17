package com.hibernet.mclhr.bus;

import com.hibernet.mclhr.check.CheckRequest;
import com.hibernet.mclhr.check.IntegrityChecker;
import com.hibernet.mclhr.check.IntegrityReport;
import com.hibernet.mclhr.ld.DriverException;
import com.hibernet.mclhr.ld.bus.ApplyJvm;
import com.hibernet.mclhr.ld.bus.ComposeLaunch;
import com.hibernet.mclhr.ld.data.DriverContext;
import com.hibernet.mclhr.ld.data.JvmDraft;
import com.hibernet.mclhr.ld.data.JvmInput;
import com.hibernet.mclhr.ld.data.LaunchDraft;
import com.hibernet.mclhr.ld.data.LaunchInput;
import com.hibernet.mclhr.ld.data.Side;
import com.hibernet.mclhr.ld.log.MclhrLog;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 无依赖自测：总线调度、驱动隔离加载、规划/agent 相位贡献、制品完整性检查。 */
public final class BusSelfTest {
    private BusSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        testBus();
        testRegistryAndDrivers();
        testApplyJvm();
        testIntegrity();
        System.out.println("mclhr bus self-test OK");
    }

    // ------------------------------------------------------------------
    // 总线
    // ------------------------------------------------------------------

    private static void testBus() throws Exception {
        DefaultMclhrBus bus = new DefaultMclhrBus();
        bus.subscribe(ComposeLaunch.class, 20, (context, draft) -> draft.note("second"));
        bus.subscribe(ComposeLaunch.class, 10, (context, draft) -> draft.note("first"));

        LaunchInput input = LaunchInput.builder().versionId("test").side(Side.CLIENT).build();
        LaunchDraft draft = bus.dispatch(ComposeLaunch.INSTANCE, new DriverContext(input, MclhrLog.get("test")));
        check(draft.notes().equals(List.of("first", "second")), "处理器未按优先级执行: " + draft.notes());
        check(bus.handles(ComposeLaunch.class), "bus 应报告可处理 ComposeLaunch");
        check(bus.handlerCount() == 2, "处理器数量错误: " + bus.handlerCount());

        DefaultMclhrBus failing = new DefaultMclhrBus();
        failing.subscribe(ComposeLaunch.class, 1, (context, result) -> {
            throw new DriverException("boom");
        });
        try {
            failing.dispatch(ComposeLaunch.INSTANCE, new DriverContext(input, MclhrLog.get("test")));
            throw new AssertionError("处理器抛异常时应失败");
        } catch (DriverException expected) {
            check(expected.getMessage().contains("compose-launch"), "异常应包含操作 id: " + expected.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // 注册表 + 三个驱动（隔离加载）
    // ------------------------------------------------------------------

    private static void testRegistryAndDrivers() throws Exception {
        DriverRegistry registry = DriverRegistry.load(List.of(driversDirectory()));
        Set<String> ids = registry.drivers().stream()
                .map(DriverRegistry.DriverInfo::id).collect(Collectors.toSet());
        check(ids.equals(Set.of("fabric", "forge", "neoforge")), "驱动集合错误: " + ids);
        check(registry.handlerCount() >= 6, "处理器数量不足: " + registry.handlerCount());

        LaunchDraft fabric = compose(registry, fabricInput("net.fabricmc.loader.impl.launch.knot.KnotClient"));
        check("net.fabricmc.loader.impl.launch.knot.KnotServer".equals(fabric.mainClass()),
                "fabric 服务端主类错误: " + fabric.mainClass());
        check("server.jar".equals(fabric.properties().get("fabric.gameJarPath")),
                "fabric.gameJarPath 错误: " + fabric.properties());
        check(fabric.artifacts().stream().anyMatch(ref -> "intermediary".equals(ref.artifact())),
                "缺少 intermediary 贡献");

        LaunchDraft forge = compose(registry, forgeInput());
        check(forge.properties().get("libraryDirectory").endsWith("libraries"),
                "forge libraryDirectory 错误: " + forge.properties());

        Path mods = Files.createTempDirectory("mclhr-neoforge-mods");
        try {
            Path modJar = writeJar(mods.resolve("test-mod.jar"), Map.of("test/Mod.class", "x"));
            LaunchDraft neoforge = compose(registry, neoforgeInput(mods));
            check(String.valueOf(neoforge.properties().get("fml.modFolders")).contains(modJar.getFileName().toString()),
                    "fml.modFolders 未展开为 jar: " + neoforge.properties());

            // Forge 没有额外目录属性：不能凭空出现 fml.modFolders
            LaunchInput forgeWithMods = LaunchInput.builder()
                    .instanceRoot(Path.of(".").toAbsolutePath().normalize())
                    .librariesDirectory(Path.of("libraries").toAbsolutePath())
                    .mainClass("cpw.mods.bootstraplauncher.BootstrapLauncher")
                    .modDirectory(mods).build();
            LaunchDraft forgeDraft = compose(registry, forgeWithMods);
            check(forgeDraft.properties().get("fml.modFolders") == null,
                    "Forge 不应设置 fml.modFolders: " + forgeDraft.properties());
        } finally {
            deleteRecursively(mods);
        }
    }

    private static void testApplyJvm() throws Exception {
        Path mods = Files.createTempDirectory("mclhr-jvm-mods");
        try {
            Path modJar = writeJar(mods.resolve("fabric-mod.jar"), Map.of("test/Mod.class", "x"));
            DriverRegistry registry = DriverRegistry.load(List.of(driversDirectory()));

            JvmDraft fabric = registry.bus().dispatch(ApplyJvm.INSTANCE, new DriverContext(
                    JvmInput.builder()
                            .instanceRoot(Path.of(".").toAbsolutePath().normalize())
                            .mainClass("net.fabricmc.loader.impl.launch.knot.KnotClient")
                            .modDirectories(List.of(mods))
                            .build(), MclhrLog.get("test")));
            check(mods.toString().equals(fabric.properties().get("fabric.addMods")),
                    "agent 相位 fabric.addMods 错误: " + fabric.properties());

            JvmDraft neoforge = registry.bus().dispatch(ApplyJvm.INSTANCE, new DriverContext(
                    JvmInput.builder()
                            .instanceRoot(Path.of(".").toAbsolutePath().normalize())
                            .mainClass("net.neoforged.fml.startup.Server")
                            .modDirectories(List.of(mods))
                            .build(), MclhrLog.get("test")));
            String folders = neoforge.properties().get("fml.modFolders");
            check(folders != null && folders.contains(modJar.getFileName().toString()),
                    "agent 相位 fml.modFolders 错误: " + neoforge.properties());

            JvmDraft forge = registry.bus().dispatch(ApplyJvm.INSTANCE, new DriverContext(
                    JvmInput.builder()
                            .instanceRoot(Path.of(".").toAbsolutePath().normalize())
                            .mainClass("cpw.mods.bootstraplauncher.BootstrapLauncher")
                            .build(), MclhrLog.get("test")));
            check(forge.properties().get("libraryDirectory") != null,
                    "agent 相位 forge libraryDirectory 缺失: " + forge.properties());
        } finally {
            deleteRecursively(mods);
        }
    }

    // ------------------------------------------------------------------
    // 完整性检查
    // ------------------------------------------------------------------

    private static void testIntegrity() throws Exception {
        Path directory = Files.createTempDirectory("mclhr-integrity");
        try {
            Path a = writeJar(directory.resolve("a.jar"), Map.of(
                    "com/example/A.class", "a",
                    "com/example/B.class", "b"));
            Path b = writeJar(directory.resolve("b.jar"), Map.of("com/example/A.class", "dup"));
            Path corrupt = Files.writeString(directory.resolve("corrupt.jar"), "not a zip");

            IntegrityReport report = IntegrityChecker.check(new CheckRequest(
                    List.of(a, b, corrupt), List.of(), List.of(), "com.example.Main", List.of(), false));
            check(!report.ok(), "应检出错误");
            check(report.errors().stream().anyMatch(issue -> issue.kind().equals("duplicate-class")),
                    "应检出类重复: " + report.describe());
            check(report.errors().stream().anyMatch(issue -> issue.kind().equals("corrupt-jar")),
                    "应检出损坏 jar: " + report.describe());
            check(report.errors().stream().anyMatch(issue -> issue.kind().equals("main-class")),
                    "应检出缺少主类: " + report.describe());

            // 平台分类 jar 的重复属于环境隔离，不报错
            Path linux = writeJar(directory.resolve("native-linux-x86_64.jar"),
                    Map.of("com/example/A.class", "platform"));
            IntegrityReport isolated = IntegrityChecker.check(new CheckRequest(
                    List.of(a, linux), List.of(), List.of(), "com.example.A", List.of(), false));
            check(isolated.ok(), "平台分类 jar 不应触发类重复: " + isolated.describe());

            // 缺失条目应报错
            IntegrityReport missing = IntegrityChecker.check(new CheckRequest(
                    List.of(directory.resolve("not-there.jar")), List.of(), List.of(), null, List.of(), false));
            check(!missing.ok(), "缺失 jar 应报错");
        } finally {
            deleteRecursively(directory);
        }
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    private static Path driversDirectory() {
        // 位置无关：从 test-classes 的 code source 推导 <build>/drivers，
        // 这样从任意工作目录运行自测都能找到驱动。
        try {
            Path location = Path.of(BusSelfTest.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
            Path build = Files.isDirectory(location) ? location.getParent() : location.getParent();
            Path drivers = build.resolve("drivers");
            if (Files.isDirectory(drivers)) {
                return drivers;
            }
        } catch (Exception ignored) {
            // 退回工作目录
        }
        Path drivers = Path.of("build", "drivers");
        if (!Files.isDirectory(drivers)) {
            throw new AssertionError("缺少驱动目录（先执行 build.ps1）: " + drivers.toAbsolutePath());
        }
        return drivers;
    }

    private static LaunchDraft compose(DriverRegistry registry, LaunchInput input) throws DriverException {
        return registry.bus().dispatch(ComposeLaunch.INSTANCE,
                new DriverContext(input, MclhrLog.get("test")));
    }

    private static LaunchInput fabricInput(String mainClass) {
        Path root = Path.of(".").toAbsolutePath().normalize();
        return LaunchInput.builder()
                .instanceRoot(root)
                .gameDir(root)
                .librariesDirectory(root.resolve("libraries"))
                .versionsDirectory(root.resolve("versions"))
                .versionId("fabric-loader-0.20.1-26.3")
                .gameVersion("26.3")
                .mainClass(mainClass)
                .platform("windows")
                .side(Side.SERVER)
                .javaMajor(25)
                .serverJar(Path.of("server.jar"))
                .build();
    }

    private static LaunchInput forgeInput() {
        Path root = Path.of(".").toAbsolutePath().normalize();
        return LaunchInput.builder()
                .instanceRoot(root)
                .librariesDirectory(root.resolve("libraries"))
                .versionId("1.20.1-forge-47.4.29")
                .gameVersion("1.20.1")
                .mainClass("cpw.mods.bootstraplauncher.BootstrapLauncher")
                .side(Side.SERVER)
                .build();
    }

    private static LaunchInput neoforgeInput(Path mods) {
        Path root = Path.of(".").toAbsolutePath().normalize();
        return LaunchInput.builder()
                .instanceRoot(root)
                .librariesDirectory(root.resolve("libraries"))
                .versionId("neoforge-26.3.0.103")
                .gameVersion("26.3")
                .mainClass("net.neoforged.fml.startup.Server")
                .side(Side.SERVER)
                .modDirectory(mods)
                .build();
    }

    private static Path writeJar(Path target, Map<String, String> entries) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(target))) {
            Map<String, String> ordered = new LinkedHashMap<>(entries);
            for (Map.Entry<String, String> entry : ordered.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return target;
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
        try (var stream = Files.walk(root)) {
            for (Path path : stream.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
