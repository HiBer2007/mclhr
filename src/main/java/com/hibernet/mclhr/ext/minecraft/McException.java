package com.hibernet.mclhr.ext.minecraft;

/** Minecraft 元数据 / 启动计划相关的统一异常。 */
public class McException extends Exception {
    public McException(String message) {
        super(message);
    }

    public McException(String message, Throwable cause) {
        super(message, cause);
    }
}
