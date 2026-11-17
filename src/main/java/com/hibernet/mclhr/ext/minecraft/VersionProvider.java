package com.hibernet.mclhr.ext.minecraft;

/** 版本 JSON 的父级查找（{@code inheritsFrom}）。 */
public interface VersionProvider {

    /**
     * 取指定 id 的版本元数据。
     *
     * @throws McException 找不到或解析失败
     */
    VersionMeta get(String id) throws McException;
}
