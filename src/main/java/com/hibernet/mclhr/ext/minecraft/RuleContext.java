package com.hibernet.mclhr.ext.minecraft;

import java.util.Locale;
import java.util.Map;

/**
 * 规则求值环境：操作系统、架构、系统版本与 feature 开关。
 *
 * <p>Mojang 的 {@code rules} 使用 {@code os.name}（windows/linux/osx）、
 * {@code os.arch}（x86/x86_64/arm64）、{@code os.version}（正则）以及
 * {@code features}（例如 {@code is_demo_user}、{@code has_custom_resolution}）。</p>
 */
public final class RuleContext {
    private final String osName;
    private final String osArch;
    private final String osVersion;
    private final Map<String, Boolean> features;

    public RuleContext(String osName, String osArch, String osVersion,
                       Map<String, Boolean> features) {
        this.osName = osName == null ? "" : osName;
        this.osArch = osArch == null ? "" : osArch;
        this.osVersion = osVersion == null ? "" : osVersion;
        this.features = features == null ? Map.of() : Map.copyOf(features);
    }

    /** 当前 JVM 环境。 */
    public static RuleContext current() {
        return current(Map.of());
    }

    public static RuleContext current(Map<String, Boolean> features) {
        return new RuleContext(
                normalizeOs(System.getProperty("os.name", "")),
                normalizeArch(System.getProperty("os.arch", "")),
                System.getProperty("os.version", ""),
                features);
    }

    /** Windows / Linux / macOS 的固定环境，便于跨平台生成启动计划。 */
    public static RuleContext of(String osName, String osArch, Map<String, Boolean> features) {
        return new RuleContext(osName, osArch, "", features);
    }

    public String osName() {
        return osName;
    }

    public String osArch() {
        return osArch;
    }

    public String osVersion() {
        return osVersion;
    }

    public Map<String, Boolean> features() {
        return features;
    }

    /** 32 / 64，用于替换 {@code natives} 里的 {@code ${arch}}。 */
    public String archBits() {
        return "x86".equals(osArch) ? "32" : "64";
    }

    public boolean feature(String name) {
        return Boolean.TRUE.equals(features.get(name));
    }

    public static String normalizeOs(String raw) {
        String value = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        if (value.contains("win")) {
            return "windows";
        }
        if (value.contains("mac") || value.contains("darwin") || value.contains("osx")) {
            return "osx";
        }
        if (value.contains("linux") || value.contains("unix") || value.contains("freebsd")) {
            return "linux";
        }
        return value;
    }

    public static String normalizeArch(String raw) {
        String value = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        return switch (value) {
            case "amd64", "x86_64", "x64", "x86-64" -> "x86_64";
            case "aarch64", "arm64" -> "arm64";
            case "x86", "i386", "i486", "i586", "i686" -> "x86";
            default -> value;
        };
    }

    @Override
    public String toString() {
        return osName + "/" + osArch + (features.isEmpty() ? "" : " " + features);
    }
}
