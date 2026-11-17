package com.mclhrtest.forge;

import net.minecraftforge.fml.common.Mod;

/** 最小 Forge 模组：验证 Forge 加载链路与 JarJar 嵌套库。 */
@Mod("mclhrtestforge")
public final class TestForgeMod {
    public TestForgeMod() {
        System.out.println("[MCLHR-TEST] forge-mod constructed");
        try {
            Class<?> nested = Class.forName("com.mclhrtest.forge.nested.NestedForgeLib");
            Object value = nested.getMethod("hello").invoke(null);
            System.out.println("[MCLHR-TEST] jarjar-nested ok: " + value
                    + " @ " + nested.getProtectionDomain().getCodeSource().getLocation());
        } catch (Throwable t) {
            System.out.println("[MCLHR-TEST] jarjar-nested FAILED: " + t);
        }
    }
}
