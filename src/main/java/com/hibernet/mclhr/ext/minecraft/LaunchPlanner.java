package com.hibernet.mclhr.ext.minecraft;

import com.hibernet.mclhr.MclhrException;
import com.hibernet.mclhr.MclhrLibrary;
import com.hibernet.mclhr.MclhrResolver;
import com.hibernet.mclhr.MclhrStore;
import com.hibernet.mclhr.bus.DriverRegistry;
import com.hibernet.mclhr.check.CheckRequest;
import com.hibernet.mclhr.check.IntegrityChecker;
import com.hibernet.mclhr.check.IntegrityReport;
import com.hibernet.mclhr.ld.DriverException;
import com.hibernet.mclhr.ld.bus.ComposeLaunch;
import com.hibernet.mclhr.ld.data.ArtifactRef;
import com.hibernet.mclhr.ld.data.DriverContext;
import com.hibernet.mclhr.ld.data.LaunchDraft;
import com.hibernet.mclhr.ld.data.LaunchInput;
import com.hibernet.mclhr.ld.data.Side;
import com.hibernet.mclhr.ld.log.MclhrLog;
import com.hibernet.mclhr.ld.log.MclhrLogger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * 把「一个安装目录」变成「一条可执行的 JVM 命令行」。
 *
 * <p>覆盖四代启动契约：</p>
 * <ul>
 *   <li>原版 / Fabric：库由版本 JSON 描述，启动器组装 {@code -cp}；</li>
 *   <li>Forge 1.16 及更早：LaunchWrapper，库 + {@code minecraftArguments}；</li>
 *   <li>Forge 1.17–1.21：Bootstraplauncher + {@code -p} 模块路径，
 *       服务端由安装器生成 {@code win_args.txt}/{@code unix_args.txt}；</li>
 *   <li>Forge 26 / NeoForge 26：shim jar 或普通 classpath + {@code startup} 主类。</li>
 * </ul>
 *
 * <p>库文件从 {@code <instance>/libraries}（Maven 布局）解析，
 * 复用 mclhr 的多 store、SHA-1 校验与错误信息。</p>
 */
public final class LaunchPlanner {
    private static final MclhrLogger LOG = MclhrLog.get(LaunchPlanner.class);

    private final Path instanceRoot;
    private final Path versionsDirectory;
    private final Path librariesDirectory;
    private final DirectoryVersionProvider versions;
    private final MclhrResolver resolver;
    private final DriverRegistry drivers;

    public LaunchPlanner(Path instanceRoot) {
        this(instanceRoot, null);
    }

    public LaunchPlanner(Path instanceRoot, DriverRegistry drivers) {
        this.instanceRoot = instanceRoot.toAbsolutePath().normalize();
        this.versionsDirectory = this.instanceRoot.resolve("versions");
        this.librariesDirectory = this.instanceRoot.resolve("libraries");
        this.versions = new DirectoryVersionProvider(this.versionsDirectory);
        this.resolver = new MclhrResolver(List.of(MclhrStore.maven(this.librariesDirectory)), true);
        this.drivers = drivers;
    }

    public Path instanceRoot() {
        return instanceRoot;
    }

    public Path librariesDirectory() {
        return librariesDirectory;
    }

    public MclhrResolver resolver() {
        return resolver;
    }

    public VersionMeta version(String id) throws McException {
        return versions.get(id);
    }

    public PlanResult planDetailed(LaunchRequest request) throws McException {
        LaunchRequest normalized = normalize(request);
        List<String> warnings = new ArrayList<>();
        LaunchPlan plan = normalized.side() == LaunchRequest.Side.SERVER
                ? planServer(normalized, warnings)
                : planClient(normalized, warnings);
        if (normalized.checkIntegrity()) {
            verifyIntegrity(plan, normalized);
        }
        return new PlanResult(plan, warnings);
    }

    public LaunchPlan plan(LaunchRequest request) throws McException {
        return planDetailed(request).plan();
    }

