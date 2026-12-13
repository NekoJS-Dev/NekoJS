// stonecutter 控制器脚本（保留文件名；build script 不得占用此名）。
// active = 直编分支共享 src 的节点；其余节点（含 fabric）走 stonecutterGenerate 预处理副本。
plugins {
    id("dev.kikugie.stonecutter")
    // fabric 节点的 loom-back-compat 从控制器脚本读取 Loom 插件版本（它按 MC 版本挑变体，
    // 自己不硬编码 Loom 版本）——apply false，只声明坐标
    id("net.fabricmc.fabric-loom") version "1.19.7" apply false
}

// 切版本用 `gradlew switchVersion -Pnode=<节点>`；勿手改本行、勿在本文件做含本行的全局替换
stonecutter active "26.1.2"
// stonecutter 默认只认 java/kt/cfg/json5/yaml/... 这些扩展名（jar 内 DefaultsKt）：
// 本项目还要处理 nekojs.mixins.json（json5 语义）与 neoforge.mods.toml（`#` 注释，同 cfg），
// 用 handlers.inherit 把已有处理器套到新扩展名上。
stonecutter handlers {
    inherit("json5", "json")
    inherit("cfg", "toml")
}

// 版本间的**纯改名**由 replacements 处理，共享 src 里只写 26.x 一种形态。规则分两组，
// 默认开关不同（标识符带 `!` = 默认启用）：
//
//   !mc_ids       —— 全局默认启用。入选门槛是「该 token 在某一侧完全不出现」：例如
//                    26.x 只用 GuiGraphicsExtractor、1.21.1 只用 GuiGraphics，两侧不交叉，
//                    所以全局替换不可能误伤。这组规则让文件不必为改名写守卫。
//   mc_legacy_api —— 默认关闭，只在验证过的单个文件里用 `//~ mc_legacy_api` 局部启用。
//                    收纳两类不安全规则：
//                    ① 调用形状不同——`sendSystemMessage` 与 `displayClientMessage` 的
//                       参数个数不一样，盲替换会编译失败；
//                    ② 同一侧两种写法并存——26.x 上大部分地方是 `.identifier()`，但
//                       TagKey / ResourceKey 上仍是 `.location()`，全局替换会改坏后者。
//
// 方向语义：条件为真时 source→target，为假时自动反向。regex 不能自动反向，正反两条都要写。
// 一律用 `\b` 词边界，否则会误伤 NekoHostIdentifier 之类的复合标识符。
//
// 可接受的副作用：字符串字面量与注释里的 `Identifier` 也会被改名。前者只影响日志/异常
// 文本里的类名措辞（改后恰好是该版本的真实类名），后者是文档措辞。
//
// 约束：`!mc_ids` 的 token 对必须写成**字面** replace 调用。改成 `rules.forEach { replace(...) }`
// 从列表循环生成，整组规则会静默失效——编译不报错、替换也不发生，因为 stonecutter 的
// replacements DSL 要求在配置期就地登记。
stonecutter parameters {
    // 加载器常量：守卫的加载器轴，如 `//? if neoforge { ... //?}`。
    // parameters 块按节点懒求值，值取自各节点 gradle.properties 的 deps.platform。
    // 注意 deps.platform（平台 token）与 deps.loader_version（loader 版本号）是两个键——
    // 曾经共用一个键，导致 fabric 节点上三个常量全部不命中，见下面 guardLint 规则 8。
    constants.match(node.project.property("deps.platform") as String, "neoforge", "fabric")
    replacements {
        regex(current.parsed >= "26", "!mc_ids") {
            // 方向：第一条 pair 必须是「1.21.1 形态 -> 26.x 形态」（条件为真=26.x 走正向、
            // 为假=1.21.1 走反向）。写反了两侧都不报错，规则只是静默失效。
            replace("""\bResourceLocation\b""" to "Identifier", """\bIdentifier\b""" to "ResourceLocation")
            replace("""\bGuiGraphics\b""" to "GuiGraphicsExtractor", """\bGuiGraphicsExtractor\b""" to "GuiGraphics")
            replace("""\bdrawCenteredString\b""" to "centeredText", """\bcenteredText\b""" to "drawCenteredString")
            replace("""\bClickType\b""" to "ContainerInput", """\bContainerInput\b""" to "ClickType")
        }

        regex(current.parsed >= "26", "mc_legacy_api") {
            replace("""\.location\(\)""" to ".identifier()", """\.identifier\(\)""" to ".location()")
            replace(
                """\.displayClientMessage\(""" to ".sendSystemMessage(",
                """\.sendSystemMessage\(""" to ".displayClientMessage(",
            )
            replace(
                """\.listRegistries\(\)""" to ".listRegistryKeys()",
                """\.listRegistryKeys\(\)""" to ".listRegistries()",
            )
        }
    }
}

