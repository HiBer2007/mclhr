package com.hibernet.mclhr.ext.minecraft;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 从启动器的 {@code versions/<id>/<id>.json} 读取版本元数据。
 *
 * <p>带缓存：同一个安装（Forge/NeoForge/Fabric 的 profile 会
 * {@code inheritsFrom} 原版）只解析一次父版本。</p>
 */
public final class DirectoryVersionProvider implements VersionProvider {
    private final Path versionsDirectory;
    private final Map<String, VersionMeta> cache = new LinkedHashMap<>();

    public DirectoryVersionProvider(Path versionsDirectory) {
        this.versionsDirectory = versionsDirectory;
    }

    public Path versionsDirectory() {
        return versionsDirectory;
    }

    public Path jsonFile(String id) {
        return versionsDirectory.resolve(id).resolve(id + ".json");
    }

    public boolean contains(String id) {
        return Files.isRegularFile(jsonFile(id));
    }

    @Override
    public VersionMeta get(String id) throws McException {
        VersionMeta cached = cache.get(id);
        if (cached != null) {
            return cached;
        }
        Path file = jsonFile(id);
        if (!Files.isRegularFile(file)) {
            throw new McException("找不到版本 JSON: " + file);
        }
        VersionMeta meta = VersionMeta.parse(file, this);
        cache.put(id, meta);
        return meta;
    }

    /** 读取而不要求存在；不存在返回 {@code null}。 */
    public VersionMeta getOrNull(String id) throws McException {
        if (!contains(id)) {
            return null;
        }
        return get(id);
    }

    static String read(Path file) throws McException {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new McException("读取失败: " + file, e);
        }
    }
}
