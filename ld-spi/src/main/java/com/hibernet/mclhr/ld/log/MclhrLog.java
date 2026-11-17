package com.hibernet.mclhr.ld.log;

/**
 * 日志工厂。
 *
 * <p>解析顺序：</p>
 * <ol>
 *   <li>宿主调用 {@link #setSink(LogSink)} 安装的出口（启动器 / agent 桥接 log4j 等）；</li>
 *   <li>若 classpath 上有 SLF4J（Minecraft 环境通常有），反射桥接到 SLF4J；</li>
 *   <li>否则退化到内置 stderr 输出。</li>
 * </ol>
 *
 * <p>级别由 {@code -Dmclhr.log.level=TRACE|DEBUG|INFO|WARN|ERROR|OFF} 控制，默认 INFO。</p>
 */
public final class MclhrLog {

    public static final String LEVEL_PROPERTY = "mclhr.log.level";

    private static volatile LogSink sink;
    private static volatile boolean resolved;
    private static volatile LogLevel level =
            LogLevel.parse(System.getProperty(LEVEL_PROPERTY), LogLevel.INFO);

    private MclhrLog() {
    }

    public static MclhrLogger get(Class<?> type) {
        return get(type == null ? "mclhr" : type.getSimpleName());
    }

    public static MclhrLogger get(String name) {
        return new SimpleLogger(name == null ? "mclhr" : name);
    }

    /** 安装宿主日志出口（传 null 表示恢复自动解析）。 */
    public static void setSink(LogSink newSink) {
        sink = newSink;
        resolved = newSink != null;
    }

    public static LogSink sink() {
        if (!resolved) {
            synchronized (MclhrLog.class) {
                if (!resolved) {
                    sink = chooseSink();
                    resolved = true;
                }
            }
        }
        return sink;
    }

    public static LogLevel level() {
        return level;
    }

    public static void setLevel(LogLevel newLevel) {
        if (newLevel != null) {
            level = newLevel;
        }
    }

    private static LogSink chooseSink() {
        try {
            Class.forName("org.slf4j.LoggerFactory", false, MclhrLog.class.getClassLoader());
            Class.forName("org.slf4j.Logger", false, MclhrLog.class.getClassLoader());
            return new Slf4jSink();
        } catch (Throwable ignored) {
            return new StderrSink();
        }
    }
}
