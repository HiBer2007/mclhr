package com.hibernet.mclhr.ext.minecraft;

import com.hibernet.mclhr.Json;
import com.hibernet.mclhr.MclhrException;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 合并后的 Minecraft 版本元数据（已应用 {@code inheritsFrom}）。
 *
 * <p>这是启动器的核心数据模型：Forge / NeoForge / Fabric 的 profile 都通过
 * {@code inheritsFrom} 叠加在原版版本之上，子版本覆盖父版本的
 * {@code mainClass}、库与参数。</p>
 */
public final class VersionMeta {
    private final String id;
    private final String mainClass;
    private final String inheritsFrom;
    private final String type;
    private final String assets;
    private final String assetIndex;
    private final int javaMajor;
    private final List<LibraryEntry> libraries;
    private final List<ArgEntry> jvmArgs;
    private final List<ArgEntry> gameArgs;
    private final String legacyArguments;
    private final Path jsonFile;

    private VersionMeta(String id, String mainClass, String inheritsFrom, String type,
                        String assets, String assetIndex, int javaMajor,
                        List<LibraryEntry> libraries, List<ArgEntry> jvmArgs,
                        List<ArgEntry> gameArgs, String legacyArguments, Path jsonFile) {
        this.id = id;
        this.mainClass = mainClass;
        this.inheritsFrom = inheritsFrom;
        this.type = type;
        this.assets = assets;
        this.assetIndex = assetIndex;
        this.javaMajor = javaMajor;
        this.libraries = List.copyOf(libraries);
        this.jvmArgs = List.copyOf(jvmArgs);
        this.gameArgs = List.copyOf(gameArgs);
        this.legacyArguments = legacyArguments;
        this.jsonFile = jsonFile;
    }

    public String id() {
        return id;
    }

    public String mainClass() {
        return mainClass;
    }

    public String inheritsFrom() {
        return inheritsFrom;
    }

    public String type() {
        return type;
    }

    public String assets() {
        return assets;
    }

    public String assetIndex() {
        return assetIndex;
    }

    public int javaMajor() {
        return javaMajor;
    }

    public List<LibraryEntry> libraries() {
        return libraries;
    }

    public List<ArgEntry> jvmArgs() {
        return jvmArgs;
    }

    public List<ArgEntry> gameArgs() {
        return gameArgs;
    }

    /** 1.12 及更早版本的 {@code minecraftArguments} 字符串；没有则为 {@code null}。 */
    public String legacyArguments() {
        return legacyArguments;
    }

    public Path jsonFile() {
        return jsonFile;
    }

    /** 上游原版版本号：Fabric/Forge/NeoForge 的 profile 用 {@code inheritsFrom} 指向它。 */
    public String gameVersion() {
        if (inheritsFrom != null && !inheritsFrom.isBlank()) {
            return inheritsFrom;
        }
        return id;
    }

    /** 版本隔离目录下的客户端 jar（{@code versions/<id>/<id>.jar}）。 */
    public Path clientJar(Path versionsDirectory) {
        return versionsDirectory.resolve(id).resolve(id + ".jar");
    }

    public static VersionMeta load(Path versionsDirectory, String id) throws McException {
        return new DirectoryVersionProvider(versionsDirectory).get(id);
    }

    /** 解析单个版本 JSON，并按需合并父版本。 */
    public static VersionMeta parse(Path jsonFile, VersionProvider parents) throws McException {
        Map<String, Object> json;
        try {
            json = object(Json.parse(DirectoryVersionProvider.read(jsonFile)),
                    "版本 JSON 根节点必须是对象: " + jsonFile);
        } catch (MclhrException e) {
            throw new McException("解析版本 JSON 失败: " + jsonFile, e);
        }
        VersionMeta meta = fromJson(json, jsonFile);
        if (meta.inheritsFrom != null && !meta.inheritsFrom.isBlank() && parents != null) {
            VersionMeta parent = parents.get(meta.inheritsFrom);
            if (parent != null) {
                return merge(parent, meta);
            }
        }
        return meta;
    }