// ---- Guard & boundary lint gate --------------------------------------------------
// Eleven rules covering guard hazards, module isolation, and platform/facade boundaries:
//   1. Paired guards (`//? if` count == closing `//?}` count) across `src/` and `versions/*/src/`.
//   2. No guard inside a Java text block (`"""`).
//   3. No guard branch opening directly onto a standalone `/*` or `/**` block/doc comment.
//   4. Guard density: <= 20 `//? if` per file unless marked with `// guard-exempt(20): <reason>`.
//   5. Consecutive guard run > 8 lines emits a soft warning.
//   6. Common module isolation (ADR-0007): zero MC/loader imports in `common/` (including `api.*`).
//      Prefix list stays aligned with `common/build.gradle` and `ModulePipelineIsolationTest`
//      (verified by `CommonIsolationPrefixAgreementTest`).
//   7. Shared wrapper layer (`src/main/java/com/tkisor/nekojs/wrapper/`, ADR-0004): zero unguarded
//      loader imports or inline loader FQNs (`net.neoforged.*`, `net.fabricmc.*`, `net.minecraftforge.*`).
//   8. No always-false loader constants: every loader constant referenced in a guard condition must
//      be true on at least one node (`deps.platform` in `versions/*/gradle.properties`).
//   9. Platform-scoped isolation: `versions/<node>/src/` (platform from `deps.platform`) and
//      `src/fabric/` (Fabric) must not contain cross-platform loader imports or FQNs; legacy
//      `net.minecraftforge.*` is forbidden everywhere. Raw `src/mc/` code must use neither loader nor guards.
//  10. Facade discipline: direct `FMLEnvironment` references (import or inline FQN) are forbidden
//      outside `com/tkisor/nekojs/platform/compat/`; use `McPlatformCompat.get().isClientDist()`.
//  11. API boundary isolation: production `api/**` main sources across `common/`, `src/`, `src/fabric/`,
//      and `versions/*/src/main/` must not reference `com.tkisor.nekojs.core.*`.
val guardLint = tasks.register("guardLint") {
    group = "verification"
    description = "Lints Stonecutter guards, loader/facade boundaries, and common module isolation."

    val sharedSources = fileTree("src") { include("**/*.java") }
    // Scan only per-node override sources under versions/<node>/src/, excluding versions/<node>/build/.
    val versionSources = fileTree("versions") { include("*/src/**/*.java") }
    val apiSources = fileTree("common/src/main/java/com/tkisor/nekojs/api") { include("**/*.java") }
    val sharedApiSources = fileTree("src/main/java/com/tkisor/nekojs/api") { include("**/*.java") }
    val fabricApiSources = fileTree("src/fabric/java/com/tkisor/nekojs/api") { include("**/*.java") }
    val versionApiSources = fileTree("versions") { include("*/src/main/java/com/tkisor/nekojs/api/**/*.java") }
    val commonSources = fileTree("common/src/main/java") { include("**/*.java") }
    val nodeProperties = fileTree("versions") { include("*/gradle.properties") }
    inputs.files(
        sharedSources,
        versionSources,
        apiSources,
        sharedApiSources,
        fabricApiSources,
        versionApiSources,
        commonSources,
        nodeProperties,
    )

    val densityLimit = 20
    val runLimit = 8
    val exemptMarker = Regex("""^\s*//\s*guard-exempt\((\d+)\):\s*(.+)""")
    val wrapperLoaderImportHardFail = true
    // Matches both import declarations and inline fully-qualified loader references (e.g. FQN calls).
    val loaderPackageRef = Regex("""\b(net\.neoforged|net\.fabricmc|net\.minecraftforge)\.(?:[A-Za-z_]|\*)""")
    val fmlEnvironmentRef = Regex("""\bFMLEnvironment\b""")
    val corePackageRef = Regex("""\bcom\.tkisor\.nekojs\.core\.""")
    // Keep this exact declaration shape: CommonIsolationPrefixAgreementTest parses the prefix group
    // from `val mcLoaderImport = Regex(...)` to enforce parity with checkCommonIsolation and
    // ModulePipelineIsolationTest.
    val mcLoaderImport = Regex("""^\s*import\s+(net\.minecraft|net\.neoforged|net\.fabricmc|net\.minecraftforge|com\.mojang)\b.*""")
    val sharedWrapperDir = "src/main/java/com/tkisor/nekojs/wrapper/"
    val compatPackageSegment = "/com/tkisor/nekojs/platform/compat/"
    val tripleQuote = "\"\"\""
    val disabledBranchCloser = Regex("""\*/\s*//\?""")

    // Extracts Java code tokens per line by stripping comments and string/char literals while
    // unwrapping Stonecutter disabled-branch wrappers (`/* ... *///?}`) so inactive branches are
    // still checked for loader/facade violations.
    fun extractLintCodeLines(lines: List<String>): List<String> {
        val result = ArrayList<String>(lines.size)
        var inBlockComment = false
        var inTextBlock = false
        var inDisabledBranch = false
        var afterGuardHeader = false

        for (raw in lines) {
            var work = raw
            val trimmed = raw.trim()
            if (!inDisabledBranch) {
                val isGuardHeader = trimmed.startsWith("//? if ") ||
                    trimmed.startsWith("//?} else") ||
                    trimmed.startsWith("//? else")
                if (isGuardHeader || trimmed == "//?}") {
                    afterGuardHeader = isGuardHeader
                    result += ""
                    continue
                }
                if (afterGuardHeader) {
                    afterGuardHeader = false
                    if (!inBlockComment && !inTextBlock &&
                        trimmed.startsWith("/*") && trimmed != "/*" && !trimmed.startsWith("/**")
                    ) {
                        val openIdx = work.indexOf("/*")
                        work = work.substring(0, openIdx) + "  " + work.substring(openIdx + 2)
                        inDisabledBranch = true
                    }
                }
            }
            if (inDisabledBranch) {
                val closerMatch = disabledBranchCloser.find(work)
                if (closerMatch != null) {
                    val suffix = work.substring(closerMatch.range.first + 2).trim()
                    work = work.substring(0, closerMatch.range.first)
                    inDisabledBranch = false
                    afterGuardHeader = suffix.startsWith("//?} else") ||
                        suffix.startsWith("//? else") ||
                        suffix.startsWith("//? if ")
                }
            }

            val buf = StringBuilder(work.length)
            var i = 0
            val n = work.length
            while (i < n) {
                when {
                    inBlockComment -> {
                        val end = work.indexOf("*/", i)
                        if (end < 0) i = n else {
                            inBlockComment = false
                            i = end + 2
                        }
                    }
                    inTextBlock -> {
                        val end = work.indexOf(tripleQuote, i)
                        if (end < 0) i = n else {
                            inTextBlock = false
                            i = end + 3
                        }
                    }
                    work.startsWith("//", i) -> i = n
                    !inDisabledBranch && work.startsWith("/*", i) -> {
                        inBlockComment = true
                        i += 2
                    }
                    work.startsWith(tripleQuote, i) -> {
                        inTextBlock = true
                        i += 3
                    }
                    work[i] == '"' || work[i] == '\'' -> {
                        val quote = work[i]
                        i++
                        while (i < n) {
                            if (work[i] == '\\') {
                                i += 2
                            } else if (work[i] == quote) {
                                i++
                                break
                            } else {
                                i++
                            }
                        }
                    }
                    else -> {
                        buf.append(work[i])
                        i++
                    }
                }
            }
            result += buf.toString()
        }
        return result
    }

    doLast {
        val problems = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val platformFacing = mutableListOf<String>()
        val exemptions = mutableListOf<String>()
        var guards = 0

        // Source of truth for per-node loader platforms (shared with Stonecutter constants.match).
        val platformLine = Regex("""^deps\.platform=(\S+)$""")
        val nodePlatformByName = nodeProperties.files.mapNotNull { f ->
            val node = f.parentFile.name
            val platform = f.readLines().firstNotNullOfOrNull {
                platformLine.matchEntire(it.trim())?.groupValues?.get(1)
            }
            platform?.let { node to it }
        }.toMap()
        val nodePlatforms = nodePlatformByName.values.toSet()
        val usedConstants = sortedSetOf<String>()
        val constantToken = Regex("""\b(neoforge|fabric|forge)\b""")

        fun rel(f: File) = f.relativeTo(project.projectDir).invariantSeparatorsPath

        val outerLoaderGuard = Regex("""^//\? if .*\b(neoforge|fabric)\b.*\{$""")
        val allSources = (sharedSources.files + versionSources.files).sortedBy { rel(it) }

        allSources.forEach { source ->
            val lines = source.readLines()
            val codeLines = extractLintCodeLines(lines)
            var opens = 0
            var closes = 0
            var guardDepth = 0
            var inTextBlock = false
            var run = 0
            var maxRun = 0
            var unguardedWrapperLoaderRefs = 0
            val path = rel(source)
            val inSharedWrapper = path.startsWith(sharedWrapperDir)
            val versionShared = path.startsWith("src/mc/")
            val inCompatLayer = path.contains(compatPackageSegment)
            val versionNode = if (path.startsWith("versions/")) {
                path.removePrefix("versions/").substringBefore("/")
            } else {
                null
            }
            val expectedPlatform = when {
                versionNode != null -> nodePlatformByName[versionNode]
                path.startsWith("src/fabric/") -> "fabric"
                else -> null
            }
            if (versionNode != null && expectedPlatform == null) {
                problems += "$path: version node '$versionNode' is missing deps.platform in versions/$versionNode/gradle.properties"
            }

            // Whole-file loader-guarded shared wrapper files are explicit platform-facing surfaces.
            val lastSignificant = lines.lastOrNull { it.isNotBlank() }?.trim()
            val platformFacingWrapper = inSharedWrapper &&
                lines.firstOrNull { it.trim().startsWith("//? if ") }
                    ?.let { outerLoaderGuard.matches(it.trim()) } == true &&
                (lastSignificant?.removePrefix("*/")?.trim() == "//?}")

            lines.forEachIndexed { index, raw ->
                val line = raw.trim()
                val code = codeLines[index]
                if (line.startsWith("//? if ")) {
                    opens++
                    guards++
                    guardDepth++
                    constantToken.findAll(line).forEach { usedConstants += it.value }
                    if (inTextBlock) {
                        problems += "$path:${index + 1}: guard inside a Java text block (Stonecutter reports Unmatched scope closer)"
                    }
                    val next = lines.getOrNull(index + 1)?.trim().orEmpty()
                    if (next.startsWith("/*") && !next.startsWith("/**/")) {
                        if (next == "/*" || next.startsWith("/**")) {
                            problems += "$path:${index + 2}: guard branch starts with a block/doc comment (ambiguous with disabled-branch wrapper)"
                        }
                    }
                }
                val normalized = line.removePrefix("*/").trim()
                val isGuardLine = normalized.startsWith("//? if ") || normalized == "//?}" ||
                    normalized.startsWith("//?} else") || normalized.startsWith("//? else")
                if (versionShared && (normalized.startsWith("//?") || normalized.startsWith("//~"))) {
                    problems += "$path:${index + 1}: src/mc is raw Java; Stonecutter directives are not processed"
                }
                run = if (isGuardLine) run + 1 else 0
                if (run > maxRun) maxRun = run
                if (normalized == "//?}") {
                    closes++
                    if (guardDepth > 0) guardDepth--
                }

                // Rule 7: unguarded loader imports or inline FQNs in shared wrapper tree.
                if (inSharedWrapper && guardDepth == 0 && loaderPackageRef.containsMatchIn(code)) {
                    unguardedWrapperLoaderRefs++
                }

                // Rule 9: reverse cross-platform leakage in platform-scoped trees, and legacy Forge anywhere.
                loaderPackageRef.findAll(code).forEach { match ->
                    val pkg = match.groupValues[1]
                    when {
                        pkg == "net.minecraftforge" ->
                            problems += "$path:${index + 1}: forbidden legacy Forge reference ($pkg): $line"
                        versionShared ->
                            problems += "$path:${index + 1}: version-shared source must be loader-neutral ($pkg): $line"
                        expectedPlatform == "neoforge" && pkg == "net.fabricmc" ->
                            problems += "$path:${index + 1}: cross-platform Fabric reference in NeoForge node '$versionNode': $line"
                        expectedPlatform == "fabric" && pkg == "net.neoforged" ->
                            problems += "$path:${index + 1}: cross-platform NeoForge reference in Fabric scope: $line"
                    }
                }

                // Rule 10: forbid direct FMLEnvironment access outside platform/compat/.
                if (!inCompatLayer && fmlEnvironmentRef.containsMatchIn(code)) {
                    problems += "$path:${index + 1}: direct FMLEnvironment reference bypasses McPlatformCompat (use McPlatformCompat.get().isClientDist()): $line"
                }

                val quotes = Regex(tripleQuote).findAll(raw).count()
                if (quotes % 2 == 1) inTextBlock = !inTextBlock
            }

            if (opens != closes) {
                problems += "$path: unpaired guards (if=$opens, close=$closes)"
            }
            if (opens > densityLimit) {
                val reason = lines.firstNotNullOfOrNull { exemptMarker.find(it)?.groupValues?.get(2)?.trim() }
                if (reason == null) {
                    problems += "$path: $opens guards exceed limit $densityLimit (refactor or add `// guard-exempt(20): <reason>`, ADR-0008)"
                } else {
                    exemptions += "$path: $opens guards — $reason"
                }
            }
            if (maxRun > runLimit) {
                warnings += "$path: consecutive guard run of $maxRun lines > $runLimit (consider extracting a compat facade, ADR-0008)"
            }
            if (inSharedWrapper && unguardedWrapperLoaderRefs > 0 && !platformFacingWrapper) {
                val msg = "$path: $unguardedWrapperLoaderRefs unguarded loader reference(s) in shared wrapper (ADR-0004)"
                if (wrapperLoaderImportHardFail) problems += msg else warnings += msg
            } else if (platformFacingWrapper && unguardedWrapperLoaderRefs > 0) {
                platformFacing += "$path: $unguardedWrapperLoaderRefs loader reference(s) (whole-file platform-facing, informational)"
            }
        }

        // Rule 8: always-false loader constants.
        usedConstants.forEach { c ->
            if (c !in nodePlatforms) {
                problems += "guard constant '$c' is never true on any node (platforms: $nodePlatforms) — always-false branch (rule 8)"
            }
        }

        // Rule 6: common module isolation (ADR-0007).
        apiSources.forEach { f ->
            f.readLines().forEach { line ->
                val t = line.trim()
                if (mcLoaderImport.matches(t)) {
                    problems += "${rel(f)}: violates L1 boundary (zero MC/loader imports in com.tkisor.nekojs.api.*, ADR-0007): $t"
                }
            }
        }
        commonSources.forEach { f ->
            f.readLines().forEach { line ->
                val t = line.trim()
                if (mcLoaderImport.matches(t)) {
                    problems += "${rel(f)}: violates L2 boundary (zero MC/loader imports in common, ADR-0007): $t"
                }
            }
        }

        // Rule 11: production api/** main sources must never reference com.tkisor.nekojs.core.*.
        val allApiMainSources = (apiSources.files + sharedApiSources.files + fabricApiSources.files + versionApiSources.files)
            .sortedBy { rel(it) }
        allApiMainSources.forEach { f ->
            val lines = f.readLines()
            val codeLines = extractLintCodeLines(lines)
            val path = rel(f)
            codeLines.forEachIndexed { index, code ->
                if (corePackageRef.containsMatchIn(code)) {
                    problems += "$path:${index + 1}: violates Rule 11 (production api/** must not reference com.tkisor.nekojs.core.*): ${lines[index].trim()}"
                }
            }
        }

        logger.lifecycle(
            "guardLint: $guards guards across ${allSources.size} files " +
                "(shared=${sharedSources.files.size}, versions=${versionSources.files.size}); " +
                "exemptions=${exemptions.size}; warnings=${warnings.size}"
        )
        exemptions.forEach { logger.lifecycle("  [exempt] $it") }
        warnings.forEach { logger.warn("guardLint: $it") }
        platformFacing.forEach { logger.lifecycle("guardLint: [platform-facing] $it") }
        if (problems.isNotEmpty()) {
            throw GradleException("guardLint found ${problems.size} problem(s):\n" + problems.joinToString("\n") { "  - $it" })
        }
    }
}

