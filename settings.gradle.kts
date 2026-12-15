// Fabric node IDs use a suffix to avoid collisions with NeoForge nodes for the same
// Minecraft version. Fabric sources live in src/fabric alongside the shared tree.
// The engine and annotation processor are independent of Minecraft and loader APIs,
// so common and common-api-processor stay outside the Stonecutter version graph.

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        maven("https://maven.neoforged.net/releases")
        maven("https://maven.fabricmc.net/")
        maven("https://maven.kikugie.dev/releases")
    }
}

plugins {
    id("dev.kikugie.stonecutter") version "0.9.7"
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "NekoJS"

stonecutter {
    kotlinController = true
    create(rootProject) {
        versions("1.21.1", "26.1.2", "26.2.0", "26.3.0", "26.4.0")
        version("26.1.2-fabric", "26.1.2").buildscript = "fabric.gradle.kts"
        version("26.2.0-fabric", "26.2.0").buildscript = "fabric.gradle.kts"
        version("26.3.0-fabric", "26.3.0").buildscript = "fabric.gradle.kts"
        version("26.4.0-fabric", "26.4.0").buildscript = "fabric.gradle.kts"
    }
}

include("common-api-processor", "common")
include(":addons:nekujs")
