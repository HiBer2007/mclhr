package com.hibernet.mclhr.ext.minecraft;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 执行 {@link NativeExtraction}：把 native jar 解压到目标目录。
 *
 * <p>遵循版本 JSON 的 {@code extract.exclude}（前缀匹配），并跳过目录、
 * {@code META-INF} 与 {@code .sha1}/{@code .git} 等元数据文件。</p>
 */
public final class NativeExtractor {
    private NativeExtractor() {
    }

    public static int extract(NativeExtraction extraction) throws McException {
        return extract(extraction.jar(), extraction.targetDirectory(), extraction.excludes());
    }

    public static int extract(Path jar, Path targetDirectory, List<String> excludes) throws McException {
        if (!Files.isRegularFile(jar)) {
            throw new McException("native jar 不存在: " + jar);
        }
        try {
            Files.createDirectories(targetDirectory);
            int extracted = 0;
            try (ZipFile zip = new ZipFile(jar.toFile())) {
                var entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    if (entry.isDirectory()) {
                        continue;
                    }
                    String name = entry.getName();
                    if (name.startsWith("META-INF/") || name.endsWith(".sha1") || name.endsWith(".git")) {
                        continue;
                    }
                    if (excluded(name, excludes)) {
                        continue;
                    }
                    Path target = targetDirectory.resolve(name).normalize();
                    if (!target.startsWith(targetDirectory.normalize())) {
                        // 防止 zip slip
                        continue;
                    }
                    Files.createDirectories(target.getParent());
                    try (InputStream input = zip.getInputStream(entry)) {
                        Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                    extracted++;
                }
            }
            return extracted;
        } catch (IOException e) {
            throw new McException("解压 native 失败: " + jar, e);
        }
    }

    static boolean excluded(String name, List<String> excludes) {
        if (excludes == null) {
            return false;
        }
        for (String prefix : excludes) {
            if (prefix != null && !prefix.isBlank() && name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }
}
