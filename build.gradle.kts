plugins {
    `java-library`
}

group = "com.hibernet"
version = "0.3.0"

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
