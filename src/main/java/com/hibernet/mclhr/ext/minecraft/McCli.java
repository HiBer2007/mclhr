package com.hibernet.mclhr.ext.minecraft;

import com.hibernet.mclhr.MclhrException;
import com.hibernet.mclhr.bus.DriverRegistry;
import com.hibernet.mclhr.check.CheckRequest;
import com.hibernet.mclhr.check.IntegrityChecker;
import com.hibernet.mclhr.check.IntegrityReport;
import com.hibernet.mclhr.ld.DriverException;
import com.hibernet.mclhr.ld.log.LogLevel;
import com.hibernet.mclhr.ld.log.MclhrLog;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code mclhr mc ...} 子命令：把 mclhr 的 Minecraft 能力暴露给脚本与排障人员。
 *
 * <pre>
 * mclhr mc info   --instance &lt;dir&gt; [--version id]
 * mclhr mc plan   --instance &lt;dir&gt; [--side client|server] [--print command|argfile|bat|desc|json] [--out file]
 * mclhr mc mods   --instance &lt;dir&gt;
 * mclhr mc doctor --instance &lt;dir&gt;
 * </pre>
 */
public final class McCli {
    private McCli() {
    }

    /** 直接入口：{@code java -cp mclhr.jar com.hibernet.mclhr.ext.minecraft.McCli ...}。 */
    public static void main(String[] args) {
        int code;
        try {
            code = run(args);
        } catch (MclhrException e) {
            System.err.println("mclhr mc: " + e.getMessage());
            code = 2;
        }
        System.exit(code);
    }

    public static int run(String[] args) throws MclhrException {
        if (args.length == 0) {
            usage();
            return 1;
        }
        String command = args[0];
        int start = 1;
        // mc mods sync 作为 mods 的子命令
        if ("mods".equals(command) && args.length > 1 && "sync".equals(args[1])) {
            command = "sync";
            start = 2;
        }
        Options options = new Options();
        try {
            options.parse(args, start);
        } catch (McException e) {
            System.err.println("mclhr mc: " + e.getMessage());
            return 2;
        }
        if (options.verbose) {
            MclhrLog.setLevel(LogLevel.DEBUG);
        }
        try {
            return switch (command) {
                case "info" -> info(options);
                case "plan" -> plan(options);
                case "run" -> run(options);
                case "check" -> check(options);
                case "drivers" -> drivers(options);
                case "sync" -> modsSync(options);
                case "mods" -> mods(options);
                case "doctor" -> doctor(options);
                case "version" -> {
                    System.out.println("mclhr-mc " + com.hibernet.mclhr.MclhrCli.version());
                    yield 0;
                }
                case "--help", "-h", "help" -> {
                    usage();
                    yield 0;
                }
                default -> {
                    throw new McException("未知子命令: " + command);
                }
            };
        } catch (McException e) {
            System.err.println("mclhr mc: " + e.getMessage());
            return 2;
        }
    }

    private static int info(Options options) throws McException {
        Path root = options.instance();
        LaunchPlanner planner = new LaunchPlanner(root);
        VersionMeta meta = planner.version(options.version);
        LoaderKind kind = LoaderKind.detect(meta.mainClass(), meta.libraries());
        System.out.println("安装目录   : " + root);
        System.out.println("版本       : " + meta.id() + " (游戏 " + meta.gameVersion() + ")");
        System.out.println("加载器     : " + kind);
        System.out.println("主类       : " + meta.mainClass());
        System.out.println("Java 要求  : " + (meta.javaMajor() > 0 ? meta.javaMajor() + "+" : "未知"));
        System.out.println("库数量     : " + meta.libraries().size());
        System.out.println("客户端 jar : " + meta.clientJar(root.resolve("versions")));
        return 0;
    }