// ---- 门禁聚合：guard lint + 全部节点 check -----------------------------------------
// 共享树对各加载器保持中立，靠守卫和 code review 把关——没有目录级隔离机制。
tasks.register("sandboxCheck") {
    group = "verification"
    description = "Gate: guard lint + every node's check (compile/tests/artifact verify)."
    dependsOn(guardLint)
    // 只挂**节点**项目的 check：分支容器项目本身不套 java 插件、没有 check 任务
    dependsOn(
        subprojects
            .filter { it.plugins.hasPlugin("java") }
            .map { "${it.path}:check" }
    )
}

// Production JARs must exclude the test addon. The fixture JAR itself must contain
// the plugin classes and discovery metadata for both loaders.
val addonFixturePackagePrefix = "com/example/addon/"
val addonFixtureModId = "exampleaddon"
val addonFixtureMetadataEntries = setOf("fabric.mod.json", "META-INF/neoforge.mods.toml")

/**
 * Scans one jar image — and, nested entry by nested entry, jars embedded inside it — for
 * external addon fixture content: fixture class entries, entry names carrying the fixture
 * mod id (covers a fixture jar shaded under another name), and loader metadata files
 * containing the mod id. Returns one violation message per finding.
 */
fun scanAddonFixtureViolations(stream: java.io.InputStream, label: String, nestingDepth: Int): List<String> {
    val violations = mutableListOf<String>()
    java.util.zip.ZipInputStream(stream).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            when {
                entry.name.startsWith(addonFixturePackagePrefix) ->
                    violations += "$label: fixture class entry ${entry.name}"
                entry.name.contains(addonFixtureModId) ->
                    violations += "$label: fixture name marker in entry ${entry.name}"
                entry.name in addonFixtureMetadataEntries -> {
                    val text = zip.readAllBytes().toString(Charsets.UTF_8)
                    if (text.contains(addonFixtureModId)) {
                        violations += "$label: fixture metadata marker in ${entry.name}"
                    }
                }
                nestingDepth > 0 && entry.name.endsWith(".jar") ->
                    violations += scanAddonFixtureViolations(
                        java.io.ByteArrayInputStream(zip.readAllBytes()),
                        "$label!${entry.name}",
                        nestingDepth - 1)
            }
        }
    }
    return violations
}

