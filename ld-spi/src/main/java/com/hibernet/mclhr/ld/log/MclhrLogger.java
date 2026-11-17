package com.hibernet.mclhr.ld.log;

/**
 * mclhr 日志器。
 *
 * <p>格式串使用 SLF4J 风格的 {@code {}} 占位符。所有方法都不会抛异常——
 * 日志失败不能影响扫描 / 加载流程。</p>
 */
public interface MclhrLogger {

    String name();

    boolean isEnabled(LogLevel level);

    void log(LogLevel level, String message, Throwable error);

    default void trace(String message) {
        log(LogLevel.TRACE, message, null);
    }

    default void debug(String message) {
        log(LogLevel.DEBUG, message, null);
    }

    default void info(String message) {
        log(LogLevel.INFO, message, null);
    }

    default void warn(String message) {
        log(LogLevel.WARN, message, null);
    }

    default void error(String message) {
        log(LogLevel.ERROR, message, null);
    }

    default void error(String message, Throwable error) {
        log(LogLevel.ERROR, message, error);
    }

    default void tracef(String pattern, Object... arguments) {
        if (isEnabled(LogLevel.TRACE)) {
            log(LogLevel.TRACE, format(pattern, arguments), null);
        }
    }

    default void debugf(String pattern, Object... arguments) {
        if (isEnabled(LogLevel.DEBUG)) {
            log(LogLevel.DEBUG, format(pattern, arguments), null);
        }
    }

    default void infof(String pattern, Object... arguments) {
        if (isEnabled(LogLevel.INFO)) {
            log(LogLevel.INFO, format(pattern, arguments), null);
        }
    }

    default void warnf(String pattern, Object... arguments) {
        if (isEnabled(LogLevel.WARN)) {
            log(LogLevel.WARN, format(pattern, arguments), null);
        }
    }

    default void errorf(String pattern, Object... arguments) {
        if (isEnabled(LogLevel.ERROR)) {
            log(LogLevel.ERROR, format(pattern, arguments), null);
        }
    }

    /** SLF4J 风格的 {@code {}} 替换；参数不足时保留占位符。 */
    static String format(String pattern, Object... arguments) {
        if (pattern == null) {
            return "null";
        }
        if (arguments == null || arguments.length == 0 || pattern.indexOf("{}") < 0) {
            return pattern;
        }
        StringBuilder out = new StringBuilder(pattern.length() + 32);
        int argument = 0;
        int index = 0;
        while (true) {
            int placeholder = pattern.indexOf("{}", index);
            if (placeholder < 0) {
                out.append(pattern, index, pattern.length());
                break;
            }
            out.append(pattern, index, placeholder);
            if (argument < arguments.length) {
                out.append(arguments[argument++]);
            } else {
                out.append("{}");
            }
            index = placeholder + 2;
        }
        return out.toString();
    }
}
