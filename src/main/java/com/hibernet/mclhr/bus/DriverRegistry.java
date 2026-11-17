package com.hibernet.mclhr.bus;

import com.hibernet.mclhr.ld.Driver;
import com.hibernet.mclhr.ld.DriverDescriptor;
import com.hibernet.mclhr.ld.DriverException;
import com.hibernet.mclhr.ld.Ld;
import com.hibernet.mclhr.ld.log.MclhrLog;
import com.hibernet.mclhr.ld.log.MclhrLogger;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 驱动注册表：从目录发现驱动 jar，用隔离类加载器加载，再挂载到总线。
 *
 * <p>发现规则：目录下所有 {@code *.jar}，每个 jar 通过
 * {@code META-INF/services/com.hibernet.mclhr.ld.Driver} 声明实现。</p>
 *
 * <p>扫描与挂载过程全程输出日志（DEBUG 级逐 jar，INFO 级汇总），
 * 避免出现「既不报错也不输出」的静默阻塞。</p>
 */
public final class DriverRegistry {

    private static final MclhrLogger LOG = MclhrLog.get(DriverRegistry.class);

    /** 已加载驱动的信息（诊断用）。 */
    public record DriverInfo(String id, String name, String version, String jar, int priority) {
    }

    private final DefaultMclhrBus bus = new DefaultMclhrBus();
    private final List<DriverInfo> drivers = new ArrayList<>();
    private final List<URLClassLoader> loaders = new ArrayList<>();

    private DriverRegistry() {
    }

    public static DriverRegistry load(List<Path> directories) throws DriverException {
        DriverRegistry registry = new DriverRegistry();
        Set<String> ids = new LinkedHashSet<>();
        if (directories == null || directories.isEmpty()) {
            LOG.debug("没有配置驱动目录，使用内置 fallback");
            return registry;
        }
        for (Path directory : directories) {
            if (directory == null) {
                continue;
            }
            if (!Files.isDirectory(directory)) {
                LOG.debugf("跳过不存在的驱动目录: {}", directory);
                continue;
            }
            List<Path> jars = new ArrayList<>();
            try (Stream<Path> stream = Files.list(directory)) {
                stream.filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".jar"))
                        .sorted()
                        .forEach(jars::add);
            } catch (IOException e) {
                throw new DriverException("读取驱动目录失败: " + directory, e);
            }
            LOG.infof("扫描驱动目录 {}（{} 个 jar）", directory, jars.size());
            for (Path jar : jars) {
                registry.loadJar(jar, ids);
            }
        }
        LOG.infof("驱动加载完成：{} 个驱动，{} 个处理器", registry.drivers.size(),
                registry.bus.handlerCount());
        return registry;
    }

    private void loadJar(Path jar, Set<String> ids) throws DriverException {
        LOG.debugf("加载驱动 jar: {}", jar);
        URL url;
        try {
            url = jar.toUri().toURL();
        } catch (IOException e) {
            throw new DriverException("驱动 jar 路径非法: " + jar, e);
        }
        URLClassLoader loader = new DriverClassLoader(new URL[]{url}, Driver.class.getClassLoader());
        ServiceLoader<Driver> serviceLoader = ServiceLoader.load(Driver.class, loader);
        Iterator<Driver> iterator = serviceLoader.iterator();
        boolean found = false;
        while (true) {
            Driver driver;
            try {
                if (!iterator.hasNext()) {
                    break;
                }
                driver = iterator.next();
            } catch (ServiceConfigurationError e) {
                throw new DriverException("驱动加载失败: " + jar + "（" + e.getMessage() + "）", e);
            }
            found = true;
            DriverDescriptor descriptor = driver.descriptor();
            LOG.debugf("发现驱动: {}", descriptor);
            if (descriptor.apiVersion() != Ld.API_VERSION) {
                throw new DriverException("驱动 " + descriptor.id() + " 需要 API "
                        + descriptor.apiVersion() + "，当前 core 是 " + Ld.API_VERSION);
            }
            if (!ids.add(descriptor.id())) {
                throw new DriverException("重复的驱动 id: " + descriptor.id() + "（" + jar + "）");
            }
            try {
                driver.mount(new DriverBusView(bus, descriptor.id()));
            } catch (DriverException e) {
                throw new DriverException("驱动 " + descriptor.id() + " 挂载失败: " + e.getMessage(), e);
            } catch (RuntimeException e) {
                throw new DriverException("驱动 " + descriptor.id() + " 挂载时抛出异常: " + e, e);
            }
            drivers.add(new DriverInfo(descriptor.id(), descriptor.name(), descriptor.version(),
                    jar.getFileName().toString(), descriptor.priority()));
            LOG.infof("驱动已挂载: {}（{}）", descriptor, jar.getFileName());
        }
        loaders.add(loader);
        if (!found) {
            throw new DriverException("jar 中没有 META-INF/services/com.hibernet.mclhr.ld.Driver: " + jar);
        }
    }

    public com.hibernet.mclhr.ld.bus.MclhrBus bus() {
        return bus;
    }

    public List<DriverInfo> drivers() {
        return List.copyOf(drivers);
    }

    public int handlerCount() {
        return bus.handlerCount();
    }
}
