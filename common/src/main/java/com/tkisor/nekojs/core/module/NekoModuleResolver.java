package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.core.ScriptFilePolicy;
import com.tkisor.nekojs.core.api.ApiModuleNamespace;
import com.tkisor.nekojs.core.plugin.ScriptModulesPoint;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/// Resolves script and data modules without caching file identities. Registered modules
/// take precedence over project aliases, which in turn precede bare package lookup.
public final class NekoModuleResolver {
    private final Path gameDir;
    private final Path root;
    private final Path nodeModules;
    private final Path projectRoot;
    private final ScriptFilePolicy filePolicy;
    private final ScriptModuleCatalog modules;
    private final MetadataReader metadata;

    @FunctionalInterface
    interface MetadataReader {
        /// Missing files return null so adding a new manifest can invalidate an earlier resolution.
        String read(Path path) throws IOException;
    }

    public NekoModuleResolver(Path gameDir, Path root, Path nodeModules, ScriptFilePolicy filePolicy) {
        this(gameDir, root, nodeModules, filePolicy, ScriptModulesPoint.bundled());
    }

    public NekoModuleResolver(Path gameDir, Path root, Path nodeModules, ScriptFilePolicy filePolicy,
                              ScriptModuleCatalog modules) {
        this(gameDir, root, nodeModules, filePolicy, modules, root, path -> Files.isRegularFile(path)
                ? Files.readString(path) : null);
    }

    private NekoModuleResolver(Path gameDir, Path root, Path nodeModules, ScriptFilePolicy filePolicy,
                               ScriptModuleCatalog modules, Path projectRoot, MetadataReader metadata) {
        this.modules = modules;
        this.gameDir = gameDir;
        this.root = root;
        this.nodeModules = nodeModules;
        this.projectRoot = projectRoot;
        this.filePolicy = filePolicy;
        this.metadata = metadata;
    }

    NekoModuleResolver forHost(NekoModulePipelineCache cache, MetadataReader reader) {
        return new NekoModuleResolver(gameDir, root, nodeModules, filePolicy,
                cache.moduleCatalog(), cache.projectRoot(root), reader);
    }

    public NekoResolvedModule resolveEntry(String entryPath) throws IOException {
        return resolveFileModule(parseLoaderPath(entryPath), resolutionRoots(null), null);
    }

    public NekoResolvedModule resolve(String parentPath, String specifier) throws IOException {
        return resolve(parentPath, specifier, "import");
    }

    /// Strict require semantics. Missing bare packages fail before calling the special resolver.
    public NekoResolvedModule resolveForRequire(String parentPath, String specifier) throws IOException {
        return resolve(parentPath, specifier, "require");
    }

    private NekoResolvedModule resolve(String parentPath, String specifier, String condition) throws IOException {
        if (specifier == null || specifier.isBlank()) {
            throw new IOException("Module specifier must not be blank");
        }
        NekoModuleKind specialKind = specialKind(specifier);
        if (specialKind != null) return NekoResolvedModule.special(specifier, specialKind);
        if (isFileSpecifier(specifier)) {
            Path parent = pathFromLoaderPath(parentPath);
            Path baseDirectory = Files.isDirectory(parent) ? parent : parent.getParent();
            if (baseDirectory == null) baseDirectory = root;
            boolean relative = specifier.startsWith("./") || specifier.startsWith("../");
            return resolveFileModule(baseDirectory.resolve(specifier).normalize(), resolutionRoots(null),
                    relative ? parent : null);
        }
        if (specifier.contains(":")) throw new IOException("MODULE_NOT_FOUND: " + specifier);
        if (!PackageManifest.safeSegments(specifier)) {
            throw new IOException("[NEKO-1039] Invalid node_modules path: " + specifier);
        }
        var inputs = new ArrayList<String>();
        try {
            var target = resolveAlias(parentPath, specifier, inputs);
            if (target == null) target = resolvePackage(specifier, condition, inputs);
            return target.withResolutionInputs(inputs);
        } catch (MissingModule missing) {
            if (condition.equals("import")) return NekoResolvedModule.special(specifier, NekoModuleKind.SPECIAL);
            throw new IOException("MODULE_NOT_FOUND: " + missing.getMessage(), missing);
        } catch (InvalidPathException badPath) {
            throw new IOException("[NEKO-1039] Invalid module path for " + specifier, badPath);
        }
    }

