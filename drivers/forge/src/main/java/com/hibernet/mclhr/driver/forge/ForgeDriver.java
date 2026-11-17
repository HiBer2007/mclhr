package com.hibernet.mclhr.driver.forge;

import com.hibernet.mclhr.ld.Driver;
import com.hibernet.mclhr.ld.DriverDescriptor;
import com.hibernet.mclhr.ld.bus.ApplyJvm;
import com.hibernet.mclhr.ld.bus.ComposeLaunch;
import com.hibernet.mclhr.ld.bus.MclhrBus;
import com.hibernet.mclhr.ld.data.JvmInput;
import com.hibernet.mclhr.ld.data.LaunchInput;

import java.nio.file.Path;

/**
 * Forge 驱动（1.17–1.21 Bootstraplauncher / 26.x ForgeBootstrap）。
 *
 * <p>Forge 的启动契约基本都写在版本 JSON 或安装器 args 文件里；驱动只补两件事：</p>
 * <ul>
 *   <li>{@code -DlibraryDirectory=<libraries>}（FML 用它定位运行期库）；</li>
 *   <li>额外 mod 目录的结论：Forge 没有 {@code fml.modFolders} 等价属性
 *       （已对 1.20.1 / 26.3 的 fmlloader 做过字节码核对），只能物化到 {@code mods/}。</li>
 * </ul>
 */
public final class ForgeDriver implements Driver {

    private static final String BOOTSTRAP = "cpw.mods.bootstraplauncher.BootstrapLauncher";
    private static final String BOOTSTRAP_26 = "net.minecraftforge.bootstrap";

    @Override
    public DriverDescriptor descriptor() {
        return DriverDescriptor.of("forge", "MinecraftForge", "2.2.0", 90,
                "Forge：libraryDirectory、额外 mod 目录结论（Forge 无 fml.modFolders）");
    }

    @Override
    public void mount(MclhrBus bus) {
        bus.subscribe(ComposeLaunch.class, 90, (context, draft) -> {
            LaunchInput input = context.input();
            if (input == null || !matches(input.mainClass())) {
                return;
            }
            draft.property("libraryDirectory", input.librariesDirectory().toString());
            if (!input.modDirectories().isEmpty()) {
                context.warn("Forge 不支持额外 mod 目录属性（fml.modFolders 仅 NeoForge）；"
                        + "请把 " + input.modDirectories() + " 物化/链接到 mods/");
            }
            draft.note("forge driver: libraryDirectory");
        });

        bus.subscribe(ApplyJvm.class, 90, (context, draft) -> {
            JvmInput input = context.jvm();
            if (input == null || !matches(input.mainClass())) {
                return;
            }
            draft.property("libraryDirectory", input.instanceRoot().resolve("libraries").toString());
            if (!input.modDirectories().isEmpty()) {
                context.warn("Forge 不支持额外 mod 目录属性；请物化到 mods/：" + input.modDirectories());
            }
            draft.note("forge driver (agent): libraryDirectory");
        });
    }

    static boolean matches(String mainClass) {
        if (mainClass == null) {
            return false;
        }
        return mainClass.equals(BOOTSTRAP) || mainClass.startsWith(BOOTSTRAP_26)
                || mainClass.contains("bootstraplauncher");
    }

    static String join(Path... paths) {
        StringBuilder out = new StringBuilder();
        for (Path path : paths) {
            if (out.length() > 0) {
                out.append(java.io.File.pathSeparator);
            }
            out.append(path);
        }
        return out.toString();
    }
}
