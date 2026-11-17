package com.hibernet.mclhr.ext.minecraft;

/** 加载器家族。不同家族要求的 classpath / 模块路径 / 主类完全不同。 */
public enum LoaderKind {
    /** 原版（Mojang）。 */
    VANILLA,
    /** Fabric Loader（Knot）。 */
    FABRIC,
    /** Quilt Loader。 */
    QUILT,
    /** 1.16 及更早的 Forge（LaunchWrapper，旧参数格式）。 */
    FORGE_LEGACY,
    /** 1.17–1.21 的 Forge / 早期 NeoForge（Bootstraplauncher + 模块路径）。 */
    FORGE_MODERN,
    /** 26.x 及以后的 Forge（shim jar，服务端用 {@code -jar}）。 */
    FORGE_SHIM,
    /** 26.x 及以后的 NeoForge（FancyModLoader，普通 classpath + startup 主类）。 */
    NEOFORGE;

    public boolean isForge() {
        return this == FORGE_LEGACY || this == FORGE_MODERN || this == FORGE_SHIM;
    }

    public boolean isNeoForge() {
        return this == NEOFORGE;
    }

    public boolean usesModsDirectory() {
        return this != VANILLA;
    }

    /** 从主类与库列表推断加载器。 */
    public static LoaderKind detect(String mainClass, java.util.List<LibraryEntry> libraries) {
        String main = mainClass == null ? "" : mainClass;
        if (main.startsWith("net.fabricmc.loader")) {
            return FABRIC;
        }
        if (main.startsWith("org.quiltmc.loader")) {
            return QUILT;
        }
        if (main.equals("net.minecraft.launchwrapper.Launch")) {
            return FORGE_LEGACY;
        }
        if (main.startsWith("net.neoforged.fml.startup")) {
            return NEOFORGE;
        }
        if (main.equals("cpw.mods.bootstraplauncher.BootstrapLauncher")) {
            return hasNeoForge(libraries) ? NEOFORGE : FORGE_MODERN;
        }
        if (main.startsWith("net.minecraftforge.bootstrap")) {
            return FORGE_SHIM;
        }
        return VANILLA;
    }

    private static boolean hasNeoForge(java.util.List<LibraryEntry> libraries) {
        if (libraries == null) {
            return false;
        }
        for (LibraryEntry library : libraries) {
            if (library.group().startsWith("net.neoforged")) {
                return true;
            }
        }
        return false;
    }
}
