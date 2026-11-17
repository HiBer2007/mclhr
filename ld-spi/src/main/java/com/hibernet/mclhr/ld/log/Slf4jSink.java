package com.hibernet.mclhr.ld.log;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * SLF4J 桥接出口（反射实现，避免 mclhr 依赖 SLF4J）。
 *
 * <p>Minecraft 环境里通常有 log4j-slf4j2-impl，mclhr 的日志会自然进入游戏日志；
 * 没有 SLF4J 时由 {@link MclhrLog} 改选 {@link StderrSink}。</p>
 */
final class Slf4jSink implements LogSink {
    private final Map<String, Object> loggers = new ConcurrentHashMap<>();
    private final Method getLogger;
    private final Class<?> loggerType;

    Slf4jSink() throws ReflectiveOperationException {
        Class<?> factory = Class.forName("org.slf4j.LoggerFactory");
        this.loggerType = Class.forName("org.slf4j.Logger");
        this.getLogger = factory.getMethod("getLogger", String.class);
    }

    @Override
    public void log(String loggerName, LogLevel level, String message, Throwable error) {
        try {
            Object logger = loggers.computeIfAbsent(loggerName, this::create);
            String method = switch (level) {
                case TRACE -> "trace";
                case DEBUG -> "debug";
                case INFO -> "info";
                case WARN -> "warn";
                case ERROR -> "error";
                case OFF -> null;
            };
            if (method == null) {
                return;
            }
            if (error != null) {
                loggerType.getMethod(method, String.class, Throwable.class).invoke(logger, message, error);
            } else {
                loggerType.getMethod(method, String.class).invoke(logger, message);
            }
        } catch (Throwable failure) {
            // 桥接失败时退回 stderr，保证不静默
            System.err.println("[mclhr/" + level + "] [" + loggerName + "] " + message);
            if (error != null) {
                error.printStackTrace(System.err);
            }
        }
    }

    private Object create(String name) {
        try {
            return getLogger.invoke(null, name);
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
