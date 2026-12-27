// NeoForge nodes supply deps.* through versions/<node>/gradle.properties.
// Use LibrariesForLibs for the catalog imported by buildSrc. The Stonecutter extension
// is not on the buildSrc compile classpath, so stonecutterProcessed uses reflection.

import groovy.json.JsonSlurper
import groovy.lang.Closure
import org.gradle.accessors.dm.LibrariesForLibs
import org.slf4j.event.Level
import java.util.concurrent.Callable
import java.util.zip.ZipFile

plugins {
    id("java-library")
    id("nekojs.node-sources")
    id("net.neoforged.moddev")
}

// ---- per-node 参数 -----------------------------------------------------------

val libs = the<LibrariesForLibs>()

val mcVersion = property("deps.minecraft") as String
val neoVersion = property("deps.neo") as String
val jeiFileId = property("deps.jei") as String
val mezzConfigVersion = findProperty("deps.mezz_config") as String?
val mcRange = property("deps.mc_range") as String
val neoRange = property("deps.neo_range") as String
val javaRelease = (property("deps.java") as String).toInt()

val modern = !mcVersion.startsWith("1.")   // 26.x vs 1.21.1

val modId = property("mod_id") as String
val modVersion = property("mod_version") as String
val modName = property("mod_name") as String
val modLicense = property("mod_license") as String
val modAuthors = property("mod_authors") as String
val modDescription = property("mod_description") as String

version = modVersion

// 节点在 settings 里先于 common 注册，求值时 :common 还没配置完；跨项目读 sourceSets
// 之前必须显式声明求值依赖。
evaluationDependsOn(":common")

// MDG mods 块的 lambda receiver 不是 project，sourceSet 需在顶层捕获
val mainSources = sourceSets.main.get()
val commonSources = project(":common").sourceSets.main.get()

java.toolchain.languageVersion = JavaLanguageVersion.of(javaRelease)

base { archivesName = "nekojs-neoforge" }
tasks.withType<Jar>().configureEach { archiveVersion.set("$mcVersion-$modVersion") }

repositories {
    mavenCentral()
    if (mezzConfigVersion != null) {
        maven("https://maven.blamejared.com/") { content { includeGroup("net.mezzdev.config") } }
    }
    exclusiveContent {
        forRepository { maven { url = uri("https://cursemaven.com") } }
        filter { includeGroup("curse.maven") }
    }
    exclusiveContent {
        forRepository {
            maven {
                name = "Modrinth"
                url = uri("https://api.modrinth.com/maven")
            }
        }
        filter { includeGroup("maven.modrinth") }
    }
}

// ---- stonecutter 预处理桥 -------------------------------------------------------
// 反射调用 stonecutter 扩展的 process(File, String)：active 节点返回原文件，其余节点返回
// 预处理产物。MDG 按路径消费 AT 和 mods.toml 模板，必须喂处理后的副本。

private fun Project.stonecutterProcessed(input: File, path: String): Any =
    extensions.getByName("stonecutter")
        .let { sc -> sc.javaClass.methods.first { it.name == "process" && it.parameterCount == 2 }.invoke(sc, input, path) }

// ---- 源码集 --------------------------------------------------------------------

sourceSets.main {
    resources.srcDir(layout.projectDirectory.dir("src/generated/resources"))
    resources.srcDir(rootProject.file(if (modern) "src/main/resources-modern" else "src/main/resources-legacy"))
}

// NeoForge 26.3 moved notification to the three-argument overload and honors cancellation itself.
val needsNeighborNotifyMixin = !modern || mcVersion.startsWith("26.1.") || mcVersion.startsWith("26.2.")
if (!needsNeighborNotifyMixin) {
    sourceSets.main { java.exclude("**/NeoForgeNeighborNotifyMixin.java") }
    tasks.processResources {
        filesMatching("nekojs.mixins.json") {
            filter { line: String -> line.takeUnless { it.trim() == "\"NeoForgeNeighborNotifyMixin\"," } }
        }
    }
}

// ---- 测试源集（共享 src/test/java + 节点本地），26.x-only 测试为整文件守卫 -------------
//   （26.x-only 测试不能挂给 1.21.1——被测类不在其 main 源集里；loader 同理走守卫）

