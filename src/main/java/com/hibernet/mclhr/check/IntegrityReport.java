package com.hibernet.mclhr.check;

import java.nio.file.Path;
import java.util.List;

/** 制品完整性检查报告。 */
public final class IntegrityReport {

    public enum Severity {
        ERROR, WARN
    }

    public record Issue(Severity severity, String kind, String message, List<Path> sources) {
        public Issue {
            sources = sources == null ? List.of() : List.copyOf(sources);
        }
    }

    private final List<Issue> issues;
    private final int jars;
    private final int classes;
    private final int duplicates;

    public IntegrityReport(List<Issue> issues, int jars, int classes, int duplicates) {
        this.issues = List.copyOf(issues);
        this.jars = jars;
        this.classes = classes;
        this.duplicates = duplicates;
    }

    public List<Issue> issues() {
        return issues;
    }

    public int jars() {
        return jars;
    }

    public int classes() {
        return classes;
    }

    public int duplicates() {
        return duplicates;
    }

    public boolean ok() {
        return issues.stream().noneMatch(issue -> issue.severity() == Severity.ERROR);
    }

    public List<Issue> errors() {
        return issues.stream().filter(issue -> issue.severity() == Severity.ERROR).toList();
    }

    public List<Issue> warnings() {
        return issues.stream().filter(issue -> issue.severity() == Severity.WARN).toList();
    }

    public String describe() {
        StringBuilder out = new StringBuilder();
        out.append("完整性检查：").append(jars).append(" 个 jar，").append(classes)
                .append(" 个类，").append(duplicates).append(" 处重复，")
                .append(errors().size()).append(" 个错误，").append(warnings().size())
                .append(" 个告警\n");
        for (Issue issue : issues) {
            out.append("  [").append(issue.severity()).append("] ")
                    .append(issue.kind()).append(": ").append(issue.message()).append('\n');
            for (Path source : issue.sources()) {
                out.append("        ").append(source).append('\n');
            }
        }
        return out.toString();
    }
}
