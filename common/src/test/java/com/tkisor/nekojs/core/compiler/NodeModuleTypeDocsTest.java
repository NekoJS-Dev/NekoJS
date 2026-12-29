package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.catalog.ManualDeclarationCatalogEntry;
import com.tkisor.nekojs.api.catalog.TypeDocCatalogEntry;
import com.tkisor.nekojs.api.catalog.TypeDocsRegister;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.core.ScriptFilePolicy;
import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.module.NekoEsmVirtualModuleRegistry;
import com.tkisor.nekojs.core.module.NekoModulePipeline;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.core.module.NekoModuleResolver;
import com.tkisor.nekojs.core.module.NekoTrustContext;
import com.tkisor.nekojs.core.node.NekoNodeModuleInstaller;
import com.tkisor.nekojs.core.node.NekoNodeRuntime;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Value;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Tests for [NodeModuleTypeDocs]: canonical declaration registration, runtime export parity
/// against `globalThis.__nekoNodeBuiltins`, GraalJS `console` parity, and TypeScript erasure.
class NodeModuleTypeDocsTest {

    private static final Pattern DECLARE_MODULE_HEADER =
            Pattern.compile("^\\s*declare\\s+module\\s+['\"]([^'\"]+)['\"]\\s*\\{\\s*$");
    private static final Pattern EXPORT_VALUE =
            Pattern.compile("^export\\s+(?:const|let|var|function|class)\\s+([A-Za-z_$][A-Za-z0-9_$]*)\\b");
    private static final Pattern EXPORT_STAR_FROM =
            Pattern.compile("^export\\s+\\*\\s+from\\s+['\"]([^'\"]+)['\"]\\s*;?$");
    private static final Pattern EXPORT_DEFAULT_FROM =
            Pattern.compile("^export\\s+\\{\\s*default\\s*}\\s+from\\s+['\"]([^'\"]+)['\"]\\s*;?$");

    @BeforeAll
    static void initPlatform() {
        TestPlatformInit.ensureInitialized();
    }

    @Test
    void declaredConsoleMethodsExistOnTheRealGraalContext() {
        try (Context context = Context.newBuilder("js")
                .allowHostClassLookup(name -> false).allowCreateProcess(false).allowCreateThread(false).build()) {
            assertTrue(context.eval("js", "['log','info','debug','dir','error','warn','assert','clear',"
                    + "'count','countReset','group','groupCollapsed','groupEnd','time','timeEnd','timeLog']"
                    + ".every(name => typeof console[name] === 'function')").asBoolean());
        }
    }

    @Test
    void erasedAssertExportsItsActualCallableAndBooleanHelper() throws Exception {
        String source = readResource("nekojs/node/modules/assert.ts");
        String erased = EcmaDialect.TYPESCRIPT.compile(Path.of("assert.ts"), source, CompileOptions.DEFAULT).code();
        try (Context context = Context.newBuilder("js")
                .allowHostClassLookup(name -> false).allowCreateProcess(false).allowCreateThread(false).build()) {
            context.eval("js", "globalThis.modules = {}; globalThis.__nekoNodeDefine = "
                    + "(ids, value) => ids.forEach(id => modules[id] = value);");
            context.eval("js", erased);
            assertTrue(context.eval("js", "['assert','node:assert','assert/strict','node:assert/strict']"
                    + ".every(id => typeof modules[id] === 'function' && modules[id].default === modules[id])").asBoolean());
            assertTrue(context.eval("js", "modules['node:assert'].deepEqual({x:1}, {x:1})").asBoolean());
            assertFalse(context.eval("js", "modules['node:assert'].deepEqual({x:1}, {x:2})").asBoolean());
            assertTrue(context.eval("js", "modules['node:assert'](true); modules['node:assert'].default(true); "
                    + "[[], [1], [1,2], [1,2,'message'], [1,2,'message','operator']].every(args => { "
                    + "try { modules['node:assert'].fail(...args); return false; } "
                    + "catch (error) { return error instanceof modules['node:assert'].AssertionError; } });").asBoolean());
        }
    }

    @Test
    void inlineTypeScriptIifeModuleIsErasedToRunnableJs() {
        String src = """
                ;(function () {
                  interface SampleInfo { id: number; name: string }
                  type Status = 'ok' | 'error';

                  function getInfo(id: number): SampleInfo {
                    return { id, name: 'item-' + id }
                  }

                  function status(): Status {
                    return 'ok'
                  }

                  const version: string = '1.0.0'
                  const sample = { getInfo, status, version }
                  globalThis.__nekoNodeDefine(['sample', 'node:sample'], sample)
                })()
                """;
        String js = EcmaDialect.TYPESCRIPT.compile(Path.of("sample.ts"), src, CompileOptions.DEFAULT).code();
        assertFalse(js.contains("interface SampleInfo"), "interface must be erased:\n" + js);
        assertFalse(js.contains("type Status"), "type alias must be erased:\n" + js);
        assertFalse(js.contains(": number"), "parameter type annotation must be erased:\n" + js);
        assertFalse(js.contains(": string"), "variable type annotation must be erased:\n" + js);
        assertTrue(js.contains("__nekoNodeDefine(['sample', 'node:sample']"), "runtime define must remain:\n" + js);
    }