    private NekoResolvedModule resolveAlias(String parentPath, String specifier, List<String> inputs) throws IOException {
        if (parentPath == null || parentPath.isBlank()) return null;
        Path importer = pathFromLoaderPath(parentPath);
        ResolutionRoots roots = resolutionRoots(projectRoot);
        if (!importer.startsWith(roots.containment()) || importer.startsWith(canonicalSplicedForm(nodeModules))
                || ScriptFilePolicy.isDependencyPath(roots.containment().relativize(importer))) {
            return null;
        }
        Path directory = Files.isDirectory(importer) ? importer : importer.getParent();
        while (directory != null && directory.startsWith(roots.containment())) {
            for (String name : List.of("tsconfig.json", "jsconfig.json")) {
                Path project = verifyModulePath(directory.resolve(name), roots);
                String text = readMetadata(project, inputs);
                if (text == null) continue;
                for (Path candidate : ProjectPaths.candidates(project, text, specifier)) {
                    try {
                        return resolveFileModule(candidate, roots, importer);
                    } catch (MissingModule ignored) {
                        // A substitution can have fallback targets before ordinary package lookup.
                    }
                }
                return null;
            }
            directory = directory.getParent();
        }
        return null;
    }

    private NekoResolvedModule resolvePackage(String specifier, String condition, List<String> inputs) throws IOException {
        int slash = specifier.indexOf('/');
        if (specifier.startsWith("@") && slash >= 0) slash = specifier.indexOf('/', slash + 1);
        String name = slash < 0 ? specifier : specifier.substring(0, slash);
        String request = slash < 0 ? "." : "." + specifier.substring(slash);
        ResolutionRoots roots = resolutionRoots(nodeModules);
        Path directory = verifyModulePath(nodeModules.resolve(name), roots);
        Path requested = nodeModules.resolve(specifier);
        if (!Files.isDirectory(directory)) return resolveFileModule(requested, roots, null);

        var confined = new ResolutionRoots(roots.gameDir(), directory);
        Path manifest = verifyModulePath(directory.resolve("package.json"), confined);
        String text = readMetadata(manifest, inputs);
        var descriptor = text == null ? null : PackageManifest.parse(name, text);
        if (descriptor != null && descriptor.hasExports()) {
            String target = descriptor.exported(request, condition);
            Path path = verifyModulePath(directory.resolve(target), confined);
            if (!Files.isRegularFile(path)) {
                throw new IOException("[NEKO-1039] Missing exported file for " + specifier + ": " + target);
            }
            return moduleRecord(path, confined);
        }
        if (!request.equals(".")) return resolveFileModule(requested, confined, null);
        String main = descriptor == null ? null : descriptor.main();
        if (main != null) {
            try {
                return resolveFileModule(directory.resolve(main), confined, null);
            } catch (MissingModule ignored) {
                // Legacy main fields can fall back to the package's index file.
            }
        }
        return resolveFileModule(requested, roots, null);
    }

    private String readMetadata(Path path, List<String> inputs) throws IOException {
        inputs.add(loaderPath(path));
        return metadata.read(path);
    }

    private static final class MissingModule extends IOException {
        private static final long serialVersionUID = 1L;

        MissingModule(String message) {
            super(message);
        }
    }

