package com.hibernet.mclhr.ext.minecraft;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 可直接交给 {@code ProcessBuilder} 的启动计划。
 *
 * <p>它是「解析」与「执行」之间的边界：mclhr 负责算清楚，
 * 由启动器决定怎么起进程、怎么显示、怎么写日志。</p>
 */
public final class LaunchPlan {
    private final List<String> jvmArgs;
    private final String mainClass;
    private final List<String> programArgs;
    private final Path workingDirectory;
    private final List<Path> classpath;
    private final List<Path> modulePath;
    private final List<NativeExtraction> natives;

    public LaunchPlan(List<String> jvmArgs, String mainClass, List<String> programArgs,
                      Path workingDirectory, List<Path> classpath, List<Path> modulePath,
                      List<NativeExtraction> natives) {
        this.jvmArgs = List.copyOf(jvmArgs);
        this.mainClass = mainClass;
        this.programArgs = List.copyOf(programArgs);
        this.workingDirectory = workingDirectory;
        this.classpath = classpath == null ? List.of() : List.copyOf(classpath);
        this.modulePath = modulePath == null ? List.of() : List.copyOf(modulePath);
        this.natives = natives == null ? List.of() : List.copyOf(natives);
    }

    public List<String> jvmArgs() {
        return jvmArgs;
    }

    public String mainClass() {
        return mainClass;
    }

    public List<String> programArgs() {
        return programArgs;
    }

    public Path workingDirectory() {
        return workingDirectory;
    }

    public List<Path> classpath() {
        return classpath;
    }

    public List<Path> modulePath() {
        return modulePath;
    }

    public List<NativeExtraction> natives() {
        return natives;
    }

    /** 完整命令行：{@code java <jvmArgs> [mainClass] <programArgs>}。 */
    public List<String> command(Path javaExecutable) {
        List<String> command = new ArrayList<>();
        if (javaExecutable != null) {
            command.add(javaExecutable.toString());
        }
        command.addAll(jvmArgs);
        if (mainClass != null) {
            command.add(mainClass);
        }
        command.addAll(programArgs);
        return command;
    }

    /** Java {@code @argfile} 文本（每行一个参数，必要时加引号）。 */
    public String argFileText() {
        StringBuilder out = new StringBuilder();
        for (String token : command(null)) {
            out.append(quoteForArgFile(token)).append('\n');
        }
        return out.toString();
    }

    /** Windows {@code cmd} 可读的命令行（仅用于展示/调试）。 */
    public String windowsCommandLine(Path javaExecutable) {
        StringBuilder out = new StringBuilder();
        for (String token : command(javaExecutable)) {
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(quoteForShell(token));
        }
        return out.toString();
    }

    public String describe() {
        StringBuilder out = new StringBuilder();
        out.append("main=").append(mainClass == null ? "<jar>" : mainClass).append('\n');
        out.append("classpath(").append(classpath.size()).append("):\n");
        for (Path path : classpath) {
            out.append("  ").append(path).append('\n');
        }
        if (!modulePath.isEmpty()) {
            out.append("module-path(").append(modulePath.size()).append("):\n");
            for (Path path : modulePath) {
                out.append("  ").append(path).append('\n');
            }
        }
        if (!natives.isEmpty()) {
            out.append("natives(").append(natives.size()).append("):\n");
            for (NativeExtraction extraction : natives) {
                out.append("  ").append(extraction.jar()).append(" -> ").append(extraction.targetDirectory()).append('\n');
            }
        }
        out.append("jvm args: ").append(jvmArgs.size()).append('\n');
        out.append("program args: ").append(programArgs).append('\n');
        return out.toString();
    }

    static String quoteForArgFile(String token) {
        boolean needsQuotes = token.isEmpty();
        for (int i = 0; i < token.length() && !needsQuotes; i++) {
            char c = token.charAt(i);
            if (Character.isWhitespace(c) || c == '"' || c == '\\' || c == '#' || c == '\'') {
                needsQuotes = true;
            }
        }
        if (!needsQuotes) {
            return token;
        }
        StringBuilder out = new StringBuilder(token.length() + 2);
        out.append('"');
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c == '"' || c == '\\') {
                out.append('\\');
            }
            out.append(c);
        }
        out.append('"');
        return out.toString();
    }

    static String quoteForShell(String token) {
        if (token.isEmpty()) {
            return "\"\"";
        }
        boolean needsQuotes = false;
        for (int i = 0; i < token.length() && !needsQuotes; i++) {
            char c = token.charAt(i);
            if (Character.isWhitespace(c) || c == '"') {
                needsQuotes = true;
            }
        }
        if (!needsQuotes) {
            return token;
        }
        return '"' + token.replace("\"", "\\\"") + '"';
    }
}