    @Test
    void registerBuiltinRegistersAllCanonicalDeclarationsWithExpectedIds() {
        List<ManualDeclarationCatalogEntry> entries = collectBuiltinEntries();
        String all = entries.stream()
                .map(ManualDeclarationCatalogEntry::declaration)
                .reduce("", String::concat);

        assertFalse(all.contains("export declare class"), all);
        assertFalse(all.contains("node:example"), "demo example module must not be registered");
        assertTrue(all.contains("interface Console {"), all);
        assertTrue(all.contains("declare var console: Console;"), all);
        assertEquals(1, entries.stream().filter(entry -> entry.id().equals("nekojs.node-auto.console-global")).count());
        assertEquals(1, entries.stream().filter(entry -> entry.id().equals("nekojs.node-auto.cjs-globals")).count());
        assertTrue(entries.stream().anyMatch(entry ->
                entry.id().equals("nekojs.node-auto.nekojs.jsx-runtime")
                        && entry.declaration().contains("export namespace JSX {")
                        && entry.declaration().contains("export const UI: NekoUiApi;")));
        assertTrue(entries.stream().anyMatch(entry ->
                entry.id().equals("nekojs.node-auto.nekojs.jsx-workspace")
                        && entry.declaration().contains("export const createWorkspace:")));
        assertTrue(all.contains("declare module 'node:path' {"), all);
        assertTrue(all.contains("export function join(...parts: string[]): string;"), all);
        assertTrue(all.contains("declare module 'node:process' {"), all);
        assertTrue(all.contains("export function nextTick("), all);
        assertTrue(all.contains("declare module 'node:fs' {"), all);
        assertTrue(all.contains("export const promises: NekoFsPromises;"), all);
        assertTrue(all.contains("isProxy(_value: unknown): _value is object"), all);
    }

    @Test
    void builtinModuleDeclarationsMatchInstalledRuntimeExportsOneToOne() {
        Map<String, RuntimeExports> runtimeModules = inspectInstalledBuiltinModules();
        Map<String, DeclaredModule> declaredModules = parseDeclaredModules(collectBuiltinEntries());

        assertEquals(
                new TreeSet<>(runtimeModules.keySet()),
                new TreeSet<>(declaredModules.keySet()),
                "Declared built-in module IDs must match globalThis.__nekoNodeBuiltins 1-to-1");

        for (Map.Entry<String, RuntimeExports> entry : runtimeModules.entrySet()) {
            String moduleId = entry.getKey();
            RuntimeExports actual = entry.getValue();
            ResolvedDeclaredModule declared = resolveDeclaredModule(moduleId, declaredModules, new LinkedHashSet<>());

            assertEquals(
                    actual.namedExports(),
                    declared.namedExports(),
                    "Named exports for module '" + moduleId + "' must match runtime own enumerable properties");
            if (actual.hasDefaultProperty()) {
                assertTrue(declared.hasDefaultExport(),
                        "Module '" + moduleId + "' has an own 'default' property at runtime and must declare export default");
            }
        }
    }

    private static List<ManualDeclarationCatalogEntry> collectBuiltinEntries() {
        List<ManualDeclarationCatalogEntry> entries = new ArrayList<>();
        NodeModuleTypeDocs.registerBuiltin(new TypeDocsRegister() {
            @Override
            public void register(TypeDocCatalogEntry entry) {}

            @Override
            public void registerManualDeclaration(ManualDeclarationCatalogEntry entry) {
                entries.add(entry);
            }
        });
        return entries;
    }

