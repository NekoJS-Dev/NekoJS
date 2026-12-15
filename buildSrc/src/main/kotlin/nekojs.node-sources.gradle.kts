plugins {
    id("java")
}

// Loader pairs share raw Java for one Minecraft version. Node IDs use the full
// graph version; Fabric's dependency coordinate may omit the trailing ".0".
val versionJava = rootProject.file("src/mc/${project.name.removeSuffix("-fabric")}/java")
if (versionJava.isDirectory) {
    extensions.getByType<SourceSetContainer>().named("main") { java.srcDir(versionJava) }
}

// Stonecutter omits overridden shared files from generated sources, but its active node
// reads the shared tree directly. Apply the same precedence to every source-set consumer.
extensions.getByType<SourceSetContainer>().configureEach {
    for ((sources, kind) in listOf(java to "java", resources to "resources")) {
        val localRoot = layout.projectDirectory.dir("src/$name/$kind").asFile.toPath().toAbsolutePath().normalize()
        val fabricSharedRoot = if (name == "main") {
            rootProject.file("src/fabric/$kind")
        } else {
            rootProject.file("src/fabric/$name/$kind")
        }
        val sharedRoots = listOf(
            rootProject.file("src/$name/$kind"),
            fabricSharedRoot,
            layout.buildDirectory.dir("generated/stonecutter/$name/$kind").get().asFile,
        ).map { it.toPath().toAbsolutePath().normalize() }

        sources.exclude { candidate ->
            !candidate.isDirectory &&
                sharedRoots.any { candidate.file.toPath().toAbsolutePath().normalize().startsWith(it) } &&
                localRoot.resolve(candidate.relativePath.pathString).toFile().isFile
        }
    }
}

// WorldRenderPipelineTest compiles sources from both loaders, not just the current node.
tasks.named<Test>("test") {
    inputs.files(rootProject.fileTree(".") {
        include("src/main/java/com/tkisor/nekojs/client/render/WorldRenderContextJS.java")
        include("common/src/main/java/com/tkisor/nekojs/api/ui/UiColor.java")
        for (version in listOf("26.2.0", "26.3.0", "26.4.0")) {
            include("src/mc/$version/java/com/tkisor/nekojs/client/render/WorldRenderPlatform.java")
        }
    }).withPropertyName("worldRenderPipelineSources").withPathSensitivity(PathSensitivity.RELATIVE)
}
