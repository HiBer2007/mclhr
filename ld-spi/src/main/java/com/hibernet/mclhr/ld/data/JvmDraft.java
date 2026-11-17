package com.hibernet.mclhr.ld.data;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** agent 相位的草稿：驱动向 JVM 环境贡献属性 / 模块开放 / 额外 classpath。 */
public final class JvmDraft {
    private final Map<String, String> properties = new LinkedHashMap<>();
    private final List<Path> extraClasspath = new ArrayList<>();
    private final List<ModuleAccess> opens = new ArrayList<>();
    private final List<ModuleAccess> exports = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();

    public JvmDraft property(String key, String value) {
        properties.put(key, value);
        return this;
    }

    public JvmDraft extraClasspath(Path jar) {
        extraClasspath.add(jar);
        return this;
    }

    public JvmDraft open(ModuleAccess access) {
        opens.add(access);
        return this;
    }

    public JvmDraft export(ModuleAccess access) {
        exports.add(access);
        return this;
    }

    public JvmDraft note(String note) {
        notes.add(note);
        return this;
    }

    public Map<String, String> properties() {
        return Map.copyOf(properties);
    }

    public List<Path> extraClasspath() {
        return List.copyOf(extraClasspath);
    }

    public List<ModuleAccess> opens() {
        return List.copyOf(opens);
    }

    public List<ModuleAccess> exports() {
        return List.copyOf(exports);
    }

    public List<String> notes() {
        return List.copyOf(notes);
    }

    public boolean isEmpty() {
        return properties.isEmpty() && extraClasspath.isEmpty()
                && opens.isEmpty() && exports.isEmpty();
    }
}
