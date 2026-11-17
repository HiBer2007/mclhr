plugins {
    `java-library`
}

group = "com.hibernet"
version = "2.1.0"

base {
    archivesName.set("mclhr-ld-spi")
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
