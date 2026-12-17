plugins {
    id("java")
    id("net.fabricmc.fabric-loom") version ("1.20.2")
}

version = project.property("mod_version") as String
group = "dev.allotrope"

base {
    archivesName = "allotrope"
}

java.toolchain.languageVersion = JavaLanguageVersion.of(25)

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.release.set(25)
}

repositories {
    maven { url = uri("https://api.modrinth.com/maven") }
    mavenCentral()
}

dependencies {
    minecraft("com.mojang:minecraft:${project.property("minecraft_version")}")
    implementation("net.fabricmc:fabric-loader:${project.property("loader_version")}")

    // Optional integration target. Compile-time only: no Sodium code is bundled or copied.
    compileOnly("maven.modrinth:sodium:${project.property("sodium_version")}")

    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}

loom {
    accessWidenerPath.set(file("src/main/resources/allotrope.accesswidener"))

    runs {
        named("client") {
            client()
            configName = "Allotrope Client"
            runDir("run")
        }
        named("server") {
            server()
            configName = "Allotrope Server"
            runDir("run-server")
        }
    }
}

tasks.processResources {
    inputs.property("version", project.version)
    filesMatching("fabric.mod.json") {
        expand("version" to project.version)
    }
}

tasks.jar {
    from(rootProject.file("LICENSE")) {
        rename { "LICENSE_allotrope" }
    }
}
