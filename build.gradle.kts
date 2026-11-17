plugins {
    `java-library`
}

group = "com.hibernet"
version = "2.2.0"

dependencies {
    implementation(project(":ld-spi"))
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
    withSourcesJar()
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(17)
}

val bundledDriversDir = layout.buildDirectory.dir("bundled/mclhr/drivers")

val bundleDrivers by tasks.registering(Copy::class) {
    dependsOn(":drivers:fabric:jar", ":drivers:forge:jar", ":drivers:neoforge:jar")
    from(project(":drivers:fabric").tasks.named("jar"))
    from(project(":drivers:forge").tasks.named("jar"))
    from(project(":drivers:neoforge").tasks.named("jar"))
    into(bundledDriversDir)
    doLast {
        val directory = bundledDriversDir.get().asFile
        val names = directory.listFiles { file -> file.name.endsWith(".jar") }
            ?.map { it.name }?.sorted().orEmpty()
        directory.resolve("index.txt").writeText(names.joinToString("\n", postfix = "\n"))
    }
}

tasks.jar {
    // 内嵌 ld-spi：保证 -javaagent:mclhr.jar 单文件可用（驱动只依赖父加载器提供的契约类）
    dependsOn(":ld-spi:jar")
    // 内嵌驱动：没有外部驱动目录时默认使用（内置 fallback 仅 --no-drivers）
    dependsOn(bundleDrivers)
    from({
        configurations.runtimeClasspath.get()
            .filter { it.name.startsWith("mclhr-ld-spi") }
            .map { zipTree(it) }
    })
    from(layout.buildDirectory.dir("bundled")) {
        include("**/*")
    }
    manifest {
        attributes(
            "Implementation-Title" to "mclhr",
            "Implementation-Version" to project.version,
            "Main-Class" to "com.hibernet.mclhr.MclhrCli",
            // 同一个 jar 既是 CLI，也是 Java Agent：-javaagent:mclhr.jar=plan.json
            "Premain-Class" to "com.hibernet.mclhr.agent.MclhrAgent",
            "Agent-Class" to "com.hibernet.mclhr.agent.MclhrAgent",
            "Can-Redefine-Modules" to "true",
            "Can-Retransform-Classes" to "true",
        )
    }
}

tasks.register("buildDrivers") {
    group = "build"
    description = "构建全部加载器驱动（独立 jar）"
    dependsOn(":drivers:fabric:jar")
    dependsOn(":drivers:forge:jar")
    dependsOn(":drivers:neoforge:jar")
}

tasks.named("build") {
    dependsOn("buildDrivers")
}
