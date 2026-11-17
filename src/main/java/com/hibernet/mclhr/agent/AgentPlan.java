package com.hibernet.mclhr.agent;

import com.hibernet.mclhr.Json;
import com.hibernet.mclhr.MclhrException;
import com.hibernet.mclhr.ld.data.ModuleAccess;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Java Agent 的输入计划（JSON）。
 *
 * <p>由 {@code mclhr mc plan --print agent} 生成，交给
 * {@code -javaagent:mclhr.jar=<plan.json>} 在 premain 阶段应用。</p>
 *
 * <p>除 classpath / 属性 / JPMS 访问外，还携带少量上下文（实例目录、版本、side、
 * 主类、额外 mod 目录），供驱动在 {@code ApplyJvm} 操作里使用。</p>
 */
public final class AgentPlan {

    private final List<Path> classpath;
    private final Map<String, String> properties;
    private final List<ModuleAccess> opens;
    private final List<ModuleAccess> exports;
    private final boolean verbose;
    private final Path instanceRoot;
    private final String versionId;
    private final String side;
    private final String mainClass;
    private final List<Path> modDirectories;

    public AgentPlan(List<Path> classpath, Map<String, String> properties,
                     List<ModuleAccess> opens, List<ModuleAccess> exports, boolean verbose,
                     Path instanceRoot, String versionId, String side, String mainClass,
                     List<Path> modDirectories) {
        this.classpath = classpath == null ? List.of() : List.copyOf(classpath);
        this.properties = properties == null ? Map.of() : Map.copyOf(properties);
        this.opens = opens == null ? List.of() : List.copyOf(opens);
        this.exports = exports == null ? List.of() : List.copyOf(exports);
        this.verbose = verbose;
        this.instanceRoot = instanceRoot;
        this.versionId = versionId;
        this.side = side;
        this.mainClass = mainClass;
        this.modDirectories = modDirectories == null ? List.of() : List.copyOf(modDirectories);
    }

    public List<Path> classpath() {
        return classpath;
    }

    public Map<String, String> properties() {
        return properties;
    }

    public List<ModuleAccess> opens() {
        return opens;
    }

    public List<ModuleAccess> exports() {
        return exports;
    }

    public boolean verbose() {
        return verbose;
    }

    public Path instanceRoot() {
        return instanceRoot;
    }

    public String versionId() {
        return versionId;
    }

    public String side() {
        return side;
    }

    public String mainClass() {
        return mainClass;
    }

    public List<Path> modDirectories() {
        return modDirectories;
    }

    /** 从启动计划的 JVM 参数里提取 agent 需要应用的内容。 */
    public static AgentPlan from(List<String> jvmArgs, List<Path> classpath, boolean verbose) {
        Map<String, String> properties = new LinkedHashMap<>();
        List<ModuleAccess> opens = new ArrayList<>();
        List<ModuleAccess> exports = new ArrayList<>();
        List<Path> jars = new ArrayList<>(classpath == null ? List.of() : classpath);

        List<String> args = jvmArgs == null ? List.of() : jvmArgs;
        for (int i = 0; i < args.size(); i++) {
            String arg = args.get(i);
            if (arg.startsWith("-D")) {
                int equals = arg.indexOf('=');
                if (equals > 2) {
                    properties.put(arg.substring(2, equals), arg.substring(equals + 1));
                }
            } else if ("--add-opens".equals(arg) && i + 1 < args.size()) {
                ModuleAccess access = parseAccess(args.get(++i));
                if (access != null) {
                    opens.add(access);
                }
            } else if ("--add-exports".equals(arg) && i + 1 < args.size()) {
                ModuleAccess access = parseAccess(args.get(++i));
                if (access != null) {
                    exports.add(access);
                }
            } else if (("-cp".equals(arg) || "-classpath".equals(arg) || "--class-path".equals(arg))
                    && i + 1 < args.size()) {
                for (String entry : args.get(++i).split(java.io.File.pathSeparator)) {
                    if (!entry.isBlank()) {
                        jars.add(Path.of(entry));
                    }
                }
            }
        }

        // legacyClassPath 只是「用属性传 classpath」的另一种写法，统一折叠成 classpath
        String legacy = properties.remove("legacyClassPath");
        if (legacy != null) {
            for (String entry : legacy.split(java.io.File.pathSeparator)) {
                if (!entry.isBlank()) {
                    jars.add(Path.of(entry));
                }
            }
        }
        return new AgentPlan(jars, properties, opens, exports, verbose, null, null, null, null, List.of());
    }