    // ------------------------------------------------------------------
    // 客户端
    // ------------------------------------------------------------------

    private LaunchPlan planClient(LaunchRequest request, List<String> warnings) throws McException {
        if (request.versionId() == null || request.versionId().isBlank()) {
            throw new McException("客户端启动需要 --version（" + instanceRoot
                    + " 下没有可自动选择的版本）");
        }
        VersionMeta meta = versions.get(request.versionId());
        LoaderKind kind = LoaderKind.detect(meta.mainClass(), meta.libraries());
        RuleContext context = context(request);

        Path primaryJar = meta.clientJar(versionsDirectory);
        Path nativesDirectory = nativesDirectory(request, meta.id());
        Placeholders placeholders = placeholders(request, meta, primaryJar)
                .with("natives_directory", nativesDirectory.toString());

        List<Path> classpath = new ArrayList<>();
        List<NativeExtraction> natives = new ArrayList<>();

        if (Files.isRegularFile(primaryJar)) {
            addUnique(classpath, primaryJar);
        } else {
            warnings.add("客户端 jar 不存在: " + primaryJar);
        }

        collectLibraries(meta, context, classpath, natives, nativesDirectory);
        LaunchDraft draft = compose(meta, request, null);
        if (draft != null) {
            applyArtifacts(draft, classpath);
            warnings.addAll(draft.notes());
        }
        placeholders.with("classpath", join(classpath));

        List<String> jvmArgs = new ArrayList<>(request.extraJvmArgs());
        if (draft != null) {
            jvmArgs.addAll(draft.extraJvmArgs());
        }
        jvmArgs.addAll(ArgEntry.expandAll(meta.jvmArgs(), context, placeholders));
        if (draft != null) {
            applyProperties(draft, jvmArgs);
        }
        applyClasspath(jvmArgs, classpath);
        if (!natives.isEmpty() && !hasProperty(jvmArgs, "-Djava.library.path=")) {
            jvmArgs.add("-Djava.library.path=" + nativesDirectory);
        }
        if (Files.isRegularFile(primaryJar) && !hasProperty(jvmArgs, "-Dminecraft.client.jar=")) {
            jvmArgs.add("-Dminecraft.client.jar=" + primaryJar);
        }

        List<String> programArgs = new ArrayList<>();
        if (!meta.gameArgs().isEmpty()) {
            programArgs.addAll(ArgEntry.expandAll(meta.gameArgs(), context, placeholders));
        } else if (meta.legacyArguments() != null && !meta.legacyArguments().isBlank()) {
            programArgs.addAll(ArgsFile.tokenize(meta.legacyArguments()));
            List<String> expanded = new ArrayList<>(programArgs.size());
            for (String value : programArgs) {
                expanded.add(placeholders.apply(value));
            }
            programArgs = expanded;
        }
        if (draft != null) {
            programArgs.addAll(draft.extraProgramArgs());
        }
        programArgs.addAll(request.extraProgramArgs());

        addUnresolvedWarnings(placeholders, warnings);
        warnings.add("loader=" + kind + "，classpath=" + classpath.size() + " 项"
                + (draft == null ? "" : "，drivers=" + drafts(draft)));

        String mainClass = request.mainClassOverride();
        if (mainClass == null && draft != null) {
            mainClass = draft.mainClass();
        }
        if (mainClass == null) {
            mainClass = meta.mainClass();
        }
        if (mainClass == null) {
            throw new McException("版本 " + meta.id() + " 没有 mainClass");
        }
        return new LaunchPlan(jvmArgs, mainClass, programArgs, instanceRoot, classpath, List.of(), natives);
    }

    // ------------------------------------------------------------------
    // 服务端
    // ------------------------------------------------------------------

