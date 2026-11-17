package com.mclhrtest.forge.nested;

/** 放在 Forge JarJar 嵌套 jar 里的类。 */
public final class NestedForgeLib {
    private NestedForgeLib() {
    }

    public static String hello() {
        return "nested-forge-lib-v1";
    }
}