    /** 补充驱动所需的上下文。 */
    public AgentPlan withContext(Path instanceRoot, String versionId, String side, String mainClass,
                                 List<Path> modDirectories) {
        return new AgentPlan(classpath, properties, opens, exports, verbose,
                instanceRoot, versionId, side, mainClass, modDirectories);
    }

    static ModuleAccess parseAccess(String value) {
        // 形如 java.base/java.util.jar=cpw.mods.securejarhandler,ALL-UNNAMED
        int equals = value.indexOf('=');
        if (equals < 0) {
            return null;
        }
        String left = value.substring(0, equals);
        String right = value.substring(equals + 1);
        int slash = left.indexOf('/');
        if (slash < 0) {
            return null;
        }
        String source = left.substring(0, slash);
        String packageName = left.substring(slash + 1);
        List<String> targets = new ArrayList<>();
        for (String target : right.split(",")) {
            if (!target.isBlank()) {
                targets.add(target.trim());
            }
        }
        return new ModuleAccess(source, packageName, targets);
    }

    public String toJson() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("classpath", classpath.stream().map(Path::toString).toList());
        root.put("properties", properties);
        root.put("opens", accessToJson(opens));
        root.put("exports", accessToJson(exports));
        root.put("verbose", verbose);
        if (instanceRoot != null) {
            root.put("instanceRoot", instanceRoot.toString());
        }
        if (versionId != null) {
            root.put("versionId", versionId);
        }
        if (side != null) {
            root.put("side", side);
        }
        if (mainClass != null) {
            root.put("mainClass", mainClass);
        }
        if (!modDirectories.isEmpty()) {
            root.put("modDirectories", modDirectories.stream().map(Path::toString).toList());
        }
        return Json.write(root);
    }

    public static AgentPlan parse(String text) throws MclhrException {
        Object raw = Json.parse(text);
        if (!(raw instanceof Map<?, ?> map)) {
            throw new MclhrException("agent 计划根节点必须是对象");
        }
        List<Path> classpath = new ArrayList<>();
        if (map.get("classpath") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof String path) {
                    classpath.add(Path.of(path));
                }
            }
        }
        Map<String, String> properties = new LinkedHashMap<>();
        if (map.get("properties") instanceof Map<?, ?> props) {
            for (Map.Entry<?, ?> entry : props.entrySet()) {
                property(properties, String.valueOf(entry.getKey()), entry.getValue());
            }
        }
        List<Path> modDirectories = new ArrayList<>();
        if (map.get("modDirectories") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof String path) {
                    modDirectories.add(Path.of(path));
                }
            }
        }
        String instanceRoot = map.get("instanceRoot") instanceof String value ? value : null;
        String versionId = map.get("versionId") instanceof String value ? value : null;
        String side = map.get("side") instanceof String value ? value : null;
        String mainClass = map.get("mainClass") instanceof String value ? value : null;
        return new AgentPlan(classpath, properties,
                accessFromJson(map.get("opens")), accessFromJson(map.get("exports")),
                Boolean.TRUE.equals(map.get("verbose")),
                instanceRoot == null ? null : Path.of(instanceRoot), versionId, side, mainClass,
                modDirectories);
    }

    private static void property(Map<String, String> properties, String key, Object value) {
        if (value instanceof String text) {
            properties.put(key, text);
        } else if (value != null) {
            properties.put(key, String.valueOf(value));
        }
    }

    private static List<Object> accessToJson(List<ModuleAccess> accesses) {
        List<Object> out = new ArrayList<>(accesses.size());
        for (ModuleAccess access : accesses) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("source", access.source());
            item.put("package", access.packageName());
            item.put("targets", access.targets());
            out.add(item);
        }
        return out;
    }

    private static List<ModuleAccess> accessFromJson(Object raw) {
        List<ModuleAccess> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    out.add(new ModuleAccess(String.valueOf(map.get("source")),
                            String.valueOf(map.get("package")),
                            stringList(map.get("targets"))));
                }
            }
        }
        return out;
    }

    private static List<String> stringList(Object raw) {
        List<String> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                out.add(String.valueOf(item));
            }
        }
        return out;
    }

    public static AgentPlan read(Path file) throws MclhrException {
        try {
            return parse(Files.readString(file));
        } catch (IOException e) {
            throw new MclhrException("读取 agent 计划失败: " + file, e);
        }
    }

    public void write(Path file) throws MclhrException {
        try {
            Files.writeString(file, toJson());
        } catch (IOException e) {
            throw new MclhrException("写入 agent 计划失败: " + file, e);
        }
    }
}
