package com.hibernet.mclhr.ext.minecraft;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 一次「要启动什么」的请求。 */
public final class LaunchRequest {
    public enum Side {
        CLIENT, SERVER
    }

    private Side side = Side.CLIENT;
    private String versionId;
    private Path gameDir;
    private Path instanceRoot;
    private Path nativesDir;
    private Path serverJar;
    private String mainClassOverride;
    private String platform = RuleContext.normalizeOs(System.getProperty("os.name", ""));
    private Map<String, Boolean> features = new LinkedHashMap<>();
    private Map<String, String> placeholders = new LinkedHashMap<>();
    private final List<String> extraJvmArgs = new ArrayList<>();
    private final List<String> extraProgramArgs = new ArrayList<>();
    private final List<Path> modDirectories = new ArrayList<>();
    private boolean checkIntegrity = true;
    private boolean deepCheck;

    public Side side() {
        return side;
    }

    public LaunchRequest side(Side side) {
        this.side = side;
        return this;
    }

    public String versionId() {
        return versionId;
    }

    public LaunchRequest versionId(String versionId) {
        this.versionId = versionId;
        return this;
    }

    public Path gameDir() {
        return gameDir;
    }

    public LaunchRequest gameDir(Path gameDir) {
        this.gameDir = gameDir;
        return this;
    }

    public Path instanceRoot() {
        return instanceRoot;
    }

    public LaunchRequest instanceRoot(Path instanceRoot) {
        this.instanceRoot = instanceRoot;
        return this;
    }

    public Path nativesDir() {
        return nativesDir;
    }

    public LaunchRequest nativesDir(Path nativesDir) {
        this.nativesDir = nativesDir;
        return this;
    }

    public Path serverJar() {
        return serverJar;
    }

    public LaunchRequest serverJar(Path serverJar) {
        this.serverJar = serverJar;
        return this;
    }

    public String mainClassOverride() {
        return mainClassOverride;
    }

    public LaunchRequest mainClassOverride(String mainClassOverride) {
        this.mainClassOverride = mainClassOverride;
        return this;
    }

    public String platform() {
        return platform;
    }

    /** {@code windows} / {@code linux} / {@code osx}。 */
    public LaunchRequest platform(String platform) {
        this.platform = platform;
        return this;
    }

    public Map<String, Boolean> features() {
        return features;
    }

    public LaunchRequest feature(String name, boolean value) {
        features.put(name, value);
        return this;
    }

    public Map<String, String> placeholders() {
        return placeholders;
    }

    public LaunchRequest placeholder(String key, String value) {
        placeholders.put(key, value);
        return this;
    }

    public List<String> extraJvmArgs() {
        return extraJvmArgs;
    }

    public LaunchRequest addJvmArg(String arg) {
        extraJvmArgs.add(arg);
        return this;
    }

    public List<String> extraProgramArgs() {
        return extraProgramArgs;
    }

    public LaunchRequest addProgramArg(String arg) {
        extraProgramArgs.add(arg);
        return this;
    }

    /** 额外的模组目录（由驱动翻译成加载器认可的属性或视图）。 */
    public List<Path> modDirectories() {
        return modDirectories;
    }

    public LaunchRequest addModDirectory(Path directory) {
        modDirectories.add(directory);
        return this;
    }

    /** 是否在启动前做制品完整性检查（默认 true）。 */
    public boolean checkIntegrity() {
        return checkIntegrity;
    }

    public LaunchRequest checkIntegrity(boolean value) {
        this.checkIntegrity = value;
        return this;
    }

    /** 是否做全量 CRC 校验（默认 false，只查结构）。 */
    public boolean deepCheck() {
        return deepCheck;
    }

    public LaunchRequest deepCheck(boolean value) {
        this.deepCheck = value;
        return this;
    }
}
