package com.hibernet.mclhr.agent;

import com.hibernet.mclhr.bus.DriverRegistry;
import com.hibernet.mclhr.ld.bus.ApplyJvm;
import com.hibernet.mclhr.ld.data.DriverContext;
import com.hibernet.mclhr.ld.data.JvmDraft;
import com.hibernet.mclhr.ld.data.JvmInput;
import com.hibernet.mclhr.ld.data.ModuleAccess;
import com.hibernet.mclhr.ld.data.Side;
import com.hibernet.mclhr.ld.log.MclhrLog;

import java.io.File;
import java.io.IOException;
import java.lang.Module;
import java.lang.ModuleLayer;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarFile;

/**
 * mclhr 的 Java Agent：在 {@code premain} 阶段应用
 * {@link AgentPlan}（classpath、系统属性、JPMS opens/exports）。
 *
 * <p>典型用法：</p>
 * <pre>
 * java -javaagent:mclhr.jar=plan.json -p &lt;modules&gt; --add-modules ALL-MODULE-PATH \
 *      cpw.mods.bootstraplauncher.BootstrapLauncher --launchTarget forgeserver nogui
 * </pre>
 *
 * <p>启动器不再需要在命令行里拼 {@code -cp} / {@code -DlegacyClassPath} /
 * {@code --add-opens}，这些都由 mclhr 从同一份解析结果原子地应用；
 * 对 Forge 1.17–1.21 这类「Bootstraplauncher + JPMS」的加载器尤其有用。</p>
 *
 * <p>agent 只做「把启动器算好的结果塞进 JVM」，不做类变换；
 * 需要字节码改写时由上层 agent（如 FLFHMCL）串联。</p>
 */
public final class MclhrAgent {
    private static final String PREFIX = "[mclhr-agent] ";
    private static boolean verbose;

    private MclhrAgent() {
    }

    public static void premain(String args, Instrumentation instrumentation) {
        String planPath = args != null && !args.isBlank()
                ? args : System.getProperty("mclhr.agent.plan");
        if (planPath == null || planPath.isBlank()) {
            info("没有提供计划文件，agent 空闲（用法：-javaagent:mclhr.jar=plan.json）");
            return;
        }
        AgentPlan plan;
        try {
            plan = AgentPlan.read(Path.of(planPath));
        } catch (Throwable t) {
            error("读取计划失败: " + planPath + " (" + t + ")");
            return;
        }
        plan = applyDrivers(plan);
        verbose = plan.verbose();
        applyProperties(plan);
        int added = applyClasspath(plan, instrumentation);
        int opens = applyModuleAccess(plan.opens(), true, instrumentation);
        int exports = applyModuleAccess(plan.exports(), false, instrumentation);
        info("已应用 " + planPath + "：classpath +" + added + "，属性 "
                + plan.properties().size() + "，opens " + opens + "/" + plan.opens().size()
                + "，exports " + exports + "/" + plan.exports().size());
    }

    public static void agentmain(String args, Instrumentation instrumentation) {
        premain(args, instrumentation);
    }

    /**
     * agent 相位驱动：从 {@code -Dmclhr.drivers} 加载驱动，派发 {@link ApplyJvm}，
     * 把驱动贡献合并进计划。
     */
    private static AgentPlan applyDrivers(AgentPlan plan) {
        String drivers = System.getProperty("mclhr.drivers", "").trim();
        boolean disabled = Boolean.parseBoolean(System.getProperty("mclhr.noDrivers", "false"));
        if (drivers.isEmpty() && disabled) {
            return plan;
        }
        List<Path> directories = new ArrayList<>();
        for (String part : drivers.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
            if (!part.isBlank()) {
                directories.add(Path.of(part));
            }
        }
        try {
            // 没有显式目录时使用 core jar 内嵌驱动（与 CLI 默认一致）
            DriverRegistry registry = directories.isEmpty()
                    ? DriverRegistry.loadBundled()
                    : DriverRegistry.load(directories);
            if (!registry.bus().handles(ApplyJvm.class)) {
                return plan;
            }
            JvmInput input = JvmInput.builder()
                    .instanceRoot(plan.instanceRoot())
                    .versionId(plan.versionId())
                    .mainClass(plan.mainClass())
                    .side("server".equalsIgnoreCase(plan.side()) ? Side.SERVER : Side.CLIENT)
                    .classpath(plan.classpath())
                    .properties(plan.properties())
                    .modDirectories(plan.modDirectories())
                    .build();
            JvmDraft draft = registry.bus().dispatch(ApplyJvm.INSTANCE,
                    new DriverContext(input, MclhrLog.get("agent")));
            if (draft.isEmpty()) {
                return plan;
            }
            Map<String, String> properties = new LinkedHashMap<>(plan.properties());
            properties.putAll(draft.properties());
            List<Path> classpath = new ArrayList<>(plan.classpath());
            classpath.addAll(draft.extraClasspath());
            List<ModuleAccess> opens = new ArrayList<>(plan.opens());
            opens.addAll(draft.opens());
            List<ModuleAccess> exports = new ArrayList<>(plan.exports());
            exports.addAll(draft.exports());
            info("驱动补充：属性 " + draft.properties().size()
                    + "，classpath +" + draft.extraClasspath().size()
                    + "，opens/exports " + draft.opens().size() + "/" + draft.exports().size());
            return new AgentPlan(classpath, properties, opens, exports, plan.verbose(),
                    plan.instanceRoot(), plan.versionId(), plan.side(), plan.mainClass(),
                    plan.modDirectories());
        } catch (Throwable t) {
            warn("驱动应用失败，按原计划继续：" + t);
            return plan;
        }
    }

