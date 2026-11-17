package com.hibernet.mclhr;

import java.nio.file.Path;

/**
 * 库查找策略。
 *
 * <p>mclhr 核心只依赖本接口：启动器可以把「扁平共享仓」「Maven 布局仓」
 * 或自定义布局（例如按版本隔离的实例仓）组合成一条查找链。</p>
 *
 * <p>实现必须是无状态的（或至少线程安全的）；返回 {@code null} 表示未找到。</p>
 */
public interface MclhrStore {

    /** 按坐标查找 jar；找不到返回 {@code null}。 */
    Path find(MclhrLibrary library);

    /**
     * 按相对路径查找（Maven 布局用）。
     *
     * <p>Minecraft 的版本 JSON 里 {@code downloads.artifact.path} 是权威路径，
     * 个别库的路径与坐标推导结果不同；扁平仓没有这个概念，默认返回 {@code null}。</p>
     */
    default Path findPath(String relativePath) {
        return null;
    }

    /** 人类可读的描述，用于错误信息与日志。 */
    String describe();

    /** 扁平目录仓：{@code group_artifact_version[-classifier].jar}。 */
    static MclhrStore flat(Path directory) {
        return new FlatStore(directory);
    }

    /** Maven 布局仓：{@code group/path/artifact/version/artifact-version[-classifier].jar}。 */
    static MclhrStore maven(Path root) {
        return new MavenStore(root);
    }
}