    private LaunchPlan planServer(LaunchRequest request, List<String> warnings) throws McException {
        Path argsFile = findArgsFile(request.versionId(), request.platform());
        if (argsFile != null) {
            String separator = argsFile.getFileName().toString().startsWith("unix") ? ":" : ";";
            LaunchPlan base = ArgsFile.read(argsFile, instanceRoot, separator, request.extraProgramArgs());
            warnings.add("server 参数来自安装器 args 文件: " + argsFile.getFileName()
                    + "（相对路径已绝对化）");
            LaunchDraft draft = composeForArgs(base, request);
            if (draft != null) {
                warnings.addAll(draft.notes());
            }
            return applyDraft(base, draft, request);
        }

        if (request.versionId() == null || request.versionId().isBlank()) {
            throw new McException("服务端启动需要 --version：没有 versions/ 也没有安装器生成的 args 文件");
        }
        VersionMeta meta = versions.get(request.versionId());
        LoaderKind kind = LoaderKind.detect(meta.mainClass(), meta.libraries());
        warnings.add("server 未找到 args 文件，按版本 JSON 推导（loader=" + kind + "）");

        if (kind == LoaderKind.FABRIC || kind == LoaderKind.QUILT) {
            return fabricServer(request, meta, warnings);
        }
        if (kind == LoaderKind.VANILLA) {
            return vanillaServer(request, meta);
        }
        throw new McException("无法为 " + request.versionId()
                + " 生成服务端启动计划：安装目录里没有 Forge/NeoForge 安装器生成的 args 文件");
    }

    private LaunchPlan fabricServer(LaunchRequest request, VersionMeta meta, List<String> warnings)
            throws McException {
        Path serverJar = findServerJar(meta);
        if (serverJar == null) {
            throw new McException("找不到服务端 jar（versions/" + meta.gameVersion()
                    + "/" + meta.gameVersion() + ".jar 或 server.jar）");
        }
        RuleContext context = context(request);
        Placeholders placeholders = placeholders(request, meta, serverJar)
                .with("natives_directory", nativesDirectory(request, meta.id()).toString());

        List<Path> classpath = new ArrayList<>();
        addUnique(classpath, serverJar);
        collectLibraries(meta, context, classpath, new ArrayList<>(), nativesDirectory(request, meta.id()), false);

        LaunchDraft draft = compose(meta, request, serverJar);
        if (draft != null) {
            applyArtifacts(draft, classpath);
            warnings.addAll(draft.notes());
        } else {
            Path intermediary = resolveOptional("net.fabricmc", "intermediary", meta.gameVersion());
            if (intermediary != null) {
                addUnique(classpath, intermediary);
            } else {
                warnings.add("未找到 net.fabricmc:intermediary:" + meta.gameVersion() + "（部分版本可缺省）");
            }
        }
        placeholders.with("classpath", join(classpath));

        List<String> jvmArgs = new ArrayList<>(request.extraJvmArgs());
        if (draft != null) {
            jvmArgs.addAll(draft.extraJvmArgs());
        }
        jvmArgs.add("-Dfabric.gameJarPath=" + serverJar);
        jvmArgs.addAll(ArgEntry.expandAll(meta.jvmArgs(), context, placeholders));
        if (draft != null) {
            applyProperties(draft, jvmArgs);
        }
        applyClasspath(jvmArgs, classpath);

        String mainClass = request.mainClassOverride();
        if (mainClass == null && draft != null) {
            mainClass = draft.mainClass();
        }
        if (mainClass == null) {
            mainClass = "net.fabricmc.loader.impl.launch.knot.KnotServer";
        }
        List<String> programArgs = new ArrayList<>();
        if (draft != null) {
            programArgs.addAll(draft.extraProgramArgs());
        }
        programArgs.addAll(request.extraProgramArgs());
        return new LaunchPlan(jvmArgs, mainClass, programArgs, instanceRoot,
                classpath, List.of(), List.of());
    }

