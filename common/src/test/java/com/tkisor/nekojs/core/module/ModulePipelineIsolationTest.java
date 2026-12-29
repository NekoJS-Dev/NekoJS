package com.tkisor.nekojs.core.module;

import com.google.gson.JsonParser;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.api.event.ScriptErrorReporter;
import com.tkisor.nekojs.core.NekoSandboxFactory;
import com.tkisor.nekojs.core.compiler.FrontendDescriptor;
import com.tkisor.nekojs.core.compiler.NekoScriptLanguage;
import com.tkisor.nekojs.core.compiler.NekoSourceMapBuilder;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.NekoJSFileSystem;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.core.node.NekoNodeModuleInstaller;
import com.tkisor.nekojs.script.ScriptEnvironmentFactory;
import com.tkisor.nekojs.script.ScriptManager;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.lang.reflect.Modifier;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.ScriptFilePolicy;
import com.tkisor.nekojs.core.compiler.NekoModuleMode;
import com.tkisor.nekojs.core.module.cjs.CjsModuleRecord;
import com.tkisor.nekojs.core.module.esm.NekoEsmLinker;
import com.tkisor.nekojs.core.module.esm.NekoEsmModuleAst;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Module preparation, resolution and caching must not depend on Minecraft or loaders.
/// The execution layer owns Graal context creation and host access policy.
class ModulePipelineIsolationTest {

    /** Preparation classes: no Context, no HostAccess, no platform import, including fields that hold
    an injected instance. */
    private static final List<String> PREPARATION_FILES = List.of(
            "api/compiler/IScriptCompiler.java",
            "api/compiler/CompileOptions.java",
            "api/compiler/ScriptCompileResult.java",
            "core/module/LanguagePipelineSelection.java",
            "core/module/ModuleTransformCache.java",
            "core/compiler/FrontendDescriptor.java",
            "core/compiler/ScriptCompilerRegistry.java",
            "core/compiler/NekoScriptLanguage.java",
            "core/compiler/NekoSourceMapBuilder.java",
            "core/module/NekoPreparedModule.java",
            "core/module/NekoModulePipeline.java",
            "core/module/NekoModulePipelineCache.java",
            "core/module/BindingSchemaStore.java",
            "core/module/NekoTrustApprovedSource.java",
            "core/module/NekoModuleError.java",
            "api/event/ScriptBindingSchema.java");

    /** Resolution/cache classes: same rule as preparation. The host and ESM lifecycle belong to the
    execution delegation side and are asserted separately. */
    private static final List<String> RESOLUTION_FILES = List.of(
            "core/module/NekoModuleResolver.java",
            "core/module/ModulePattern.java",
            "core/module/PackageManifest.java",
            "core/module/ProjectPaths.java",
            "core/module/NekoModuleDependencyGraph.java",
            "core/module/ModuleReloadCoordinator.java",
            "core/module/esm/NekoEsmLinker.java",
            "core/module/NekoNativeEsmSourceRewriter.java");

    /** Execution delegation: holds an injected Context but must not create a Context or decide
    HostAccess. */
    private static final List<String> DELEGATION_FILES = List.of(
            "core/module/NekoScriptModuleLoaderHost.java",
            "core/module/EsmModuleLifecycle.java");

    /** Runtime-owned cache and registry classes must not rediscover platform script roots. */
    private static final List<String> RUNTIME_OWNED_BOUNDARY_FILES = List.of(
            "core/module/NekoModulePipelineCache.java",
            "core/error/SourceMapRegistry.java",
            "core/module/NekoEsmVirtualModuleRegistry.java",
            "core/module/NekoCanonicalPath.java");

    @Test
    void preparationCreatesNoContextDecidesNoHostAccessAndReadsNoPlatform() throws IOException {
        List<String> violations = scan(PREPARATION_FILES, true);
        assertTrue(violations.isEmpty(), "Preparation 不得创建 Context/决定 HostAccess/读平台:\n"
                + String.join("\n", violations));
    }

    @Test
    void sourceMapBuilderUsesOnlyTheSuppliedPath() {
        Path file = Path.of(System.getProperty("java.io.tmpdir"), "nekojs-source-map", "absolute.js")
                .toAbsolutePath().normalize();

        String map = NekoSourceMapBuilder.identity(file, "const value = 1;\n", "const value = 1;\n");

        String source = JsonParser.parseString(map).getAsJsonObject()
                .getAsJsonArray("sources").get(0).getAsString();
        assertTrue(source.equals(file.toString().replace('\\', '/')),
                "source-map display name must be derived from the supplied path, not a platform root");
    }

