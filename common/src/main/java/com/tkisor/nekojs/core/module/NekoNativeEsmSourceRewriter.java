package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.api.module.ScriptModule;
import com.tkisor.nekojs.core.compiler.NekoModuleMode;
import com.tkisor.nekojs.core.module.esm.NekoEsmLinker;
import com.tkisor.nekojs.core.module.esm.NekoEsmLinkException;
import com.tkisor.nekojs.core.module.esm.NekoEsmDiagnostic;
import com.tkisor.nekojs.core.module.esm.NekoEsmModuleAst;
import com.tkisor.nekojs.core.module.esm.NekoEsmParser;
import com.tkisor.nekojs.core.module.esm.NekoEsmStatement;
import com.tkisor.nekojs.core.module.esm.NekoEsmSpan;
import com.tkisor.nekojs.core.module.esm.NekoEsmRuntimeExpression;
import com.tkisor.nekojs.core.module.esm.NekoEsmImportDecl;
import com.tkisor.nekojs.core.module.esm.NekoEsmExportDecl;
import com.tkisor.nekojs.core.module.esm.NekoEsmBinding;
import com.tkisor.nekojs.core.module.esm.NekoEsmExportKind;
import com.tkisor.nekojs.core.error.SourceMapRegistry;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

/** Rewrites ESM module sources and their specifiers into virtual {@code .mjs} modules for GraalJS native ESM execution. */
public final class NekoNativeEsmSourceRewriter {
    private final NekoModuleResolver resolver;
    private final NekoEsmVirtualModuleRegistry virtualModules;
    /** Preparation cache shared with transitive dependencies; the caller injects it, as in {@link NekoEsmLinker}. */
    private final NekoModulePipelineCache preparationCache;
    private final SourceMapRegistry sourceMaps;
    private final Map<String, Set<String>> apiExports = new LinkedHashMap<>();
    private final Map<String, URI> scriptModules = new LinkedHashMap<>();

    /// Use a single native module per source, so aliases, dynamic imports and namespace imports
    /// share the same identity and live ESM bindings.
    URI registerScriptModule(ScriptModule module, PreparedScriptModule prepared) throws IOException {
        String key = "script-module:" + module.id();
        var context = new RewriteContext(Path.of(virtualModules.uri(key)), key,
                prepared.source().getCharacters().toString(), prepared.syntax(), new HashSet<>());
        return publish(module, key, context.rewrite().code());
    }

    /// The CommonJS default is module.exports itself. Named bindings snapshot the runtime's own
    /// public keys, including reserved property names that cannot be JavaScript variable names.
    void registerCommonJs(ScriptModule module, Set<String> names) {
        var source = new StringBuilder("const value = globalThis.__nekoScriptRequire(")
                .append(jsString(module.id())).append(");\nexport default value;\n");
        appendCommonJsExports(source, names);
        publish(module, "script-module:" + module.id(), source.toString());
    }

    private static void appendCommonJsExports(StringBuilder source, Set<String> names) {
        int index = 0;
        for (String name : names.stream().sorted().toList()) {
            if ("default".equals(name) || name.isBlank()) continue;
            String local = "e" + index++;
            source.append("const ").append(local).append(" = value[").append(jsString(name))
                    .append("]; export { ").append(local).append(" as ")
                    .append(isIdentifier(name) ? name : jsString(name)).append(" };\n");
        }
    }

    private URI publish(ScriptModule module, String key, String code) {
        URI uri = virtualModules.register(key, code);
        for (String specifier : module.specifiers()) scriptModules.put(specifier, uri);
        return uri;
    }

    private URI scriptModuleUri(String specifier) {
        var uri = scriptModules.get(specifier);
        if (uri == null) throw new IllegalStateException("[NEKO-1038] Script module is unavailable: " + specifier);
        return uri;
    }

    public void registerApiModule(String id, String... names) {
        apiExports.put(id, Set.of(names));
    }

    public NekoNativeEsmSourceRewriter(NekoModuleResolver resolver, NekoModulePipelineCache preparationCache,
                                       NekoEsmVirtualModuleRegistry virtualModules,
                                       SourceMapRegistry sourceMaps) {
        this.resolver = resolver;
        this.preparationCache = preparationCache;
        this.virtualModules = virtualModules;
        this.sourceMaps = sourceMaps;
    }

    public URI registerModule(Path file, String moduleId, NekoPreparedModule prepared) throws IOException {
        return registerModule(file, moduleId, prepared, new HashSet<>());
    }

