package com.hibernet.mclhr;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 扁平目录仓。
 *
 * <p>文件名规则：{@code group_artifact_version[-classifier].jar}，例如
 * {@code org_openjfx_javafx-base_17.0.13-win.jar}。这一布局与 Lunar
 * {@code ichormodule-libs} 以及 FLFHMCL 的 {@code .flfhmcl/libraries} 一致。</p>
 */
public final class FlatStore implements MclhrStore {
    private final Path directory;

    public FlatStore(Path directory) {
        this.directory = directory;
    }

    public Path directory() {
        return directory;
    }

    @Override
    public Path find(MclhrLibrary library) {
        if (directory == null) {
            return null;
        }
        Path candidate = directory.resolve(library.fileName());
        return Files.isRegularFile(candidate) ? candidate : null;
    }

    @Override
    public String describe() {
        return "flat(" + directory + ")";
    }
}