    private NekoResolvedModule resolveFileModule(Path requested, ResolutionRoots roots, Path importer) throws IOException {
        Path verified = verifyModulePath(requested, roots);
        if (Files.isRegularFile(verified)) return moduleRecord(verified, roots);
        if (!hasExtension(verified)) {
            for (String extension : extensionsForCandidates()) {
                Path candidate = verifyModulePath(verified.resolveSibling(verified.getFileName() + extension), roots);
                if (Files.isRegularFile(candidate)) return moduleRecord(candidate, roots);
            }
        } else if (!Files.isDirectory(verified)) {
            for (Path alternative : filePolicy.sourceCandidates(importer, verified)) {
                Path candidate = verifyModulePath(alternative, roots);
                if (Files.isRegularFile(candidate) && filePolicy.isSupportedScriptFile(candidate)) {
                    return moduleRecord(candidate, roots);
                }
            }
            throw new MissingModule("Module file does not exist: " + loaderPath(verified));
        }

        if (Files.isDirectory(verified)) {
            for (String extension : extensionsForCandidates()) {
                Path candidate = verifyModulePath(verified.resolve("index" + extension), roots);
                if (Files.isRegularFile(candidate)) return moduleRecord(candidate, roots);
            }
        }
        throw new MissingModule("Cannot resolve module: " + loaderPath(verified));
    }

    private NekoResolvedModule moduleRecord(Path path, ResolutionRoots roots) throws IOException {
        // Resolve and check the final file again after candidate inspection; no file identity is cached.
        Path canonical = path.toRealPath();
        verifyResolvedPath(canonical, roots);
        if (!isLoadableModule(canonical)) {
            throw new IOException("Unsupported module file type: " + loaderPath(canonical));
        }
        NekoModuleKind kind = isJson(canonical) ? NekoModuleKind.JSON : NekoModuleKind.SCRIPT;
        return new NekoResolvedModule(canonical, loaderPath(canonical), loaderPath(canonical.getParent()), null, kind, List.of());
    }

    private List<String> extensionsForCandidates() {
        return filePolicy.candidateExtensionsWithJson();
    }

    private Path verifyModulePath(Path path) throws IOException {
        return verifyModulePath(path, resolutionRoots(null));
    }

    private Path verifyModulePath(Path path, ResolutionRoots roots) throws IOException {
        Path verified = verifyInsideGameDir(path, roots.gameDir());
        verifyResolvedPath(verified, roots);
        return verified;
    }

    private void verifyResolvedPath(Path canonical, ResolutionRoots roots) throws IOException {
        if (!canonical.startsWith(roots.gameDir())) {
            throw new IOException("Symlink escape detected: " + canonical);
        }
        if (roots.containment() != null && !canonical.startsWith(roots.containment())) {
            throw new IOException("[NEKO-1039] Module path escapes " + roots.containment().getFileName()
                    + ": " + loaderPath(canonical));
        }
    }

    /** Root forms belong to one resolution only; later calls must observe moved or retargeted roots. */
    private ResolutionRoots resolutionRoots(Path containmentRoot) {
        return new ResolutionRoots(canonicalSplicedForm(gameDir),
                containmentRoot == null ? null : canonicalSplicedForm(containmentRoot));
    }

    private record ResolutionRoots(Path gameDir, Path containment) {}

    /// createRequire accepts both import.meta.filename and import.meta.url.
    /// Record their children under the same ID as the statically linked parent.
    String dependencyParent(String path) throws IOException {
        if (path == null || path.isBlank()) return path;
        String normalized = path.replace('\\', '/');
        boolean externalForm = normalized.startsWith("file:") || normalized.startsWith("/")
                || normalized.startsWith("./") || normalized.length() > 2 && normalized.startsWith(":/", 1);
        return externalForm ? loaderPath(pathFromLoaderPath(normalized)) : normalized;
    }

    private Path pathFromLoaderPath(String path) throws IOException {
        return verifyModulePath(parseLoaderPath(path));
    }

    /** Entry resolution verifies before file access; parent paths must be verified before directory inspection. */
    private Path parseLoaderPath(String path) throws IOException {
        if (path == null || path.isBlank()) {
            throw new IOException("Module path must not be blank");
        }
        String normalized = path.replace('\\', '/');
        if (normalized.startsWith("file:")) {
            return Path.of(URI.create(normalized)).normalize();
        }
        if (normalized.startsWith("./")) {
            normalized = normalized.substring(2);
        }
        Path parsed = Path.of(normalized);
        Path resolved = parsed.isAbsolute() ? parsed : root.resolve(parsed);
        return resolved.normalize();
    }