    private LaunchPlan vanillaServer(LaunchRequest request, VersionMeta meta) throws McException {
        Path serverJar = findServerJar(meta);
        if (serverJar == null) {
            throw new McException("找不到服务端 jar: " + meta.gameVersion());
        }
        List<Path> classpath = new ArrayList<>();
        addUnique(classpath, serverJar);
        for (LibraryEntry library : meta.libraries()) {
            if (!library.allowed(context(request)) || library.isNativeOnly()) {
                continue;
            }
            Path jar = resolveLibrary(library);
            if (jar != null) {
                addUnique(classpath, jar);
            }
        }
        List<String> jvmArgs = new ArrayList<>(request.extraJvmArgs());
        Placeholders placeholders = placeholders(request, meta, serverJar)
                .with("natives_directory", nativesDirectory(request, meta.id()).toString())
                .with("classpath", join(classpath));
        jvmArgs.addAll(ArgEntry.expandAll(meta.jvmArgs(), context(request), placeholders));
        applyClasspath(jvmArgs, classpath);
        String mainClass = request.mainClassOverride() != null
                ? request.mainClassOverride() : "net.minecraft.server.Main";
        return new LaunchPlan(jvmArgs, mainClass, request.extraProgramArgs(), instanceRoot,
                classpath, List.of(), List.of());
    }

    // ------------------------------------------------------------------
    // 公共部分
    // ------------------------------------------------------------------

    private void collectLibraries(VersionMeta meta, RuleContext context, List<Path> classpath,
                                  List<NativeExtraction> natives, Path nativesDirectory)
            throws McException {
        collectLibraries(meta, context, classpath, natives, nativesDirectory, true);
    }

    private void collectLibraries(VersionMeta meta, RuleContext context, List<Path> classpath,
                                  List<NativeExtraction> natives, Path nativesDirectory,
                                  boolean withNatives) throws McException {
        for (LibraryEntry library : meta.libraries()) {
            if (!library.allowed(context)) {
                continue;
            }
            if (library.isNativeOnly()) {
                if (!withNatives) {
                    continue;
                }
                Path nativeJar = resolveNative(library, context);
                if (nativeJar != null) {
                    natives.add(new NativeExtraction(nativeJar, nativesDirectory, library.extractExclude()));
                }
                continue;
            }
            Path jar = resolveLibrary(library);
            if (jar != null) {
                addUnique(classpath, jar);
            }
            if (!withNatives) {
                continue;
            }
            String nativeClassifier = library.nativeClassifier(context);
            if (nativeClassifier != null) {
                Path nativeJar = resolveNative(library, context);
                if (nativeJar != null) {
                    natives.add(new NativeExtraction(nativeJar, nativesDirectory, library.extractExclude()));
                }
            }
        }
    }

    private Path resolveLibrary(LibraryEntry library) throws McException {
        try {
            return library.resolve(resolver);
        } catch (MclhrException e) {
            throw new McException(e.getMessage(), e);
        }
    }

    private Path resolveNative(LibraryEntry library, RuleContext context) throws McException {
        try {
            return library.resolveNative(resolver, context);
        } catch (MclhrException e) {
            throw new McException(e.getMessage(), e);
        }
    }

    private Placeholders placeholders(LaunchRequest request, VersionMeta meta, Path primaryJar) {
        String assetIndex = meta.assetIndex() != null ? meta.assetIndex() : meta.assets();
        return Placeholders.standard(instanceRoot, request.gameDir(), meta.id(), primaryJar)
                .with("assets_index_name", assetIndex == null ? "legacy" : assetIndex)
                .with("version_type", meta.type() == null ? "release" : meta.type())
                .withAll(request.placeholders());
    }

    private RuleContext context(LaunchRequest request) {
        return RuleContext.of(request.platform(),
                RuleContext.normalizeArch(System.getProperty("os.arch", "")), request.features());
    }

    private Path nativesDirectory(LaunchRequest request, String versionId) {
        if (request.nativesDir() != null) {
            return request.nativesDir();
        }
        return instanceRoot.resolve("natives").resolve(versionId);
    }

