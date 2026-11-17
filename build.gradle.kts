plugins {
    `java-library`
}

group = "com.hibernet"
version = "2.1.0"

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

tasks.jar {
    // 内嵌 ld-spi：保证 -javaagent:mclhr.jar 单文件可用（驱动只依赖父加载器提供的契约类）
    dependsOn(":ld-spi:jar")
    from({
        configurations.runtimeClasspath.get()
            .filter { it.name.startsWith("mclhr-ld-spi") }
            .map { zipTree(it) }
    })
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