    private URI registerModule(Path file, String moduleId, NekoPreparedModule prepared, Set<String> visiting) throws IOException {
        virtualModules.reserve(moduleId);
        if (visiting.contains(moduleId)) {
            return virtualModules.uri(moduleId);
        }
        visiting.add(moduleId);
        boolean completed = false;
        try {
            RewriteResult rewritten = rewrite(file, moduleId, prepared, visiting);
            String source = rewritten.code();
            URI uri = virtualModules.register(moduleId, source);
            String sourceMap = preparationCache.composeRewrittenSourceMap(prepared, source, rewritten.spans());
            if (sourceMap != null && !sourceMap.isBlank()) {
                sourceMaps.registerVirtual(Path.of(uri), file, sourceMap,
                        source.equals(prepared.code()) ? prepared.prependedLineCount() : 0);
            }
            completed = true;
            return uri;
        } finally {
            visiting.remove(moduleId);
            if (!completed) {
                virtualModules.invalidate(moduleId);
            }
        }
    }

    private RewriteResult rewrite(Path file, String moduleId, NekoPreparedModule prepared, Set<String> visiting) throws IOException {
        if (prepared.esmAst() == null) {
            return new RewriteResult(prepared.code(), List.of());
        }
        RewriteContext context = new RewriteContext(file, moduleId, prepared.code(), prepared.esmAst(), visiting);
        return context.rewrite();
    }

    private final class RewriteContext {
        private final Path file;
        private final String moduleId;
        private final String code;
        private final NekoEsmModuleAst ast;
        private final Set<String> visiting;

        private RewriteContext(Path file, String moduleId, String code, NekoEsmModuleAst ast, Set<String> visiting) {
            this.file = file;
            this.moduleId = moduleId;
            this.code = code == null ? "" : code;
            this.ast = ast;
            this.visiting = visiting;
        }

        private RewriteResult rewrite() throws IOException {
            List<Replacement> replacements = new ArrayList<>();
            for (NekoEsmStatement statement : ast.statements()) {
                String specifier = statement.specifier();
                if (specifier == null) {
                    continue;
                }
                String target = rewrittenSpecifier(statement, specifier);
                if (statement instanceof NekoEsmImportDecl declaration && declaration.deferred()) {
                    replacements.add(new Replacement(statement.span().start(), statement.span().end(),
                            "import " + declaration.namespaceName() + " from " + jsString(target) + ";"));
                    continue;
                }
                NekoEsmSpan literalSpan = statement.specifierSpan();
                var attributes = statement.request().attributes();
                if (attributes != null) replacements.add(new Replacement(attributes.start(), attributes.end(), ""));
                replacements.add(new Replacement(literalSpan.start(), literalSpan.end(), jsString(target)));
            }
            if (!ast.runtimeExpressions().isEmpty()) rewriteRuntimeExpressions(replacements);
            if (code.contains("require") && !ast.hasLocalBinding("require")) {
                // A hoisted import keeps the original line numbers and respects nested shadowing.
                URI localRequire = virtualModules.register(moduleId + "#cjs-interop-require",
                        "export default globalThis.__nekoScriptLoader.createRequire(" + jsString(moduleId) + ");\n");
                replacements.add(new Replacement(code.length(), code.length(),
                        "\nimport require from " + jsString(localRequire.toString()) + ";\n"));
            }
            replacements.sort(Comparator.comparingInt(Replacement::start).thenComparingInt(Replacement::end));
            return applyReplacements(replacements);
        }

        /// Native import.meta belongs to the evaluated module. Keep it intact so aliases, computed
        /// properties and writes share its identity. The bridge runs outside all user lexical scopes.
        private void rewriteRuntimeExpressions(List<Replacement> replacements) {
            String bridge = "__nekoEsm";
            for (int suffix = 1; code.contains(bridge); suffix++) bridge = "__nekoEsm" + suffix;
            boolean meta = false;
            for (NekoEsmRuntimeExpression expression : ast.runtimeExpressions()) {
                NekoEsmSpan span = expression.span();
                switch (expression.kind()) {
                    case IMPORT_META -> meta = true;
                    case DYNAMIC_IMPORT -> replacements.add(new Replacement(span.start(), span.end(), bridge + ".load"));
                }
            }
            Path absolute = file.toAbsolutePath().normalize();
            String source = """
                    const host = globalThis.__nekoScriptModuleLoaderHost;
                    const parent = %s;
                    export async function load(specifier, options) {
                        const name = `${specifier}`;
                        let json = false;
                        if (options !== undefined) {
                            if (Object(options) !== options) throw new TypeError('Import options must be an object');
                            const attrs = options.with;
                            if (attrs !== undefined) {
                                if (Object(attrs) !== attrs) throw new TypeError('Import attributes must be an object');
                                for (const [key, value] of Object.entries(attrs)) {
                                    if (key !== 'type' || value !== 'json') throw new TypeError('Unsupported import attribute ' + key);
                                    json = true;
                                }
                            }
                        }
                        return import(host.resolveNativeImport(parent, name, json));
                    }
                    export function initialize(meta) {
                        meta.url = %s;
                        meta.filename = %s;
                        meta.dirname = %s;
                        meta.resolve = specifier => host.resolveImportMeta(parent, `${specifier}`);
                    }
                    """.formatted(jsString(moduleId), jsString(absolute.toUri().toString()),
                    jsString(absolute.toString().replace('\\', '/')),
                    jsString(absolute.getParent().toString().replace('\\', '/')));
            URI uri = virtualModules.register(moduleId + "#esm-runtime", source);
            replacements.add(new Replacement(code.length(), code.length(),
                    "\nimport * as " + bridge + " from " + jsString(uri.toString()) + ";\n"));
            if (meta) {
                int start = code.startsWith("#!") ? code.indexOf('\n') + 1 : 0;
                replacements.add(new Replacement(start, start, bridge + ".initialize(import.meta);"));
            }
        }