    private static int plan(Options options) throws McException {
        materialize(options);
        LaunchPlanner planner = planner(options);
        LaunchRequest request = request(options);

        PlanResult result = planner.planDetailed(request);
        LaunchPlan plan = result.plan();
        for (String warning : result.warnings()) {
            System.err.println("[warn] " + warning);
        }

        String output = switch (options.printMode) {
            case "argfile" -> plan.argFileText();
            case "bat" -> "@echo off\r\n"
                    + (plan.workingDirectory() == null ? "" : "cd /d \"" + plan.workingDirectory() + "\"\r\n")
                    + plan.windowsCommandLine(options.java) + "\r\n";
            case "desc" -> plan.describe();
            case "json" -> toJson(plan, options.java);
            case "agent" -> com.hibernet.mclhr.agent.AgentPlan
                    .from(plan.jvmArgs(), plan.classpath(), options.verbose).toJson();
            default -> plan.windowsCommandLine(options.java);
        };
        if (options.out != null) {
            try {
                Files.writeString(options.out, output);
                System.err.println("已写入 " + options.out);
            } catch (IOException e) {
                throw new McException("写入失败: " + options.out, e);
            }
        } else {
            System.out.println(output);
        }
        return 0;
    }

    /**
     * 直接执行启动计划（无头验证/调试用）。
     *
     * <p>读取子进程输出并原样转发；命中 {@code --stop-on} 标记后向 stdin 写入
     * {@code stop}（Minecraft 服务端的正常关闭命令），用于「启动成功即退出」的
     * 自动化测试。</p>
     */
    private static int run(Options options) throws McException {
        materialize(options);
        LaunchPlanner planner = planner(options);
        PlanResult result = planner.planDetailed(request(options));
        for (String warning : result.warnings()) {
            System.err.println("[warn] " + warning);
        }
        LaunchPlan plan = result.plan();
        Path javaExecutable = options.java != null ? options.java : defaultJava();
        List<String> command = new ArrayList<>();
        command.add(javaExecutable.toString());
        if (options.agent != null) {
            com.hibernet.mclhr.agent.AgentPlan agentPlan = com.hibernet.mclhr.agent.AgentPlan
                    .from(plan.jvmArgs(), plan.classpath(), options.verbose)
                    .withContext(options.instance(), options.version,
                            options.side == LaunchRequest.Side.SERVER ? "server" : "client",
                            plan.mainClass(), options.modDirectories);
            Path planFile;
            try {
                planFile = Files.createTempFile("mclhr-agent", ".json");
                agentPlan.write(planFile);
            } catch (IOException | com.hibernet.mclhr.MclhrException e) {
                throw new McException("创建 agent 计划文件失败", e);
            }
            command.add("-javaagent:" + options.agent + "=" + planFile);
            if (options.noDrivers) {
                command.add("-Dmclhr.noDrivers=true");
            } else {
                List<Path> directories = new ArrayList<>(options.driverDirectories);
                if (directories.isEmpty()) {
                    Path instanceDrivers = options.instance().resolve(".mclhr").resolve("drivers");
                    if (Files.isDirectory(instanceDrivers)) {
                        directories.add(instanceDrivers);
                    }
                }
                if (!directories.isEmpty()) {
                    command.add("-Dmclhr.drivers=" + String.join(java.io.File.pathSeparator,
                            directories.stream().map(Path::toString).toList()));
                }
            }
            command.addAll(moduleArguments(plan.jvmArgs()));
            if (plan.mainClass() != null) {
                command.add(plan.mainClass());
            }
            command.addAll(plan.programArgs());
            System.err.println("[mclhr] agent 计划: " + planFile);
        } else {
            command.addAll(plan.jvmArgs());
            if (plan.mainClass() != null) {
                command.add(plan.mainClass());
            }
            command.addAll(plan.programArgs());
        }
        System.out.println("[mclhr] " + String.join(" ", command.stream()
                .map(LaunchPlan::quoteForShell).toList()));

        ProcessBuilder builder = new ProcessBuilder(command);
        if (plan.workingDirectory() != null) {
            builder.directory(plan.workingDirectory().toFile());
        }
        builder.redirectErrorStream(true);

        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            throw new McException("启动失败: " + e.getMessage(), e);
        }