sourceSets.test.configure {
    compileClasspath += sourceSets.main.get().compileClasspath
    runtimeClasspath += sourceSets.main.get().runtimeClasspath
}

// ---- MDG ---------------------------------------------------------------------

neoForge {
    version = neoVersion

    // MDG 按路径消费 AT：喂 stonecutter 处理过的副本（active 节点即原文件）
    accessTransformers.from(
        stonecutterProcessed(
            rootProject.file("src/main/resources/META-INF/accesstransformer.cfg"),
            "processed/accesstransformer.cfg",
        )
    )

    if (modern) {
        // interface injection 只有 26.x 支持，且无版本内差异，直接用 26.x 资源层的原文件
        interfaceInjectionData {
            from(files(rootProject.file("src/main/resources-modern/nekojs.interface_injection.json")))
        }
    }

    mods {
        create(modId) {
            sourceSet(mainSources)
            sourceSet(commonSources)
        }
    }

    // 1.21.1 的 data run 用 data()，26.x 用 clientData()——26.x 起 datagen 按端分侧了
    runs {
        create("client") {
            client()
            jvmArguments.add("-Dfml.earlydisplay=false")
            systemProperty("neoforge.enabledGameTestNamespaces", modId)
        }
        create("server") {
            server()
            programArgument("--nogui")
            systemProperty("neoforge.enabledGameTestNamespaces", modId)
        }
        create("gameTestServer") {
            type = "gameTestServer"
            systemProperty("neoforge.enabledGameTestNamespaces", modId)
        }
        create("data") {
            if (modern) clientData() else data()
            programArguments.addAll(
                "--mod", modId, "--all",
                "--output", layout.projectDirectory.dir("src/generated/resources").asFile.absolutePath,
                "--existing", layout.projectDirectory.dir("src/main/resources").asFile.absolutePath,
            )
        }
        configureEach {
            systemProperty("forge.logging.markers", "REGISTRIES")
            logLevel = Level.DEBUG
        }
    }
}

// ---- 依赖 ---------------------------------------------------------------------
// 必须位于 neoForge{}（runs 声明）之后：additionalRuntimeClasspath configuration
// 由 RunModel 在 runs 声明时才创建（顺序反了会 UnknownConfigurationException）

dependencies {
    implementation(project(":common"))
    implementation("curse.maven:jei-238222:$jeiFileId")
    // CurseMaven does not publish the required mod dependencies of newer JEI files.
    mezzConfigVersion?.let { version ->
        runtimeOnly("net.mezzdev.config:mezz_config-${mcVersion.removeSuffix(".0")}-neoforge:$version")
    }

    compileOnly(libs.lombok)
    annotationProcessor(libs.lombok)
    annotationProcessor(project(":common-api-processor"))
    // 处理器在自己的 classloader 里加载 @PlatformAvailability，所以契约类型也要上处理器路径。
    // 契约类型现在住 :common，代价是处理器路径上多出 common 与 Graal（不影响编译/运行 classpath）。
    annotationProcessor(project(":common"))
    compileOnly(libs.jspecify)

    // MC 节点用 JUnit 5：NeoForge 测试环境不兼容 JUnit 6（引擎模块走 BOM 6.0.0）
    testImplementation(libs.junit.jupiter.legacy)
    testRuntimeOnly(libs.junit.platform.launcher)

    // Keep unshaded ICU for Minecraft development/test code, never for mod packaging.
    // GraalMC supplies its own relocated ICU in installed client and server environments.
    if (modern) {
        runtimeOnly(libs.icu4j)
    } else {
        runtimeOnly("com.ibm.icu:icu4j:73.2")
        "additionalRuntimeClasspath"("com.ibm.icu:icu4j:73.2")
    }
}

// stonecutter.process 的输出落在 build/generated/stonecutter/main/ 下，这个目录既是
// stonecutterGenerate 的输出、又是 MDG createMinecraftArtifacts 的输入（AT 按路径消费），
// 所以要显式声明依赖，否则是隐式依赖。
tasks.matching { it.name == "createMinecraftArtifacts" }.configureEach {
    dependsOn(tasks.named("stonecutterGenerate"))
}

// ---- neoforge.mods.toml 模板展开 ------------------------------------------------

