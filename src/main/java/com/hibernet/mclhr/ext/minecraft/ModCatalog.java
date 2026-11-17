package com.hibernet.mclhr.ext.minecraft;

import com.hibernet.mclhr.Json;
import com.hibernet.mclhr.MclhrException;
import com.hibernet.mclhr.ld.log.MclhrLog;
import com.hibernet.mclhr.ld.log.MclhrLogger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 模组目录 catalog + 物化视图。
 *
 * <p>解决的问题：加载器只认固定位置（例如 Forge 只扫描 {@code mods/}），
 * 而启动器希望模组可以来自任意目录。catalog 把这些目录「投影」到 {@code mods/}：</p>
 *
 * <ul>
 *   <li>来源有序：优先级高的先投影，先到先得；</li>
 *   <li>方式可选：硬链接（默认）/ 复制 / 符号链接；</li>
 *   <li>只读投影：永不修改源 jar，也不解包嵌套 jar；</li>
 *   <li>幂等：状态记录在 {@code .mclhr/materialized.json}，只清理自己创建的文件；</li>
 *   <li>保守：目标位置已有用户文件、或同名不同内容时只告警，不覆盖。</li>
 * </ul>
 *
 * <p>配置（可选）：{@code <instance>/.mclhr/mods.json}</p>
 * <pre>
 * {
 *   "sources": [
 *     { "path": "D:/shared-mods", "mode": "link", "priority": 100 },
 *     { "path": "D:/mods-2",      "mode": "copy", "priority": 50 }
 *   ]
 * }
 * </pre>
 */
public final class ModCatalog {
    private static final MclhrLogger LOG = MclhrLog.get(ModCatalog.class);

    public static final String STATE_DIR = ".mclhr";
    public static final String STATE_FILE = "materialized.json";
    public static final String CONFIG_FILE = "mods.json";

    private ModCatalog() {
    }

    public enum Mode {
        LINK, COPY, SYMLINK;

        public static Mode parse(String value) {
            if (value == null || value.isBlank()) {
                return LINK;
            }
            try {
                return valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("未知物化方式: " + value + "（link|copy|symlink）");
            }
        }
    }

    public enum Action {
        LINKED, COPIED, SYMLINKED, EXISTING, DUPLICATE_ID, NAME_COLLISION, STALE, REPLACED, SKIPPED
    }

    public record Source(Path path, Mode mode, int priority) {
        public Source {
            path = path.toAbsolutePath().normalize();
        }

        public static Source of(Path path) {
            return new Source(path, Mode.LINK, 1000);
        }
    }

    public record Entry(Action action, String name, Path source, Path target, String modId,
                        String version, String sha256, String note) {
    }

    public record Report(List<Entry> entries, List<String> messages, int pruned) {
        public Report {
            entries = List.copyOf(entries);
            messages = List.copyOf(messages);
        }

        public long count(Action action) {
            return entries.stream().filter(entry -> entry.action() == action).count();
        }

        public boolean ok() {
            return entries.stream().noneMatch(entry ->
                    entry.action() == Action.NAME_COLLISION || entry.action() == Action.SKIPPED);
        }

        public String describe() {
            StringBuilder out = new StringBuilder();
            out.append("模组物化：").append(entries.size()).append(" 个条目，清理 ")
                    .append(pruned).append(" 个过期条目\n");
            for (Entry entry : entries) {
                out.append("  [").append(entry.action()).append("] ").append(entry.name());
                if (entry.modId() != null) {
                    out.append(" (").append(entry.modId());
                    if (entry.version() != null) {
                        out.append(' ').append(entry.version());
                    }
                    out.append(')');
                }
                out.append('\n');
                if (entry.source() != null) {
                    out.append("        源: ").append(entry.source()).append('\n');
                }
                if (entry.note() != null) {
                    out.append("        ").append(entry.note()).append('\n');
                }
            }
            for (String message : messages) {
                out.append("  ! ").append(message).append('\n');
            }
            return out.toString();
        }
    }

    public static Path stateFile(Path instanceRoot) {
        return instanceRoot.resolve(STATE_DIR).resolve(STATE_FILE);
    }

