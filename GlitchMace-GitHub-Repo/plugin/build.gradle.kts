plugins {
    java
}

group = "dev.glitchmace"
version = "1.0.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repo/repository/maven-public/")
}

dependencies {
    // Change this to the exact Paper API version of your server (see https://docs.papermc.io)
    compileOnly("io.papermc.paper:paper-api:${property("paperApi")}")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

tasks.jar {
    archiveFileName.set("GlitchMace-${project.version}.jar")
}
