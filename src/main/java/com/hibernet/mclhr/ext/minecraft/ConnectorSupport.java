package com.hibernet.mclhr.ext.minecraft;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 信雅互联（Sinytra Connector）兼容性诊断。
 *
 * <p>Connector 是运行在 Forge/NeoForge 上的「翻译层」，让 Fabric 模组
 * 能加载到 Forge 环境里。它把 Fabric Loader 作为 JarJar 依赖内嵌在 mod jar 中，
 * 因此启动器<b>只需要把 jar 原样放进 {@code mods/}</b>，不能解包、不能改名成
 * 非 {@code .jar}、也不能把嵌套 jar 摊到 classpath。</p>
 *
 * <p>本类只做静态检查：识别 Connector / FFAPI / Fabric 模组，给出可操作的告警。</p>
 */
public final class ConnectorSupport {
    private ConnectorSupport() {
    }

    public static Report analyze(Path modsDirectory) throws McException {
        return analyze(ModScanner.scan(modsDirectory));
    }

    public static Report analyze(List<ModInfo> mods) {
        ModInfo connector = null;
        ModInfo forgified = null;
        boolean plainFabricApi = false;
        int fabricMods = 0;
        int forgeMods = 0;
        int nestedJars = 0;

        for (ModInfo mod : mods) {
            nestedJars += mod.nestedJars().size();
            if (mod.isConnector()) {
                if (connector == null) {
                    connector = mod;
                }
                continue;
            }
            if (mod.isForgifiedFabricApi()) {
                if (forgified == null) {
                    forgified = mod;
                }
                continue;
            }
            if (mod.isFabricApi()) {
                plainFabricApi = true;
                continue;
            }
            switch (mod.kind()) {
                case FABRIC -> fabricMods++;
                case FORGE, NEOFORGE -> forgeMods++;
                default -> {
                }
            }
        }

        List<String> warnings = new ArrayList<>();
        List<String> notes = new ArrayList<>();

        if (connector != null) {
            notes.add("检测到信雅互联 Connector " + version(connector));
            if (connector.embeddedFabricLoaderVersion() != null) {
                notes.add("Connector 内嵌 Fabric Loader "
                        + connector.embeddedFabricLoaderVersion() + "（JarJar 携带，不要手工替换）");
            }
            if (forgified == null) {
                warnings.add("Connector 需要 Forgified Fabric API（FFAPI）：请把 FFAPI 放进 mods/，"
                        + "不要放原生 Fabric API");
            }
            if (fabricMods == 0) {
                notes.add("mods/ 里没有额外的 Fabric 模组（Connector 已就绪）");
            }
        } else if (fabricMods > 0) {
            warnings.add("mods/ 里有 " + fabricMods + " 个 Fabric 模组，但没有检测到信雅互联（Connector）："
                    + "Forge/NeoForge 不会加载它们");
        }

        if (plainFabricApi) {
            warnings.add("检测到原生 Fabric API：在 Forge/NeoForge 上必须换成 Forgified Fabric API（FFAPI），"
                    + "原生 Fabric API 会把 Fabric Loader 带进 Forge 环境并导致崩溃");
        }
        if (forgified != null && connector == null) {
            notes.add("检测到 FFAPI，但没有 Connector：Fabric 模组仍然不会被加载");
        }

        return new Report(connector != null, connector == null ? null : version(connector),
                connector == null ? null : connector.fileName(),
                forgified != null, forgified == null ? null : version(forgified),
                plainFabricApi, fabricMods, forgeMods, nestedJars, warnings, notes);
    }

    private static String version(ModInfo mod) {
        return mod.version() == null ? "unknown" : mod.version();
    }

    /** 诊断结果。 */
    public record Report(boolean connectorPresent, String connectorVersion, String connectorFile,
                         boolean forgifiedFabricApiPresent, String forgifiedFabricApiVersion,
                         boolean plainFabricApiPresent, int fabricModCount, int forgeModCount,
                         int nestedJarCount, List<String> warnings, List<String> notes) {

        public Report {
            warnings = List.copyOf(warnings);
            notes = List.copyOf(notes);
        }

        public boolean healthy() {
            return warnings.isEmpty();
        }

        public String describe() {
            StringBuilder out = new StringBuilder();
            out.append("信雅互联兼容性检查\n");
            out.append("  Connector        : ").append(connectorPresent ? connectorVersion + " (" + connectorFile + ")" : "未安装").append('\n');
            out.append("  FFAPI            : ").append(forgifiedFabricApiPresent ? forgifiedFabricApiVersion : "未安装").append('\n');
            out.append("  原生 Fabric API  : ").append(plainFabricApiPresent ? "存在（不推荐）" : "无").append('\n');
            out.append("  Fabric 模组      : ").append(fabricModCount).append('\n');
            out.append("  Forge/Neo 模组   : ").append(forgeModCount).append('\n');
            out.append("  嵌套 jar（JiJ/JarJar）: ").append(nestedJarCount).append('\n');
            for (String note : notes) {
                out.append("  [ok] ").append(note).append('\n');
            }
            for (String warning : warnings) {
                out.append("  [!!] ").append(warning).append('\n');
            }
            return out.toString();
        }
    }
}
