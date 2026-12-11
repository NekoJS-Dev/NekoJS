// Build convention for Fabric nodes (26.x-fabric). All four Fabric nodes share the repository-level
// raw loader root `src/fabric` (mounted explicitly by this convention); loom-back-compat is applied
// inside this plugin and selects the Loom variant by MC version from the controller script
// stonecutter.gradle.kts (`apply false`).
//
// 两个环境限制：libs 访问器要通过 LibrariesForLibs 取；loom / loomx 扩展在本插件的编译期
// 类型面上不存在，只能用 withGroovyBuilder 动态访问。

import groovy.lang.Closure
import org.gradle.accessors.dm.LibrariesForLibs
import java.util.concurrent.Callable
import java.util.zip.ZipFile

plugins {
    id("java-library")
    id("nekojs.node-sources")
}

val libs = the<LibrariesForLibs>()

pluginManager.apply("dev.kikugie.loom-back-compat")

val mcVersion = property("deps.minecraft") as String
val loaderVersion = property("deps.loader_version") as String
val fabricApiVersion = property("deps.fabric_api") as String
val jeiVersion = property("deps.jei_version") as String
val javaRelease = (property("deps.java") as String).toInt()
val graalMinimumVersion = libs.versions.graalRuntime.get()

val modId = property("mod_id") as String
val modVersion = property("mod_version") as String
val modName = property("mod_name") as String
val modDescription = property("mod_description") as String

version = modVersion

// 节点在 settings 里先于 common 注册，求值时 :common 还没配置完
evaluationDependsOn(":common")

java.toolchain.languageVersion = JavaLanguageVersion.of(javaRelease)

base { archivesName = "nekojs-fabric" }
tasks.withType<Jar>().configureEach { archiveVersion.set("$mcVersion-$modVersion") }

repositories {
    mavenCentral()
    maven("https://maven.fabricmc.net/")
    maven("https://maven.blamejared.com/")
    exclusiveContent {
        forRepository { maven { url = uri("https://cursemaven.com") } }
        filter { includeGroup("curse.maven") }
    }
}

// night-config：引擎的 engine.toml/probe.toml 读写依赖它。NeoForge 运行时自带（:common
// 里只声明 compileOnly），fabric 不提供——fabric 侧必须自己带：bundled 配置既进 dev
// classpath 也进分发 jar。
val bundled = configurations.create("bundled")
configurations.named("implementation").get().extendsFrom(bundled)

// GraalMC publishes separate loader builds. Override the shared NeoForge dependency with
// the Fabric file, which includes the relocated ICU runtime used by GraalJS.
configurations.all {
    resolutionStrategy.eachDependency {
        if (requested.group == "maven.modrinth" && requested.name == "bjcrgPcA") {
            useTarget("curse.maven:graal-1504336:${libs.versions.graalFabric.get()}")
        }
    }
}

