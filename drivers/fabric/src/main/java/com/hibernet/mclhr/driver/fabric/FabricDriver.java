package com.hibernet.mclhr.driver.fabric;

import com.hibernet.mclhr.ld.Driver;
import com.hibernet.mclhr.ld.DriverDescriptor;
import com.hibernet.mclhr.ld.bus.ApplyJvm;
import com.hibernet.mclhr.ld.bus.ComposeLaunch;
import com.hibernet.mclhr.ld.bus.MclhrBus;
import com.hibernet.mclhr.ld.data.ArtifactRef;
import com.hibernet.mclhr.ld.data.JvmInput;
import com.hibernet.mclhr.ld.data.LaunchInput;
import com.hibernet.mclhr.ld.data.Side;

import java.nio.file.Path;
import java.util.List;

/**
 * Fabric / Quilt 驱动：只贡献「加载器期望的输入形态」。
 *
 * <ul>
 *   <li>规划相位：服务端主类换成 {@code KnotServer}、补 {@code intermediary}、
 *       设置 {@code fabric.gameJarPath}、把额外 mod 目录传给 {@code fabric.addMods}；</li>
 *   <li>agent 相位：同样把额外 mod 目录写进 {@code fabric.addMods}（premain 早于 Loader 读取）。</li>
 * </ul>
 *
 * <p>不参与 Fabric Loader 的类加载、依赖解析与 remap。</p>
 */
public final class FabricDriver implements Driver {

    private static final String MAIN_PREFIX = "net.fabricmc.loader";
    private static final String KNOT_SERVER = "net.fabricmc.loader.impl.launch.knot.KnotServer";

    @Override
    public DriverDescriptor descriptor() {
        return DriverDescriptor.of("fabric", "Fabric Loader", "2.2.0", 100,
                "Fabric/Quilt：Knot 主类、intermediary、fabric.gameJarPath、fabric.addMods");
    }

    @Override
    public void mount(MclhrBus bus) {
        bus.subscribe(ComposeLaunch.class, 100, (context, draft) -> {
            LaunchInput input = context.input();
            if (input == null) {
                return;
            }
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

        bus.subscribe(ApplyJvm.class, 100, (context, draft) -> {
            JvmInput input = context.jvm();
            if (input == null || input.modDirectories().isEmpty()) {
                return;
            }
            if (input.mainClass() == null || !input.mainClass().startsWith(MAIN_PREFIX)) {
                return;
            }
            draft.property("fabric.addMods", join(input.modDirectories()));
            draft.note("fabric.addMods (agent) -> " + input.modDirectories().size() + " 个目录");
        });
    }

    private static String join(List<Path> directories) {
        return String.join(java.io.File.pathSeparator,
                directories.stream().map(Path::toString).toList());
    }
}
