plugins {
    `java-library`
}

group = "com.hibernet"
version = "2.1.0"

base {
    archivesName.set("mclhr-driver-fabric")
}

dependencies {
    // 运行时由 core 的父加载器提供，驱动 jar 不打包 ld-spi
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
