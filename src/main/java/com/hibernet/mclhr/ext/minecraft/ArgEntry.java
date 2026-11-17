package com.hibernet.mclhr.ext.minecraft;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 一条启动参数（{@code arguments.jvm} / {@code arguments.game} 的元素）。
 *
 * <p>既可以是纯字符串（无条件生效），也可以是带 {@code rules} 的对象。</p>
 */
public final class ArgEntry {
    private final List<String> values;
    private final List<Rule> rules;

    private ArgEntry(List<String> values, List<Rule> rules) {
        this.values = List.copyOf(values);
        this.rules = List.copyOf(rules);
    }

    public static ArgEntry of(String... values) {
        return new ArgEntry(List.of(values), List.of());
    }

    public static List<ArgEntry> parseList(Object raw) throws McException {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<ArgEntry> entries = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item instanceof String text) {
                entries.add(ArgEntry.of(text));
            } else if (item instanceof Map<?, ?> map) {
                entries.add(fromJson(Rule.cast(map)));
            }
        }
        return entries;
    }

    private static ArgEntry fromJson(Map<String, Object> json) throws McException {
        Object raw = json.get("value");
        List<String> values = new ArrayList<>();
        if (raw instanceof String text) {
            values.add(text);
        } else if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof String text) {
                    values.add(text);
                }
            }
        }
        List<Rule> rules = Rule.parseList(json.get("rules"));
        return new ArgEntry(values, rules);
    }

    public List<String> values() {
        return values;
    }

    public List<Rule> rules() {
        return rules;
    }

    public boolean applies(RuleContext context) {
        return Rule.allows(rules, context);
    }

    /** 展开为参数列表（应用占位符），不满足规则时返回空列表。 */
    public List<String> expand(RuleContext context, Placeholders placeholders) {
        if (!applies(context)) {
            return List.of();
        }
        List<String> out = new ArrayList<>(values.size());
        for (String value : values) {
            out.add(placeholders.apply(value));
        }
        return out;
    }

    public static List<String> expandAll(List<ArgEntry> entries, RuleContext context,
                                         Placeholders placeholders) {
        List<String> out = new ArrayList<>();
        for (ArgEntry entry : entries) {
            out.addAll(entry.expand(context, placeholders));
        }
        return out;
    }
}
