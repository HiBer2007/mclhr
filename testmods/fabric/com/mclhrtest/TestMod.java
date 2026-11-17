package com.mclhrtest;

import net.fabricmc.api.ModInitializer;

/** 最小 Fabric 模组：证明 Fabric 模组确实被加载，并验证 JiJ 嵌套库可达。 */
public final class TestMod implements ModInitializer {
    @Override
    public void onInitialize() {
        System.out.println("[MCLHR-TEST] fabric-mod initialized");
        try {
            Class<?> nested = Class.forName("com.mclhrtest.nested.NestedLib");
            Object value = nested.getMethod("hello").invoke(null);
            System.out.println("[MCLHR-TEST] jij-nested ok: " + value
                    + " @ " + nested.getProtectionDomain().getCodeSource().getLocation());
        } catch (Throwable t) {
            System.out.println("[MCLHR-TEST] jij-nested FAILED: " + t);
        }
    }
}
