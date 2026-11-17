package com.hibernet.mclhr.ld.log;

/** 默认日志器实现：按全局级别过滤后交给出口。 */
final class SimpleLogger implements MclhrLogger {
    private final String name;

    SimpleLogger(String name) {
        this.name = name;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public boolean isEnabled(LogLevel level) {
        return level.isEnabled(MclhrLog.level());
    }

    @Override
    public void log(LogLevel level, String message, Throwable error) {
        if (!isEnabled(level)) {
            return;
        }
        try {
            MclhrLog.sink().log(name, level, message, error);
        } catch (Throwable ignored) {
            // 日志本身绝不能影响主流程
        }
    }
}