        Thread watchdog = new Thread(() -> {
            try {
                Thread.sleep(Math.max(1, options.timeoutSeconds) * 1000L);
                if (process.isAlive()) {
                    System.err.println("[mclhr] 超时，强制结束进程");
                    process.destroyForcibly();
                }
            } catch (InterruptedException ignored) {
                // 正常结束
            }
        }, "mclhr-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();

        boolean markerSeen = false;
        java.util.concurrent.atomic.AtomicBoolean shuttingDown =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        java.io.Writer stdin = new java.io.BufferedWriter(
                new java.io.OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
        try (var reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                System.out.println(line);
                if (!markerSeen && options.stopOn.stream().anyMatch(line::contains)) {
                    markerSeen = true;
                    if (!options.noStop) {
                        System.err.println("[mclhr] 已命中停止标记，发送 stop");
                        startStopLoop(stdin, shuttingDown);
                    }
                }
            }
        } catch (IOException e) {
            throw new McException("读取进程输出失败: " + e.getMessage(), e);
        } finally {
            shuttingDown.set(true);
            try {
                stdin.close();
            } catch (IOException ignored) {
                // 进程已退出
            }
        }

        int exitCode;
        try {
            exitCode = process.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            return 130;
        }
        watchdog.interrupt();
        if (markerSeen) {
            return 0;
        }
        return exitCode;
    }

    /**
     * 反复发送 {@code stop} 直到进程退出。
     *
     * <p>Minecraft 的 console handler 在初始化完成前不会消费 stdin：
     * 标记（例如模组加载日志）往往早于服务器就绪，只发一次会被忽略。
     * 这里每 2–3 秒重发一次，最多 10 次；进程退出后写入会失败，线程自然结束。</p>
     */
    private static void startStopLoop(java.io.Writer stdin,
                                      java.util.concurrent.atomic.AtomicBoolean shuttingDown) {
        Thread thread = new Thread(() -> {
            for (int attempt = 0; attempt < 10 && !shuttingDown.get(); attempt++) {
                try {
                    Thread.sleep(attempt == 0 ? 2000L : 3000L);
                } catch (InterruptedException e) {
                    return;
                }
                if (shuttingDown.get()) {
                    return;
                }
                try {
                    stdin.write("stop");
                    stdin.write(System.lineSeparator());
                    stdin.flush();
                } catch (IOException e) {
                    return;
                }
            }
        }, "mclhr-stop");
        thread.setDaemon(true);
        thread.start();
    }

    private static Path defaultJava() {
        String executable = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")
                ? "java.exe" : "java";
        return Path.of(System.getProperty("java.home"), "bin", executable);
    }

    /** agent 模式下只保留必须在 JVM 启动时给出的模块参数。 */
    private static List<String> moduleArguments(List<String> jvmArgs) {
        List<String> out = new ArrayList<>();
        java.util.Set<String> withValue = java.util.Set.of(
                "-p", "--module-path", "--add-modules", "--enable-native-access");
        for (int i = 0; i < jvmArgs.size(); i++) {
            String arg = jvmArgs.get(i);
            if (withValue.contains(arg) && i + 1 < jvmArgs.size()) {
                out.add(arg);
                out.add(jvmArgs.get(++i));
            }
        }
        return out;
    }

    private static LaunchRequest request(Options options) {
        LaunchRequest request = new LaunchRequest()
                .versionId(options.version)
                .side(options.side)
                .gameDir(options.gameDir)
                .nativesDir(options.nativesDir)
                .platform(options.platform);
        for (String feature : options.features) {
            int equals = feature.indexOf('=');
            if (equals > 0) {
                request.feature(feature.substring(0, equals), Boolean.parseBoolean(feature.substring(equals + 1)));
            }
        }
        for (String placeholder : options.placeholders) {
            int equals = placeholder.indexOf('=');
            if (equals > 0) {
                request.placeholder(placeholder.substring(0, equals), placeholder.substring(equals + 1));
            }
        }
        options.extraJvm.forEach(request::addJvmArg);
        options.extraProgram.forEach(request::addProgramArg);
        if (!options.materialize) {
            options.modDirectories.forEach(request::addModDirectory);
        }
        request.checkIntegrity(!options.noCheck).deepCheck(options.deepCheck);
        return request;
    }

