package com.hibernet.mclhr.ld.data;

import com.hibernet.mclhr.ld.log.MclhrLog;
import com.hibernet.mclhr.ld.log.MclhrLogger;

import java.nio.file.Path;

/**
 * 处理器执行上下文：只读输入 + 日志器。
 *
 * <p>规划相位（{@link com.hibernet.mclhr.ld.bus.ComposeLaunch}）持有 {@link LaunchInput}；
 * agent 相位（{@link com.hibernet.mclhr.ld.bus.ApplyJvm}）持有 {@link JvmInput}。
 * 处理器只应读取与自身操作匹配的那一个。</p>
 */
public final class DriverContext {
    private final LaunchInput launch;
    private final JvmInput jvm;
    private final MclhrLogger logger;

    public DriverContext(LaunchInput input, MclhrLogger logger) {
        this.launch = input;
        this.jvm = null;
        this.logger = logger == null ? MclhrLog.get("drivers") : logger;
    }

    public DriverContext(JvmInput input, MclhrLogger logger) {
        this.launch = null;
        this.jvm = input;
        this.logger = logger == null ? MclhrLog.get("drivers") : logger;
    }

    /** 规划相位的输入；agent 相位返回 {@code null}。 */
    public LaunchInput input() {
        return launch;
    }

    /** agent 相位的输入；规划相位返回 {@code null}。 */
    public JvmInput jvm() {
        return jvm;
    }

    public MclhrLogger logger() {
        return logger;
    }

    public Side side() {
        return launch != null ? launch.side() : jvm.side();
    }

    public Path instanceRoot() {
        return launch != null ? launch.instanceRoot() : jvm.instanceRoot();
    }

    public Path serverJar() {
        return launch == null ? null : launch.serverJar();
    }

    public void info(String message) {
        logger.info(message);
    }

    public void warn(String message) {
        logger.warn(message);
    }
}
