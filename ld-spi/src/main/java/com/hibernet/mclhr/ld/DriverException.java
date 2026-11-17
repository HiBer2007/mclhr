package com.hibernet.mclhr.ld;

/** 驱动加载 / 挂载 / 执行失败的统一异常。 */
public class DriverException extends Exception {
    public DriverException(String message) {
        super(message);
    }

    public DriverException(String message, Throwable cause) {
        super(message, cause);
    }
}