    @Test
    void resolutionCacheCreatesNoContextDecidesNoHostAccessAndReadsNoPlatform() throws IOException {
        List<String> violations = scan(RESOLUTION_FILES, true);
        assertTrue(violations.isEmpty(), "Resolution/Cache 不得创建 Context/决定 HostAccess/读平台:\n"
                + String.join("\n", violations));
    }

    @Test
    void runtimeOwnedCachesUseOnlyInjectedRootForScriptTypeBoundaries() throws IOException {
        for (String file : RUNTIME_OWNED_BOUNDARY_FILES) {
            String source = stripCommentsAndStrings(read(file));
            assertTrue(!source.contains("ScriptTypeEnv"),
                    file + " must derive script type directories from the public ScriptType name");
            assertTrue(!source.contains("NekoJSPaths"),
                    file + " must use its injected root rather than global NekoJS paths");
            assertTrue(!source.contains("Platform"),
                    file + " must not read platform-owned game directory state");
        }
    }

    @Test
    void delegationHoldsInjectedContextButCreatesNoneAndDecidesNoHostAccess() throws IOException {
        List<String> violations = scan(DELEGATION_FILES, false);
        assertTrue(violations.isEmpty(), "执行委托面不得创建 Context/决定 HostAccess/读平台:\n"
                + String.join("\n", violations));
    }

