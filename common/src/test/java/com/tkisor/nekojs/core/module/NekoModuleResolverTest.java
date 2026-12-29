package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.core.ScriptFilePolicy;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NekoModuleResolverTest {

    @TempDir
    Path gameDir;

    @Test
    void resolvesRelativeEmittedNamesFromTypedSourcesOnlyAfterAnExactMiss() throws Exception {
        var resolver = resolverFor(gameDir);
        Path scripts = Files.createDirectories(gameDir.resolve("nekojs/server_scripts"));
        Path source = Files.writeString(scripts.resolve("base.ts"), "");
        Path view = Files.writeString(scripts.resolve("base.tsx"), "");
        Files.writeString(scripts.resolve("types.d.ts"), "");
        String parent = "server_scripts/main.ts";
        assertEquals(source.toRealPath(), resolver.resolve(parent, "./base.js").path());
        assertEquals(source.toRealPath(), resolver.resolveForRequire("server_scripts/main.tsx", "./base.js").path());
        assertThrows(IOException.class, () -> resolver.resolve("server_scripts/main.js", "./base.js"));
        assertThrows(IOException.class, () -> resolver.resolve(parent, "./types.d.js"));
        assertThrows(IOException.class, () -> resolver.resolveEntry("server_scripts/base.js"));
        Files.delete(source);
        assertEquals(view.toRealPath(), resolver.resolve(parent, "./base.js").path());
        Path js = Files.writeString(scripts.resolve("base.js"), "");
        assertEquals(js.toRealPath(), resolver.resolve(parent, "./base.js").path());
    }

    @Test
    void resolvesDottedDirectoriesWithoutOverridingFilesOrChangingSourcePriority() throws Exception {
        var resolver = resolverFor(gameDir);
        var root = gameDir.resolve("nekojs");
        var scripts = Files.createDirectories(root.resolve("server_scripts"));
        String parent = "server_scripts/main.ts";
        for (String pkg : java.util.List.of("tool.kit", "@scope/tool.kit", "plain")) {
            Path module = Files.createDirectories(root.resolve("node_modules").resolve(pkg));
            Path index = Files.writeString(module.resolve("index.js"), "").toRealPath();
            assertEquals(index, resolver.resolve(parent, pkg).path());
            assertEquals(index, resolver.resolveForRequire(parent, pkg).path());
        }
        Path directory = Files.createDirectories(scripts.resolve("local.js"));
        Path index = Files.writeString(directory.resolve("index.cjs"), "").toRealPath();
        Files.writeString(scripts.resolve("local.ts"), "");
        assertEquals(index, resolver.resolve(parent, "./local.js").path());
        assertEquals(index, resolver.resolveEntry("server_scripts/local.js").path());

        Files.createDirectories(scripts.resolve("both"));
        Files.writeString(scripts.resolve("both/index.js"), "");
        Path file = Files.writeString(scripts.resolve("both.js"), "").toRealPath();
        assertEquals(file, resolver.resolve(parent, "./both").path());
    }

    @Test
    void selectsPublicScopedExportsByConditionAndMostSpecificSubpath() throws Exception {
        var resolver = resolverFor(gameDir);
        var pkg = Files.createDirectories(gameDir.resolve("nekojs/node_modules/@owner/tool.kit"));
        var dist = Files.createDirectories(pkg.resolve("dist"));
        Path esm = Files.writeString(dist.resolve("esm.mjs"), "").toRealPath();
        Path cjs = Files.writeString(dist.resolve("node.cjs"), "").toRealPath();
        Path index = Files.writeString(pkg.resolve("index.js"), "").toRealPath();
        Files.writeString(pkg.resolve("package.json"), """
                {
                    "main": "index.js",
                    "exports": {
                        ".": {
                            "types": "./missing.d.ts",
                            "node": {"import": "./dist/esm.mjs", "require": "./dist/node.cjs"},
                            "default": "./index.js"
                        },
                        "./*": "./*",
                        "./lib/*": "./dist/*",
                        "./lib/*.js": "./dist/*.mjs",
                        "./lib/blocked.js": null,
                        "./fallback": [{"browser": "./none.js"}, "./index.js"]
                    }
                }
                """);
        String parent = "server_scripts/main.ts";
        assertEquals(esm, resolver.resolve(parent, "@owner/tool.kit").path());
        assertEquals(cjs, resolver.resolveForRequire(parent, "@owner/tool.kit").path());
        assertEquals(esm, resolver.resolve(parent, "@owner/tool.kit/lib/esm.js").path());
        assertEquals(cjs, resolver.resolveForRequire(parent, "@owner/tool.kit/lib/node.cjs").path());
        assertEquals(index, resolver.resolve(parent, "@owner/tool.kit/fallback").path());
        var error = assertThrows(IOException.class, () -> resolver.resolve(parent, "@owner/tool.kit/lib/blocked.js"));
        assertTrue(error.getMessage().contains("ERR_PACKAGE_PATH_NOT_EXPORTED"));
    }

    @Test
    void packageManifestCannotExposePrivateFilesOrExitPackage() throws Exception {
        var resolver = resolverFor(gameDir);
        var pkg = Files.createDirectories(gameDir.resolve("nekojs/node_modules/sample"));
        var manifest = pkg.resolve("package.json");
        var sibling = Files.writeString(pkg.resolveSibling("sibling.js"), "");
        Files.writeString(pkg.resolve("private.js"), "");
        Files.writeString(pkg.resolve("index.js"), "");
        Files.writeString(manifest, """
                {"exports": {"import": "./index.js"}}
                """);
        String parent = "server_scripts/main.js";
        assertThrows(IOException.class, () -> resolver.resolveForRequire(parent, "sample"));
        for (String specifier : java.util.List.of("sample/private.js", "sample/../sibling.js",
                "sample/../sample/private.js", "sample/node_modules/dep", "sample/package.json")) {
            assertThrows(IOException.class, () -> resolver.resolve(parent, specifier));
            assertThrows(IOException.class, () -> resolver.resolveForRequire(parent, specifier));
        }
        for (String contents : java.util.List.of("""
                {"main":"../sibling.js"}
                """, """
                {"exports":"./../sibling.js"}
                """, """
                {"exports":"./missing.js"}
                """, """
                {"exports":{"import":"./index.js","./private":"./private.js"}}
                """, "[]", "{")) {
            Files.writeString(manifest, contents);
            var error = assertThrows(IOException.class, () -> resolver.resolve(parent, "sample"));
            assertTrue(error.getMessage().contains("NEKO-1039"), error::getMessage);
        }
        assertEquals(sibling.toRealPath(), resolver.resolve(parent, "sibling").path());
    }

    @Test
    void mainAndExportsObserveEditsWithoutReusingPreviousResolution() throws Exception {
        var resolver = resolverFor(gameDir);
        var pkg = Files.createDirectories(gameDir.resolve("nekojs/node_modules/data"));
        Path index = Files.writeString(pkg.resolve("index.cjs"), "").toRealPath();
        var manifest = pkg.resolve("package.json");
        String parent = "server_scripts/main.js";
        assertEquals(index, resolver.resolve(parent, "data").path());
        Path dist = Files.createDirectories(pkg.resolve("dist"));
        Path main = Files.writeString(dist.resolve("index.js"), "").toRealPath();
        Files.writeString(manifest, "{\"main\":\"dist\"}");
        assertEquals(main, resolver.resolveForRequire(parent, "data").path());
        Files.writeString(manifest, "{\"main\":\"dist\", \"exports\":\"./index.cjs\"}");
        assertEquals(index, resolver.resolve(parent, "data").path());
        Files.writeString(manifest, "{\"exports\":\"./dist/index.js\"}");
        assertEquals(main, resolver.resolve(parent, "data").path());
        Files.delete(manifest);
        assertEquals(index, resolver.resolve(parent, "data").path());
    }

    @Test
    void resolvesNearestProjectJsoncPathMapWithExactWildcardAndFallbackTargets() throws Exception {
        var resolver = resolverFor(gameDir);
        var scripts = Files.createDirectories(gameDir.resolve("nekojs/server_scripts"));
        Path source = Files.createDirectories(scripts.resolve("src/lib"));
        Path main = Files.writeString(source.resolve("index.ts"), "").toRealPath();
        Path helper = Files.writeString(source.resolve("helper.ts"), "").toRealPath();
        Files.writeString(source.resolve("index.d.ts"), "");
        Files.writeString(scripts.resolve("jsconfig.json"), """
                {"compilerOptions": {"paths": {"@lib/helper": ["./src/lib/helper.ts"]}}}
                """);
        String parent = "server_scripts/src/page.ts";
        assertEquals(helper, resolver.resolve(parent, "@lib/helper").path());
        var project = Files.writeString(scripts.resolve("tsconfig.json"), """
                {
                    // A declaration can precede executable fallbacks.
                    "compilerOptions": {
                        "baseUrl": "src",
                        "paths": {
                            "@*": ["./absent/*"],
                            "@lib/*": ["./lib/index.d.ts", "./missing/*", "./lib/*.js",],
                            "@lib/helper": ["./lib/index"],
                            "fs": ["./lib/index"],
                            "bad": ["../../../escape.js"],
                        }, /* keep editor comments */
                    },
                }
                """);
        assertEquals(main, resolver.resolve(parent, "@lib/helper").path());
        assertEquals(main, resolver.resolveForRequire(parent, "@lib/index").path());
        assertEquals(NekoModuleKind.REGISTERED, resolver.resolve(parent, "fs").kind());
        assertThrows(IOException.class, () -> resolver.resolve(parent, "bad"));
        assertEquals(NekoModuleKind.SPECIAL, resolver.resolve("node_modules/pkg/main.ts", "@lib/index").kind());
        Files.writeString(project, "{\"compilerOptions\":");
        Path sibling = Files.writeString(Files.createDirectories(gameDir.resolve("nekojs/node_modules"))
                .resolve("sibling.js"), "");
        assertEquals(sibling.toRealPath(), resolver.resolve(parent, "sibling").path());
    }

    @Test
    void exportSymlinksCannotEscapeToAnotherPackage() throws Exception {
        var resolver = resolverFor(gameDir);
        var pkg = Files.createDirectories(gameDir.resolve("nekojs/node_modules/sample"));
        var sibling = Files.writeString(pkg.resolveSibling("private.js"), "");
        Files.writeString(pkg.resolve("package.json"), "{\"exports\":\"./link.js\"}");
        createSymbolicLinkOrSkip(pkg.resolve("link.js"), sibling);
        assertThrows(IOException.class, () -> resolver.resolve("server_scripts/main.js", "sample"));
        Files.delete(pkg.resolve("package.json"));
        assertThrows(IOException.class, () -> resolver.resolve("server_scripts/main.js", "sample/link.js"));
    }

    @Test
    void resolvesBareUserNodeModuleAsScript() throws Exception {
        NekoModuleResolver resolver = resolverFor(gameDir);
        Path runtime = gameDir.resolve("nekojs/node_modules/nekojs/user-lib.js");
        Files.createDirectories(runtime.getParent());
        Files.writeString(runtime, "export const jsx = () => null;");

        NekoResolvedModule resolved = resolver.resolve("nekojs/server_scripts/main.js", "nekojs/user-lib");

        assertEquals(NekoModuleKind.SCRIPT, resolved.kind());
        assertEquals(runtime.toRealPath(), resolved.path());
    }

    @Test
    void workspaceBuiltinCannotBeShadowedByAUserPackage() throws Exception {
        NekoModuleResolver resolver = resolverFor(gameDir);
        Path shadow = gameDir.resolve("nekojs/node_modules/nekojs/jsx-workspace.js");
        Files.createDirectories(shadow.getParent());
        Files.writeString(shadow, "export const createWorkspace = () => null;");

        assertEquals(NekoModuleKind.REGISTERED,
                resolver.resolve("nekojs/client_scripts/main.tsx", "nekojs/jsx-workspace").kind());
        assertEquals(NekoModuleKind.REGISTERED,
                resolver.resolveForRequire("nekojs/client_scripts/main.tsx", "nekojs/jsx-workspace").kind());
    }

    @Test
    void rejectsBareModuleTraversalOutsideNodeModules() throws Exception {
        NekoModuleResolver resolver = resolverFor(gameDir);
        Path secret = gameDir.resolve("nekojs/server_scripts/secret.js");
        Files.createDirectories(secret.getParent());
        Files.writeString(secret, "export const secret = true;");

        IOException error = assertThrows(IOException.class,
                () -> resolver.resolve("nekojs/server_scripts/main.js", "package/../../server_scripts/secret"));

        assertTrue(error.getMessage().contains("node_modules"), error::getMessage);
    }

    @Test
    void resolvesScopedBareModuleSubpath() throws Exception {
        NekoModuleResolver resolver = resolverFor(gameDir);
        Path module = gameDir.resolve("nekojs/node_modules/@scope/pkg/subpath.js");
        Files.createDirectories(module.getParent());
        Files.writeString(module, "export const value = true;");

        NekoResolvedModule resolved = resolver.resolve("nekojs/server_scripts/main.js", "@scope/pkg/subpath");

        assertEquals(NekoModuleKind.SCRIPT, resolved.kind());
        assertEquals(module.toRealPath(), resolved.path());
    }

    @Test
    void distinguishesRegisteredApiJavaAndUnknownBareSpecifiers() throws Exception {
        NekoModuleResolver resolver = resolverFor(gameDir);

        assertEquals(NekoModuleKind.REGISTERED, resolver.resolve("nekojs/server_scripts/main.js", "fs").kind());
        assertEquals(NekoModuleKind.REGISTERED, resolver.resolve("nekojs/server_scripts/main.js", "node:fs").kind());
        assertEquals(NekoModuleKind.API, resolver.resolve("nekojs/server_scripts/main.js", "nekojs:event/stable").kind());
        assertEquals(NekoModuleKind.JAVA_MODULE, resolver.resolve("nekojs/server_scripts/main.js", "java:example/Widget").kind());
        assertEquals(NekoModuleKind.SPECIAL, resolver.resolve("nekojs/server_scripts/main.js", "unknown-package").kind());
    }

    @Test
    void propagatesUnsupportedBareNodeModuleCandidateErrors() throws Exception {
        NekoModuleResolver resolver = resolverFor(gameDir);
        Path unsupported = gameDir.resolve("nekojs/node_modules/nekojs/user-lib.txt");
        Files.createDirectories(unsupported.getParent());
        Files.writeString(unsupported, "not a script");

        IOException error = assertThrows(IOException.class,
                () -> resolver.resolve("nekojs/server_scripts/main.js", "nekojs/user-lib.txt"));

        assertTrue(error.getMessage().startsWith("Unsupported module file type:"), error::getMessage);
    }

    @Test
    void resolveForRequireRejectsUnknownBareSpecifier() throws Exception {
        NekoModuleResolver resolver = resolverFor(gameDir);

        // require.resolve semantics: an unmatched bare specifier throws MODULE_NOT_FOUND instead of falling
        // back to SPECIAL.
        IOException error = assertThrows(IOException.class,
                () -> resolver.resolveForRequire("nekojs/server_scripts/main.js", "unknown-package"));
        assertTrue(error.getMessage().contains("unknown-package"), error::getMessage);
    }

    @Test
    void resolveForRequireKeepsBuiltinJavaAndFileModules() throws Exception {
        NekoModuleResolver resolver = resolverFor(gameDir);
        Path module = gameDir.resolve("nekojs/node_modules/nekojs/user-lib.js");
        Files.createDirectories(module.getParent());
        Files.writeString(module, "export const jsx = () => null;");

        // builtin and java: are valid special specifiers, so require.resolve returns them normally.
        assertEquals("fs", resolver.resolveForRequire("nekojs/server_scripts/main.js", "fs").specifier());
        assertEquals("java:example/Widget",
                resolver.resolveForRequire("nekojs/server_scripts/main.js", "java:example/Widget").specifier());
        // A file module resolves normally, including a hit inside node_modules.
        assertEquals(NekoModuleKind.SCRIPT,
                resolver.resolveForRequire("nekojs/server_scripts/main.js", "nekojs/user-lib").kind());
    }

    @Test
    void preservesRelativeJsonAndScriptCandidateResolution() throws Exception {
        NekoModuleResolver resolver = resolverFor(gameDir);
        Path scripts = gameDir.resolve("nekojs/server_scripts");
        Files.createDirectories(scripts);
        Files.writeString(scripts.resolve("entry.js"), "module.exports = 1;\n");
        Files.writeString(scripts.resolve("data.json"), "{\"value\":1}\n");

        assertEquals(NekoModuleKind.SCRIPT,
                resolver.resolveEntry("./server_scripts/entry").kind());
        assertEquals(NekoModuleKind.JSON,
                resolver.resolve("./server_scripts/entry.js", "./data").kind());
    }

    @Test
    void rejectsSymlinkEscapeFromGameDirectory() throws Exception {
        NekoModuleResolver resolver = resolverFor(gameDir);
        Path outside = gameDir.getParent().resolve("nekojs-resolver-outside.js");
        Path link = gameDir.resolve("nekojs/server_scripts/link.js");
        Files.createDirectories(link.getParent());
        Files.writeString(outside, "module.exports = 1;\n");
        try {
            try {
                Files.createSymbolicLink(link, outside);
            } catch (UnsupportedOperationException | IOException unavailable) {
                return;
            }
            IOException error = assertThrows(IOException.class,
                    () -> resolver.resolve("./server_scripts/main.js", "./link.js"));
            assertTrue(error.getMessage().contains("Symlink escape"), error::getMessage);
        } finally {
            Files.deleteIfExists(link);
            Files.deleteIfExists(outside);
        }
    }

    @Test
    void entryPathFormsRetainCanonicalModuleIdentity() throws Exception {
        NekoModuleResolver resolver = resolverFor(gameDir);
        Path entry = gameDir.resolve("nekojs/server_scripts/entry.js");
        Files.createDirectories(entry.getParent());
        Files.writeString(entry, "export const value = 1;\n");

        NekoResolvedModule relative = resolver.resolveEntry("./server_scripts/entry.js");
        assertEquals(entry.toRealPath(), relative.path());
        assertEquals(relative, resolver.resolveEntry(entry.toString()));
        assertEquals(relative, resolver.resolveEntry(entry.toUri().toString()));
        assertEquals(relative, resolver.resolveEntry("server_scripts/entry"));
    }

    @Test
    void rejectsOutsideEntriesAndParentsEvenWhenTheChildIsInside(@TempDir Path outsideDirectory) throws Exception {
        NekoModuleResolver resolver = resolverFor(gameDir);
        Path outside = outsideDirectory.resolve("parent.js");
        Files.writeString(outside, "export const value = 1;\n");
        Path inside = gameDir.resolve("nekojs/server_scripts/inside.js");
        Files.createDirectories(inside.getParent());
        Files.writeString(inside, "export const value = 2;\n");
        String specifier = outsideDirectory.relativize(inside).toString().replace('\\', '/');

        assertThrows(IOException.class, () -> resolver.resolveEntry(outside.toString()));
        assertThrows(IOException.class, () -> resolver.resolveEntry(outside.toUri().toString()));
        assertThrows(IOException.class, () -> resolver.resolve(outside.toString(), specifier));
        assertThrows(IOException.class, () -> resolver.resolveForRequire(outside.toString(), specifier));
    }

    @Test
    void rejectsEntrySymlinksEscapingTheGameDirectory(@TempDir Path outsideDirectory) throws Exception {
        NekoModuleResolver resolver = resolverFor(gameDir);
        Path outside = outsideDirectory.resolve("outside.js");
        Files.writeString(outside, "export const value = 1;\n");
        Path link = gameDir.resolve("nekojs/server_scripts/link.js");
        Files.createDirectories(link.getParent());
        try {
            Files.createSymbolicLink(link, outside);
        } catch (UnsupportedOperationException | IOException unavailable) {
            Assumptions.assumeTrue(false, "Symbolic links unavailable: " + unavailable.getClass().getSimpleName());
            return;
        }

        IOException error = assertThrows(IOException.class,
                () -> resolver.resolveEntry("./server_scripts/link.js"));
        assertTrue(error.getMessage().contains("Symlink escape"), error::getMessage);
        assertThrows(IOException.class, () -> resolver.resolveEntry(link.toUri().toString()));
    }

    @Test
    void rechecksRetargetedEntrySymlinksOnTheSameResolver(@TempDir Path outsideDirectory) throws Exception {
        NekoModuleResolver resolver = resolverFor(gameDir);
        Path scripts = Files.createDirectories(gameDir.resolve("nekojs/server_scripts"));
        Path inside = Files.writeString(scripts.resolve("inside.js"), "module.exports = 1;\n");
        Path outside = Files.writeString(outsideDirectory.resolve("outside.js"), "module.exports = 2;\n");
        Path link = scripts.resolve("entry.js");
        createSymbolicLinkOrSkip(link, inside);
        assertEquals(inside.toRealPath(), resolver.resolveEntry("./server_scripts/entry.js").path());

        Files.delete(link);
        Files.createSymbolicLink(link, outside);

        assertThrows(IOException.class, () -> resolver.resolveEntry("./server_scripts/entry.js"));
        assertThrows(IOException.class, () -> resolver.resolveForRequire(inside.toString(), "./entry.js"));
    }

    @Test
    void rechecksBareModuleContainmentAfterSymlinkRetargeting() throws Exception {
        NekoModuleResolver resolver = resolverFor(gameDir);
        Path modules = Files.createDirectories(gameDir.resolve("nekojs/node_modules"));
        Path inside = Files.writeString(modules.resolve("inside.js"), "module.exports = 1;\n");
        Path scripts = Files.createDirectories(gameDir.resolve("nekojs/server_scripts"));
        Path outside = Files.writeString(scripts.resolve("outside.js"), "module.exports = 2;\n");
        Path link = modules.resolve("entry.js");
        createSymbolicLinkOrSkip(link, inside);
        assertEquals(inside.toRealPath(), resolver.resolveForRequire("./server_scripts/main.js", "entry").path());

        Files.delete(link);
        Files.createSymbolicLink(link, outside);

        IOException error = assertThrows(IOException.class,
                () -> resolver.resolveForRequire("./server_scripts/main.js", "entry"));
        assertTrue(error.getMessage().contains("node_modules"), error::getMessage);
    }

    @Test
    void observesGameRootRetargetingBetweenResolutions(@TempDir Path roots) throws Exception {
        Path first = Files.createDirectories(roots.resolve("first"));
        Path second = Files.createDirectories(roots.resolve("second"));
        Path firstEntry = Files.writeString(Files.createDirectories(first.resolve("nekojs/server_scripts"))
                .resolve("entry.js"), "module.exports = 1;\n");
        Path secondEntry = Files.writeString(Files.createDirectories(second.resolve("nekojs/server_scripts"))
                .resolve("entry.js"), "module.exports = 2;\n");
        Path alias = roots.resolve("game");
        createSymbolicLinkOrSkip(alias, first);
        NekoModuleResolver resolver = resolverFor(alias);
        assertEquals(firstEntry.toRealPath(), resolver.resolveEntry("./server_scripts/entry.js").path());

        Files.delete(alias);
        Files.createSymbolicLink(alias, second);

        assertEquals(secondEntry.toRealPath(), resolver.resolveEntry("./server_scripts/entry.js").path());
    }

    @Test
    void observesMissingModuleRootCreatedAfterAnEarlierResolution() throws Exception {
        NekoModuleResolver resolver = resolverFor(gameDir);
        assertThrows(IOException.class,
                () -> resolver.resolveForRequire("./server_scripts/main.js", "later"));
        Path module = Files.writeString(Files.createDirectories(gameDir.resolve("nekojs/node_modules"))
                .resolve("later.js"), "module.exports = 1;\n");

        assertEquals(module.toRealPath(), resolver.resolveForRequire("./server_scripts/main.js", "later").path());
    }

    @Test
    void rejectsAFileRemovedAfterAnEarlierResolution() throws Exception {
        NekoModuleResolver resolver = resolverFor(gameDir);
        Path scripts = Files.createDirectories(gameDir.resolve("nekojs/server_scripts"));
        Path entry = Files.writeString(scripts.resolve("entry.js"), "module.exports = 1;\n");
        assertEquals(entry.toRealPath(), resolver.resolveEntry("./server_scripts/entry.js").path());

        Files.delete(entry);

        assertThrows(IOException.class, () -> resolver.resolveEntry("./server_scripts/entry.js"));
    }

    private static void createSymbolicLinkOrSkip(Path link, Path target) throws IOException {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | IOException unavailable) {
            Assumptions.assumeTrue(false, "Symbolic links unavailable: " + unavailable.getClass().getSimpleName());
        }
    }

    private static NekoModuleResolver resolverFor(Path gameDir) throws Exception {
        ScriptCompilerRegistry compilers = ScriptCompilersPoint.createBundledRegistry();
        Path root = gameDir.resolve("nekojs");
        return new NekoModuleResolver(gameDir, root, root.resolve("node_modules"),
                new ScriptFilePolicy(compilers));
    }
}