    private NekoModuleKind specialKind(String specifier) throws IOException {
        if (isFileSpecifier(specifier)) {
            return null;
        }
        if (isJavaSpecifier(specifier)) {
            validateJavaSpecifier(specifier);
            return NekoModuleKind.JAVA_MODULE;
        }
        if (ApiModuleNamespace.isReserved(specifier)) return NekoModuleKind.API;
        if (modules.specifiers().contains(specifier)) return NekoModuleKind.REGISTERED;
        return null;
    }

    private boolean isJavaSpecifier(String specifier) {
        return specifier.startsWith("java:");
    }

    private void validateJavaSpecifier(String specifier) throws IOException {
        String body = specifier.substring("java:".length()).replace('\\', '/').trim();
        if (body.isBlank()) {
            throw new IOException("Java module specifier must not be blank");
        }
        if (body.startsWith("/") || body.endsWith("/") || body.contains("..") || body.contains(".")) {
            throw new IOException("Invalid Java module specifier: " + specifier);
        }
        if (!body.matches("[A-Za-z_$][A-Za-z0-9_$]*(/[A-Za-z_$][A-Za-z0-9_$]*)*")) {
            throw new IOException("Invalid Java module specifier: " + specifier);
        }
    }

    private boolean isFileSpecifier(String specifier) {
        return specifier.startsWith("./")
                || specifier.startsWith("../")
                || specifier.startsWith("/")
                || specifier.matches("^[A-Za-z]:[\\\\/].*");
    }

    private boolean hasExtension(Path path) {
        Path fileNamePath = path.getFileName();
        if (fileNamePath == null) return false;
        String fileName = fileNamePath.toString();
        return fileName.lastIndexOf('.') > 0;
    }

    private boolean isLoadableModule(Path path) {
        return isJson(path) || filePolicy.isSupportedScriptFile(path);
    }

    private boolean isJson(Path path) {
        Path fileNamePath = path.getFileName();
        return fileNamePath != null && fileNamePath.toString().toLowerCase(Locale.ROOT).endsWith(".json");
    }

    private String loaderPath(Path path) {
        if (path == null) {
            return "";
        }
        Path absolute = path.normalize().toAbsolutePath();
        try {
            return root.relativize(absolute).toString().replace('\\', '/');
        } catch (IllegalArgumentException ignored) {
            return absolute.toString().replace('\\', '/');
        }
    }

    private Path verifyInsideGameDir(Path path, Path rootForm) throws IOException {
        Path normalized = path.normalize().toAbsolutePath();
        if (Files.exists(normalized) || Files.isSymbolicLink(normalized)) {
            Path realPath = normalized.toRealPath();
            if (!realPath.startsWith(rootForm)) {
                throw new IOException("Symlink escape detected: " + realPath);
            }
            return realPath;
        }
        Path spliced = canonicalSplicedForm(normalized);
        if (!spliced.startsWith(rootForm)) {
            if (normalized.startsWith(gameDir.normalize().toAbsolutePath()) || normalized.startsWith(rootForm)) {
                throw new IOException("Symlink escape detected: " + spliced);
            }
            throw new IOException("Access outside allowed root is forbidden: " + normalized);
        }
        return spliced;
    }

    private static Path canonicalSplicedForm(Path path) {
        Path absolute = path.normalize().toAbsolutePath();
        Path anchor = absolute;
        while (anchor != null && !Files.exists(anchor)) {
            anchor = anchor.getParent();
        }
        if (anchor == null) {
            return absolute;
        }
        try {
            Path realAnchor = anchor.toRealPath();
            return anchor.getNameCount() == absolute.getNameCount()
                    ? realAnchor
                    : realAnchor.resolve(absolute.subpath(anchor.getNameCount(), absolute.getNameCount()));
        } catch (IOException ignored) {
            return absolute;
        }
    }
}