dependencies {
    // loom 的 minecraft / modImplementation 配置由 loom-back-compat(体内 apply)创建,
    // 无类型访问器——按名添加。
    add("minecraft", "com.mojang:minecraft:$mcVersion")
    extensions.getByName("loomx").withGroovyBuilder { "applyMojangMappings"() }
    add("modImplementation", "net.fabricmc:fabric-loader:$loaderVersion")
    add("modImplementation", "net.fabricmc.fabric-api:fabric-api:$fabricApiVersion")
    add("modCompileOnly", "mezz.jei:jei-$mcVersion-fabric:$jeiVersion")

    implementation(project(":common"))
    bundled(libs.night.config.core)
    bundled(libs.night.config.toml)

    compileOnly(libs.lombok)
    annotationProcessor(libs.lombok)
    annotationProcessor(project(":common-api-processor"))
    annotationProcessor(project(":common"))
    compileOnly(libs.jspecify)

    // 共享测试树由 stonecutter 挂进本节点；MC 节点统一用 JUnit 5
    testImplementation(libs.junit.jupiter.legacy)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// Stonecutter mounts the shared version tree. Whole-file loader guards and node overrides
// separate platform implementations; raw Fabric counterparts live in src/fabric.
// Remaining NeoForge-prefixed implementations are also excluded from the Fabric source set.
//
// `src/fabric` is the single raw loader root shared by all Fabric nodes (26.1.2-fabric through
// 26.4.0-fabric): java/resources are mounted here, and templates/access widener are read from the
// same root. Because it sits outside Stonecutter's shared source-set layout (src/main|test),
// Stonecutter does not preprocess it—version differences live in shared compat facades
// (McVersionCompat, etc.) or per-node overrides under versions/<node>/src, so files in this raw
// root must compile across 26.1.2, 26.2, 26.3, and 26.4.
//
// 注意票 01 的教训仍然成立：若把 raw root 文件放回 versions/<node>/src/main，
// stonecutter 的节点本地挂载会与本注入叠成双 copy root，processResources 冷构建确定性失败。
val fabricSourceRoot = rootProject.file("src/fabric")
sourceSets.main {
    java.srcDir(fabricSourceRoot.resolve("java"))
    resources.srcDir(fabricSourceRoot.resolve("resources"))
    java.exclude("**/NeoForge*.java")
}
// Shared Fabric JUnit tests live in src/fabric/test/java. Do not mount src/fabric/test/resources
// onto the JUnit classpath: it contains runtime smoke scripts copied by CI.
sourceSets.test {
    java.srcDir(fabricSourceRoot.resolve("test/java"))
    java.exclude("**/NeoForge*.java")
}

// dev run 目录：server 与 client 分开。共用一个目录时两个进程会互相覆盖 logs/latest.log
// 与 nekojs/*.log（Windows 上还会撞 Files.move 轮转）。
extensions.getByName("loom").withGroovyBuilder {
    "runs" {
        "named"("server") { "runDir"("run-server") }
    }
    // accessWidenerPath 是属性(setter),非方法——setProperty 走 Groovy 属性派发
    val localAccessWidener = layout.projectDirectory.file("src/main/resources/nekojs-fabric.accesswidener").asFile
    setProperty(
        "accessWidenerPath",
        if (localAccessWidener.isFile) localAccessWidener else fabricSourceRoot.resolve("resources/nekojs-fabric.accesswidener"),
    )
}

// fabric.mod.json 模板展开（Loom 不做变量替换，沿用 ProcessResources 约定）
// 属性必须在顶层读：任务配置 lambda 里裸调 property() 会解析到任务的动态属性查找
val generateModMetadata = tasks.register<ProcessResources>("generateModMetadata") {
    val replaceProperties = mapOf(
        "mod_id" to modId,
        "mod_name" to modName,
        "mod_version" to modVersion,
        "mod_description" to modDescription,
        "minecraft_version" to mcVersion,
        "loader_version" to loaderVersion,
        "fabric_api_version" to fabricApiVersion,
        "graal_version" to graalMinimumVersion,
        "java_version" to javaRelease.toString(),
    )
    inputs.properties(replaceProperties)
    expand(replaceProperties)
    from(fabricSourceRoot.resolve("templates"))
    into(layout.buildDirectory.dir("generated/sources/modMetadata"))
}
sourceSets.main { resources.srcDir(generateModMetadata) }

// Shared resources (src/main/resources, resources-modern/-legacy, templates) are attached by
// Stonecutter. AT / mods.toml / interface_injection are NeoForge-only, and nekojs.mixins.json mixes
// NeoForge-specific and loader-neutral entries (Fabric activates loader-neutral mixins explicitly
// via nekojs-fabric-shared.mixins.json), so exclude the NeoForge config files here.
val fabricForbiddenResourceEntries = setOf(
    "META-INF/accesstransformer.cfg",
    "META-INF/neoforge.mods.toml",
    "neoforge.mods.toml",
    "nekojs.mixins.json",
    "nekojs.interface_injection.json",
)
tasks.processResources {
    exclude(*fabricForbiddenResourceEntries.toTypedArray())
}

// 共享测试树的守卫面逐步放开后（适配器三件套等），JUnit Platform 必须显式启用——
// Gradle 9 默认测试框架不是 JUnit Platform，不配则 jupiter 测试静默发现不了
// （failOnNoDiscoveredTests = false 曾把这一点掩盖成"没有测试"）。
tasks.test {
    // 工单 33 gate 走独立 platformGateTest JVM（它建立进程级事件 schema，不能与普通用例同 JVM）
    useJUnitPlatform {
        excludeTags("platform-gate")
    }
    systemProperty("user.language", "en")
    systemProperty("user.country", "US")
    systemProperty("user.timezone", "UTC")
    systemProperty("file.encoding", "UTF-8")
    // Fabric now has a versioned runtime smoke gate and six JUnit tests; an empty suite must fail.
    failOnNoDiscoveredTests = true
    // Ticket 08: path injection for the test-only external addon fixture jar (loader-shaped discovery tests)
    val addonJar = project(":common").tasks.named("externalAddonJar")
    dependsOn(addonJar)
    inputs.files(addonJar)
    doFirst {
        val jarTask = addonJar.get() as org.gradle.jvm.tasks.Jar
        systemProperty("nekojs.test.externalAddonJar", jarTask.archiveFile.get().asFile.absolutePath)
    }
}

// ---- 工单 33：contract/spec + event/surface 覆盖 gate（Fabric processor 延期的非 processor 替代） ----
val platformGateTest = tasks.register<Test>("platformGateTest") {
    group = "verification"
    description = "Runs the ticket-33 non-processor coverage gates (contract/spec, event/surface)."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform {
        includeTags("platform-gate")
    }
    // Cache only this task's reports; source-root probes write other files in the same directory.
    outputs.files(
        layout.buildDirectory.file("nekojs-gates/spec-coverage-${project.name}.json"),
        layout.buildDirectory.file("nekojs-gates/event-surface-${project.name}.json"),
        layout.buildDirectory.file("nekojs-gates/declared-event-surface-${project.name}.json"),
    ).withPropertyName("platformGateReports")
    // 节点身份是 event/surface 基线的一级键（同 loader 的不同 MC 节点可有合法差异）
    systemProperty("nekojs.node", project.name)
    systemProperty("nekojs.mc", mcVersion)
    systemProperty("user.language", "en")
    systemProperty("user.country", "US")
    systemProperty("user.timezone", "UTC")
    systemProperty("file.encoding", "UTF-8")
    // golden 再生成开关（declared-event-surface golden）：与 :common:test 的透传惯例一致，
    // 默认恒传 "false"（Boolean.getBoolean 只认显式 true），普通运行永远只读。
    systemProperty("nekojs.golden.regenerate", System.getProperty("nekojs.golden.regenerate") ?: "false")
    // golden 写回的共享树根：节点项目目录随 active 节点漂移，golden 统一住共享树 resources。
    systemProperty("nekojs.test.sharedTree", rootProject.projectDir.absolutePath)
}

// 工单 33：非 processor 覆盖 gate 是节点 check 的一部分（Fabric processor 延期不得变成覆盖空白）。
tasks.named("check") { dependsOn(platformGateTest) }

// ---- fat-jar：内嵌引擎产物 + common 运行时（Graal 排除）——与 NeoForge 节点同构 ----
// Minecraft 26.x uses unobfuscated names, so jar produces the final artifact without remapping.

val embeddedCommonRuntime = files(
    Callable {
        project(":common").configurations.runtimeClasspath.get().resolvedConfiguration.resolvedArtifacts
            .filter { artifact ->
                artifact.moduleVersion.id.group != "com.ibm.icu" &&
                    !(artifact.moduleVersion.id.group == "maven.modrinth" && artifact.name == "bjcrgPcA")
            }
            .map { artifact -> artifact.file }
    }
)

tasks.jar {
    dependsOn(project(":common").tasks.named("jar"))
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    exclude("module-info.class")
    exclude("META-INF/versions/**/module-info.class")
    from(project(":common").sourceSets.main.get().output)
    // 必须 from(Closure) 执行期求值：配置期解析会撞 :common 的无锁解析
    from(object : Closure<Any>(null) {
        fun doCall(): List<Any> = embeddedCommonRuntime
            .toCollection(mutableListOf())
            .map { dep -> if (dep.isDirectory) dep else zipTree(dep) }
    })
    // fabric 侧自带的运行时库（night-config）——同样执行期求值
    from(object : Closure<Any>(null) {
        fun doCall(): List<Any> = bundled.resolve().map { dep -> zipTree(dep) }
    })
}

// ---- verifyFabricRuntimeArtifact：制品不得混入 NeoForge 配置或入口 -------------------
// processResources 的 exclude 只描述期望；此任务直接检查最终 fat jar，防止源集或装配逻辑
// 变化后静默把 NeoForge 资源带进 Fabric 发布物。
val fabricJar = tasks.named<Jar>("jar")
val verifyFabricRuntimeArtifact = tasks.register("verifyFabricRuntimeArtifact") {
    group = "verification"
    description = "Verifies that the Fabric runtime jar has its Fabric entrypoints and no NeoForge artifacts."
    dependsOn(fabricJar)
    inputs.file(fabricJar.flatMap { it.archiveFile })

    doLast {
        val archive = fabricJar.get().archiveFile.get().asFile
        val requiredEntries = setOf(
            "fabric.mod.json",
            "nekojs-fabric.accesswidener",
            "nekojs-fabric.mixins.json",
            "nekojs-fabric-shared.mixins.json",
            "com/tkisor/nekojs/fabric/NekoJSFabricMod.class",
            "com/tkisor/nekojs/fabric/NekoJSFabricClient.class",
            "com/tkisor/nekojs/NekoJS.class",
        )
        val forbiddenPrefixes = listOf(
            "com/tkisor/nekojs/neoforge/",
            "net/neoforged/",
            "META-INF/services/net.neoforged.",
        )
        val forbiddenClassNameTokens = listOf("neoforge", "neoforged")

        ZipFile(archive).use { jar ->
            val zipEntries = jar.entries()
            val entries = generateSequence {
                if (zipEntries.hasMoreElements()) zipEntries.nextElement().name else null
            }.toSet()
            val bundledIcu = entries.filter { entry ->
                entry.startsWith("com/ibm/icu/") || entry.contains("/com/ibm/icu/") ||
                    (entry.endsWith(".jar") && entry.substringAfterLast('/').startsWith("icu4j-"))
            }
            val missing = requiredEntries - entries
            val forbidden = entries.filter { entry ->
                entry in fabricForbiddenResourceEntries || forbiddenPrefixes.any(entry::startsWith)
            }
            val forbiddenClasses = entries.filter { entry ->
                entry.endsWith(".class") && forbiddenClassNameTokens.any { token ->
                    entry.contains(token, ignoreCase = true)
                }
            }
            val expectedFabricApiDependency = "\"fabric-api\": \">=$fabricApiVersion\""
            val metadata = if ("fabric.mod.json" in missing) "" else {
                jar.getInputStream(jar.getEntry("fabric.mod.json")).bufferedReader().use { it.readText() }
            }
            val invalidFabricApiDependency = expectedFabricApiDependency !in metadata
            val invalidGraalDependency = "\"graalmc\": \">=$graalMinimumVersion\"" !in metadata

            if (missing.isNotEmpty() || forbidden.isNotEmpty() || forbiddenClasses.isNotEmpty() ||
                bundledIcu.isNotEmpty() || invalidFabricApiDependency || invalidGraalDependency) {
                throw GradleException(
                    "Fabric runtime artifact ${archive.name} is invalid: " +
                        listOfNotNull(
                            missing.takeIf { it.isNotEmpty() }?.let { "missing ${it.sorted()}" },
                            bundledIcu.takeIf { it.isNotEmpty() }?.let { "contains bundled ICU ${it.sorted()}" },
                            forbidden.takeIf { it.isNotEmpty() }?.let { "contains NeoForge artifacts ${it.sorted()}" },
                            forbiddenClasses.takeIf { it.isNotEmpty() }?.let {
                                "contains NeoForge classes ${it.sorted()}"
                            },
                            invalidFabricApiDependency.takeIf { it }?.let {
                                "does not require fabric-api >=$fabricApiVersion"
                            },
                            invalidGraalDependency.takeIf { it }?.let {
                                "does not require graalmc >=$graalMinimumVersion"
                            },
                        ).joinToString("; ")
                )
            }
        }
    }
}

tasks.named("check") { dependsOn(verifyFabricRuntimeArtifact) }

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf(
        "-parameters",
        "-Xlint:all",
        "-Xlint:-processing",
        "-Anekojs.loader=fabric",
        "-Anekojs.mc=$mcVersion",
    ))
}
