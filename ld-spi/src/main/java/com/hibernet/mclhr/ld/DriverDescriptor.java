package com.hibernet.mclhr.ld;

import java.util.Objects;

/**
 * 驱动自描述。
 *
 * <p>{@code apiVersion} 必须等于 {@link Ld#API_VERSION}；{@code priority} 只在同一操作内
 * 决定执行顺序（数值小的先执行，同值按 id 字典序），不表达「谁更重要」。</p>
 */
public record DriverDescriptor(String id, String name, String version, int apiVersion,
                               int priority, String description) {

    public DriverDescriptor {
        Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("driver id 不能为空");
        }
    }

    public static DriverDescriptor of(String id, String name, String version,
                                      int priority, String description) {
        return new DriverDescriptor(id, name, version, Ld.API_VERSION, priority, description);
    }

    @Override
    public String toString() {
        return id + " " + version + " (api " + apiVersion + ", priority " + priority + ")";
    }
}
