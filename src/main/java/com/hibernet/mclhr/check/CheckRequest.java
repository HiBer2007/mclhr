package com.hibernet.mclhr.check;

import java.nio.file.Path;
import java.util.List;

/**
 * 制品完整性检查请求。
 *
 * @param classpath       同一系统类加载器可见的 classpath 条目
 * @param modulePath      JPMS 模块路径条目（只做存在/可读检查，不参与类重复比较）
 * @param natives         native jar（只做存在/可读检查）
 * @param mainClass       主类（可为 null，如 jar 模式）
 * @param declaredClasses 额外声明必须存在的类（驱动 / 启动器提供）
 * @param deep            是否读取全部条目做 CRC 校验
 */
public record CheckRequest(List<Path> classpath, List<Path> modulePath, List<Path> natives,
                           String mainClass, List<String> declaredClasses, boolean deep) {

    public CheckRequest {
        classpath = classpath == null ? List.of() : List.copyOf(classpath);
        modulePath = modulePath == null ? List.of() : List.copyOf(modulePath);
        natives = natives == null ? List.of() : List.copyOf(natives);
        declaredClasses = declaredClasses == null ? List.of() : List.copyOf(declaredClasses);
    }

    public static CheckRequest of(List<Path> classpath, List<Path> modulePath, List<Path> natives,
                                  String mainClass) {
        return new CheckRequest(classpath, modulePath, natives, mainClass, List.of(), false);
    }
}
