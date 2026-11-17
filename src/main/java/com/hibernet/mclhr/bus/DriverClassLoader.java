package com.hibernet.mclhr.bus;

import java.net.URL;
import java.net.URLClassLoader;

/**
 * 驱动类加载器：child-first，父加载器只放行 loader-driver API 与 JDK 包。
 *
 * <p>这样每个驱动可以携带自己的依赖（ASM、Gson 等）而不互相污染；
 * 同时保证驱动只看到 {@code com.hibernet.mclhr.ld.*} 契约，看不到 core 实现。</p>
 */
final class DriverClassLoader extends URLClassLoader {
    private static final String[] PARENT_FIRST = {
            "com.hibernet.mclhr.ld.",
            "java.", "javax.", "jdk.", "sun.", "com.sun.",
            "org.w3c.", "org.xml.", "org.ietf."
    };

    DriverClassLoader(URL[] urls, ClassLoader parent) {
        super(urls, parent);
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if (isParentFirst(name)) {
            return super.loadClass(name, resolve);
        }
        synchronized (getClassLoadingLock(name)) {
            Class<?> loaded = findLoadedClass(name);
            if (loaded == null) {
                try {
                    loaded = findClass(name);
                } catch (ClassNotFoundException e) {
                    loaded = super.loadClass(name, false);
                }
            }
            if (resolve) {
                resolveClass(loaded);
            }
            return loaded;
        }
    }

    private static boolean isParentFirst(String name) {
        for (String prefix : PARENT_FIRST) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }
}
