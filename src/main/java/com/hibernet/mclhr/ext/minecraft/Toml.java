package com.hibernet.mclhr.ext.minecraft;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极简 TOML 读取器（只覆盖 Forge / NeoForge {@code mods.toml} 需要的子集）。
 *
 * <p>结果是「节名 → 键值」：根节为空字符串，数组表（{@code [[mods]]}）用
 * {@code mods#0}、{@code mods#1} 表示，便于按序号读取。</p>
 *
 * <p>支持：字符串（含三引号多行）、布尔、数字、字符串数组、注释。
 * 不支持内联表、日期、嵌套数组——{@code mods.toml} 用不到。</p>
 */
public final class Toml {
    private Toml() {
    }

    public static Map<String, Map<String, Object>> parse(String text) throws McException {
        Map<String, Map<String, Object>> sections = new LinkedHashMap<>();
        sections.put("", new LinkedHashMap<>());
        Map<String, Integer> arrayCounters = new HashMap<>();
        String current = "";

        String[] lines = text.split("\\r?\\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = stripComment(lines[i]).trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("[[")) {
                int end = line.indexOf("]]");
                if (end < 0) {
                    continue;
                }
                String name = line.substring(2, end).trim();
                int index = arrayCounters.merge(name, 1, Integer::sum) - 1;
                current = name + "#" + index;
                sections.computeIfAbsent(current, key -> new LinkedHashMap<>());
                continue;
            }
            if (line.startsWith("[")) {
                int end = line.indexOf(']');
                if (end < 0) {
                    continue;
                }
                current = line.substring(1, end).trim();
                sections.computeIfAbsent(current, key -> new LinkedHashMap<>());
                continue;
            }
            int equals = indexOfOutsideQuotes(line, '=');
            if (equals < 0) {
                continue;
            }
            String key = unquote(line.substring(0, equals).trim());
            String valueText = line.substring(equals + 1).trim();
            Object value;
            if (valueText.startsWith("'''") || valueText.startsWith("\"\"\"")) {
                String delimiter = valueText.substring(0, 3);
                StringBuilder builder = new StringBuilder(valueText.substring(3));
                while (!endsWith(builder, delimiter) && i + 1 < lines.length) {
                    builder.append('\n').append(lines[++i]);
                }
                String collected = builder.toString();
                int end = collected.lastIndexOf(delimiter);
                value = end >= 0 ? collected.substring(0, end) : collected;
            } else {
                value = parseValue(valueText);
            }
            sections.get(current).put(key, value);
        }
        return sections;
    }

    private static Object parseValue(String text) {
        String value = text.trim();
        if (value.startsWith("[") && value.endsWith("]")) {
            List<String> items = new ArrayList<>();
            for (String part : splitTopLevel(value.substring(1, value.length() - 1))) {
                String item = part.trim();
                if (!item.isEmpty()) {
                    items.add(unquote(item));
                }
            }
            return items;
        }
        if ("true".equals(value)) {
            return Boolean.TRUE;
        }
        if ("false".equals(value)) {
            return Boolean.FALSE;
        }
        if (!value.isEmpty() && (Character.isDigit(value.charAt(0)) || value.charAt(0) == '-')
                && value.chars().allMatch(c -> Character.isDigit(c) || c == '.' || c == '-' || c == '+' || c == 'e' || c == 'E')) {
            try {
                return Double.parseDouble(value);
            } catch (NumberFormatException ignored) {
                return value;
            }
        }
        return unquote(value);
    }

    private static List<String> splitTopLevel(String text) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\'') {
                quoted = !quoted;
                current.append(c);
                continue;
            }
            if (c == ',' && !quoted) {
                parts.add(current.toString());
                current.setLength(0);
                continue;
            }
            current.append(c);
        }
        if (current.length() > 0) {
            parts.add(current.toString());
        }
        return parts;
    }

    static String stripComment(String line) {
        StringBuilder out = new StringBuilder(line.length());
        boolean inDouble = false;
        boolean inSingle = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\\' && inDouble) {
                out.append(c);
                if (i + 1 < line.length()) {
                    out.append(line.charAt(++i));
                }
                continue;
            }
            if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            } else if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == '#' && !inDouble && !inSingle) {
                break;
            }
            out.append(c);
        }
        return out.toString();
    }

    private static int indexOfOutsideQuotes(String text, char needle) {
        boolean inDouble = false;
        boolean inSingle = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && inDouble) {
                i++;
                continue;
            }
            if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            } else if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == needle && !inDouble && !inSingle) {
                return i;
            }
        }
        return -1;
    }

    private static boolean endsWith(StringBuilder builder, String suffix) {
        if (builder.length() < suffix.length()) {
            return false;
        }
        return builder.substring(builder.length() - suffix.length()).equals(suffix);
    }

    static String unquote(String text) {
        String value = text.trim();
        if (value.length() >= 2) {
            char first = value.charAt(0);
            char last = value.charAt(value.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return value.substring(1, value.length() - 1);
            }
        }
        return value;
    }

    static String string(Map<String, Object> section, String key) {
        Object value = section == null ? null : section.get(key);
        return value instanceof String text && !text.isBlank() ? text : null;
    }

    @SuppressWarnings("unchecked")
    static List<String> list(Map<String, Object> section, String key) {
        Object value = section == null ? null : section.get(key);
        if (value instanceof List<?> list) {
            List<String> out = new ArrayList<>(list.size());
            for (Object item : list) {
                out.add(String.valueOf(item));
            }
            return out;
        }
        return List.of();
    }
}
