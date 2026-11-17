package com.hibernet.mclhr.ext.minecraft;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 单条 allow/disallow 规则。
 *
 * <p>语义与 Mojang 启动器一致：</p>
 * <ul>
 *   <li>没有 rules → 允许；</li>
 *   <li>有 rules → 默认不允许，按顺序应用，最后一条匹配的规则决定结果。</li>
 * </ul>
 */
public final class Rule {
    public enum Action {
        ALLOW, DISALLOW
    }

    private final Action action;
    private final String osName;
    private final String osArch;
    private final String osVersion;
    private final Map<String, Boolean> features;

    public Rule(Action action, String osName, String osArch, String osVersion,
                Map<String, Boolean> features) {
        this.action = action == null ? Action.ALLOW : action;
        this.osName = osName;
        this.osArch = osArch;
        this.osVersion = osVersion;
        this.features = features == null ? Map.of() : Map.copyOf(features);
    }

    public Action action() {
        return action;
    }

    public static List<Rule> parseList(Object raw) throws McException {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<Rule> rules = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                rules.add(fromJson(cast(map)));
            }
        }
        return rules;
    }

    public static Rule fromJson(Map<String, Object> json) throws McException {
        String actionText = asString(json.get("action"));
        Action action = "disallow".equalsIgnoreCase(actionText) ? Action.DISALLOW : Action.ALLOW;

        String name = null;
        String arch = null;
        String version = null;
        Object osRaw = json.get("os");
        if (osRaw instanceof Map<?, ?> os) {
            name = asString(os.get("name"));
            arch = asString(os.get("arch"));
            version = asString(os.get("version"));
        }

        Map<String, Boolean> features = new LinkedHashMap<>();
        Object featuresRaw = json.get("features");
        if (featuresRaw instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                features.put(String.valueOf(entry.getKey()), Boolean.TRUE.equals(entry.getValue()));
            }
        }
        return new Rule(action, name, arch, version, features);
    }

    public boolean matches(RuleContext context) {
        if (osName != null && !osName.equalsIgnoreCase(context.osName())) {
            return false;
        }
        if (osArch != null && !osArch.equalsIgnoreCase(context.osArch())) {
            return false;
        }
        if (osVersion != null && !osVersion.isBlank()) {
            try {
                if (!Pattern.compile(osVersion).matcher(context.osVersion()).find()) {
                    return false;
                }
            } catch (PatternSyntaxException e) {
                return false;
            }
        }
        for (Map.Entry<String, Boolean> entry : features.entrySet()) {
            if (context.feature(entry.getKey()) != entry.getValue()) {
                return false;
            }
        }
        return true;
    }

    /** 规则链求值；{@code rules} 为空表示允许。 */
    public static boolean allows(List<Rule> rules, RuleContext context) {
        if (rules == null || rules.isEmpty()) {
            return true;
        }
        Action current = Action.DISALLOW;
        for (Rule rule : rules) {
            if (rule.matches(context)) {
                current = rule.action;
            }
        }
        return current == Action.ALLOW;
    }

    static String asString(Object value) {
        return value instanceof String string && !string.isBlank() ? string : null;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> cast(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof Rule rule)) {
            return false;
        }
        return action == rule.action
                && Objects.equals(osName, rule.osName)
                && Objects.equals(osArch, rule.osArch)
                && Objects.equals(osVersion, rule.osVersion)
                && features.equals(rule.features);
    }

    @Override
    public int hashCode() {
        return Objects.hash(action, osName, osArch, osVersion, features);
    }

    @Override
    public String toString() {
        return action + "(" + (osName == null ? "*" : osName) + ")";
    }
}