    public static Path configFile(Path instanceRoot) {
        return instanceRoot.resolve(STATE_DIR).resolve(CONFIG_FILE);
    }

    /** 读取 {@code mods.json} + 命令行目录，去重后按优先级降序。 */
    public static List<Source> sources(Path instanceRoot, List<Path> extraDirectories, Mode mode)
            throws McException {
        Map<Path, Source> sources = new LinkedHashMap<>();
        for (Source source : readConfig(instanceRoot)) {
            sources.put(source.path(), source);
        }
        if (extraDirectories != null) {
            for (Path directory : extraDirectories) {
                if (directory == null) {
                    continue;
                }
                Path normalized = directory.toAbsolutePath().normalize();
                sources.putIfAbsent(normalized, new Source(normalized, mode, 1000));
            }
        }
        List<Source> ordered = new ArrayList<>(sources.values());
        ordered.sort(Comparator.comparingInt(Source::priority).reversed()
                .thenComparing(source -> source.path().toString()));
        return ordered;
    }

    /** 执行投影（幂等）。 */
    public static Report sync(Path instanceRoot, List<Source> sources, boolean dryRun, boolean prune)
            throws McException {
        Path root = instanceRoot.toAbsolutePath().normalize();
        Path targetDirectory = root.resolve("mods");
        Map<String, StateEntry> state = readState(root);
        Map<String, StateEntry> nextState = new LinkedHashMap<>();
        List<Entry> entries = new ArrayList<>();
        List<String> messages = new ArrayList<>();
        Set<String> seenNames = new LinkedHashSet<>();
        Map<String, String> modIds = new LinkedHashMap<>();

        LOG.infof("模组物化开始：%d 个来源，目标 %s%s%s", sources.size(), targetDirectory,
                dryRun ? "（dry-run）" : "", prune ? "，prune" : "");
        if (!dryRun) {
            try {
                Files.createDirectories(targetDirectory);
            } catch (IOException e) {
                throw new McException("创建 mods 目录失败: " + targetDirectory, e);
            }
        }

        for (Source source : sources) {
            if (!Files.isDirectory(source.path())) {
                messages.add("来源不存在或不是目录: " + source.path());
                continue;
            }
            if (source.path().equals(targetDirectory.toAbsolutePath().normalize())) {
                messages.add("跳过目标目录本身: " + source.path());
                continue;
            }
            List<Path> jars;
            try (Stream<Path> stream = Files.list(source.path())) {
                jars = stream.filter(Files::isRegularFile)
                        .filter(path -> isJar(path.getFileName().toString()))
                        .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                        .toList();
            } catch (IOException e) {
                messages.add("读取来源失败: " + source.path() + "（" + e.getMessage() + "）");
                continue;
            }
            for (Path jar : jars) {
                String name = jar.getFileName().toString();
                String sha;
                try {
                    sha = sha256(jar);
                } catch (IOException e) {
                    entries.add(new Entry(Action.SKIPPED, name, jar, null, null, null, null,
                            "计算 SHA-256 失败: " + e.getMessage()));
                    continue;
                }
                if (!seenNames.add(name)) {
                    entries.add(new Entry(Action.NAME_COLLISION, name, jar, null, null, null, sha,
                            "同名文件已在更高优先级来源中投影，跳过"));
                    continue;
                }
                String modId;
                String version;
                try {
                    ModInfo info = ModScanner.read(jar);
                    modId = info.id();
                    version = info.version();
                } catch (McException | RuntimeException e) {
                    messages.add("读取模组元数据失败（仍会投影）: " + jar + "（" + e.getMessage() + "）");
                    modId = null;
                    version = null;
                }
                if (modId != null) {
                    String previous = modIds.putIfAbsent(modId, name);
                    if (previous != null) {
                        entries.add(new Entry(Action.DUPLICATE_ID, name, jar, null, modId, version, sha,
                                "modId 重复，保留 " + previous + "（重复 mod id 不做强处理）"));
                        continue;
                    }
                }
                Path target = targetDirectory.resolve(name);
                StateEntry previous = state.get(name);
                try {
                    Entry entry = project(jar, target, sha, source.mode(), previous, dryRun);
                    entries.add(entry);
                    if (entry.action() != Action.NAME_COLLISION) {
                        nextState.put(name, new StateEntry(name, jar.toString(), sha, actualMode(entry, source.mode())));
                    } else if (previous != null) {
                        nextState.put(name, previous);
                    }
                } catch (IOException e) {
                    entries.add(new Entry(Action.SKIPPED, name, jar, target, modId, version, sha,
                            "投影失败: " + e.getMessage()));
                }
            }
        }

        int pruned = 0;
        if (prune) {
            for (StateEntry old : state.values()) {
                if (nextState.containsKey(old.name())) {
                    continue;
                }
                Path target = targetDirectory.resolve(old.name());
                if (!Files.exists(target)) {
                    continue;
                }
                String actual;
                try {
                    actual = sha256(target);
                } catch (IOException e) {
                    messages.add("读取过期条目失败（保留）: " + target + "（" + e.getMessage() + "）");
                    continue;
                }
                if (!actual.equals(old.sha256())) {
                    messages.add("过期条目已被用户修改，保留: " + target);
                    continue;
                }
                entries.add(new Entry(Action.STALE, old.name(), Path.of(old.source()), target, null, null, actual,
                        "从状态文件中移除"));
                pruned++;
                if (!dryRun) {
                    try {
                        Files.deleteIfExists(target);
                    } catch (IOException e) {
                        messages.add("删除过期条目失败: " + target + "（" + e.getMessage() + "）");
                    }
                }
            }
        }

        if (!dryRun) {
            writeState(root, nextState);
        }
        LOG.infof("模组物化完成：link=%d copy=%d symlink=%d 已存在=%d 重复 id=%d 清理=%d",
                count(entries, Action.LINKED), count(entries, Action.COPIED),
                count(entries, Action.SYMLINKED), count(entries, Action.EXISTING),
                count(entries, Action.DUPLICATE_ID), pruned);
        return new Report(entries, messages, pruned);
    }

