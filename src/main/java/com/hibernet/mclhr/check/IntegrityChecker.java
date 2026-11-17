package com.hibernet.mclhr.check;

import com.hibernet.mclhr.ld.log.MclhrLog;
import com.hibernet.mclhr.ld.log.MclhrLogger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 制品完整性检查：只回答「输入是否完整、是否重复、是否损坏」。
 *
 * <p>不做依赖求解、side 过滤、能力判定、mod id 判重——这些属于加载器。</p>
 *
 * <p>类重复只在 classpath（同一系统类加载器可见集合）内部比较；
 * module path、natives、平台分类 jar 与 {@code META-INF/versions/**} 均排除。</p>
 */
public final class IntegrityChecker {

    private static final MclhrLogger LOG = MclhrLog.get(IntegrityChecker.class);

    /** 平台相关 jar：不同分类天然互斥，不参与类重复比较。 */
    private static final Pattern PLATFORM_VARIANT = Pattern.compile(
            "(?i).*[-.](linux|windows|osx|macos|aarch_64|x86_64|x86|natives)([-._].*)?\\.jar$");

    private static final String VERSIONS_PREFIX = "META-INF/versions/";

    private IntegrityChecker() {
    }

    public static IntegrityReport check(CheckRequest request) {
        List<IntegrityReport.Issue> issues = new ArrayList<>();
        Map<String, Path> classIndex = new LinkedHashMap<>();
        List<ServiceEntry> services = new ArrayList<>();
        List<Path> classpath = dedupe(request.classpath());
        int jars = 0;
        int classes = 0;
        int duplicates = 0;

        LOG.infof("开始完整性检查：classpath {} 项，module path {} 项，natives {} 项{}",
                classpath.size(), request.modulePath().size(), request.natives().size(),
                request.deep() ? "（deep）" : "");
        for (int index = 0; index < classpath.size(); index++) {
            Path jar = classpath.get(index);
            LOG.debugf("[check] classpath ({}/{}) {}", index + 1, classpath.size(), jar);
            if (!Files.isRegularFile(jar)) {
                issues.add(new IntegrityReport.Issue(IntegrityReport.Severity.ERROR, "missing-jar",
                        "classpath 条目不存在: " + jar, List.of(jar)));
                continue;
            }
            jars++;
            try (ZipFile zip = new ZipFile(jar.toFile())) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                int entriesRead = 0;
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    if (entry.isDirectory()) {
                        continue;
                    }
                    String name = entry.getName();
                    if (request.deep()) {
                        readEntry(zip, entry, jar, issues);
                    }
                    if (name.startsWith("META-INF/services/") && !name.endsWith(".class")) {
                        services.addAll(parseService(zip, entry, jar, issues));
                    }
                    if (!isClassEntry(name)) {
                        continue;
                    }
                    entriesRead++;
                    classes++;
                    String className = toClassName(name);
                    Path previous = classIndex.putIfAbsent(className, jar);
                    if (previous != null && !previous.equals(jar)
                            && !isPlatformVariant(jar) && !isPlatformVariant(previous)) {
                        duplicates++;
                        issues.add(new IntegrityReport.Issue(IntegrityReport.Severity.ERROR,
                                "duplicate-class", "类重复: " + className, List.of(previous, jar)));
                    }
                }
                LOG.tracef("[check] {} -> {} 个类条目", jar.getFileName(), entriesRead);
            } catch (IOException e) {
                issues.add(new IntegrityReport.Issue(IntegrityReport.Severity.ERROR, "corrupt-jar",
                        "无法读取 jar（可能损坏）: " + jar + "（" + e.getMessage() + "）", List.of(jar)));
            }
        }

        Map<String, Path> moduleIndex = new LinkedHashMap<>();
        for (Path entry : request.modulePath()) {
            indexModuleEntry(entry, moduleIndex, request.deep(), issues);
        }

        checkDeclared(request.mainClass(), "main-class", IntegrityReport.Severity.ERROR,
                classIndex, moduleIndex, issues);
        for (String declared : request.declaredClasses()) {
            checkDeclared(declared, "declared-class", IntegrityReport.Severity.ERROR,
                    classIndex, moduleIndex, issues);
        }
        for (ServiceEntry service : services) {
            for (String implementation : service.implementations()) {
                // service 是「可选提供者」：缺失只告警（很多加载器把 CLI 专用 provider
                // 放在未安装的依赖里，运行主路径并不需要它）
                checkDeclared(implementation, "service-impl", IntegrityReport.Severity.WARN,
                        classIndex, moduleIndex, issues);
            }
        }

        for (Path entry : request.natives()) {
            checkPlainEntry(entry, "native", issues);
        }

        IntegrityReport report = new IntegrityReport(issues, jars, classes, duplicates);
        if (report.ok()) {
            LOG.infof("完整性检查通过：{} 个 jar，{} 个类，{} 处重复", jars, classes, duplicates);
        } else {
            LOG.warnf("完整性检查失败：{} 个错误（共 {} 个 jar，{} 个类）",
                    report.errors().size(), jars, classes);
        }
        return report;
    }

    /**
     * module path 只做「存在 / 可读 / 声明类索引」，不参与类重复比较
     * （不同 module layer 的同名类不算重复）。
     */
    private static void indexModuleEntry(Path entry, Map<String, Path> index, boolean deep,
                                         List<IntegrityReport.Issue> issues) {
        if (entry == null) {
            return;
        }
        if (!Files.isRegularFile(entry)) {
            issues.add(new IntegrityReport.Issue(IntegrityReport.Severity.ERROR, "missing-module-path",
                    "module path 条目不存在: " + entry, List.of(entry)));
            return;
        }
        LOG.debugf("[check] module path {}", entry);
        try (ZipFile zip = new ZipFile(entry.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry zipEntry = entries.nextElement();
                if (zipEntry.isDirectory()) {
                    continue;
                }
                String name = zipEntry.getName();
                if (deep) {
                    readEntry(zip, zipEntry, entry, issues);
                }
                if (isClassEntry(name)) {
                    index.putIfAbsent(toClassName(name), entry);
                }
            }
        } catch (IOException e) {
            issues.add(new IntegrityReport.Issue(IntegrityReport.Severity.ERROR, "corrupt-module-path",
                    "无法读取 module path 条目: " + entry + "（" + e.getMessage() + "）", List.of(entry)));
        }
    }

    private static void checkDeclared(String className, String kind,
                                      IntegrityReport.Severity severity,
                                      Map<String, Path> classIndex,
                                      Map<String, Path> moduleIndex,
                                      List<IntegrityReport.Issue> issues) {
        if (className == null || className.isBlank()) {
            return;
        }
        String normalized = className.trim();
        if (!classIndex.containsKey(normalized) && !moduleIndex.containsKey(normalized)) {
            issues.add(new IntegrityReport.Issue(severity, kind,
                    "缺少声明类: " + normalized + "（classpath / module path 中都不存在）", List.of()));
        }
    }

    private static void checkPlainEntry(Path entry, String kind, List<IntegrityReport.Issue> issues) {
        if (entry == null) {
            return;
        }
        if (!Files.isRegularFile(entry)) {
            issues.add(new IntegrityReport.Issue(IntegrityReport.Severity.ERROR, "missing-" + kind,
                    "条目不存在: " + entry, List.of(entry)));
            return;
        }
        try (ZipFile ignored = new ZipFile(entry.toFile())) {
            LOG.tracef("[check] {} 可读: {}", kind, entry.getFileName());
        } catch (IOException e) {
            issues.add(new IntegrityReport.Issue(IntegrityReport.Severity.ERROR, "corrupt-" + kind,
                    "无法读取: " + entry + "（" + e.getMessage() + "）", List.of(entry)));
        }
    }

    private static List<ServiceEntry> parseService(ZipFile zip, ZipEntry entry, Path jar,
                                                   List<IntegrityReport.Issue> issues) {
        List<ServiceEntry> out = new ArrayList<>();
        try (InputStream input = zip.getInputStream(entry)) {
            String text = new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            List<String> implementations = new ArrayList<>();
            for (String line : text.split("\\r?\\n")) {
                String value = line;
                int comment = value.indexOf('#');
                if (comment >= 0) {
                    value = value.substring(0, comment);
                }
                value = value.trim();
                if (!value.isEmpty()) {
                    implementations.add(value);
                }
            }
            out.add(new ServiceEntry(entry.getName(), implementations));
        } catch (IOException e) {
            issues.add(new IntegrityReport.Issue(IntegrityReport.Severity.WARN, "service-read",
                    "读取 service 文件失败: " + jar + "!" + entry.getName(), List.of(jar)));
        }
        return out;
    }

    private static void readEntry(ZipFile zip, ZipEntry entry, Path jar,
                                  List<IntegrityReport.Issue> issues) {
        try (InputStream input = zip.getInputStream(entry)) {
            input.readAllBytes();
        } catch (IOException e) {
            issues.add(new IntegrityReport.Issue(IntegrityReport.Severity.ERROR, "corrupt-entry",
                    "条目读取失败: " + jar + "!" + entry.getName() + "（" + e.getMessage() + "）",
                    List.of(jar)));
        }
    }

    private static boolean isClassEntry(String name) {
        return name.endsWith(".class")
                && !name.startsWith(VERSIONS_PREFIX)
                && !name.endsWith("module-info.class");
    }

    private static String toClassName(String entryName) {
        return entryName.substring(0, entryName.length() - ".class".length()).replace('/', '.');
    }

    static boolean isPlatformVariant(Path jar) {
        if (jar == null || jar.getFileName() == null) {
            return false;
        }
        return PLATFORM_VARIANT.matcher(jar.getFileName().toString()).matches();
    }

    private static List<Path> dedupe(List<Path> paths) {
        Set<Path> out = new LinkedHashSet<>();
        for (Path path : paths) {
            if (path != null) {
                out.add(path.toAbsolutePath().normalize());
            }
        }
        return new ArrayList<>(out);
    }

    private record ServiceEntry(String name, List<String> implementations) {
    }
}