    private static void applyProperties(AgentPlan plan) {
        for (Map.Entry<String, String> entry : plan.properties().entrySet()) {
            System.setProperty(entry.getKey(), entry.getValue());
            if (verbose) {
                info("设置 " + entry.getKey() + "=" + entry.getValue());
            }
        }
    }

    private static int applyClasspath(AgentPlan plan, Instrumentation instrumentation) {
        List<String> current = new ArrayList<>();
        String property = System.getProperty("java.class.path", "");
        if (!property.isBlank()) {
            current.addAll(Arrays.asList(property.split(java.util.regex.Pattern.quote(File.pathSeparator))));
        }
        Set<String> existing = new LinkedHashSet<>(current);
        List<String> added = new ArrayList<>();
        for (Path jar : plan.classpath()) {
            if (!Files.isRegularFile(jar)) {
                warn("jar 不存在，跳过: " + jar);
                continue;
            }
            String absolute = jar.toAbsolutePath().toString();
            if (existing.contains(absolute)) {
                continue;
            }
            try {
                instrumentation.appendToSystemClassLoaderSearch(new JarFile(jar.toFile()));
                added.add(absolute);
                existing.add(absolute);
            } catch (IOException e) {
                warn("追加 classpath 失败: " + jar + "（" + e.getMessage() + "）");
            }
        }
        if (!added.isEmpty()) {
            List<String> merged = new ArrayList<>(current);
            merged.addAll(added);
            System.setProperty("java.class.path", String.join(File.pathSeparator, merged));
            if (verbose) {
                info("java.class.path += " + added.size() + " 项");
            }
        }
        return added.size();
    }

    private static int applyModuleAccess(List<ModuleAccess> accesses, boolean open,
                                         Instrumentation instrumentation) {
        int applied = 0;
        for (ModuleAccess access : accesses) {
            if (applyAccess(access, open, instrumentation)) {
                applied++;
            }
        }
        return applied;
    }

    private static boolean applyAccess(ModuleAccess access, boolean open,
                                       Instrumentation instrumentation) {
        Module source = ModuleLayer.boot().findModule(access.source()).orElse(null);
        if (source == null) {
            warn("找不到模块 " + access.source() + "（略过 " + access.packageName() + "）");
            return false;
        }
        Set<Module> targets = new LinkedHashSet<>();
        for (String name : access.targets()) {
            if ("ALL-UNNAMED".equals(name) || "UNNAMED".equals(name)) {
                targets.add(ClassLoader.getSystemClassLoader().getUnnamedModule());
            } else {
                ModuleLayer.boot().findModule(name).ifPresent(targets::add);
            }
        }
        if (targets.isEmpty()) {
            warn("没有可用的目标模块: " + access.targets() + "（略过 " + access.packageName() + "）");
            return false;
        }
        Map<String, Set<Module>> map = Map.of(access.packageName(), targets);
        try {
            instrumentation.redefineModule(source, Set.of(),
                    open ? Map.of() : map,   // extraExports
                    open ? map : Map.of(),   // extraOpens
                    Set.of(), Map.of());
            if (verbose) {
                boolean effective = open
                        ? targets.stream().allMatch(target -> source.isOpen(access.packageName(), target))
                        : targets.stream().allMatch(target -> source.isExported(access.packageName(), target));
                info((open ? "opens " : "exports ") + access.source() + "/"
                        + access.packageName() + " -> " + access.targets()
                        + "（生效=" + effective + "）");
            }
            return true;
        } catch (Throwable t) {
            warn("重定义模块失败 " + access.packageName() + ": " + t);
            return false;
        }
    }

    private static void info(String message) {
        System.err.println(PREFIX + message);
    }

    private static void warn(String message) {
        System.err.println(PREFIX + "[warn] " + message);
    }

    private static void error(String message) {
        System.err.println(PREFIX + "[error] " + message);
    }
}
