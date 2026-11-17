package com.hibernet.mclhr.ext.minecraft;

/**
 * Forge / NeoForge {@code JarJar}（{@code META-INF/jarjar/metadata.json}）
 * 里的一条嵌套依赖。
 *
 * <p>关键点：嵌套 jar 由 FML 在运行时解析并挂到对应 mod 的类加载器上，
 * <b>启动器不能把它们摊平到 classpath</b>，否则会出现重复类并破坏模块层。</p>
 */
public record JarJarDependency(String group, String artifact, String versionRange,
                               String artifactVersion, String path, boolean obfuscated) {
}
