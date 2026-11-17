package mclhrtest.neoforge;

import net.neoforged.fml.common.Mod;

/** 最小 NeoForge 模组：只打印一行，用于验证额外 mod 目录（fml.modFolders）。 */
@Mod("mclhrtestneoforge")
public final class NeoForgeTestMod {

    public NeoForgeTestMod() {
        System.out.println("[MCLHR-TEST] neoforge-mod loaded from external directory");
    }
}
