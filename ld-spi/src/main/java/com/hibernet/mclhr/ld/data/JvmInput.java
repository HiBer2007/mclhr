package com.hibernet.mclhr.ld.data;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * agent 相位（{@link com.hibernet.mclhr.ld.bus.ApplyJvm}）的只读输入。
 *
 * <p>由 core / agent 从启动计划构造；驱动只能读取。</p>
 */
public final class JvmInput {
    private final Path instanceRoot;
    private final String versionId;
    private final String gameVersion;
    private final String mainClass;
    private final String platform;
    private final Side side;
    private final int javaMajor;
    private final List<Path> classpath;
    private final Map<String, String> properties;
    private final List<ModuleAccess> opens;
    private final List<ModuleAccess> exports;
    private final List<String> jvmArgs;
    private final List<Path> modDirectories;

    private JvmInput(Builder builder) {
        this.instanceRoot = builder.instanceRoot;
        this.versionId = builder.versionId;
        this.gameVersion = builder.gameVersion;
        this.mainClass = builder.mainClass;
        this.platform = builder.platform;
        this.side = builder.side;
        this.javaMajor = builder.javaMajor;
        this.classpath = List.copyOf(builder.classpath);
        this.properties = Map.copyOf(builder.properties);
        this.opens = List.copyOf(builder.opens);
        this.exports = List.copyOf(builder.exports);
        this.jvmArgs = List.copyOf(builder.jvmArgs);
        this.modDirectories = List.copyOf(builder.modDirectories);
    }

    public static Builder builder() {
        return new Builder();
    }

    public Path instanceRoot() {
        return instanceRoot;
    }

    public String versionId() {
        return versionId;
    }

    public String gameVersion() {
        return gameVersion;
    }

    public String mainClass() {
        return mainClass;
    }

    public String platform() {
        return platform;
    }

    public Side side() {
        return side;
    }

    public int javaMajor() {
        return javaMajor;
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

    public List<String> jvmArgs() {
        return jvmArgs;
    }

    public List<Path> modDirectories() {
        return modDirectories;
    }

    /** 构建器。 */
    public static final class Builder {
        private Path instanceRoot;
        private String versionId;
        private String gameVersion;
        private String mainClass;
        private String platform = "windows";
        private Side side = Side.CLIENT;
        private int javaMajor;
        private final List<Path> classpath = new ArrayList<>();
        private final Map<String, String> properties = new LinkedHashMap<>();
        private final List<ModuleAccess> opens = new ArrayList<>();
        private final List<ModuleAccess> exports = new ArrayList<>();
        private final List<String> jvmArgs = new ArrayList<>();
        private final List<Path> modDirectories = new ArrayList<>();

        public Builder instanceRoot(Path value) {
            this.instanceRoot = value;
            return this;
        }

        public Builder versionId(String value) {
            this.versionId = value;
            return this;
        }

        public Builder gameVersion(String value) {
            this.gameVersion = value;
            return this;
        }

        public Builder mainClass(String value) {
            this.mainClass = value;
            return this;
        }

        public Builder platform(String value) {
            this.platform = value;
            return this;
        }

        public Builder side(Side value) {
            this.side = value;
            return this;
        }

        public Builder javaMajor(int value) {
            this.javaMajor = value;
            return this;
        }

        public Builder classpath(List<Path> values) {
            this.classpath.addAll(values);
            return this;
        }

        public Builder property(String key, String value) {
            this.properties.put(key, value);
            return this;
        }

        public Builder properties(Map<String, String> values) {
            this.properties.putAll(values);
            return this;
        }

        public Builder open(ModuleAccess value) {
            this.opens.add(value);
            return this;
        }

        public Builder exports(ModuleAccess value) {
            this.exports.add(value);
            return this;
        }

        public Builder jvmArgs(List<String> values) {
            this.jvmArgs.addAll(values);
            return this;
        }

        public Builder modDirectories(List<Path> values) {
            this.modDirectories.addAll(values);
            return this;
        }

        public JvmInput build() {
            return new JvmInput(this);
        }
    }
}
