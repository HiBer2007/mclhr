package com.hibernet.mclhr.ext.minecraft;

import java.nio.file.Path;
import java.util.List;

/**
 * 一次 native 解压计划。
 *
 * <p>Minecraft 的 native 库（LWJGL 等）需要从 jar 解压到
 * {@code -Djava.library.path} 指向的目录；mclhr 只给出计划，
 * 由 {@link NativeExtractor} 或调用方执行。</p>
 */
public record NativeExtraction(Path jar, Path targetDirectory, List<String> excludes) {
    public NativeExtraction {
        excludes = excludes == null ? List.of() : List.copyOf(excludes);
    }
}