    /// Pure compiler signatures must remain independent of the execution environment.
    @Test
    void pureSignaturesHoldNoContextOrHostAccess() throws Exception {
        Class<?> contextType = Class.forName("graal.graalvm.polyglot.Context");
        Class<?> hostAccessType = Class.forName("graal.graalvm.polyglot.HostAccess");
        List<Class<?>> pureClasses = List.of(
                IScriptCompiler.class, CompileOptions.class, ScriptCompileResult.class,
                LanguagePipelineSelection.class, ModuleTransformCache.class, FrontendDescriptor.class, ScriptCompilerRegistry.class,
                NekoScriptLanguage.class, NekoSourceMapBuilder.class, NekoPreparedModule.class,
                NekoModulePipeline.class, NekoModulePipelineCache.class, NekoTrustApprovedSource.class,
                NekoModuleError.class, NekoModuleResolver.class, NekoModuleDependencyGraph.class,
                ModulePattern.class, PackageManifest.class, ProjectPaths.class,
                ModuleReloadCoordinator.class, NekoEsmLinker.class, NekoNativeEsmSourceRewriter.class);
        List<String> violations = new ArrayList<>();
        for (Class<?> type : pureClasses) {
            String className = type.getName();
            for (Field field : type.getDeclaredFields()) {
                if (!field.isSynthetic() && hits(field.getType(), contextType, hostAccessType)) {
                    violations.add(className + " field " + field.getName() + ": " + field.getType());
                }
            }
            for (Constructor<?> ctor : type.getDeclaredConstructors()) {
                for (Class<?> parameter : ctor.getParameterTypes()) {
                    if (hits(parameter, contextType, hostAccessType)) {
                        violations.add(className + " ctor param: " + parameter);
                    }
                }
            }
            for (Method method : type.getDeclaredMethods()) {
                if (hits(method.getReturnType(), contextType, hostAccessType)) {
                    violations.add(className + "#" + method.getName() + " return: " + method.getReturnType());
                }
                for (Class<?> parameter : method.getParameterTypes()) {
                    if (hits(parameter, contextType, hostAccessType)) {
                        violations.add(className + "#" + method.getName() + " param: " + parameter);
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(), "纯层签名不得出现 Context/HostAccess:\n" + String.join("\n", violations));
    }

    private static boolean hits(Class<?> candidate, Class<?>... forbidden) {
        for (Class<?> ban : forbidden) {
            if (candidate == ban) {
                return true;
            }
        }
        return false;
    }

    @Test
    void executionEnvironmentStillOwnsContextAndHostAccess() throws IOException {
        // Positive assertion: the Script Execution Environment still creates the Context and decides
        // HostAccess.
        String sandboxFactory = read("core/NekoSandboxFactory.java");
        assertTrue(sandboxFactory.contains("Context.newBuilder(\"js\")"),
                "执行环境必须继续创建 Graal Context");
        String sharedHostAccess = read("core/NekoSharedHostAccess.java");
        assertTrue(sharedHostAccess.contains("HostAccess.newBuilder") || sharedHostAccess.contains("HostAccess.ALL"),
                "执行环境必须继续决定 HostAccess");
    }

    @Test
    void purePipelineTypesHaveNoImplicitPlatformConstructionPath() throws Exception {
        assertNoZeroArgumentConstructor(NekoModulePipelineCache.class);
        assertNoZeroArgumentConstructor(NekoModuleResolver.class);
        assertNoZeroArgumentConstructor(NekoScriptModuleLoaderHost.class);
        assertNoZeroArgumentConstructor(SourceMapRegistry.class);
        assertNoZeroArgumentConstructor(NekoEsmVirtualModuleRegistry.class);
        assertNoZeroArgumentConstructor(DefaultErrorTracker.class);
        assertNoConstructor(NekoScriptModuleLoaderHost.class, "graal.graalvm.polyglot.Context");
        assertNoConstructor(DefaultErrorTracker.class, "com.tkisor.nekojs.core.config.SandboxConfig");
        assertNoConstructorParameterType(NekoModuleResolver.class, "com.tkisor.nekojs.core.fs.NekoJSPaths");

        for (String file : List.of(
                "core/module/NekoModulePipelineCache.java",
                "core/module/NekoModuleResolver.java",
                "core/module/NekoScriptModuleLoaderHost.java",
                "core/error/SourceMapRegistry.java",
                "core/module/NekoEsmVirtualModuleRegistry.java",
                "core/error/DefaultErrorTracker.java")) {
            String source = stripCommentsAndStrings(read(file));
            assertTrue(!source.contains("NekoJSPaths.get()"),
                    file + " must not hide a Platform game-dir lookup in a default construction path");
            assertTrue(!source.contains("Platform.getGameDir"),
                    file + " must not read the loader-owned game directory");
            assertTrue(!source.contains("defaultPreparationCache"),
                    file + " must not retain a hidden default preparation cache");
        }

        for (Constructor<?> constructor : NekoScriptModuleLoaderHost.class.getDeclaredConstructors()) {
            for (Class<?> parameter : constructor.getParameterTypes()) {
                assertTrue(!parameter.getName().equals("com.tkisor.nekojs.core.fs.NekoJSPaths"),
                        "module loader host must receive pure resolution/cache dependencies, not platform paths");
            }
        }
    }

    @Test
    void runtimeObjectsHaveNoImplicitPreparationCacheConstructionPath() {
        for (var constructor : NekoSandboxFactory.class.getDeclaredConstructors()) {
            var dependencies = List.of(constructor.getParameterTypes());
            assertTrue(dependencies.contains(NekoModulePipelineCache.class),
                    "The sandbox must use the root-owned preparation cache");
            assertTrue(!dependencies.contains(ScriptCompilerRegistry.class),
                    "The sandbox must use the frontend selection owned by its preparation cache");
        }
        assertNoConstructorParameterCount(NekoRuntimeRoot.class, 5);
        assertNoConstructorParameterCount(ScriptManager.class, 8);
        assertNoConstructorParameterCount(ScriptManager.class, 9);
        assertNoConstructorParameterCount(NekoJSFileSystem.class, 1);
        assertNoConstructorParameterCount(NekoJSFileSystem.class, 2);
        assertNoConstructorParameterCount(NekoJSFileSystem.class, 3);

        for (Method method : NekoNodeModuleInstaller.class.getDeclaredMethods()) {
            if (method.getName().equals("install")) {
                var parameters = List.of(method.getParameterTypes());
                assertTrue(parameters.contains(NekoModulePipelineCache.class),
                        "NekoNodeModuleInstaller.install must receive the explicit cache: " + method);
                assertTrue(!parameters.contains(NekoModuleResolver.class),
                        "Module resolution must use the catalog and file policy of the supplied cache");
            }
        }
    }

    @Test
    void contextCreationRequiresAnExplicitModuleSession() throws Exception {
        assertThrows(NoSuchMethodException.class,
                () -> NekoSandboxFactory.class.getDeclaredMethod("build", ScriptType.class));
        assertThrows(NoSuchMethodException.class,
                () -> ScriptEnvironmentFactory.class.getDeclaredMethod("createContext", ScriptType.class));
        assertThrows(NoSuchMethodException.class,
                () -> ScriptEnvironmentFactory.class.getDeclaredMethod("create", ScriptType.class));
    }

    @Test
    void canonicalAndSourceMapCaseIdentityFollowsTheInjectedFileSystem() {
        Path root = Path.of(System.getProperty("java.io.tmpdir"), "nekojs-case-policy").toAbsolutePath();
        boolean caseInsensitive = root.getFileSystem().getPath("A").equals(root.getFileSystem().getPath("a"));
        String upper = NekoCanonicalPath.of(root.resolve("CaseProbe.ts"));
        String lower = NekoCanonicalPath.of(root.resolve("caseprobe.ts"));
        assertTrue(caseInsensitive == upper.equals(lower),
                "canonical identity must follow the Path filesystem case policy");

        SourceMapRegistry registry = new SourceMapRegistry(root);
        registry.register(root.resolve("CaseProbe.ts").toString(),
                "{\"version\":3,\"sources\":[\"CaseProbe.ts\"],\"sourcesContent\":[\"case-map\"],\"names\":[],\"mappings\":\"AAAA\"}");
        SourceMapRegistry.OriginalPosition position = registry.getMappedPosition(
                root.resolve("caseprobe.ts").toString(), 1, 1);
        assertTrue(caseInsensitive == "case-map".equals(position.sourceContent),
                "source-map lookup must use the same filesystem case policy");
    }

    @Test
    void hashCrossPackageSeamAndResolutionValueStayNarrow() throws Exception {
        Class<?> hash = Class.forName("com.tkisor.nekojs.core.module.NekoModuleHash");
        assertTrue(!Modifier.isPublic(hash.getModifiers()), "hash implementation must stay internal");
        for (var method : hash.getDeclaredMethods()) {
            assertTrue(!Modifier.isPublic(method.getModifiers()),
                    "hash implementation methods must not be public: " + method);
        }
        for (var constructor : NekoModuleResolver.class.getConstructors()) {
            for (var parameter : constructor.getParameterTypes()) {
                assertTrue(parameter != NekoModulePipelineCache.class,
                        "resolver must receive plain path/policy values, not a runtime owner");
            }
        }
        var resolverConstructor = NekoModuleResolver.class.getConstructor(
                Path.class, Path.class, Path.class, ScriptFilePolicy.class);
        assertTrue(resolverConstructor != null, "resolver must expose the plain Path constructor");
    }

    @Test
    void implementationParserAndApprovalSurfaceIsPackagePrivate() throws Exception {
        assertTrue(!Modifier.isPublic(NekoModuleIdentity.class.getModifiers()));
        assertTrue(!Modifier.isPublic(NekoPreparedModule.class.getDeclaredMethod(
                "stableCacheKey", String.class, String.class, NekoModuleMode.class,
                String.class, String.class).getModifiers()));
        assertTrue(!Modifier.isPublic(NekoPreparedModule.class.getDeclaredMethod(
                "commonJs", String.class, String.class, String.class, String.class,
                CjsModuleRecord.class).getModifiers()));
        assertTrue(!Modifier.isPublic(NekoPreparedModule.class.getDeclaredMethod(
                "esm", String.class, String.class, String.class, String.class,
                NekoEsmModuleAst.class).getModifiers()));
        assertTrue(!Modifier.isPublic(NekoModulePipeline.class.getDeclaredMethod("identify", Path.class).getModifiers()));
        assertTrue(!Modifier.isPublic(NekoModulePipeline.class.getDeclaredMethod(
                "prepare", Path.class, String.class).getModifiers()));
        assertTrue(!Modifier.isPublic(NekoModulePipeline.class.getDeclaredMethod(
                "prepare", Path.class, String.class, NekoTrustApprovedSource.class).getModifiers()));
        assertTrue(!Modifier.isPublic(NekoModulePipelineCache.class.getDeclaredMethod(
                "approvedSource", Path.class).getModifiers()));
        assertTrue(!Modifier.isPublic(NekoModulePipelineCache.RewriteSpan.class.getModifiers()));
        assertTrue(!Modifier.isPublic(NekoModulePipelineCache.class.getDeclaredMethod(
                "composeRewrittenSourceMap", NekoPreparedModule.class, String.class, List.class).getModifiers()));
    }

    @Test
    void scriptPathClassifierIsInternalAndDoesNotExposeTheImplementationSurface() throws Exception {
        Class<?> classifier = Class.forName("com.tkisor.nekojs.core.fs.ScriptPathClassifier");
        assertTrue(!Modifier.isPublic(classifier.getModifiers()),
                "path classification implementation must remain package-private");
        for (String methodName : List.of("fromSegment", "fromPath", "authoredPath")) {
            for (var method : classifier.getDeclaredMethods()) {
                if (method.getName().equals(methodName)) {
                    assertTrue(!Modifier.isPublic(method.getModifiers()),
                            "path classification method must remain internal: " + method);
                }
            }
        }
    }

    @Test
    void contextErrorReporterBridgeRemainsInternal() throws Exception {
        Class<?> reporter = Class.forName("com.tkisor.nekojs.api.event.ScriptErrorReporter");
        assertTrue(!Modifier.isPublic(reporter.getDeclaredMethod("recordCallbackError",
                        Class.forName("graal.graalvm.polyglot.Context"),
                        ScriptType.class, String.class, Throwable.class).getModifiers()));
        assertTrue(!Modifier.isPublic(reporter.getDeclaredMethod("recordEventError",
                        Class.forName("graal.graalvm.polyglot.Context"),
                        ScriptType.class,
                        Class.forName("graal.graalvm.polyglot.PolyglotException")).getModifiers()));
        for (var method : ScriptErrorReporter.Reporter.class.getDeclaredMethods()) {
            for (Class<?> parameter : method.getParameterTypes()) {
                assertTrue(parameter.getName() != "graal.graalvm.polyglot.Context",
                        "public Reporter must not expose Context: " + method);
            }
        }
    }

    @Test
    void schemaAndPathTransactionBridgesAreNotPublicImplementationSurface() throws Exception {
        Class<?> schemaType = Class.forName("com.tkisor.nekojs.api.event.ScriptBindingSchema");
        for (String methodName : List.of("owner", "installActive", "clear", "beginCandidate",
                "commitCandidate", "discardCandidate", "restore", "view", "activeView", "snapshot", "lookup",
                "close")) {
            for (var method : schemaType.getDeclaredMethods()) {
                if (method.getName().equals(methodName)) {
                    assertTrue(!Modifier.isPublic(method.getModifiers()),
                            "schema transaction method must not be public: " + method);
                }
            }
        }
        for (Class<?> nested : schemaType.getDeclaredClasses()) {
            assertTrue(!nested.getSimpleName().equals("Owner"),
                    "ScriptBindingSchema.Owner transaction bridge must be removed");
        }

        Class<?> store = Class.forName("com.tkisor.nekojs.core.module.BindingSchemaStore");
        assertTrue(!Modifier.isPublic(store.getModifiers()),
                "mutable binding schema store must remain package-private");
        assertTrue(!Modifier.isPublic(NekoModulePipelineCache.class.getDeclaredMethod(
                "installActiveBindingSchema", ScriptType.class, Map.class,
                Set.class).getModifiers()),
                "installActiveBindingSchema is a package-private owner seam");

        Class<?> layout = Class.forName("com.tkisor.nekojs.core.fs.ScriptPathLayout");
        assertTrue(!Modifier.isPublic(layout.getModifiers()), "path layout implementation must be internal");
    }

    private static void assertNoZeroArgumentConstructor(Class<?> type) {
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            assertTrue(constructor.getParameterCount() != 0,
                    type.getName() + " must require explicit path/registry dependencies");
        }
    }

    private static void assertNoConstructorParameterCount(Class<?> type, int parameterCount) {
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            assertTrue(constructor.getParameterCount() != parameterCount,
                    type.getName() + " must not retain an implicit constructor with "
                            + parameterCount + " parameters: " + constructor);
        }
    }

    private static void assertNoConstructorParameterType(Class<?> type, String parameterTypeName) {
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            for (Class<?> parameter : constructor.getParameterTypes()) {
                assertTrue(!parameter.getName().equals(parameterTypeName),
                        type.getName() + " must not receive platform-owned " + parameterTypeName);
            }
        }
    }