val generateModMetadata = tasks.register<ProcessResources>("generateModMetadata") {
    val replaceProperties = mapOf(
        "minecraft_version" to mcVersion,
        "minecraft_version_range" to mcRange,
        "neo_version" to neoVersion,
        "neo_version_range" to neoRange,
        "loader_version_range" to "[4,)",
        "graal_version" to libs.versions.graalRuntime.get(),
        "mod_id" to modId,
        "mod_name" to modName,
        "mod_license" to modLicense,
        "mod_version" to modVersion,
        "mod_authors" to modAuthors,
        "mod_description" to modDescription,
    )
    inputs.properties(replaceProperties)
    expand(replaceProperties)
    // 模板同样走 stonecutter.process（26.x 多一段 dynamic mixins 声明）
    from(
        stonecutterProcessed(
            rootProject.file("src/main/templates/META-INF/neoforge.mods.toml"),
            "processed/neoforge.mods.toml",
        )
    ) { into("META-INF") }
    into(layout.buildDirectory.dir("generated/sources/modMetadata"))
}
sourceSets.main { resources.srcDir(generateModMetadata) }
neoForge.ideSyncTask(generateModMetadata)

// ---- fat-jar：内嵌引擎产物 + common 运行时（Graal 排除）--------------------------
// 与 fabric 节点的装配逻辑保持同构。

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
    // 必须用 from(Closure)（执行期求值）：KTS 的 map{} 会在配置期立即迭代，触发
    // :common:runtimeClasspath 的无锁解析，IDEA sync 和 gradlew tasks 会直接失败。
    from(object : Closure<Any>(null) {
        fun doCall(): List<Any> = embeddedCommonRuntime
            .toCollection(mutableListOf())
            .map { dep -> if (dep.isDirectory) dep else zipTree(dep) }
    })
}

val neoForgeJar = tasks.named<Jar>("jar")
val verifyNeoForgeRuntimeArtifact = tasks.register("verifyNeoForgeRuntimeArtifact") {
    group = "verification"
    description = "Verifies that the NeoForge mod jar does not bundle ICU."
    dependsOn(neoForgeJar)
    inputs.file(neoForgeJar.flatMap { it.archiveFile })

    doLast {
        val archive = neoForgeJar.get().archiveFile.get().asFile
        ZipFile(archive).use { jar ->
            val embeddedIcu = jar.entries().asSequence().map { it.name }.filter { entry ->
                entry.startsWith("com/ibm/icu/") || entry.contains("/com/ibm/icu/") ||
                    (entry.endsWith(".jar") && entry.substringAfterLast('/').startsWith("icu4j-"))
            }.toList()
            if (embeddedIcu.isNotEmpty()) {
                throw GradleException("NeoForge runtime artifact ${archive.name} must not bundle ICU: $embeddedIcu")
            }
            val metadataEntry = jar.getEntry("META-INF/jarjar/metadata.json")
            if (metadataEntry != null) {
                val metadata = jar.getInputStream(metadataEntry).use { JsonSlurper().parse(it) } as? Map<*, *>
                    ?: throw GradleException("NeoForge runtime artifact ${archive.name} has invalid Jar-in-Jar metadata.")
                val jars = metadata["jars"] as? List<*>
                    ?: throw GradleException("NeoForge runtime artifact ${archive.name} has no Jar-in-Jar dependency list.")
                if (jars.filterIsInstance<Map<*, *>>().any { dependency ->
                        val identifier = dependency["identifier"] as? Map<*, *>
                        identifier?.get("group") == "com.ibm.icu" && identifier["artifact"] == "icu4j"
                    }) {
                    throw GradleException("NeoForge runtime artifact ${archive.name} must not declare bundled ICU.")
                }
            }
        }
    }
}

// ---- 编译约定 -------------------------------------------------------------------

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf(
        "-parameters",
        "-Xlint:all",
        "-Xlint:-processing",
        "-Anekojs.loader=neoforge",
        "-Anekojs.mc=$mcVersion",
    ))
}

// 诊断辅助：打印本节点 main 的编译 classpath（用于 vanilla-only 隔离编译探针）
tasks.register("dumpCompileClasspath") {
    val cp = sourceSets.main.map { it.compileClasspath.asPath }
    doLast { println(cp.get()) }
}

// ---- 测试任务（locale / 时区固定，避免依赖机器环境）--------------------------------