    private static Entry project(Path source, Path target, String sha, Mode mode,
                                 StateEntry previous, boolean dryRun) throws IOException {
        String name = target.getFileName().toString();
        if (Files.exists(target)) {
            String actual = sha256(target);
            if (actual.equals(sha)) {
                return new Entry(Action.EXISTING, name, source, target, null, null, sha, null);
            }
            if (previous == null) {
                return new Entry(Action.NAME_COLLISION, name, source, target, null, null, sha,
                        "目标已存在且不是 mclhr 创建的（内容不同），跳过");
            }
            if (dryRun) {
                return new Entry(Action.REPLACED, name, source, target, null, null, sha, "内容变化，将替换");
            }
            Files.delete(target);
        }
        if (dryRun) {
            Mode planned = mode == Mode.COPY ? Mode.COPY : mode;
            return new Entry(planned == Mode.COPY ? Action.COPIED
                    : planned == Mode.SYMLINK ? Action.SYMLINKED : Action.LINKED,
                    name, source, target, null, null, sha, "dry-run");
        }
        switch (mode) {
            case COPY -> Files.copy(source, target);
            case SYMLINK -> {
                try {
                    Files.createSymbolicLink(target, source);
                } catch (IOException | UnsupportedOperationException e) {
                    LOG.warnf("符号链接失败，退回复制: {}（{}）", source, e.getMessage());
                    Files.copy(source, target);
                    return new Entry(Action.COPIED, name, source, target, null, null, sha,
                            "符号链接不可用，已退回复制");
                }
            }
            default -> {
                try {
                    Files.createLink(target, source);
                } catch (IOException | UnsupportedOperationException e) {
                    LOG.debugf("硬链接失败，退回复制: {}（{}）", source, e.getMessage());
                    Files.copy(source, target);
                    return new Entry(Action.COPIED, name, source, target, null, null, sha,
                            "跨卷/不支持硬链接，已退回复制");
                }
            }
        }
        return new Entry(mode == Mode.COPY ? Action.COPIED
                : mode == Mode.SYMLINK ? Action.SYMLINKED : Action.LINKED,
                name, source, target, null, null, sha, null);
    }

