package com.hibernet.mclhr.ext.minecraft;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 无依赖自测：mod 目录 catalog 的投影、去重、状态、prune 与 dry-run。 */
public final class CatalogSelfTest {
    private CatalogSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("mclhr-catalog");
        try {
            testProjectAndState(root);
            testCollision(root);
            testDuplicateId(root);
            testPruneKeepsUserFile(root);
            testDryRun(root);
        } finally {
            deleteRecursively(root);
        }
        System.out.println("mclhr catalog self-test OK");
    }

    private static void testProjectAndState(Path root) throws Exception {
        Path instance = Files.createDirectories(root.resolve("instance-a"));
        Path source = Files.createDirectories(root.resolve("source-a"));
        Path mod = writeMod(source.resolve("alpha.jar"), "alpha", "1.0.0");

        ModCatalog.Report first = ModCatalog.sync(instance,
                List.of(new ModCatalog.Source(source, ModCatalog.Mode.LINK, 100)), false, false);
        check(first.count(ModCatalog.Action.LINKED) + first.count(ModCatalog.Action.COPIED) == 1,
                "应投影 1 个模组: " + first.describe());
        check(Files.exists(instance.resolve("mods/alpha.jar")), "目标文件不存在");
        check(Files.isRegularFile(ModCatalog.stateFile(instance)), "状态文件未写入");
        check(ModCatalog.sha256(mod).equals(ModCatalog.sha256(instance.resolve("mods/alpha.jar"))),
                "投影后内容不一致");

        ModCatalog.Report second = ModCatalog.sync(instance,
                List.of(new ModCatalog.Source(source, ModCatalog.Mode.LINK, 100)), false, false);
        check(second.count(ModCatalog.Action.EXISTING) == 1, "重复同步应为 EXISTING: " + second.describe());
    }

    private static void testCollision(Path root) throws Exception {
        Path instance = Files.createDirectories(root.resolve("instance-b"));
        Path a = Files.createDirectories(root.resolve("source-b1"));
        Path b = Files.createDirectories(root.resolve("source-b2"));
        writeMod(a.resolve("same.jar"), "one", "1.0");
        writeMod(b.resolve("same.jar"), "two", "2.0");

        ModCatalog.Report report = ModCatalog.sync(instance, List.of(
                new ModCatalog.Source(a, ModCatalog.Mode.LINK, 200),
                new ModCatalog.Source(b, ModCatalog.Mode.LINK, 100)), false, false);
        check(report.count(ModCatalog.Action.NAME_COLLISION) == 1,
                "同名不同内容应报 NAME_COLLISION: " + report.describe());
        check(ModCatalog.sha256(instance.resolve("mods/same.jar"))
                        .equals(ModCatalog.sha256(a.resolve("same.jar"))),
                "应先到先得（高优先级来源）");
    }

    private static void testDuplicateId(Path root) throws Exception {
        Path instance = Files.createDirectories(root.resolve("instance-c"));
        Path source = Files.createDirectories(root.resolve("source-c"));
        writeMod(source.resolve("first.jar"), "dupe", "1.0");
        writeMod(source.resolve("second.jar"), "dupe", "2.0");

        ModCatalog.Report report = ModCatalog.sync(instance,
                List.of(new ModCatalog.Source(source, ModCatalog.Mode.COPY, 100)), false, false);
        check(report.count(ModCatalog.Action.DUPLICATE_ID) == 1,
                "重复 modId 应被跳过并记录: " + report.describe());
    }

    private static void testPruneKeepsUserFile(Path root) throws Exception {
        Path instance = Files.createDirectories(root.resolve("instance-d"));
        Path source = Files.createDirectories(root.resolve("source-d"));
        writeMod(source.resolve("gamma.jar"), "gamma", "1.0");
        ModCatalog.sync(instance, List.of(new ModCatalog.Source(source, ModCatalog.Mode.COPY, 100)), false, false);

        Path target = instance.resolve("mods/gamma.jar");
        Files.writeString(target, "user changed");

        ModCatalog.Report report = ModCatalog.sync(instance,
                List.of(new ModCatalog.Source(Files.createDirectories(root.resolve("empty")),
                        ModCatalog.Mode.COPY, 100)), false, true);
        check(report.pruned() == 0, "用户改过的文件不应被 prune: " + report.describe());
        check(Files.exists(target), "用户文件被误删");
        check(report.messages().stream().anyMatch(message -> message.contains("用户修改")),
                "应提示用户修改: " + report.messages());
    }

    private static void testDryRun(Path root) throws Exception {
        Path instance = Files.createDirectories(root.resolve("instance-e"));
        Path source = Files.createDirectories(root.resolve("source-e"));
        writeMod(source.resolve("delta.jar"), "delta", "1.0");

        ModCatalog.Report report = ModCatalog.sync(instance,
                List.of(new ModCatalog.Source(source, ModCatalog.Mode.LINK, 100)), true, false);
        check(report.count(ModCatalog.Action.LINKED) == 1, "dry-run 应报告计划: " + report.describe());
        check(!Files.exists(instance.resolve("mods/delta.jar")), "dry-run 不应写入目标");
        check(!Files.isRegularFile(ModCatalog.stateFile(instance)), "dry-run 不应写状态");
    }

    // ------------------------------------------------------------------

    private static Path writeMod(Path target, String id, String version) throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", "{\"schemaVersion\":1,\"id\":\"" + id
                + "\",\"version\":\"" + version + "\",\"name\":\"" + id + "\"}");
        entries.put("com/example/Mod.class", "x");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(target))) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return target;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (var stream = Files.walk(root)) {
            for (Path path : stream.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