    private static LaunchPlanner planner(Options options) throws McException {
        DriverRegistry registry = registryOrNull(options);
        return registry == null
                ? new LaunchPlanner(options.instance())
                : new LaunchPlanner(options.instance(), registry);
    }

    private static DriverRegistry registry(Options options) throws McException {
        DriverRegistry registry = registryOrNull(options);
        return registry == null ? RegistryHolder.empty() : registry;
    }

    /**
     * 驱动来源优先级：显式 {@code --drivers} → {@code <instance>/.mclhr/drivers}
     * → core jar 内嵌驱动 → 内置 fallback（{@code --no-drivers}）。
     */
    private static DriverRegistry registryOrNull(Options options) throws McException {
        if (options.noDrivers) {
            return null;
        }
        List<Path> directories = new ArrayList<>(options.driverDirectories);
        if (directories.isEmpty()) {
            Path instanceDrivers = options.instance().resolve(".mclhr").resolve("drivers");
            if (Files.isDirectory(instanceDrivers)) {
                directories.add(instanceDrivers);
            }
        }
        if (!directories.isEmpty()) {
            return RegistryHolder.load(directories);
        }
        return RegistryHolder.bundled();
    }

    /** 驱动加载的薄封装，把 DriverException 转成 McException。 */
    private static final class RegistryHolder {
        private RegistryHolder() {
        }

        static DriverRegistry load(List<Path> directories) throws McException {
            try {
                return DriverRegistry.load(directories);
            } catch (DriverException e) {
                throw new McException("驱动加载失败: " + e.getMessage(), e);
            }
        }

        static DriverRegistry bundled() throws McException {
            try {
                return DriverRegistry.loadBundled();
            } catch (DriverException e) {
                throw new McException("内嵌驱动加载失败: " + e.getMessage(), e);
            }
        }

        static DriverRegistry empty() throws McException {
            return load(List.of());
        }
    }

    private static int check(Options options) throws McException {
        materialize(options);
        LaunchPlanner planner = planner(options);
        PlanResult result = planner.planDetailed(request(options).checkIntegrity(false));
        for (String warning : result.warnings()) {
            System.err.println("[warn] " + warning);
        }
        LaunchPlan plan = result.plan();
        IntegrityReport report = IntegrityChecker.check(new CheckRequest(
                plan.classpath(), plan.modulePath(),
                plan.natives().stream().map(NativeExtraction::jar).toList(),
                plan.mainClass(), List.of(), options.deepCheck));
        System.out.print(report.describe());
        return report.ok() ? 0 : 1;
    }

    /** {@code --materialize}：先把外部 mod 目录物化进 mods/，再按普通实例启动。 */
    private static void materialize(Options options) throws McException {
        if (!options.materialize) {
            return;
        }
        ModCatalog.Report report = ModCatalog.sync(options.instance(),
                ModCatalog.sources(options.instance(), options.modDirectories,
                        ModCatalog.Mode.parse(options.catalogMode)),
                false, options.prune);
        System.err.print(report.describe());
        if (!report.ok()) {
            throw new McException("模组物化存在冲突，详见上方报告");
        }
    }

    private static int modsSync(Options options) throws McException {
        ModCatalog.Report report = ModCatalog.sync(options.instance(),
                ModCatalog.sources(options.instance(), options.modDirectories,
                        ModCatalog.Mode.parse(options.catalogMode)),
                options.dryRun, options.prune);
        System.out.print(report.describe());
        return report.ok() ? 0 : 1;
    }