        private String rewrittenSpecifier(NekoEsmStatement statement, String specifier) throws IOException {
            NekoResolvedModule resolved;
            try {
                resolved = resolver.resolve(moduleId, specifier);
            } catch (NekoModuleError staged) {
                throw staged;
            } catch (IOException failure) {
                throw NekoModuleError.resolve(moduleId, specifier, failure);
            }
            if (statement.request().requiresJson() && !resolved.json()) {
                throw new IOException("JSON import requires a JSON module: " + specifier);
            }
            URI target = importedModule(resolved, statement, specifier);
            if (statement instanceof NekoEsmImportDecl declaration && declaration.deferred()) {
                target = deferredModule(resolved, target);
            }
            return target.toString();
        }

        private URI importedModule(NekoResolvedModule resolved, NekoEsmStatement statement, String specifier) throws IOException {
            if (resolved.special()) return specialModuleUri(resolved, statement);
            if (resolved.json()) {
                return syntheticJsonModuleUri(resolved, moduleId, specifier);
            }
            NekoPreparedModule prepared = prepareResolvedModule(resolved.path());
            if (prepared.mode() == NekoModuleMode.ESM) {
                return registerModule(resolved.path(), resolved.id(), prepared, visiting);
            }
            return syntheticCjsModule(moduleId, specifier, resolved.id(), prepared, statement);
        }

        private NekoPreparedModule prepareResolvedModule(Path path) throws IOException {
            return preparationCache.prepare(path);
        }

        private URI syntheticCjsModule(String parentModuleId, String specifier, String resolvedModuleId, NekoPreparedModule prepared, NekoEsmStatement statement) {
            var names = new LinkedHashSet<>(prepared.cjsRecord().exportNames());
            names.addAll(requestedExportNames(statement));
            return syntheticCjsModuleUri(resolvedModuleId, parentModuleId, specifier, names);
        }

        private RewriteResult applyReplacements(List<Replacement> replacements) {
            StringBuilder output = new StringBuilder(code.length());
            List<NekoModulePipelineCache.RewriteSpan> spans = new ArrayList<>();
            int cursor = 0;
            for (Replacement replacement : replacements) {
                if (replacement.start() < cursor) {
                    throw new IllegalArgumentException("Overlapping native ESM rewrite spans in " + file);
                }
                output.append(code, cursor, replacement.start());
                int generatedStart = output.length();
                output.append(replacement.text());
                spans.add(new NekoModulePipelineCache.RewriteSpan(replacement.start(), replacement.end(),
                        generatedStart, output.length()));
                cursor = replacement.end();
            }
            output.append(code, cursor, code.length());
            return new RewriteResult(output.toString(), List.copyOf(spans));
        }
    }

    private record Replacement(int start, int end, String text) {}

    private record RewriteResult(String code, List<NekoModulePipelineCache.RewriteSpan> spans) {}

    /// The entire static graph is linked and rewritten before the entry executes.
    /// A deferred namespace can only evaluate synchronously, so each reachable
    /// top-level await subtree must run as an eager dependency of this bridge.
    private URI deferredModule(NekoResolvedModule target, URI uri) throws IOException {
        var code = new StringBuilder();
        var pending = new ArrayDeque<NekoResolvedModule>();
        var visited = new HashSet<String>();
        pending.push(target);
        while (!pending.isEmpty()) {
            var current = pending.pop();
            if (current.special() || current.json() || !visited.add(current.id())) continue;
            var syntax = preparationCache.prepare(current.path()).esmAst();
            if (syntax == null) continue;
            if (syntax.topLevelAwait()) {
                code.append("import ").append(jsString(virtualModules.uri(current.id()).toString())).append(";\n");
                continue;
            }
            for (var specifier : syntax.staticDependencySpecifiers().reversed()) {
                pending.push(resolver.resolve(current.id(), specifier));
            }
        }
        String key = Path.of(uri).getFileName().toString();
        String owner = target.special() ? virtualModules.displayPath(Path.of(uri)) : target.id();
        code.append("export default globalThis.__nekoScriptModuleLoaderHost.deferredNamespace(").append(jsString(key)).append(");\n");
        return virtualModules.register(owner + "#esm-deferred", code.toString());
    }

