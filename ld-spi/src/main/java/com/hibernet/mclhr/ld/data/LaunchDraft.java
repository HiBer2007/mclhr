package com.hibernet.mclhr.ld.data;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 启动草稿：驱动通过它向 core 贡献数据（builder 式，core 读取后消费）。
 *
 * <p>驱动不能直接改 core 的启动计划；只能在这里追加/覆盖字段。</p>
 */
public final class LaunchDraft {
    private String mainClass;
    private final List<ArtifactRef> artifacts = new ArrayList<>();
    private final Map<String, String> properties = new LinkedHashMap<>();
    private final List<String> extraJvmArgs = new ArrayList<>();
    private final List<String> extraProgramArgs = new ArrayList<>();
    private final List<Path> modDirectories = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();

    public LaunchDraft mainClass(String value) {
        this.mainClass = value;
        return this;
    }

    public LaunchDraft artifact(ArtifactRef value) {
        artifacts.add(value);
        return this;
    }

    public LaunchDraft property(String key, String value) {
        properties.put(key, value);
        return this;
    }

    public LaunchDraft jvmArg(String value) {
        extraJvmArgs.add(value);
        return this;
    }

    public LaunchDraft programArg(String value) {
        extraProgramArgs.add(value);
        return this;
    }

    public LaunchDraft modDirectory(Path value) {
        modDirectories.add(value);
        return this;
    }

    public LaunchDraft note(String value) {
        notes.add(value);
        return this;
    }

    public String mainClass() {
        return mainClass;
    }

    public List<ArtifactRef> artifacts() {
        return List.copyOf(artifacts);
    }

    public Map<String, String> properties() {
        return Map.copyOf(properties);
    }

    public List<String> extraJvmArgs() {
        return List.copyOf(extraJvmArgs);
    }

    public List<String> extraProgramArgs() {
        return List.copyOf(extraProgramArgs);
    }

    public List<Path> modDirectories() {
        return List.copyOf(modDirectories);
    }

    public List<String> notes() {
        return List.copyOf(notes);
    }

    public boolean isEmpty() {
        return mainClass == null && artifacts.isEmpty() && properties.isEmpty()
                && extraJvmArgs.isEmpty() && extraProgramArgs.isEmpty()
                && modDirectories.isEmpty();
    }
}
