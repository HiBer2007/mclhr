package com.hibernet.mclhr.ext.minecraft;

import com.hibernet.mclhr.MclhrException;
import com.hibernet.mclhr.MclhrLibrary;
import com.hibernet.mclhr.MclhrResolver;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minecraft 版本 JSON 里的一条 library。
 *
 * <p>与 mclhr 核心的 {@link MclhrLibrary} 相比多了 Minecraft 特有的信息：
 * {@code downloads.artifact.path}（权威相对路径）、{@code natives} 映射、
 * {@code extract.exclude} 解压排除以及平台 {@code rules}。</p>
 *
 * <p>名称语法：{@code group:artifact:version[:classifier][@ext]}。</p>
 */
public final class LibraryEntry {

    /** 一个下载项（path 相对 {@code libraries/}）。 */
    public record Download(String path, String sha1, long size, String url) {
    }

    private final String name;
    private final String group;
    private final String artifact;
    private final String version;
    private final String classifier;
    private final String extension;
    private final Download download;
    private final Map<String, Download> classifierDownloads;
    private final Map<String, String> natives;
    private final List<Rule> rules;
    private final List<String> extractExclude;

    private LibraryEntry(String name, String group, String artifact, String version,
                         String classifier, String extension, Download download,
                         Map<String, Download> classifierDownloads,
                         Map<String, String> natives, List<Rule> rules,
                         List<String> extractExclude) {
        this.name = name;
        this.group = group;
        this.artifact = artifact;
        this.version = version;
        this.classifier = classifier;
        this.extension = extension;
        this.download = download;
        this.classifierDownloads = classifierDownloads;
        this.natives = natives;
        this.rules = rules;
        this.extractExclude = extractExclude;
    }

    public String name() {
        return name;
    }

    public String group() {
        return group;
    }

    public String artifact() {
        return artifact;
    }

    public String version() {
        return version;
    }

    public String classifier() {
        return classifier;
    }

    public String extension() {
        return extension;
    }

    public Download download() {
        return download;
    }

    public Map<String, String> natives() {
        return natives;
    }

    public List<Rule> rules() {
        return rules;
    }

    public List<String> extractExclude() {
        return extractExclude;
    }

    /** 用于去重的坐标键（不含版本，便于「后出现的覆盖先出现的」）。 */
    public String coordinateKey() {
        return group + ":" + artifact + (classifier == null || classifier.isBlank() ? "" : ":" + classifier);
    }

    public boolean allowed(RuleContext context) {
        return Rule.allows(rules, context);
    }

    /** 只有本地原生库的分条（1.19+ 的 {@code natives-windows} 之类），不进 classpath。 */
    public boolean isNativeOnly() {
        return classifier != null && classifier.startsWith("natives");
    }

    /** 老式 {@code natives} 映射：当前平台需要的 native classifier；无则为 {@code null}。 */
    public String nativeClassifier(RuleContext context) {
        if (natives.isEmpty()) {
            return null;
        }
        String value = natives.get(context.osName());
        if (value == null) {
            value = natives.get("natives-" + context.osName());
        }
        if (value == null) {
            return null;
        }
        return value.replace("${arch}", context.archBits());
    }

    /** 当前平台的 native 下载项；无则 {@code null}。 */
    public Download nativeDownload(RuleContext context) {
        String nativeClassifier = nativeClassifier(context);
        if (nativeClassifier == null) {
            if (!isNativeOnly() || !allowed(context)) {
                return null;
            }
            nativeClassifier = classifier;
        }
        Download known = classifierDownloads.get(nativeClassifier);
        if (known != null) {
            return known;
        }
        String path = group.replace('.', '/') + "/" + artifact + "/" + version + "/"
                + artifact + "-" + version + "-" + nativeClassifier + "." + extension;
        return new Download(path, null, 0L, null);
    }

    /** 转成核心库对象。 */
    public MclhrLibrary asLibrary(String classifierOverride, String sha1) {
        return new MclhrLibrary(group, artifact, version, classifierOverride, sha1, false);
    }