    private static int drivers(Options options) throws McException {
        DriverRegistry registry = registry(options);
        if (registry.drivers().isEmpty()) {
            System.out.println("没有加载任何驱动（--drivers <dir> 指定目录；core 未内嵌驱动）");
            return 0;
        }
        if (options.driversWrite != null) {
            writeHashes(registry, options.driversWrite);
            return 0;
        }
        if (options.driversVerify != null) {
            return verifyHashes(registry, options.driversVerify);
        }
        System.out.printf("%-14s %-8s %-8s %-10s %-14s %s%n",
                "ID", "VERSION", "PRIORITY", "SIZE", "SHA256", "NAME / JAR");
        for (DriverRegistry.DriverInfo info : registry.drivers()) {
            System.out.printf("%-14s %-8s %-8d %-10d %-14s %s (%s)%n",
                    info.id(), info.version(), info.priority(), info.size(),
                    info.sha256().substring(0, 14), info.name(), info.jar());
        }
        System.out.println("处理器总数: " + registry.handlerCount());
        return 0;
    }

    private static void writeHashes(DriverRegistry registry, Path file) throws McException {
        StringBuilder out = new StringBuilder();
        for (DriverRegistry.DriverInfo info : registry.drivers()) {
            out.append(info.sha256()).append("  ").append(info.jar()).append('\n');
        }
        try {
            Files.writeString(file, out.toString());
        } catch (IOException e) {
            throw new McException("写入驱动校验文件失败: " + file, e);
        }
        System.out.println("已写入 " + registry.drivers().size() + " 个驱动的 SHA-256: " + file);
    }

    private static int verifyHashes(DriverRegistry registry, Path file) throws McException {
        Map<String, String> expected = new java.util.LinkedHashMap<>();
        try {
            for (String line : Files.readAllLines(file)) {
                String value = line.trim();
                if (value.isEmpty() || value.startsWith("#")) {
                    continue;
                }
                String[] parts = value.split("\\s+", 2);
                if (parts.length == 2) {
                    expected.put(parts[1].trim(), parts[0].toLowerCase(java.util.Locale.ROOT));
                }
            }
        } catch (IOException e) {
            throw new McException("读取驱动校验文件失败: " + file, e);
        }
        int failures = 0;
        for (DriverRegistry.DriverInfo info : registry.drivers()) {
            String want = expected.remove(info.jar());
            if (want == null) {
                System.out.println("  [EXTRA] " + info.jar() + "（校验文件里没有）");
                continue;
            }
            if (want.equalsIgnoreCase(info.sha256())) {
                System.out.println("  [OK] " + info.jar());
            } else {
                failures++;
                System.out.println("  [MISMATCH] " + info.jar() + "\n      期望 " + want
                        + "\n      实际 " + info.sha256());
            }
        }
        for (String missing : expected.keySet()) {
            failures++;
            System.out.println("  [MISSING] " + missing);
        }
        System.out.println(failures == 0 ? "驱动校验通过: " + registry.drivers().size() + " 个"
                : "驱动校验失败: " + failures + " 项");
        return failures == 0 ? 0 : 1;
    }

    private static String toJson(LaunchPlan plan, Path java) {
        StringBuilder out = new StringBuilder();
        out.append('{');
        out.append("\"mainClass\":").append(quote(plan.mainClass()));
        out.append(",\"workingDirectory\":").append(quote(String.valueOf(plan.workingDirectory())));
        out.append(",\"jvmArgs\":[");
        appendArray(out, plan.jvmArgs());
        out.append("],\"programArgs\":[");
        appendArray(out, plan.programArgs());
        out.append("],\"classpath\":[");
        List<String> classpath = plan.classpath().stream().map(Path::toString).toList();
        appendArray(out, classpath);
        out.append("],\"command\":[");
        appendArray(out, plan.command(java));
        out.append("]}");
        return out.toString();
    }