    private static void assertNoConstructor(Class<?> type, String parameterTypeName) {
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            for (Class<?> parameter : constructor.getParameterTypes()) {
                assertTrue(!parameter.getName().equals(parameterTypeName)
                                || constructor.getParameterCount() != 1,
                        type.getName() + " must not retain an implicit default construction path");
            }
        }
    }

    /// Scans imports and usages outside comments and literals. Match `Context` as a
    /// complete identifier so names such as `RewriteContext` remain valid.
    ///
    /// @param forbidContextHolding also reject `Context` imports, fields and signatures
    private static List<String> scan(List<String> files, boolean forbidContextHolding) throws IOException {
        List<String> violations = new ArrayList<>();
        for (String file : files) {
            String raw = read(file);
            if (raw.contains("System.getProperty(\"os.name\"")) {
                violations.add(file + ": common path policy must not read os.name");
            }
            String source = stripCommentsAndStrings(raw);
            for (String line : source.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                if (trimmed.startsWith("import ")) {
                    if (trimmed.contains("net.minecraft.")
                            || trimmed.contains("net.minecraftforge.")
                            || trimmed.contains("net.neoforged.")
                            || trimmed.contains("net.fabricmc.")
                            || trimmed.contains("com.mojang.")
                            || (forbidContextHolding && trimmed.contains("graalvm.polyglot.Context;"))
                            || trimmed.contains("graalvm.polyglot.HostAccess")) {
                        violations.add(file + ": forbidden import: " + trimmed);
                    }
                    continue;
                }
                if (line.contains("Context.newBuilder") || line.contains("Context.create")
                        || line.contains("HostAccess.")
                        || line.contains("net.minecraft.") || line.contains("net.minecraftforge.")
                        || line.contains("net.neoforged.") || line.contains("net.fabricmc.")
                        || (forbidContextHolding && hasContextWord(line))) {
                    violations.add(file + ": forbidden usage: " + trimmed);
                }
            }
        }
        return violations;
    }

    private static boolean hasContextWord(String line) {
        int index = 0;
        while ((index = line.indexOf("Context", index)) >= 0) {
            boolean leftOk = index == 0 || !Character.isJavaIdentifierPart(line.charAt(index - 1));
            int end = index + "Context".length();
            boolean rightOk = end >= line.length() || !Character.isJavaIdentifierPart(line.charAt(end));
            if (leftOk && rightOk) {
                return true;
            }
            index = end;
        }
        return false;
    }

    /// Preserves line boundaries while stripping comments and literals.
    private static String stripCommentsAndStrings(String source) {
        StringBuilder out = new StringBuilder(source.length());
        int i = 0;
        boolean lineComment = false;
        boolean blockComment = false;
        char stringQuote = 0;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (lineComment) {
                if (c == '\n') {
                    lineComment = false;
                    out.append(c);
                }
                i++;
                continue;
            }
            if (blockComment) {
                if (c == '\n') {
                    out.append(c);
                }
                if (c == '*' && i + 1 < source.length() && source.charAt(i + 1) == '/') {
                    blockComment = false;
                    i += 2;
                } else {
                    i++;
                }
                continue;
            }
            if (stringQuote != 0) {
                if (c == '\\' && i + 1 < source.length()) {
                    i += 2;
                    continue;
                }
                if (c == stringQuote) {
                    stringQuote = 0;
                }
                i++;
                continue;
            }
            if (c == '/' && i + 1 < source.length() && source.charAt(i + 1) == '/') {
                lineComment = true;
                i += 2;
                continue;
            }
            if (c == '/' && i + 1 < source.length() && source.charAt(i + 1) == '*') {
                blockComment = true;
                i += 2;
                continue;
            }
            if (c == '"' || c == '\'') {
                stringQuote = c;
                i++;
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static String read(String relative) throws IOException {
        Path base = Path.of("src/main/java/com/tkisor/nekojs");
        if (!Files.isDirectory(base)) {
            base = Path.of("common/src/main/java/com/tkisor/nekojs");
        }
        Path file = base.resolve(relative);
        assertTrue(Files.isRegularFile(file), "source file must exist: " + file.toAbsolutePath());
        return Files.readString(file);
    }
}
