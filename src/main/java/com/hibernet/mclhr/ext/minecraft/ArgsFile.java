package com.hibernet.mclhr.ext.minecraft;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Forge / NeoForge 安装器生成的 JVM 参数文件（{@code win_args.txt} /
 * {@code unix_args.txt}）解析器。
 *
 * <p>这类文件是「安装器视角」的启动契约：里面用相对路径引用
 * {@code libraries/}，并且把 {@code -p} 模块路径、{@code -DlegacyClassPath}、
 * {@code -DlibraryDirectory} 全部写死。启动器如果直接 {@code @args.txt}
 * 运行，就要求工作目录必须是安装根目录；mclhr 会把相对路径解析成绝对路径，
 * 这样任意工作目录都能启动。</p>
 *
 * <p>注意：Forge 的 args 文件用空格分隔参数，路径中含空格时会失效
 * （上游已知限制）；本解析器支持双引号包裹，便于处理自定义安装目录。</p>
 */
public final class ArgsFile {

    private static final Set<String> VALUE_OPTIONS = Set.of(
            "-p", "--module-path", "-cp", "-classpath", "--class-path",
            "--upgrade-module-path", "--add-modules", "--add-opens", "--add-exports",
            "--add-reads", "--patch-module", "--enable-native-access", "-m", "--module", "-jar");

    private static final Set<String> PATH_OPTIONS = Set.of(
            "-p", "--module-path", "-cp", "-classpath", "--class-path",
            "--upgrade-module-path");

    private ArgsFile() {
    }

    /**
     * 解析 args 文件为启动计划。
     *
     * @param file              参数文件
     * @param instanceRoot      安装根目录（相对路径的基准）
     * @param pathSeparator     该平台类路径分隔符（Windows {@code ;}，其他 {@code :}）
     * @param extraProgramArgs  追加的程序参数（例如 {@code nogui}）
     */
    public static LaunchPlan read(Path file, Path instanceRoot, String pathSeparator,
                                  List<String> extraProgramArgs) throws McException {
        String text;
        try {
            text = Files.readString(file);
        } catch (IOException e) {
            throw new McException("读取参数文件失败: " + file, e);
        }
        List<String> tokens = tokenize(text);

        List<String> jvmArgs = new ArrayList<>();
        List<String> programArgs = new ArrayList<>();
        String mainClass = null;
        boolean jarMode = false;

        int index = 0;
        while (index < tokens.size()) {
            String token = tokens.get(index);
            if (mainClass != null) {
                programArgs.add(token);
                index++;
                continue;
            }
            if (jarMode) {
                // -jar 之后的所有 token 都是程序参数
                programArgs.add(token);
                index++;
                continue;
            }
            if (!token.startsWith("-")) {
                mainClass = token;
                index++;
                continue;
            }
            if (VALUE_OPTIONS.contains(token)) {
                if (index + 1 >= tokens.size()) {
                    throw new McException("参数 " + token + " 缺少值: " + file);
                }
                String value = tokens.get(index + 1);
                jvmArgs.add(token);
                jvmArgs.add(rewriteValue(token, value, instanceRoot, pathSeparator));
                if ("-jar".equals(token)) {
                    jarMode = true;
                }
                index += 2;
                continue;
            }
            jvmArgs.add(rewriteProperty(token, instanceRoot, pathSeparator));
            index++;
        }

        List<Path> classpath = new ArrayList<>();
        List<Path> modulePath = new ArrayList<>();
        for (int i = 0; i < jvmArgs.size(); i++) {
            String token = jvmArgs.get(i);
            if (isClasspathOption(token) && i + 1 < jvmArgs.size()) {
                classpath.addAll(splitPaths(jvmArgs.get(i + 1), pathSeparator));
            } else if (isModulePathOption(token) && i + 1 < jvmArgs.size()) {
                modulePath.addAll(splitPaths(jvmArgs.get(i + 1), pathSeparator));
            }
        }

        if (extraProgramArgs != null) {
            programArgs.addAll(extraProgramArgs);
        }

        return new LaunchPlan(jvmArgs, jarMode ? null : mainClass, programArgs,
                instanceRoot, classpath, modulePath, List.of());
    }

    static boolean isClasspathOption(String token) {
        return "-cp".equals(token) || "-classpath".equals(token) || "--class-path".equals(token);
    }

    static boolean isModulePathOption(String token) {
        return "-p".equals(token) || "--module-path".equals(token);
    }

    private static String rewriteValue(String option, String value, Path root, String separator) {
        if (PATH_OPTIONS.contains(option)) {
            return joinPaths(absolutize(value, root, separator), separator);
        }
        if ("-jar".equals(option)) {
            return absolutizeSingle(value, root);
        }
        return value;
    }

    private static String rewriteProperty(String token, Path root, String separator) {
        if (token.startsWith("-DlegacyClassPath=")) {
            String value = token.substring("-DlegacyClassPath=".length());
            return "-DlegacyClassPath=" + joinPaths(absolutize(value, root, separator), separator);
        }
        if (token.startsWith("-Djava.library.path=")) {
            String value = token.substring("-Djava.library.path=".length());
            return "-Djava.library.path=" + joinPaths(absolutize(value, root, separator), separator);
        }
        if (token.startsWith("-DlibraryDirectory=")) {
            return "-DlibraryDirectory=" + absolutizeSingle(token.substring("-DlibraryDirectory=".length()), root);
        }
        return token;
    }

    static List<String> absolutize(String value, Path root, String separator) {
        List<String> out = new ArrayList<>();
        for (String segment : value.split(Pattern.quote(separator))) {
            if (segment.isBlank()) {
                continue;
            }
            out.add(absolutizeSingle(segment, root));
        }
        return out;
    }

    static String absolutizeSingle(String value, Path root) {
        try {
            Path path = Path.of(value);
            if (!path.isAbsolute()) {
                path = root.resolve(value);
            }
            return path.normalize().toString();
        } catch (RuntimeException e) {
            return value;
        }
    }

    static String joinPaths(List<String> paths, String separator) {
        return String.join(separator, paths);
    }

    static List<Path> splitPaths(String value, String separator) {
        List<Path> out = new ArrayList<>();
        for (String segment : value.split(Pattern.quote(separator))) {
            if (segment.isBlank()) {
                continue;
            }
            try {
                out.add(Path.of(segment));
            } catch (RuntimeException ignored) {
                // 忽略无法解析的片段
            }
        }
        return out;
    }

    /** 按 Java argfile 规则切分：空白分隔、双引号包裹、{@code #} 注释。 */
    public static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inToken = false;
        boolean quoted = false;
        int index = 0;
        while (index < text.length()) {
            char c = text.charAt(index);
            if (quoted) {
                if (c == '\\' && index + 1 < text.length()) {
                    char next = text.charAt(index + 1);
                    if (next == '"' || next == '\\') {
                        current.append(next);
                        index += 2;
                        continue;
                    }
                }
                if (c == '"') {
                    quoted = false;
                    index++;
                    continue;
                }
                current.append(c);
                index++;
                continue;
            }
            if (c == '"') {
                quoted = true;
                inToken = true;
                index++;
                continue;
            }
            if (Character.isWhitespace(c)) {
                if (inToken) {
                    tokens.add(current.toString());
                    current.setLength(0);
                    inToken = false;
                }
                index++;
                continue;
            }
            if (c == '#' && !inToken) {
                while (index < text.length() && text.charAt(index) != '\n') {
                    index++;
                }
                continue;
            }
            current.append(c);
            inToken = true;
            index++;
        }
        if (inToken) {
            tokens.add(current.toString());
        }
        return tokens;
    }
}
