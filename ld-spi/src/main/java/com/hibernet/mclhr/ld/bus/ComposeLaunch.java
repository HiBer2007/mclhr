package com.hibernet.mclhr.ld.bus;

import com.hibernet.mclhr.ld.data.LaunchDraft;

/**
 * 规划相位操作：加载器输入 → 启动草稿。
 *
 * <p>驱动在这里补充：主类（按 side）、额外库（如 intermediary）、
 * 系统属性（如 {@code fabric.gameJarPath}）、额外 mod 目录、额外参数。</p>
 */
public final class ComposeLaunch implements Operation<LaunchDraft> {

    public static final ComposeLaunch INSTANCE = new ComposeLaunch();

    private ComposeLaunch() {
    }

    @Override
    public String id() {
        return "compose-launch";
    }

    @Override
    public LaunchDraft newResult() {
        return new LaunchDraft();
    }
}
