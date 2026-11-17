package com.hibernet.mclhr.ld.bus;

import com.hibernet.mclhr.ld.data.JvmDraft;

/**
 * agent 相位操作：驱动向 JVM 环境贡献属性 / JPMS 开放 / 额外 classpath。
 *
 * <p>与 {@link ComposeLaunch} 的区别：ComposeLaunch 发生在启动器进程、产出命令行；
 * ApplyJvm 发生在游戏 JVM 的 premain、直接改运行中的 JVM。</p>
 */
public final class ApplyJvm implements Operation<JvmDraft> {

    public static final ApplyJvm INSTANCE = new ApplyJvm();

    private ApplyJvm() {
    }

    @Override
    public String id() {
        return "apply-jvm";
    }

    @Override
    public JvmDraft newResult() {
        return new JvmDraft();
    }
}
