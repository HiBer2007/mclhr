package com.hibernet.mclhr.driver.neoforge;

import com.hibernet.mclhr.ld.Driver;
import com.hibernet.mclhr.ld.DriverDescriptor;
import com.hibernet.mclhr.ld.bus.ApplyJvm;
import com.hibernet.mclhr.ld.bus.ComposeLaunch;
import com.hibernet.mclhr.ld.bus.MclhrBus;
import com.hibernet.mclhr.ld.data.JvmInput;
import com.hibernet.mclhr.ld.data.LaunchInput;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * NeoForge 驱动（20.x 的 Bootstraplauncher 分支与 26.x 的 FancyModLoader 分支）。
 *
 * <p>贡献：</p>
 * <ul>
 *   <li>{@code -DlibraryDirectory=<libraries>}；</li>
 *   <li>额外 mod 目录 → {@code -Dfml.modFolders=<jar;jar>}。
 *       注意：该属性接受的是 **jar 文件**（{@code InDevFolderLocator} 直接按文件处理），
 *       不是目录；因此驱动会把每个目录展开成其中的 {@code *.jar}。</li>
 * </ul>
 */
public final class NeoForgeDriver implements Driver {

    private static final String STARTUP = "net.neoforged.fml.startup";

    @Override
    public DriverDescriptor descriptor() {
        return DriverDescriptor.of("neoforge", "NeoForge", "2.2.0", 90,
                "NeoForge：libraryDirectory、fml.modFolders（额外 mod 目录展开为 jar）");
    }

    @Override
    public void mount(MclhrBus bus) {
        bus.subscribe(ComposeLaunch.class, 90, (context, draft) -> {
            LaunchInput input = context.input();
            if (input == null || !matches(input)) {
                return;
            }
            draft.property("libraryDirectory", input.librariesDirectory().toString());
            List<Path> modFiles = expand(input.modDirectories(), context.logger());
            if (!modFiles.isEmpty()) {
                draft.property("fml.modFolders", join(modFiles));
                draft.note("fml.modFolders -> " + modFiles.size() + " 个 jar");
            }
            draft.note("neoforge driver: libraryDirectory");
        });

        bus.subscribe(ApplyJvm.class, 90, (context, draft) -> {
            JvmInput input = context.jvm();
            if (input == null || !matches(input)) {
                return;
            }
            draft.property("libraryDirectory", input.instanceRoot().resolve("libraries").toString());
            List<Path> modFiles = expand(input.modDirectories(), context.logger());
            if (!modFiles.isEmpty()) {
                draft.property("fml.modFolders", join(modFiles));
                draft.note("fml.modFolders (agent) -> " + modFiles.size() + " 个 jar");
            }
            draft.note("neoforge driver (agent): libraryDirectory");
        });
    }

    static boolean matches(LaunchInput input) {
        String mainClass = input.mainClass();
        if (mainClass != null && mainClass.startsWith(STARTUP)) {
            return true;
        }
        return input.artifacts().stream()
                .anyMatch(ref -> ref.group().startsWith("net.neoforged"));
    }

    static boolean matches(JvmInput input) {
        String mainClass = input.mainClass();
        return mainClass != null && mainClass.startsWith(STARTUP);
    }

    /** 目录 → 其中的 jar；直接给的文件原样保留。 */
    static List<Path> expand(List<Path> entries, com.hibernet.mclhr.ld.log.MclhrLogger logger) {
        List<Path> out = new ArrayList<>();
        for (Path entry : entries) {
            if (Files.isDirectory(entry)) {
                try (Stream<Path> stream = Files.list(entry)) {
                    List<Path> jars = stream
                            .filter(Files::isRegularFile)
                            .filter(path -> path.getFileName().toString()
                                    .toLowerCase(Locale.ROOT).endsWith(".jar"))
                            .sorted()
                            .toList();
                    if (jars.isEmpty() && logger != null) {
                        logger.warnf("NeoForge 额外 mod 目录里没有 jar: {}", entry);
                    }
                    out.addAll(jars);
                } catch (IOException e) {
                    if (logger != null) {
                        logger.warnf("读取 NeoForge 额外 mod 目录失败: {}（{}）", entry, e.getMessage());
                    }
                }
            } else if (Files.isRegularFile(entry)) {
                out.add(entry);
            } else if (logger != null) {
                logger.warnf("NeoForge 额外 mod 条目不存在: {}", entry);
            }
        }
        return out;
    }

    static String join(List<Path> files) {
        return String.join(java.io.File.pathSeparator,
                files.stream().map(Path::toString).toList());
    }
}