val externalAddonIsolation = tasks.register("verifyExternalAddonIsolation") {
    group = "verification"
    description = "Asserts all production node jars contain no external addon fixture content (ticket 08)."

    val addonJarTask = project(":common").tasks.named("externalAddonJar")
    val nodeJarTasks = subprojects
        .filter {
            it.name != "common" && it.name != "common-api-processor"
                    && it.plugins.hasPlugin("java") && it.tasks.names.contains("jar")
        }
        .map { it.tasks.named("jar") }
    dependsOn(addonJarTask)
    dependsOn(nodeJarTasks)

    doLast {
        val addonJar = addonJarTask.get().outputs.files.singleFile
        // Positive arm: the fixture jar must carry both loader metadata files and plugin classes
        java.util.zip.ZipFile(addonJar).use { zip ->
            val entries = zip.entries().asSequence().toList()
            val names = entries.map { it.name }.toSet()
            for (required in addonFixtureMetadataEntries + addonFixturePackagePrefix) {
                val present = if (required.endsWith("/"))
                    names.any { it.startsWith(required) }
                else
                    required in names
                if (!present) {
                    throw GradleException("addon fixture jar is missing required discovery input: $required")
                }
            }
        }
        // Negative arm: no production jar may carry fixture classes, name markers, metadata
        // traces, or the fixture embedded as a nested jar
        val checked = mutableListOf<String>()
        nodeJarTasks.forEach { jarTask ->
            val archive = (jarTask.get() as org.gradle.jvm.tasks.Jar).archiveFile.get().asFile
            checked += archive.name
            val violations = archive.inputStream().use { stream ->
                scanAddonFixtureViolations(stream, archive.name, nestingDepth = 2)
            }
            if (violations.isNotEmpty()) {
                throw GradleException(
                    "production jar contains test-only addon fixture content (ticket 08 AC1):\n  - " +
                            violations.joinToString("\n  - "))
            }
        }
        if (nodeJarTasks.isEmpty() || checked.size != nodeJarTasks.size) {
            throw GradleException(
                "expected to verify all ${nodeJarTasks.size} production jars (ticket 08 AC1), found ${checked.size}: $checked")
        }
        logger.lifecycle("verifyExternalAddonIsolation: ${checked.size} production jars carry no fixture content; fixture jar metadata complete")
    }
}
tasks.named("sandboxCheck") { dependsOn(externalAddonIsolation) }

// Delegate switching to Stonecutter so shared sources and the active declaration move together.
tasks.register("switchVersion") {
    group = "nekojs"
    description = "Switches the Stonecutter active node and shared sources: switchVersion '-Pnode=<node>'."
    val target = providers.gradleProperty("node")
    dependsOn(provider {
        target.orNull?.let { listOf(project.tasks.named("stonecutterSwitchTo$it")) }.orEmpty()
    })
    doLast {
        val node = target.orNull ?: throw GradleException("Use switchVersion '-Pnode=<node>'.")
        println("switchVersion: active node is $node; reload the Gradle project in the IDE.")
    }
}