    /// Static and dynamic imports use the same registered module and API routes.
    URI specialModuleUri(NekoResolvedModule resolved, NekoEsmStatement statement) {
        String specifier = resolved.specifier();
        if (resolved.kind() == NekoModuleKind.REGISTERED) return scriptModuleUri(specifier);
        Set<String> namedExports = statement == null ? Set.of() : requestedExportNames(statement);
        if (resolved.kind() == NekoModuleKind.API) {
            Set<String> available = apiExports.get(specifier);
            if (available == null || !available.containsAll(namedExports)) {
                throw new IllegalArgumentException("[NEKO-4057] API module or requested export is unavailable: " + specifier + " " + namedExports);
            }
            return syntheticNamedModuleUri(specifier, available.stream().sorted().toList());
        }
        if (statement == null) return syntheticNamedModuleUri(specifier, List.of());
        StringBuilder source = new StringBuilder();
        source.append("const __neko_module = globalThis.__nekoNodeResolve(").append(jsString(specifier)).append(");\n")
                .append("if (__neko_module === globalThis.__nekoNodeNoModule) throw new Error('Cannot resolve module: ").append(escapeForSingleQuoted(specifier)).append("');\n");
        if (!namedExports.contains("default")) {
            source.append("export default __neko_module;\n");
        }
        for (String name : namedExports) {
            if ("default".equals(name)) {
                source.append("const __neko_default = __neko_module;\nexport { __neko_default as default };\n");
            } else if (isIdentifier(name)) {
                source.append("export const ").append(name).append(" = __neko_module[").append(jsString(name)).append("];\n");
            }
        }
        return virtualModules.register(specifier + namedExports, source.toString());
    }

    private static Set<String> requestedExportNames(NekoEsmStatement statement) {
        Set<String> names = new LinkedHashSet<>();
        if (statement instanceof NekoEsmImportDecl importDecl) {
            for (NekoEsmBinding binding : importDecl.namedBindings()) {
                names.add(binding.imported());
            }
        } else if (statement instanceof NekoEsmExportDecl exportDecl) {
            if (exportDecl.kind() == NekoEsmExportKind.RE_EXPORT_LIST) {
                for (NekoEsmBinding binding : exportDecl.bindings()) {
                    names.add(binding.imported());
                }
            }
        }
        return names;
    }

    private URI syntheticNamedModuleUri(String specifier, List<String> exportNames) {
        StringBuilder source = new StringBuilder();
        source.append("const __neko_module = globalThis.__nekoNodeResolve(").append(jsString(specifier)).append(");\n");
        source.append("if (__neko_module === globalThis.__nekoNodeNoModule) throw new Error('Cannot resolve module: ")
                .append(escapeForSingleQuoted(specifier)).append("');\n");
        source.append("export default __neko_module;\n");
        source.append("export const namespace = __neko_module;\n");
        for (String name : exportNames) {
            source.append("export const ").append(name).append(" = __neko_module[").append(jsString(name)).append("];\n");
        }
        return virtualModules.register(specifier + "#dynamic", source.toString());
    }

    URI syntheticCjsModuleUri(String resolvedModuleId, String parentModuleId, String specifier, Set<String> names) {
        StringBuilder source = new StringBuilder("const value = globalThis.__nekoScriptModuleLoaderHost.nativeImport(")
                .append(jsString(parentModuleId)).append(", ").append(jsString(specifier)).append(");\nexport default value;\n");
        appendCommonJsExports(source, names);
        String signature = names.stream().sorted().map(NekoNativeEsmSourceRewriter::jsString).toList().toString();
        return virtualModules.register(resolvedModuleId + "#cjs-interop" + signature, source.toString());
    }

    /// Authorize the JSON dependency before publishing any virtual module. Evaluation
    /// obtains its default through the host's ordinary JSON cache, shared with require.
    URI syntheticJsonModuleUri(NekoResolvedModule resolved, String parent, String specifier) throws IOException {
        preparationCache.prepareJson(resolved.path());
        return syntheticCjsModuleUri(resolved.id(), parent, specifier, Set.of());
    }

    private static boolean isIdentifier(String value) {
        if (value == null || value.isBlank()) return false;
        char first = value.charAt(0);
        if (first != '_' && first != '$' && !Character.isLetter(first)) return false;
        for (int i = 1; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '_' && c != '$' && !Character.isLetterOrDigit(c)) return false;
        }
        return true;
    }

    private static String jsString(String value) {
        return "'" + escapeForSingleQuoted(value) + "'";
    }

    private static String escapeForSingleQuoted(String value) {
        return value.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "\\r");
    }

}
