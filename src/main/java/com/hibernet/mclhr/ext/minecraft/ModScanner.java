package com.hibernet.mclhr.ext.minecraft;

import com.hibernet.mclhr.Json;
import com.hibernet.mclhr.MclhrException;
import com.hibernet.mclhr.ld.log.MclhrLog;
import com.hibernet.mclhr.ld.log.MclhrLogger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 扫描 {@code mods/} 目录，读取模组元数据（不加载类、不改动 jar）。
 *
 * <p>支持三种元数据：Fabric 的 {@code fabric.mod.json}、
 * Forge 的 {@code META-INF/mods.toml}、NeoForge 的
 * {@code META-INF/neoforge.mods.toml}；同时解析
 * {@code META-INF/jarjar/metadata.json}（JarJar）与
 * {@code fabric.mod.json} 里的 {@code jars}（Fabric JiJ）。</p>
 */
public final class ModScanner {
    private static final MclhrLogger LOG = MclhrLog.get(ModScanner.class);

    private ModScanner() {
    }

    public static List<ModInfo> scan(Path modsDirectory) throws McException {
        List<ModInfo> mods = new ArrayList<>();
        if (modsDirectory == null || !Files.isDirectory(modsDirectory)) {
            return mods;
        }
        List<Path> jars = new ArrayList<>();
        try (var stream = Files.list(modsDirectory)) {
            stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                    .sorted()
                    .forEach(jars::add);
        } catch (IOException e) {
            throw new McException("扫描 mods/ 失败: " + modsDirectory, e);
        }
        for (Path jar : jars) {
            LOG.debugf("[mods] 扫描 {}", jar.getFileName());
            mods.add(read(jar));
        }
        LOG.infof("mods 扫描完成：{} 个 jar（{}）", mods.size(), modsDirectory);
        return mods;
    }

    public static ModInfo read(Path jar) throws McException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            Map<String, String> manifest = readManifest(zip);
            String fabricJson = readText(zip, "fabric.mod.json");
            String neoForgeToml = readText(zip, "META-INF/neoforge.mods.toml");
            String forgeToml = readText(zip, "META-INF/mods.toml");
            String jarJarJson = readText(zip, "META-INF/jarjar/metadata.json");

            List<JarJarDependency> jarJar = parseJarJar(jarJarJson);
            List<String> nested = new ArrayList<>();
            for (JarJarDependency dependency : jarJar) {
                if (dependency.path() != null) {
                    nested.add(dependency.path());
                }
            }

            String id = null;
            String version = null;
            String name = null;
            String loaderVersion = null;
            Map<String, String> provides = new LinkedHashMap<>();
            List<String> entrypoints = new ArrayList<>();
            ModInfo.Kind kind = ModInfo.Kind.UNKNOWN;

            if (fabricJson != null) {
                kind = ModInfo.Kind.FABRIC;
                Map<String, Object> json = object(Json.parse(fabricJson), jar, "fabric.mod.json");
                id = string(json.get("id"));
                version = string(json.get("version"));
                name = string(json.get("name"));
                Object providesRaw = json.get("provides");
                if (providesRaw instanceof Map<?, ?> map) {
                    for (Map.Entry<?, ?> entry : map.entrySet()) {
                        provides.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
                    }
                }
                Object jarsRaw = json.get("jars");
                if (jarsRaw instanceof List<?> list) {
                    for (Object item : list) {
                        if (item instanceof Map<?, ?> map && map.get("file") instanceof String file) {
                            nested.add(file);
                        }
                    }
                }
                Object entrypointsRaw = json.get("entrypoints");
                if (entrypointsRaw instanceof Map<?, ?> map) {
                    for (Object value : map.values()) {
                        if (value instanceof List<?> list) {
                            for (Object item : list) {
                                if (item instanceof String text) {
                                    entrypoints.add(text);
                                } else if (item instanceof Map<?, ?> entry && entry.get("value") instanceof String text) {
                                    entrypoints.add(text);
                                }
                            }
                        }
                    }
                }
            } else if (neoForgeToml != null || forgeToml != null) {
                kind = neoForgeToml != null ? ModInfo.Kind.NEOFORGE : ModInfo.Kind.FORGE;
                Map<String, Map<String, Object>> toml = Toml.parse(neoForgeToml != null ? neoForgeToml : forgeToml);
                loaderVersion = Toml.string(toml.get(""), "loaderVersion");
                Map<String, Object> mods = toml.get("mods#0");
                id = Toml.string(mods, "modId");
                version = Toml.string(mods, "version");
                name = Toml.string(mods, "displayName");
                for (String provided : Toml.list(mods, "provides")) {
                    provides.put(provided, version == null ? "" : version);
                }
                if (version != null && version.contains("${file.jarVersion}")) {
                    String jarVersion = manifest.get("Implementation-Version");
                    if (jarVersion != null) {
                        version = version.replace("${file.jarVersion}", jarVersion);
                    }
                }
            }

