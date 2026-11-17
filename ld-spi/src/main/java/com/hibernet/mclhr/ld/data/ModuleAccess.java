package com.hibernet.mclhr.ld.data;

import java.util.List;

/** 一条 {@code --add-opens} / {@code --add-exports}（agent 相位用）。 */
public record ModuleAccess(String source, String packageName, List<String> targets) {

    public ModuleAccess {
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException("source module 不能为空");
        }
        if (packageName == null || packageName.isBlank()) {
            throw new IllegalArgumentException("package 不能为空");
        }
        targets = targets == null ? List.of() : List.copyOf(targets);
    }

    public static ModuleAccess of(String source, String packageName, String... targets) {
        return new ModuleAccess(source, packageName, List.of(targets));
    }
}
