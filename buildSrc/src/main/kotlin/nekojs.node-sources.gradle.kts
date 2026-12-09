plugins {
    id("java")
}

// Stonecutter omits overridden shared files from generated sources, but its active node
// reads the shared tree directly. Apply the same precedence to every source-set consumer.
sourceSets.configureEach {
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
