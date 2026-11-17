package com.hibernet.mclhr.ld.log;

/**
 * 日志出口。
 *
 * <p>宿主（启动器 / agent / 测试）可以实现本接口，把 mclhr 的日志桥接到自己的
 * 日志框架（Log4j、JUL、控制台……）。未安装时 mclhr 会依次尝试 SLF4J，
 * 最后退化到内置的 stderr 输出。</p>
 */
public interface LogSink {

    void log(String loggerName, LogLevel level, String message, Throwable error);
}
