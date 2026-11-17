package com.hibernet.mclhr.bus;

import com.hibernet.mclhr.ld.Driver;
import com.hibernet.mclhr.ld.DriverDescriptor;
import com.hibernet.mclhr.ld.DriverException;
import com.hibernet.mclhr.ld.Ld;
import com.hibernet.mclhr.ld.log.MclhrLog;
import com.hibernet.mclhr.ld.log.MclhrLogger;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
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
 * <p>core jar 内嵌 {@code /mclhr/drivers/*.jar}（由构建脚本生成 index.txt）；
 * 没有显式驱动目录时使用内嵌驱动，内置的加载器分支仅作为
 * {@code --no-drivers} 的逃生路径。</p>
 */
public final class DriverRegistry {

    private static final MclhrLogger LOG = MclhrLog.get(DriverRegistry.class);
    private static final String BUNDLED_INDEX = "/mclhr/drivers/index.txt";
    private static final String BUNDLED_PREFIX = "/mclhr/drivers/";

    /** 已加载驱动的信息（诊断 / 校验用）。 */
    public record DriverInfo(String id, String name, String version, String jar, int priority,
                             long size, String sha256) {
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
                        .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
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

    /** 加载 core jar 内嵌的驱动；没有内嵌资源时返回空注册表。 */
    public static DriverRegistry loadBundled() throws DriverException {
        Path directory = bundledDirectory();
        if (directory == null) {
            LOG.debug("core 中没有内嵌驱动");
            return new DriverRegistry();
        }
        LOG.infof("使用内嵌驱动: {}", directory);
        return load(List.of(directory));
    }

    /**
     * 把内嵌驱动解压到临时目录。
     *
     * @return 驱动目录；没有内嵌驱动时返回 {@code null}
     */
    public static Path bundledDirectory() throws DriverException {
        List<String> names = bundledNames();
        if (names.isEmpty()) {
            return null;
        }
        try {
            Path directory = Files.createTempDirectory("mclhr-drivers");
            directory.toFile().deleteOnExit();
            for (String name : names) {
                String resource = BUNDLED_PREFIX + name;
                try (InputStream input = DriverRegistry.class.getResourceAsStream(resource)) {
                    if (input == null) {
                        throw new DriverException("内嵌驱动缺失: " + resource);
                    }
                    Path target = directory.resolve(name);
                    Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING);
                    target.toFile().deleteOnExit();
                }
            }
            return directory;
        } catch (IOException e) {
            throw new DriverException("释放内嵌驱动失败", e);
        }
    }

    /** 内嵌驱动的 jar 名（读取 index.txt）。 */
    public static List<String> bundledNames() throws DriverException {
        try (InputStream input = DriverRegistry.class.getResourceAsStream(BUNDLED_INDEX)) {
            if (input == null) {
                return List.of();
            }
            List<String> names = new ArrayList<>();
            for (String line : new String(input.readAllBytes(), StandardCharsets.UTF_8).split("\\r?\\n")) {
                String value = line.trim();
                if (!value.isEmpty() && !value.startsWith("#")) {
                    names.add(value);
                }
            }
            return names;
        } catch (IOException e) {
            throw new DriverException("读取内嵌驱动清单失败", e);
        }
    }

    private void loadJar(Path jar, Set<String> ids) throws DriverException {
        LOG.debugf("加载驱动 jar: {}", jar);
        long size;
        String sha256;
        try {
            size = Files.size(jar);
            sha256 = sha256(jar);
        } catch (IOException e) {
            throw new DriverException("读取驱动 jar 失败: " + jar, e);
        }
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
                    jar.getFileName().toString(), descriptor.priority(), size, sha256));
            LOG.infof("驱动已挂载: {}（{}）", descriptor, jar.getFileName());
        }
        loaders.add(loader);
        if (!found) {
            throw new DriverException("jar 中没有 META-INF/services/com.hibernet.mclhr.ld.Driver: " + jar);
        }
    }

    public static String sha256(Path file) throws IOException {
        try (InputStream input = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
            }
            StringBuilder out = new StringBuilder(64);
            for (byte value : digest.digest()) {
                out.append(Character.forDigit((value >> 4) & 0xF, 16));
                out.append(Character.forDigit(value & 0xF, 16));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 不可用", e);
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
