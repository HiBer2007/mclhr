package com.hibernet.mclhr.ld.log;

import java.io.PrintStream;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/** 内置退化出口：WARN/ERROR 走 stderr，其余走 stdout。 */
final class StderrSink implements LogSink {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    @Override
    public void log(String loggerName, LogLevel level, String message, Throwable error) {
        PrintStream stream = level.ordinal() >= LogLevel.WARN.ordinal() ? System.err : System.out;
        stream.println("[" + LocalTime.now().format(TIME) + "] [mclhr/" + level + "] [" + loggerName + "] " + message);
        if (error != null) {
            error.printStackTrace(stream);
        }
    }
}
