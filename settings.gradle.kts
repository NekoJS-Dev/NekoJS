// NekoJS —— 多 MC 版本 × 多加载器单仓。
//
// Version graph (stonecutter 0.9.7): nine nodes share one source tree src/; version
// differences are expressed via guards and replacements, and loader differences via
// `//? if neoforge` / `//? if fabric`.
//   1.21.1 / 26.1.2 / 26.2.0 / 26.3.0 / 26.4.0                  - NeoForge nodes, entry build.gradle.kts
//   26.1.2-fabric / 26.2.0-fabric / 26.3.0-fabric / 26.4.0-fabric - Fabric nodes, entry fabric.gradle.kts.
//                                                  Suffixed ids avoid colliding with NeoForge
//                                                  nodes; all Fabric nodes share raw loader root
//                                                  src/fabric (mounted by the fabric convention;
//                                                  version differences live in compat facades or
//                                                  versions/<node> overrides).
//
// 不支持 Forge 1.20.1：它的 API 与共享树差了一个时代，守卫和 replacements 桥接不了，
// 移植等于维护第二套代码库。
//
// 引擎两模块（common / common-api-processor）是普通子项目，不参与版本化。对外契约类型住
// common 的 com.tkisor.nekojs.api.* 包下，"零 MC/Loader import"这条纪律（允许 GraalJS）由 guardLint
// 按包前缀强制（ADR-0007），不再由独立模块承载。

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