tasks.test {
    // The native JSX npm consumer needs these files even when this test task is restored from cache.
    if (modern) {
        outputs.dir(layout.buildDirectory.dir("probe-ts-native-jsx"))
            .withPropertyName("nativeJsxProbeFixture")
    }
    useJUnitPlatform {
        excludeTags("platform-gate", "native-recipe-probe")
    }
    systemProperty("user.language", "en")
    systemProperty("user.country", "US")
    systemProperty("user.timezone", "UTC")
    systemProperty("file.encoding", "UTF-8")
    // Discovery tests load the external addon from its packaged jar.
    val addonJar = project(":common").tasks.named("externalAddonJar")
    dependsOn(addonJar)
    inputs.files(addonJar)
    doFirst {
        val jarTask = addonJar.get() as org.gradle.jvm.tasks.Jar
        systemProperty("nekojs.test.externalAddonJar", jarTask.archiveFile.get().asFile.absolutePath)
    }
}

// Run the platform gate in a separate JVM because it installs a process-wide event schema.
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

tasks.named("check") { dependsOn(platformGateTest) }

// Genuine registry bootstrap changes process-wide vanilla state, so keep it out of ordinary unit workers.
val nativeRecipeProbeTest = tasks.register<Test>("nativeRecipeProbeTest") {
    group = "verification"
    description = "Verifies native handler declarations, vanilla shaped metadata and real recipe JSON in an isolated JVM."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("native-recipe-probe") }
    inputs.file(rootProject.file("common/src/test/probe-ts/recipe-filter.ts"))
        .withPropertyName("recipeFilterConsumer").withPathSensitivity(PathSensitivity.RELATIVE)
    // Keep the generated strict consumer with the results of its isolated producer task.
    outputs.dir(layout.buildDirectory.dir("probe-ts-recipe-filter"))
        .withPropertyName("nativeRecipeProbeFixture")
    systemProperty("user.language", "en")
    systemProperty("user.country", "US")
    systemProperty("user.timezone", "UTC")
    systemProperty("file.encoding", "UTF-8")
}

tasks.named("check") { dependsOn(nativeRecipeProbeTest) }

tasks.register<Test>("nbtSmokeTest") {
    group = "verification"
    description = "Runs the native NeoForge portable binary NBT smoke tests."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform {
        includeTags("nbt-smoke")
    }
}

// ---- verifyDevModSourceSets：ModDev mod source-set 注册门禁 ----------------------
// 断言 mods{} 里注册了本平台与 :common 两个 source set，且各自的关键 class 已编译出来
// （开发运行需要它们可见）。契约类型（api.*）随 :common 一起进来，用 NekoId 抽查。

val verifyDevModSourceSets = tasks.register("verifyDevModSourceSets") {
    group = "verification"
    description = "Verifies NeoForge ModDev mod source-set registration for this node."
    dependsOn(tasks.named("classes"))
    dependsOn(project(":common").tasks.named("classes"))

    val requiredSets = mapOf(
        ":${project.name}" to mainSources,
        ":common" to commonSources,
    )
    val requiredClasses = listOf(
        Triple(":${project.name}", mainSources, "com/tkisor/nekojs/NekoJSMod.class"),
        Triple(":common", commonSources, "com/tkisor/nekojs/NekoJS.class"),
        Triple(":common", commonSources, "com/tkisor/nekojs/api/data/NekoId.class"),
    )
    val configuredSets = neoForge.mods.named(modId).map { it.modSourceSets.get() }

    doLast {
        val registered = configuredSets.get()
        requiredSets.forEach { (path, sourceSet) ->
            if (sourceSet !in registered) {
                throw GradleException(
                    "ModDev model for mod '$modId' in ${project.path} does not include $path source set '${sourceSet.name}'."
                )
            }
        }
        requiredClasses.forEach { (path, sourceSet, classPath) ->
            val present = sourceSet.output.classesDirs.files.any { dir -> File(dir, classPath).isFile }
            if (!present) {
                throw GradleException("$path source set '${sourceSet.name}' is missing compiled class '$classPath'.")
            }
        }
    }
}

tasks.named("check") {
    dependsOn(verifyDevModSourceSets, verifyNeoForgeRuntimeArtifact)
}
