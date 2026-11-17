package com.hibernet.mclhr.ld.log;

/** 日志级别。 */
public enum LogLevel {
    TRACE, DEBUG, INFO, WARN, ERROR, OFF;

    public boolean isEnabled(LogLevel threshold) {
        return this != OFF && ordinal() >= threshold.ordinal();
    }

    public static LogLevel parse(String value, LogLevel fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