    private Path findServerJar(VersionMeta meta) {
        if (meta == null) {
            return null;
        }
        List<Path> candidates = List.of(
                versionsDirectory.resolve(meta.id()).resolve(meta.id() + ".jar"),
                versionsDirectory.resolve(meta.gameVersion()).resolve(meta.gameVersion() + ".jar"),
                instanceRoot.resolve("server.jar"));
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    /** 查找安装器生成的 args 文件；有多个时取版本号最大者（或与 preferred 匹配者）。 */
    private Path findArgsFile(String preferredVersion, String platform) {
        String argsName = "osx".equals(platform) || "linux".equals(platform) ? "unix_args.txt" : "win_args.txt";
        List<Path> candidates = new ArrayList<>();
        for (Path base : List.of(librariesDirectory.resolve("net/minecraftforge/forge"),
                librariesDirectory.resolve("net/neoforged/neoforge"))) {
            if (!Files.isDirectory(base)) {
                continue;
            }
            try (Stream<Path> directories = Files.list(base)) {
                List<Path> sorted = directories.filter(Files::isDirectory)
                        .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                        .toList();
                for (Path directory : sorted) {
                    Path file = directory.resolve(argsName);
                    if (Files.isRegularFile(file)) {
                        candidates.add(file);
                    }
                }
            } catch (IOException ignored) {
                // 目录不可读则跳过
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }
        if (preferredVersion != null && !preferredVersion.isBlank()) {
            for (Path candidate : candidates) {
                String parent = candidate.getParent().getFileName().toString().toLowerCase(Locale.ROOT);
                if (parent.equalsIgnoreCase(preferredVersion) || parent.contains(preferredVersion.toLowerCase(Locale.ROOT))) {
                    return candidate;
                }
            }
        }
        return candidates.get(candidates.size() - 1);
    }

    // ------------------------------------------------------------------
    // 驱动
    // ------------------------------------------------------------------

    /** 调用驱动组合启动草稿；没有驱动或没有处理器时返回 null（走内置 fallback）。 */
    private LaunchDraft compose(VersionMeta meta, LaunchRequest request, Path serverJar)
            throws McException {
        LaunchInput.Builder input = baseInput(request, serverJar)
                .versionId(meta.id())
                .gameVersion(meta.gameVersion())
                .mainClass(meta.mainClass())
                .javaMajor(meta.javaMajor());
        for (LibraryEntry library : meta.libraries()) {
            input.artifact(new ArtifactRef(library.group(), library.artifact(), library.version(),
                    library.classifier(), null, false));
        }
        return dispatch(input.build());
    }

    /** 安装器 args 文件场景：用计划里的主类作为驱动匹配依据。 */
    private LaunchDraft composeForArgs(LaunchPlan plan, LaunchRequest request) throws McException {
        LaunchInput.Builder input = baseInput(request, null)
                .versionId(request.versionId() == null ? "" : request.versionId())
                .gameVersion("")
                .mainClass(plan.mainClass());
        return dispatch(input.build());
    }

    private LaunchInput.Builder baseInput(LaunchRequest request, Path serverJar) {
        LaunchInput.Builder input = LaunchInput.builder()
                .instanceRoot(instanceRoot)
                .gameDir(request.gameDir() == null ? instanceRoot : request.gameDir())
                .librariesDirectory(librariesDirectory)
                .versionsDirectory(versionsDirectory)
                .platform(request.platform())
                .side(request.side() == LaunchRequest.Side.SERVER ? Side.SERVER : Side.CLIENT)
                .serverJar(serverJar);
        for (Path directory : request.modDirectories()) {
            input.modDirectory(directory);
        }
        return input;
    }

    private LaunchDraft dispatch(LaunchInput input) throws McException {
        if (drivers == null || !drivers.bus().handles(ComposeLaunch.class)) {
            return null;
        }
        DriverContext context = new DriverContext(input, MclhrLog.get("drivers"));
        try {
            LaunchDraft draft = drivers.bus().dispatch(ComposeLaunch.INSTANCE, context);
            LOG.debugf("驱动组合完成：main={} artifacts={} properties={}",
                    draft.mainClass(), draft.artifacts().size(), draft.properties().size());
            return draft;
        } catch (DriverException e) {
            throw new McException("驱动组合启动计划失败: " + e.getMessage(), e);
        }
    }

    private List<Path> applyArtifacts(LaunchDraft draft, List<Path> classpath) throws McException {
        List<Path> added = new ArrayList<>();
        for (ArtifactRef ref : draft.artifacts()) {
            MclhrLibrary library = new MclhrLibrary(ref.group(), ref.artifact(), ref.version(),
                    ref.classifier(), null, ref.optional());
            try {
                Path jar = resolver.resolve(library, ref.relativePath());
                if (jar != null) {
                    addUnique(classpath, jar);
                    added.add(jar);
                    LOG.debugf("驱动补充库: {}", jar.getFileName());
                } else {
                    LOG.debugf("驱动补充库缺失（optional）: {}", ref.coordinate());
                }
            } catch (MclhrException e) {
                throw new McException("驱动补充库解析失败 " + ref.coordinate() + ": " + e.getMessage(), e);
            }
        }
        return added;
    }

    /**
     * 把草稿合并回安装器 args 文件生成的计划。
     *
     * <p>args 文件场景下 classpath / modulePath 已经写好；驱动通常只补属性
     * （例如 NeoForge 的 {@code fml.modFolders}）。若驱动确实补充了库，
     * 会追加到 {@code -cp}/{@code -classpath} 的值里。</p>
     */
    private LaunchPlan applyDraft(LaunchPlan base, LaunchDraft draft, LaunchRequest request)
            throws McException {
        if (draft == null) {
            return withExtraJvmArgs(base, request.extraJvmArgs());
        }
        List<Path> classpath = new ArrayList<>(base.classpath());
        List<Path> added = applyArtifacts(draft, classpath);
        List<String> jvmArgs = new ArrayList<>(base.jvmArgs());
        jvmArgs.addAll(request.extraJvmArgs());
        jvmArgs.addAll(draft.extraJvmArgs());
        applyProperties(draft, jvmArgs);
        if (!added.isEmpty()) {
            appendClasspath(jvmArgs, added);
        }
        List<String> programArgs = new ArrayList<>(base.programArgs());
        programArgs.addAll(draft.extraProgramArgs());
        return new LaunchPlan(jvmArgs, base.mainClass(), programArgs, base.workingDirectory(),
                classpath, base.modulePath(), base.natives());
    }

    private static void appendClasspath(List<String> jvmArgs, List<Path> added) {
        String joined = join(added);
        for (int i = 0; i + 1 < jvmArgs.size(); i++) {
            String arg = jvmArgs.get(i);
            if ("-cp".equals(arg) || "-classpath".equals(arg) || "--class-path".equals(arg)) {
                jvmArgs.set(i + 1, jvmArgs.get(i + 1) + java.io.File.pathSeparator + joined);
                return;
            }
        }
        jvmArgs.add("-cp");
        jvmArgs.add(joined);
    }

    private static void applyProperties(LaunchDraft draft, List<String> jvmArgs) {
        draft.properties().forEach((key, value) -> {
            String prefix = "-D" + key + "=";
            boolean exists = jvmArgs.stream().anyMatch(arg -> arg.startsWith(prefix));
            if (!exists) {
                jvmArgs.add(prefix + value);
            }
        });
    }

    private static String drafts(LaunchDraft draft) {
        return draft.notes().isEmpty() ? "driver" : String.join("; ", draft.notes());
    }

    private void verifyIntegrity(LaunchPlan plan, LaunchRequest request) throws McException {
        CheckRequest check = new CheckRequest(plan.classpath(), plan.modulePath(),
                plan.natives().stream().map(NativeExtraction::jar).toList(),
                plan.mainClass(), List.of(), request.deepCheck());
        IntegrityReport report = IntegrityChecker.check(check);
        if (!report.ok()) {
            throw new McException("启动前完整性检查失败：\n" + report.describe());
        }
    }

    private Path resolveOptional(String group, String artifact, String version) {
        if (version == null || version.isBlank()) {
            return null;
        }
        MclhrLibrary library = new MclhrLibrary(group, artifact, version, null, null, true);
        try {
            return resolver.resolve(library);
        } catch (MclhrException e) {
            return null;
        }
    }

    private LaunchRequest normalize(LaunchRequest request) throws McException {
        if (request == null) {
            request = new LaunchRequest();
        }
        if (request.instanceRoot() == null) {
            request.instanceRoot(instanceRoot);
        }
        if (request.gameDir() == null) {
            request.gameDir(instanceRoot);
        }
        if (request.versionId() == null || request.versionId().isBlank()) {
            request.versionId(defaultVersionId());
        }
        return request;
    }

    /** 没有指定版本时：唯一版本直接用，多版本按名字排序取最后一个；没有 versions/ 返回 null。 */
    private String defaultVersionId() throws McException {
        if (!Files.isDirectory(versionsDirectory)) {
            return null;
        }
        List<String> ids = new ArrayList<>();
        try (Stream<Path> stream = Files.list(versionsDirectory)) {
            stream.filter(Files::isDirectory)
                    .filter(path -> Files.isRegularFile(path.resolve(path.getFileName() + ".json")))
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .forEach(path -> ids.add(path.getFileName().toString()));
        } catch (IOException e) {
            throw new McException("读取 versions/ 失败: " + versionsDirectory, e);
        }
        if (ids.isEmpty()) {
            return null;
        }
        return ids.get(ids.size() - 1);
    }

    private void addUnresolvedWarnings(Placeholders placeholders, List<String> warnings) {
        if (!placeholders.unresolved().isEmpty()) {
            warnings.add("未解析的占位符: " + placeholders.unresolved());
        }
    }

    private static LaunchPlan withExtraJvmArgs(LaunchPlan base, List<String> extra) {
        if (extra == null || extra.isEmpty()) {
            return base;
        }
        List<String> jvm = new ArrayList<>(extra);
        jvm.addAll(base.jvmArgs());
        return new LaunchPlan(jvm, base.mainClass(), base.programArgs(), base.workingDirectory(),
                base.classpath(), base.modulePath(), base.natives());
    }

    private static void addUnique(List<Path> paths, Path path) {
        LinkedHashSet<Path> set = new LinkedHashSet<>(paths);
        set.add(path);
        paths.clear();
        paths.addAll(set);
    }

    private static boolean hasProperty(List<String> args, String prefix) {
        for (String arg : args) {
            if (arg.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 把 classpath 写进 JVM 参数。
     *
     * <p>Mojang 的 {@code arguments.jvm} 里本来就有 {@code -cp ${classpath}}，
     * 启动器必须把 {@code ${classpath}} 换掉；否则 JVM 会拿到字面量路径。</p>
     */
    private static void applyClasspath(List<String> jvmArgs, List<Path> classpath) {
        String joined = join(classpath);
        boolean replaced = false;
        for (int i = 0; i < jvmArgs.size(); i++) {
            String arg = jvmArgs.get(i);
            if ("-cp".equals(arg) || "-classpath".equals(arg) || "--class-path".equals(arg)) {
                if (i + 1 < jvmArgs.size()) {
                    jvmArgs.set(i + 1, joined);
                    replaced = true;
                }
            }
        }
        if (!replaced) {
            jvmArgs.add("-cp");
            jvmArgs.add(joined);
        }
    }

    static String join(List<Path> paths) {
        return String.join(java.io.File.pathSeparator, paths.stream().map(Path::toString).toList());
    }
}
