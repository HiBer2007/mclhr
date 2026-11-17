package com.hibernet.mclhr.driver.fabric;

import com.hibernet.mclhr.ld.DriverDescriptor;
import com.hibernet.mclhr.ld.Driver;
import com.hibernet.mclhr.ld.bus.ComposeLaunch;
import com.hibernet.mclhr.ld.bus.MclhrBus;
import com.hibernet.mclhr.ld.data.ArtifactRef;
import com.hibernet.mclhr.ld.data.LaunchInput;
import com.hibernet.mclhr.ld.data.Side;

import java.nio.file.Path;
import java.util.List;

/**
 * Fabric / Quilt 驱动：只贡献「加载器期望的输入形态」。
 *
 * <ul>
 *   <li>服务端主类换成 {@code KnotServer}；</li>
 *   <li>补充 {@code net.fabricmc:intermediary:<gameVersion>}；</li>
 *   <li>设置 {@code fabric.gameJarPath}；</li>
 *   <li>若启动器配置了额外 mod 目录，通过 {@code fabric.addMods} 传入（路径分隔符列表）。</li>
 * </ul>
 *
 * <p>不参与 Fabric Loader 的类加载、依赖解析与 remap。</p>
 */
public final class FabricDriver implements Driver {

    private static final String MAIN_PREFIX = "net.fabricmc.loader";
    private static final String KNOT_SERVER = "net.fabricmc.loader.impl.launch.knot.KnotServer";

    @Override
    public DriverDescriptor descriptor() {
        return DriverDescriptor.of("fabric", "Fabric Loader", "2.0.0", 100,
                "Fabric/Quilt：Knot 主类、intermediary、fabric.gameJarPath、fabric.addMods");
    }

    @Override
    public void mount(MclhrBus bus) {
        bus.subscribe(ComposeLaunch.class, 100, (context, draft) -> {
            LaunchInput input = context.input();
            String mainClass = input.mainClass();
            if (mainClass == null || !mainClass.startsWith(MAIN_PREFIX)) {
                return;
            }
            context.logger().debugf("fabric 驱动匹配：version={} side={} main={}",
                    input.versionId(), input.side(), mainClass);
            if (input.side() == Side.SERVER) {
                draft.mainClass(KNOT_SERVER);
                Path serverJar = input.serverJar();
                if (serverJar != null) {
                    draft.property("fabric.gameJarPath", serverJar.toString());
                } else {
                    context.logger().warn("找不到服务端 jar，fabric.gameJarPath 未设置");
                }
            } else {
                draft.mainClass(mainClass);
            }
            draft.artifact(ArtifactRef.optional("net.fabricmc", "intermediary", input.gameVersion()));
            List<Path> extraModDirectories = input.modDirectories();
            if (!extraModDirectories.isEmpty()) {
                draft.property("fabric.addMods", join(extraModDirectories));
                draft.note("fabric.addMods -> " + extraModDirectories.size() + " 个目录");
            }
            draft.note("fabric driver: knot + intermediary");
        });
    }

    private static String join(List<Path> directories) {
        return String.join(java.io.File.pathSeparator,
                directories.stream().map(Path::toString).toList());
    }
}
