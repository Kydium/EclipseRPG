plugins {
    java
}

group = "pe.kydium"
version = "7.19.1"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

// Versión de Paper para compilar. Se puede cambiar al compilar:
//   gradle build -PpaperVersion=26.3.build.+
val paperVersion = (findProperty("paperVersion") as String?) ?: "26.2.build.+"

dependencies {
    compileOnly("io.papermc.paper:paper-api:$paperVersion")
    // modelos 3D de jefes: opcional en el servidor (softdepend), no se mete en el jar
    compileOnly("io.github.toxicity188:bettermodel-bukkit-api:3.8.0")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(25)
}

tasks.processResources {
    filteringCharset = "UTF-8"
    filesMatching("plugin.yml") {
        expand("version" to project.version)
    }
}

tasks.jar {
    archiveFileName.set("AventuraMaker-${project.version}.jar")
}
