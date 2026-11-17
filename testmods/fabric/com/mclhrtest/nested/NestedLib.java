package com.mclhrtest.nested;

/** 放在 JiJ 嵌套 jar 里的类：父模组用反射验证它可见。 */
public final class NestedLib {
    private NestedLib() {
    }

    public static String hello() {
        return "nested-lib-v1";
    }
}