    /** 解析主 artifact（不进 classpath 的原生分条返回 {@code null}）。 */
    public Path resolve(MclhrResolver resolver) throws MclhrException {
        Download artifactDownload = download;
        return resolver.resolve(asLibrary(classifier, artifactDownload == null ? null : artifactDownload.sha1()),
                artifactDownload == null ? null : artifactDownload.path());
    }

    /** 解析当前平台的 native jar。 */
    public Path resolveNative(MclhrResolver resolver, RuleContext context) throws MclhrException {
        Download nativeDownload = nativeDownload(context);
        if (nativeDownload == null) {
            return null;
        }
        String nativeClassifier = nativeClassifier(context);
        if (nativeClassifier == null) {
            nativeClassifier = classifier;
        }
        return resolver.resolve(asLibrary(nativeClassifier, nativeDownload.sha1()), nativeDownload.path());
    }

    public static LibraryEntry fromJson(Map<String, Object> json) throws McException {
        String name = Rule.asString(json.get("name"));
        if (name == null) {
            throw new McException("library 缺少 name: " + json);
        }
        Coordinate coordinate = Coordinate.parse(name);

        Map<String, Download> classifiers = new LinkedHashMap<>();
        Download artifact = null;
        Object downloadsRaw = json.get("downloads");
        if (downloadsRaw instanceof Map<?, ?> downloads) {
            artifact = download(downloads.get("artifact"));
            Object classifiersRaw = downloads.get("classifiers");
            if (classifiersRaw instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    Download value = download(entry.getValue());
                    if (value != null) {
                        classifiers.put(String.valueOf(entry.getKey()), value);
                    }
                }
            }
        }

        Map<String, String> natives = new LinkedHashMap<>();
        Object nativesRaw = json.get("natives");
        if (nativesRaw instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getValue() instanceof String value) {
                    natives.put(String.valueOf(entry.getKey()), value);
                }
            }
        }

        List<String> excludes = new ArrayList<>();
        Object extractRaw = json.get("extract");
        if (extractRaw instanceof Map<?, ?> extract) {
            Object excludeRaw = extract.get("exclude");
            if (excludeRaw instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof String text) {
                        excludes.add(text);
                    }
                }
            }
        }

        List<Rule> rules = Rule.parseList(json.get("rules"));
        return new LibraryEntry(name, coordinate.group, coordinate.artifact, coordinate.version,
                coordinate.classifier, coordinate.extension, artifact, classifiers, natives, rules, excludes);
    }

    private static Download download(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) {
            return null;
        }
        String path = Rule.asString(map.get("path"));
        String sha1 = Rule.asString(map.get("sha1"));
        String url = Rule.asString(map.get("url"));
        long size = 0L;
        Object sizeRaw = map.get("size");
        if (sizeRaw instanceof Number number) {
            size = number.longValue();
        }
        if (path == null && url == null) {
            return null;
        }
        return new Download(path, sha1, size, url);
    }

    /** {@code group:artifact:version[:classifier][@ext]} 的解析结果。 */
    private static final class Coordinate {
        private final String group;
        private final String artifact;
        private final String version;
        private final String classifier;
        private final String extension;

        private Coordinate(String group, String artifact, String version,
                           String classifier, String extension) {
            this.group = group;
            this.artifact = artifact;
            this.version = version;
            this.classifier = classifier;
            this.extension = extension;
        }

        static Coordinate parse(String name) throws McException {
            String text = name.trim();
            String extension = "jar";
            int at = text.indexOf('@');
            if (at > 0) {
                extension = text.substring(at + 1);
                text = text.substring(0, at);
            }
            String[] parts = text.split(":");
            if (parts.length < 3) {
                throw new McException("库坐标格式错误: " + name);
            }
            String classifier = parts.length >= 4 ? parts[3] : null;
            return new Coordinate(parts[0], parts[1], parts[2], classifier, extension);
        }
    }

    @Override
    public String toString() {
        return name;
    }
}
