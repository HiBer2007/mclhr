package com.hibernet.mclhr.ld.data;

import com.hibernet.mclhr.ld.log.MclhrLog;
import com.hibernet.mclhr.ld.log.MclhrLogger;

import java.nio.file.Path;

/** 处理器执行上下文：只读输入 + 日志器。 */
public final class DriverContext {
    private final LaunchInput input;
    private final MclhrLogger logger;

    public DriverContext(LaunchInput input, MclhrLogger logger) {
        this.input = input;
        this.logger = logger == null ? MclhrLog.get("drivers") : logger;
    }

    public LaunchInput input() {
        return input;
    }

    public MclhrLogger logger() {
        return logger;
    }

    public Side side() {
        return input.side();
    }

    public Path instanceRoot() {
        return input.instanceRoot();
    }

    public Path serverJar() {
        return input.serverJar();
    }

    public void info(String message) {
        logger.info(message);
    }

    public void warn(String message) {
        logger.warn(message);
    }
}
