plugins {
    `java-library`
}

group = "com.hibernet"
version = "2.2.0"

base {
    archivesName.set("mclhr-driver-neoforge")
}

dependencies {
    compileOnly(project(":ld-spi"))
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(17)
}