    private static void appendArray(StringBuilder out, List<String> values) {
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(quote(values.get(i)));
        }
    }

    private static String quote(String value) {
        if (value == null) {
            return "null";
        }
        return '"' + value.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }

    private static int mods(Options options) throws McException {
        Path modsDir = options.modsDir != null ? options.modsDir : options.instance().resolve("mods");
        List<ModInfo> mods = ModScanner.scan(modsDir);
        System.out.println("mods 目录: " + modsDir);
        System.out.printf("%-9s %-28s %-18s %s%n", "KIND", "ID", "VERSION", "FILE");
        for (ModInfo mod : mods) {
            System.out.printf("%-9s %-28s %-18s %s%n",
                    mod.kind(), nullSafe(mod.id()), nullSafe(mod.version()), mod.fileName());
            for (JarJarDependency dependency : mod.jarJar()) {
                System.out.printf("   \\- jarjar %s:%s %s -> %s%n",
                        nullSafe(dependency.group()), nullSafe(dependency.artifact()),
                        nullSafe(dependency.versionRange()), nullSafe(dependency.path()));
            }
            for (String nested : mod.nestedJars()) {
                if (mod.jarJar().isEmpty()) {
                    System.out.println("   \\- jij " + nested);
                }
            }
        }
        System.out.println("共 " + mods.size() + " 个 jar");
        return 0;
    }

    private static int doctor(Options options) throws McException {
        Path modsDir = options.modsDir != null ? options.modsDir : options.instance().resolve("mods");
        ConnectorSupport.Report report = ConnectorSupport.analyze(modsDir);
        System.out.print(report.describe());
        return report.healthy() ? 0 : 1;
    }

    private static String nullSafe(String value) {
        return value == null ? "-" : value;
    }

    private static void usage() {
        System.err.println("""
                mclhr mc — Minecraft 兼容层

                用法:
                  mclhr mc info   --instance <dir> [--version <id>]
                  mclhr mc plan   --instance <dir> [--version <id>] [--side client|server]
                                  [--print command|argfile|bat|desc|json|agent] [--out <file>]
                                  [--java <exe>] [--game-dir <dir>] [--natives <dir>]
                                  [--platform windows|linux|osx] [--verbose]
                                  [--drivers <dir> ...] [--no-drivers]
                                  [--mod-dir <dir> ...] [--materialize] [--mode link|copy|symlink]
                                  [--prune] [--no-check] [--deep]
                                  [--extra-jvm <arg> ...] [--extra-arg <arg> ...]
                                  [--feature <name>=<true|false> ...] [--placeholder <k>=<v> ...]
                  mclhr mc run    --instance <dir> [--version <id>] [--side client|server]
                                  [--java <exe>] [--extra-arg <arg> ...] [--stop-on <text> ...]
                                  [--timeout <seconds>] [--no-stop] [--agent <mclhr.jar>]
                                  [--drivers <dir> ...] [--no-drivers]
                                  [--mod-dir <dir> ...] [--materialize] [--mode link|copy|symlink]
                                  [--prune] [--no-check] [--deep] [--verbose]
                  mclhr mc check  --instance <dir> [--version <id>] [--side client|server]
                                  [--drivers <dir> ...] [--no-drivers] [--deep]
                  mclhr mc drivers --drivers <dir> ... [--write-hashes <file> | --verify <file>]
                  mclhr mc mods sync --instance <dir> [--mod-dir <dir> ...]
                                  [--mode link|copy|symlink] [--prune] [--dry-run]
                  mclhr mc mods   --instance <dir> [--mods <dir>]
                  mclhr mc doctor --instance <dir> [--mods <dir>]

                驱动默认使用 core jar 内嵌的三个驱动；--drivers 覆盖，--no-drivers 用内置 fallback。
                外部 mod 目录默认交给驱动（Fabric/NeoForge）；--materialize 会先物化到 mods/（Forge 需要）。
                """);
    }

    /** 命令行参数。 */
    private static final class Options {
        private Path instanceDir;
        private Path gameDir;
        private Path nativesDir;
        private Path modsDir;
        private Path java;
        private Path out;
        private Path agent;
        private boolean verbose;
        private String version;
        private String platform = RuleContext.normalizeOs(System.getProperty("os.name", ""));
        private String printMode = "command";
        private LaunchRequest.Side side = LaunchRequest.Side.CLIENT;
        private final List<String> extraJvm = new ArrayList<>();
        private final List<String> extraProgram = new ArrayList<>();
        private final List<String> features = new ArrayList<>();
        private final List<String> placeholders = new ArrayList<>();
        private final List<Path> driverDirectories = new ArrayList<>();
        private final List<Path> modDirectories = new ArrayList<>();
        private boolean noCheck;
        private boolean deepCheck;
        private boolean noDrivers;
        private boolean materialize;
        private String catalogMode = "link";
        private boolean prune;
        private boolean dryRun;
        private Path driversWrite;
        private Path driversVerify;
        private final List<String> stopOn = new ArrayList<>(List.of("Done ("));
        private int timeoutSeconds = 180;
        private boolean noStop;

        void parse(String[] args, int start) throws McException {
            for (int i = start; i < args.length; i++) {
                String arg = args[i];
                switch (arg) {
                    case "--instance" -> instanceDir = Path.of(value(args, ++i, arg));
                    case "--version" -> version = value(args, ++i, arg);
                    case "--side" -> side = "server".equalsIgnoreCase(value(args, ++i, arg))
                            ? LaunchRequest.Side.SERVER : LaunchRequest.Side.CLIENT;
                    case "--game-dir" -> gameDir = Path.of(value(args, ++i, arg));
                    case "--natives" -> nativesDir = Path.of(value(args, ++i, arg));
                    case "--mods" -> modsDir = Path.of(value(args, ++i, arg));
                    case "--java" -> java = Path.of(value(args, ++i, arg));
                    case "--out" -> out = Path.of(value(args, ++i, arg));
                    case "--agent" -> agent = Path.of(value(args, ++i, arg));
                    case "--drivers" -> driverDirectories.add(Path.of(value(args, ++i, arg)));
                    case "--no-drivers" -> noDrivers = true;
                    case "--mod-dir" -> modDirectories.add(Path.of(value(args, ++i, arg)));
                    case "--no-check" -> noCheck = true;
                    case "--deep" -> deepCheck = true;
                    case "--materialize" -> materialize = true;
                    case "--mode" -> catalogMode = value(args, ++i, arg);
                    case "--prune" -> prune = true;
                    case "--dry-run" -> dryRun = true;
                    case "--write-hashes" -> driversWrite = Path.of(value(args, ++i, arg));
                    case "--verify" -> driversVerify = Path.of(value(args, ++i, arg));
                    case "--verbose" -> verbose = true;
                    case "--platform" -> platform = value(args, ++i, arg).toLowerCase(Locale.ROOT);
                    case "--print" -> printMode = value(args, ++i, arg).toLowerCase(Locale.ROOT);
                    case "--extra-jvm" -> extraJvm.add(value(args, ++i, arg));
                    case "--extra-arg" -> extraProgram.add(value(args, ++i, arg));
                    case "--feature" -> features.add(value(args, ++i, arg));
                    case "--placeholder" -> placeholders.add(value(args, ++i, arg));
                    case "--stop-on" -> {
                        if (stopOn.size() == 1 && stopOn.get(0).equals("Done (")) {
                            stopOn.clear();
                        }
                        stopOn.add(value(args, ++i, arg));
                    }
                    case "--timeout" -> timeoutSeconds = Integer.parseInt(value(args, ++i, arg));
                    case "--no-stop" -> noStop = true;
                    default -> throw new McException("未知参数: " + arg);
                }
            }
        }

        Path instance() throws McException {
            if (instanceDir == null) {
                throw new McException("需要 --instance <dir>");
            }
            return instanceDir.toAbsolutePath().normalize();
        }

        private static String value(String[] args, int index, String option) throws McException {
            if (index >= args.length) {
                throw new McException(option + " 缺少值");
            }
            return args[index];
        }
    }

    static Map<String, String> debugInfo(LaunchPlanner planner) throws McException {
        VersionMeta meta = planner.version(null);
        return Map.of("id", meta.id(), "main", String.valueOf(meta.mainClass()));
    }
}