    private static Mode actualMode(Entry entry, Mode requested) {
        return switch (entry.action()) {
            case COPIED -> Mode.COPY;
            case SYMLINKED -> Mode.SYMLINK;
            case LINKED -> Mode.LINK;
            default -> requested;
        };
    }

    private static long count(List<Entry> entries, Action action) {
        return entries.stream().filter(entry -> entry.action() == action).count();
    }

    private static boolean isJar(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".jar") && !lower.endsWith(".disabled.jar");
    }

    public static String sha256(Path file) throws IOException {
        try (InputStream input = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
            }
            return hex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 不可用", e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            out.append(Character.forDigit((value >> 4) & 0xF, 16));
            out.append(Character.forDigit(value & 0xF, 16));
        }
        return out.toString();
    }

    // ------------------------------------------------------------------
    // 状态 / 配置
    // ------------------------------------------------------------------

    private record StateEntry(String name, String source, String sha256, Mode mode) {
    }

    private static Map<String, StateEntry> readState(Path instanceRoot) throws McException {
        Path file = stateFile(instanceRoot);
        Map<String, StateEntry> out = new LinkedHashMap<>();
        if (!Files.isRegularFile(file)) {
            return out;
        }
        Object raw;
        try {
            raw = Json.parse(Files.readString(file));
        } catch (IOException e) {
            throw new McException("读取物化状态失败: " + file, e);
        } catch (MclhrException e) {
            throw new McException("解析物化状态失败: " + file + "（" + e.getMessage() + "）", e);
        }
        if (!(raw instanceof Map<?, ?> map) || !(map.get("entries") instanceof List<?> list)) {
            return out;
        }
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> entry)) {
                continue;
            }
            String name = string(entry.get("name"));
            String source = string(entry.get("source"));
            String sha = string(entry.get("sha256"));
            if (name == null || source == null || sha == null) {
                continue;
            }
            Mode mode = Mode.LINK;
            try {
                mode = Mode.parse(string(entry.get("mode")));
            } catch (IllegalArgumentException ignored) {
                // 未知方式按默认处理
            }
            out.put(name, new StateEntry(name, source, sha, mode));
        }
        return out;
    }

    private static void writeState(Path instanceRoot, Map<String, StateEntry> entries) throws McException {
        Path file = stateFile(instanceRoot);
        List<Object> list = new ArrayList<>();
        for (StateEntry entry : entries.values()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", entry.name());
            item.put("source", entry.source());
            item.put("sha256", entry.sha256());
            item.put("mode", entry.mode().name().toLowerCase(Locale.ROOT));
            list.add(item);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("entries", list);
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, Json.write(root));
        } catch (IOException e) {
            throw new McException("写入物化状态失败: " + file, e);
        }
    }

    private static List<Source> readConfig(Path instanceRoot) throws McException {
        Path file = configFile(instanceRoot);
        List<Source> out = new ArrayList<>();
        if (!Files.isRegularFile(file)) {
            return out;
        }
        Object raw;
        try {
            raw = Json.parse(Files.readString(file));
        } catch (IOException e) {
            throw new McException("读取 mods.json 失败: " + file, e);
        } catch (MclhrException e) {
            throw new McException("解析 mods.json 失败: " + file + "（" + e.getMessage() + "）", e);
        }
        if (!(raw instanceof Map<?, ?> map) || !(map.get("sources") instanceof List<?> list)) {
            return out;
        }
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> source)) {
                continue;
            }
            String path = string(source.get("path"));
            if (path == null || path.isBlank()) {
                continue;
            }
            Path resolved = Path.of(path);
            if (!resolved.isAbsolute()) {
                resolved = instanceRoot.resolve(path);
            }
            Mode mode;
            try {
                mode = Mode.parse(string(source.get("mode")));
            } catch (IllegalArgumentException e) {
                throw new McException("mods.json 配置错误: " + e.getMessage());
            }
            int priority = 0;
            if (source.get("priority") instanceof Number number) {
                priority = number.intValue();
            }
            out.add(new Source(resolved, mode, priority));
        }
        return out;
    }

    private static String string(Object value) {
        return value instanceof String text ? text : null;
    }
}
