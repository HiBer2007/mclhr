package com.hibernet.mclhr.ext.minecraft;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 启动参数的占位符表。
 *
 * <p>Minecraft 版本 JSON 与 Mod 加载器（Forge/NeoForge）都使用
 * {@code ${...}} 占位符；缺失的占位符会原样保留并记入 {@link #unresolved()}，
 * 便于启动器提示而不是算出错误的命令。</p>
 */
public final class Placeholders {
    private final Map<String, String> values;
    private final Set<String> unresolved = new TreeSet<>();

    private Placeholders(Map<String, String> values) {
        this.values = new LinkedHashMap<>(values);
    }

    public static Placeholders empty() {
        return new Placeholders(Map.of());
    }

    /** 启动 Minecraft 所需的标准占位符（不含账号相关项）。 */
    public static Placeholders standard(java.nio.file.Path instanceRoot,
                                        java.nio.file.Path gameDir,
                                        String versionId,
                                        java.nio.file.Path primaryJar) {
        java.nio.file.Path libraries = instanceRoot.resolve("libraries");
        Map<String, String> values = new LinkedHashMap<>();
        values.put("version_name", versionId);
        values.put("game_directory", gameDir.toString());
        values.put("library_directory", libraries.toString());
        values.put("libraries_directory", libraries.toString());
        values.put("classpath_separator", java.io.File.pathSeparator);
        values.put("file_separator", java.io.File.separator);
        values.put("assets_root", instanceRoot.resolve("assets").toString());
        values.put("game_assets", instanceRoot.resolve("assets").toString());
        values.put("primary_jar", primaryJar == null ? "" : primaryJar.toString());
        values.put("primary_jar_name", primaryJar == null ? "" : primaryJar.getFileName().toString());
        values.put("user_type", "legacy");
        values.put("resolution_width", "854");
        values.put("resolution_height", "480");
        values.put("launcher_name", "mclhr");
        values.put("launcher_version", "0.3.0");
        // 由启动计划按需覆盖
        values.put("natives_directory", instanceRoot.resolve("natives").toString());
        return new Placeholders(values);
    }

    public Placeholders with(String key, String value) {
        values.put(key, value == null ? "" : value);
        unresolved.remove(key);
        return this;
    }

    public Placeholders withAll(Map<String, String> extra) {
        if (extra != null) {
            extra.forEach(this::with);
        }
        return this;
    }

    public String get(String key) {
        return values.get(key);
    }

    public boolean has(String key) {
        return values.containsKey(key);
    }

    /** 展开一个字符串里的所有 {@code ${key}}。 */
    public String apply(String text) {
        if (text == null || text.indexOf("${") < 0) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        int index = 0;
        while (true) {
            int start = text.indexOf("${", index);
            if (start < 0) {
                out.append(text, index, text.length());
                break;
            }
            int end = text.indexOf('}', start + 2);
            if (end < 0) {
                out.append(text, index, text.length());
                break;
            }
            out.append(text, index, start);
            String key = text.substring(start + 2, end);
            String value = values.get(key);
            if (value == null) {
                unresolved.add(key);
                out.append(text, start, end + 1);
            } else {
                out.append(value);
            }
            index = end + 1;
        }
        return out.toString();
    }

    public List<String> applyAll(List<String> texts) {
        List<String> out = new ArrayList<>(texts.size());
        for (String text : texts) {
            out.add(apply(text));
        }
        return out;
    }

    public Set<String> unresolved() {
        return Set.copyOf(unresolved);
    }

    @Override
    public String toString() {
        return "Placeholders" + values.keySet().stream()
                .map(key -> key.toLowerCase(Locale.ROOT))
                .toList();
    }
}
