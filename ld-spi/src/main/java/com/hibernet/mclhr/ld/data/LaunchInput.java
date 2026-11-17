package com.hibernet.mclhr.ld.data;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 驱动可见的只读启动输入。
 *
 * <p>由 core 从版本 JSON / 安装目录构造；驱动不得假设这里包含任何 core 内部对象。</p>
 */
public final class LaunchInput {
    private final Path instanceRoot;
    private final Path gameDir;
    private final Path librariesDirectory;
    private final Path versionsDirectory;
    private final String versionId;
    private final String gameVersion;
    private final String mainClass;
    private final String platform;
    private final Side side;
    private final int javaMajor;
    private final List<ArtifactRef> artifacts;
    private final Path serverJar;
    private final List<Path> modDirectories;
    private final Map<String, String> properties;

    private LaunchInput(Builder builder) {
        this.instanceRoot = builder.instanceRoot;
        this.gameDir = builder.gameDir;
        this.librariesDirectory = builder.librariesDirectory;
        this.versionsDirectory = builder.versionsDirectory;
        this.versionId = builder.versionId;
        this.gameVersion = builder.gameVersion;
        this.mainClass = builder.mainClass;
        this.platform = builder.platform;
        this.side = builder.side;
        this.javaMajor = builder.javaMajor;
        this.artifacts = List.copyOf(builder.artifacts);
        this.serverJar = builder.serverJar;
        this.modDirectories = List.copyOf(builder.modDirectories);
        this.properties = Map.copyOf(builder.properties);
    }

    public static Builder builder() {
        return new Builder();
    }

    public Path instanceRoot() {
        return instanceRoot;
    }

    public Path gameDir() {
        return gameDir;
    }

    public Path librariesDirectory() {
        return librariesDirectory;
    }

    public Path versionsDirectory() {
        return versionsDirectory;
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

    public List<ArtifactRef> artifacts() {
        return artifacts;
    }

    public Path serverJar() {
        return serverJar;
    }

    public List<Path> modDirectories() {
        return modDirectories;
    }

    public Map<String, String> properties() {
        return properties;
    }

    /** 构建器。 */
    public static final class Builder {
        private Path instanceRoot;
        private Path gameDir;
        private Path librariesDirectory;
        private Path versionsDirectory;
        private String versionId;
        private String gameVersion;
        private String mainClass;
        private String platform = "windows";
        private Side side = Side.CLIENT;
        private int javaMajor;
        private final List<ArtifactRef> artifacts = new java.util.ArrayList<>();
        private Path serverJar;
        private final List<Path> modDirectories = new java.util.ArrayList<>();
        private final Map<String, String> properties = new java.util.LinkedHashMap<>();

        public Builder instanceRoot(Path value) {
            this.instanceRoot = value;
            return this;
        }

        public Builder gameDir(Path value) {
            this.gameDir = value;
            return this;
        }

        public Builder librariesDirectory(Path value) {
            this.librariesDirectory = value;
            return this;
        }

        public Builder versionsDirectory(Path value) {
            this.versionsDirectory = value;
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

        public Builder artifact(ArtifactRef value) {
            this.artifacts.add(value);
            return this;
        }

        public Builder artifacts(List<ArtifactRef> values) {
            this.artifacts.addAll(values);
            return this;
        }

        public Builder serverJar(Path value) {
            this.serverJar = value;
            return this;
        }

        public Builder modDirectory(Path value) {
            this.modDirectories.add(value);
            return this;
        }

        public Builder property(String key, String value) {
            this.properties.put(key, value);
            return this;
        }

        public LaunchInput build() {
            return new LaunchInput(this);
        }
    }
}