    private static VersionMeta fromJson(Map<String, Object> json, Path jsonFile) throws McException {
        String id = string(json.get("id"));
        if (id == null) {
            id = jsonFile == null ? "unknown" : fileNameStem(jsonFile);
        }
        String mainClass = string(json.get("mainClass"));
        String inheritsFrom = string(json.get("inheritsFrom"));
        String type = string(json.get("type"));
        String assets = string(json.get("assets"));
        String assetIndex = assetIndexId(json.get("assetIndex"));
        int javaMajor = javaMajor(json.get("javaVersion"));

        List<LibraryEntry> libraries = new ArrayList<>();
        Object librariesRaw = json.get("libraries");
        if (librariesRaw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    libraries.add(LibraryEntry.fromJson(Rule.cast(map)));
                }
            }
        }

        List<ArgEntry> jvmArgs = List.of();
        List<ArgEntry> gameArgs = List.of();
        Object argumentsRaw = json.get("arguments");
        if (argumentsRaw instanceof Map<?, ?> arguments) {
            jvmArgs = ArgEntry.parseList(arguments.get("jvm"));
            gameArgs = ArgEntry.parseList(arguments.get("game"));
        }
        String legacyArguments = string(json.get("minecraftArguments"));

        return new VersionMeta(id, mainClass, inheritsFrom, type, assets, assetIndex, javaMajor,
                libraries, jvmArgs, gameArgs, legacyArguments, jsonFile);
    }

    /** 父版本在前、子版本覆盖；库按「组:名[:classifier]」去重。 */
    static VersionMeta merge(VersionMeta parent, VersionMeta child) {
        LinkedHashMap<String, LibraryEntry> libraries = new LinkedHashMap<>();
        for (LibraryEntry library : parent.libraries) {
            libraries.put(library.coordinateKey(), library);
        }
        for (LibraryEntry library : child.libraries) {
            libraries.put(library.coordinateKey(), library);
        }

        List<ArgEntry> jvmArgs = new ArrayList<>(parent.jvmArgs);
        jvmArgs.addAll(child.jvmArgs);
        List<ArgEntry> gameArgs = new ArrayList<>(parent.gameArgs);
        gameArgs.addAll(child.gameArgs);

        String mainClass = child.mainClass != null ? child.mainClass : parent.mainClass;
        String type = child.type != null ? child.type : parent.type;
        String assets = child.assets != null ? child.assets : parent.assets;
        String assetIndex = child.assetIndex != null ? child.assetIndex : parent.assetIndex;
        int javaMajor = child.javaMajor > 0 ? child.javaMajor : parent.javaMajor;
        String legacyArguments = child.legacyArguments != null ? child.legacyArguments : parent.legacyArguments;

        return new VersionMeta(child.id, mainClass, child.inheritsFrom, type, assets, assetIndex,
                javaMajor, new ArrayList<>(libraries.values()), jvmArgs, gameArgs,
                legacyArguments, child.jsonFile);
    }

    private static String fileNameStem(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    static String assetIndexId(Object raw) {
        if (raw instanceof Map<?, ?> map) {
            return string(map.get("id"));
        }
        return string(raw);
    }

    static int javaMajor(Object raw) {
        if (raw instanceof Map<?, ?> map) {
            Object major = map.get("majorVersion");
            if (major instanceof Number number) {
                return number.intValue();
            }
        }
        return 0;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> object(Object raw, String message) throws McException {
        if (!(raw instanceof Map<?, ?> map)) {
            throw new McException(message);
        }
        return (Map<String, Object>) map;
    }

    static String string(Object raw) {
        return raw instanceof String text && !text.isBlank() ? text : null;
    }

    @Override
    public String toString() {
        return id + " (" + libraries.size() + " libraries, main=" + mainClass + ")";
    }
}