            boolean connector = isConnector(manifest, id, provides);
            boolean forgified = isForgifiedFabricApi(name, id, provides);
            boolean fabricApi = "FABRIC".equals(kind.name()) && "fabric-api".equals(id);

            if (version == null) {
                version = manifest.get("Implementation-Version");
            }
            if (name == null && connector) {
                name = "Sinytra Connector";
            }
            LOG.debugf("[mods] {} -> kind={} id={} version={} nested={}",
                    jar.getFileName(), kind, id, version, nested.size());

            return new ModInfo(jar, kind, id, version, name, loaderVersion, provides,
                    nested, jarJar, manifest, entrypoints, connector, forgified, fabricApi,
                    manifest.get("Fabric-Loader-Version"));
        } catch (IOException e) {
            throw new McException("读取模组失败: " + jar, e);
        } catch (MclhrException e) {
            throw new McException("解析模组元数据失败: " + jar, e);
        }
    }

    private static boolean isConnector(Map<String, String> manifest, String id, Map<String, String> provides) {
        if ("connectormod".equals(id)) {
            return true;
        }
        String moduleName = manifest.get("Automatic-Module-Name");
        if (moduleName != null && moduleName.startsWith("org.sinytra")) {
            return true;
        }
        String title = manifest.get("Specification-Title");
        if (title != null && title.equalsIgnoreCase("Connector")) {
            return true;
        }
        String vendor = manifest.get("Specification-Vendor");
        return vendor != null && vendor.equalsIgnoreCase("Sinytra");
    }

    private static boolean isForgifiedFabricApi(String name, String id, Map<String, String> provides) {
        if (name != null && name.toLowerCase(Locale.ROOT).contains("forgified fabric api")) {
            return true;
        }
        if ("fabric_api".equals(id)) {
            return true;
        }
        return provides.containsKey("fabric-api") || provides.containsKey("fabric");
    }

    private static List<JarJarDependency> parseJarJar(String json) throws McException {
        if (json == null) {
            return List.of();
        }
        Map<String, Object> root;
        try {
            root = object(Json.parse(json), null, "jarjar/metadata.json");
        } catch (MclhrException e) {
            throw new McException("解析 jarjar/metadata.json 失败", e);
        }
        Object jarsRaw = root.get("jars");
        if (!(jarsRaw instanceof List<?> list)) {
            return List.of();
        }
        List<JarJarDependency> dependencies = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            String group = null;
            String artifact = null;
            Object identifier = map.get("identifier");
            if (identifier instanceof Map<?, ?> idMap) {
                group = string(idMap.get("group"));
                artifact = string(idMap.get("artifact"));
            }
            String range = null;
            String artifactVersion = null;
            Object version = map.get("version");
            if (version instanceof Map<?, ?> versionMap) {
                range = string(versionMap.get("range"));
                artifactVersion = string(versionMap.get("artifactVersion"));
            }
            boolean obfuscated = Boolean.TRUE.equals(map.get("isObfuscated"));
            dependencies.add(new JarJarDependency(group, artifact, range, artifactVersion,
                    string(map.get("path")), obfuscated));
        }
        return dependencies;
    }

    private static Map<String, String> readManifest(ZipFile zip) throws IOException {
        Map<String, String> attributes = new LinkedHashMap<>();
        ZipEntry entry = zip.getEntry("META-INF/MANIFEST.MF");
        if (entry == null) {
            return attributes;
        }
        try (InputStream input = zip.getInputStream(entry)) {
            String text = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            String currentKey = null;
            for (String line : text.split("\\r?\\n")) {
                if (line.startsWith(" ") && currentKey != null) {
                    attributes.put(currentKey, attributes.get(currentKey) + line.substring(1).trim());
                    continue;
                }
                int colon = line.indexOf(':');
                if (colon > 0) {
                    currentKey = line.substring(0, colon).trim();
                    attributes.put(currentKey, line.substring(colon + 1).trim());
                }
            }
        }
        return attributes;
    }

    private static String readText(ZipFile zip, String name) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null) {
            return null;
        }
        try (InputStream input = zip.getInputStream(entry)) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Object raw, Path jar, String what) throws McException {
        if (!(raw instanceof Map<?, ?> map)) {
            throw new McException(what + " 根节点必须是对象" + (jar == null ? "" : ": " + jar));
        }
        return (Map<String, Object>) map;
    }

    private static String string(Object raw) {
        return raw instanceof String text && !text.isBlank() ? text : null;
    }

    /** 列出 jar 里的嵌套 jar（调试/报告用）。 */
    public static List<String> listNestedJars(Path jar) throws McException {
        List<String> names = new ArrayList<>();
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (name.endsWith(".jar") && (name.startsWith("META-INF/jars/") || name.startsWith("META-INF/jarjar/"))) {
                    names.add(name);
                }
            }
        } catch (IOException e) {
            throw new McException("读取嵌套 jar 失败: " + jar, e);
        }
        return names;
    }
}
