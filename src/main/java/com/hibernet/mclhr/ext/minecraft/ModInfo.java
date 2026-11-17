package com.hibernet.mclhr.ext.minecraft;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 一个模组 jar 的元数据快照（只读，不加载任何类）。
 *
 * <p>启动器不应该把模组放进 classpath：Forge/NeoForge 的 FML 与 Fabric 的
 * Knot 都会自己扫描 {@code mods/} 并构造隔离的类加载器。mclhr 在这里只做
 * 「识别 + 报告」，用于界面展示、依赖校验与兼容性诊断。</p>
 */
public final class ModInfo {

    public enum Kind {
        FABRIC, FORGE, NEOFORGE, UNKNOWN
    }

    private final Path file;
    private final Kind kind;
    private final String id;
    private final String version;
    private final String name;
    private final String loaderVersion;
    private final Map<String, String> provides;
    private final List<String> nestedJars;
    private final List<JarJarDependency> jarJar;
    private final Map<String, String> manifest;
    private final List<String> entrypoints;
    private final boolean connector;
    private final boolean forgifiedFabricApi;
    private final boolean fabricApi;
    private final String embeddedFabricLoaderVersion;

    ModInfo(Path file, Kind kind, String id, String version, String name, String loaderVersion,
            Map<String, String> provides, List<String> nestedJars, List<JarJarDependency> jarJar,
            Map<String, String> manifest, List<String> entrypoints, boolean connector,
            boolean forgifiedFabricApi, boolean fabricApi, String embeddedFabricLoaderVersion) {
        this.file = file;
        this.kind = kind;
        this.id = id;
        this.version = version;
        this.name = name;
        this.loaderVersion = loaderVersion;
        this.provides = Map.copyOf(provides);
        this.nestedJars = List.copyOf(nestedJars);
        this.jarJar = List.copyOf(jarJar);
        this.manifest = Map.copyOf(manifest);
        this.entrypoints = List.copyOf(entrypoints);
        this.connector = connector;
        this.forgifiedFabricApi = forgifiedFabricApi;
        this.fabricApi = fabricApi;
        this.embeddedFabricLoaderVersion = embeddedFabricLoaderVersion;
    }

    public Path file() {
        return file;
    }

    public Kind kind() {
        return kind;
    }

    public String id() {
        return id;
    }

    public String version() {
        return version;
    }

    public String name() {
        return name == null ? id : name;
    }

    public String loaderVersion() {
        return loaderVersion;
    }

    public Map<String, String> provides() {
        return provides;
    }

    /** Fabric JiJ / Forge JarJar 的嵌套 jar 相对路径。 */
    public List<String> nestedJars() {
        return nestedJars;
    }

    public List<JarJarDependency> jarJar() {
        return jarJar;
    }

    public Map<String, String> manifest() {
        return manifest;
    }

    public List<String> entrypoints() {
        return entrypoints;
    }

    /** 信雅互联（Sinytra Connector）。 */
    public boolean isConnector() {
        return connector;
    }

    /** Forgified Fabric API（Connector 运行 Fabric 模组所需的 Forge 版 Fabric API）。 */
    public boolean isForgifiedFabricApi() {
        return forgifiedFabricApi;
    }

    /** 原生 Fabric API（在 Forge/NeoForge 上应该换成 FFAPI）。 */
    public boolean isFabricApi() {
        return fabricApi;
    }

    /** Connector 内嵌的 Fabric Loader 版本（来自 jar manifest）。 */
    public String embeddedFabricLoaderVersion() {
        return embeddedFabricLoaderVersion;
    }

    public String fileName() {
        return file.getFileName().toString();
    }

    public String describe() {
        return String.format("%-9s %-28s %-18s %s", kind, id, version, fileName());
    }
}
