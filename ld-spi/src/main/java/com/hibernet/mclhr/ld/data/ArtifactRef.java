package com.hibernet.mclhr.ld.data;

/**
 * 驱动贡献给启动模型的库引用。
 *
 * <p>{@code relativePath} 对应 Minecraft 版本 JSON 的 {@code downloads.artifact.path}；
 * 为空时按 Maven 坐标推导。</p>
 */
public record ArtifactRef(String group, String artifact, String version,
                          String classifier, String relativePath, boolean optional) {

    public ArtifactRef {
        if (group == null || group.isBlank()) {
            throw new IllegalArgumentException("group 不能为空");
        }
        if (artifact == null || artifact.isBlank()) {
            throw new IllegalArgumentException("artifact 不能为空");
        }
        if (version == null || version.isBlank()) {
            throw new IllegalArgumentException("version 不能为空");
        }
    }

    public static ArtifactRef of(String group, String artifact, String version) {
        return new ArtifactRef(group, artifact, version, null, null, false);
    }

    public static ArtifactRef optional(String group, String artifact, String version) {
        return new ArtifactRef(group, artifact, version, null, null, true);
    }

    public String coordinate() {
        String base = group + ":" + artifact + ":" + version;
        return classifier == null || classifier.isBlank() ? base : base + ":" + classifier;
    }

    @Override
    public String toString() {
        return coordinate();
    }
}