    private static Map<String, RuntimeExports> inspectInstalledBuiltinModules() {
        NekoJSPaths paths = NekoJSPaths.get();
        SandboxConfig config = SandboxConfig.defaultConfig();
        ScriptCompilerRegistry compilers = ScriptCompilersPoint.createBundledRegistry();
        NekoModulePipelineCache cache = new NekoModulePipelineCache(
                new NekoModulePipeline(compilers, config),
                new SourceMapRegistry(paths.root()),
                new NekoEsmVirtualModuleRegistry(paths.root()),
                NekoTrustContext.local());
        try (Context context = Context.newBuilder("js").allowAllAccess(true).build();
             NekoNodeRuntime runtime = NekoNodeModuleInstaller.install(
                     context,
                     ScriptType.TEST,
                     new NekoModuleResolver(paths.gameDir(), paths.root(), paths.nodeModules(),
                             new ScriptFilePolicy(compilers)),
                     paths,
                     new DefaultErrorTracker(paths, config),
                     config,
                     cache)) {
            Value table = context.eval("js", """
                    (() => {
                      const builtins = globalThis.__nekoNodeBuiltins;
                      return Object.keys(builtins).map(id => {
                        const mod = builtins[id];
                        const keys = Object.keys(mod);
                        return {
                          id,
                          keys,
                          hasDefault: Object.prototype.hasOwnProperty.call(mod, 'default')
                        };
                      });
                    })()
                    """);
            Map<String, RuntimeExports> result = new LinkedHashMap<>();
            for (long i = 0; i < table.getArraySize(); i++) {
                Value item = table.getArrayElement(i);
                String id = item.getMember("id").asString();
                boolean hasDefault = item.getMember("hasDefault").asBoolean();
                Value keys = item.getMember("keys");
                Set<String> named = new TreeSet<>();
                for (long k = 0; k < keys.getArraySize(); k++) {
                    String key = keys.getArrayElement(k).asString();
                    if (!"default".equals(key)) {
                        named.add(key);
                    }
                }
                result.put(id, new RuntimeExports(named, hasDefault));
            }
            return result;
        }
    }

    private static Map<String, DeclaredModule> parseDeclaredModules(List<ManualDeclarationCatalogEntry> entries) {
        Map<String, DeclaredModule> modules = new LinkedHashMap<>();
        for (ManualDeclarationCatalogEntry entry : entries) {
            String currentModule = null;
            int depth = 0;
            for (String rawLine : entry.declaration().split("\\R")) {
                String trimmed = rawLine.trim();
                if (currentModule == null) {
                    Matcher header = DECLARE_MODULE_HEADER.matcher(rawLine);
                    if (header.matches()) {
                        currentModule = header.group(1);
                        modules.computeIfAbsent(currentModule, ignored -> new DeclaredModule());
                        depth = 1;
                    }
                    continue;
                }
                if (depth == 1 && !trimmed.isEmpty() && !trimmed.startsWith("//") && !trimmed.startsWith("*")) {
                    DeclaredModule module = modules.get(currentModule);
                    Matcher valueMatch = EXPORT_VALUE.matcher(trimmed);
                    if (valueMatch.find()) {
                        module.namedExports.add(valueMatch.group(1));
                    } else if (trimmed.startsWith("export default ")) {
                        module.hasDefaultExport = true;
                    } else {
                        Matcher starFrom = EXPORT_STAR_FROM.matcher(trimmed);
                        if (starFrom.matches()) {
                            module.reexportStars.add(starFrom.group(1));
                        } else {
                            Matcher defaultFrom = EXPORT_DEFAULT_FROM.matcher(trimmed);
                            if (defaultFrom.matches()) {
                                module.reexportDefaultFrom.add(defaultFrom.group(1));
                            }
                        }
                    }
                }
                depth += braceDelta(rawLine);
                if (depth <= 0) {
                    currentModule = null;
                    depth = 0;
                }
            }
        }
        return modules;
    }

    private static ResolvedDeclaredModule resolveDeclaredModule(
            String moduleId,
            Map<String, DeclaredModule> modules,
            Set<String> visiting) {
        if (!visiting.add(moduleId)) {
            throw new IllegalStateException("Cyclic module re-export involving: " + moduleId);
        }
        DeclaredModule module = modules.get(moduleId);
        assertNotNull(module, "Missing declare module block for: " + moduleId);
        Set<String> named = new TreeSet<>(module.namedExports);
        boolean hasDefault = module.hasDefaultExport;
        for (String target : module.reexportStars) {
            ResolvedDeclaredModule resolved = resolveDeclaredModule(target, modules, visiting);
            named.addAll(resolved.namedExports());
        }
        for (String target : module.reexportDefaultFrom) {
            ResolvedDeclaredModule resolved = resolveDeclaredModule(target, modules, visiting);
            hasDefault = hasDefault || resolved.hasDefaultExport();
        }
        visiting.remove(moduleId);
        return new ResolvedDeclaredModule(named, hasDefault);
    }

    private static int braceDelta(String line) {
        int delta = 0;
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '/' && i + 1 < line.length() && line.charAt(i + 1) == '/' && !inSingle && !inDouble) {
                break;
            }
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            } else if (!inSingle && !inDouble) {
                if (c == '{') delta++;
                else if (c == '}') delta--;
            }
        }
        return delta;
    }

    private static String readResource(String path) throws IOException {
        try (InputStream in = NodeModuleTypeDocsTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "resource not found: " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private record RuntimeExports(Set<String> namedExports, boolean hasDefaultProperty) {}

    private record ResolvedDeclaredModule(Set<String> namedExports, boolean hasDefaultExport) {}

    private static final class DeclaredModule {
        final Set<String> namedExports = new TreeSet<>();
        final List<String> reexportStars = new ArrayList<>();
        final List<String> reexportDefaultFrom = new ArrayList<>();
        boolean hasDefaultExport;
    }
}
