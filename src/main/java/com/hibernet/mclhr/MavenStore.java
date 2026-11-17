package com.hibernet.mclhr;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Maven 布局仓（Minecraft 启动器使用的 {@code libraries/} 目录）。
 *
 * <p>路径规则：{@code group/path/artifact/version/artifact-version[-classifier].jar}，
 * 例如 {@code net/minecraftforge/forge/1.20.1-47.4.29/forge-1.20.1-47.4.29-universal.jar}。</p>
 *
 * <p>同时支持按版本 JSON 里的 {@code downloads.artifact.path} 直接查找，
 * 因为少数库（例如 Forge 的 {@code server-<version>-extra.jar}）的路径
 * 与坐标推导结果并不完全一致。</p>
 */
public final class MavenStore implements MclhrStore {
    private final Path root;

    public MavenStore(Path root) {
        this.root = root;
    }

    public Path root() {
        return root;
    }

    @Override
    public Path find(MclhrLibrary library) {
        if (root == null) {
            return null;
        }
        Path candidate = root.resolve(library.mavenPath());
        return Files.isRegularFile(candidate) ? candidate : null;
    }

    @Override
    public Path findPath(String relativePath) {
        if (root == null || relativePath == null || relativePath.isBlank()) {
            return null;
        }
        Path candidate = root.resolve(relativePath.replace('\\', '/'));
        return Files.isRegularFile(candidate) ? candidate : null;
    }

    @Override
    public String describe() {
        return "maven(" + root + ")";
    }
}
