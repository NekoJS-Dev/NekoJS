package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.module.ModuleContract;
import com.tkisor.nekojs.api.module.ModuleIndex;
import com.tkisor.nekojs.api.module.ScriptModule;
import com.tkisor.nekojs.api.plugin.ScriptModuleRegistrar;
import com.tkisor.nekojs.api.plugin.Sealable;
import com.tkisor.nekojs.core.api.ApiModuleNamespace;
import com.tkisor.nekojs.core.compiler.NekoScriptLanguage;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/// Root-owned source definitions and their frozen language bindings. No context, guest values or
/// backend-specific rendering are needed to expose the public contracts.
public final class ScriptModuleCatalog {
    private final Map<String, Binding> entries;
    private final List<Binding> order;
    private final Set<String> publicIds;
    private final List<ModuleContract> contracts;
    private final ModuleIndex index;

    private ScriptModuleCatalog(List<Binding> bindings) {
        var all = new LinkedHashMap<String, Binding>();
        var ids = new LinkedHashSet<String>();
        for (var binding : bindings) {
            for (var specifier : binding.module().specifiers()) {
                all.put(specifier, binding);
                if (binding.module().isPublic()) ids.add(specifier);
            }
        }
        entries = Collections.unmodifiableMap(all);
        publicIds = Collections.unmodifiableSet(ids);
        order = order(bindings, binding -> List.of());
        contracts = order.stream().filter(binding -> binding.module().isPublic()).map(Binding::describe).toList();
        try {
            index = ModuleIndex.of(contracts);
        } catch (IllegalArgumentException cause) {
            throw new IllegalArgumentException("[NEKO-1037] Cannot link script module declarations: " + cause.getMessage(), cause);
        }
    }

    public ModuleIndex index() {
        return index;
    }

    public List<ModuleContract> contracts() {
        return contracts;
    }

    /// Primary names and aliases visible to the script loader. Private resources never participate.
    public Set<String> specifiers() {
        return publicIds;
    }

    /// The owning host can also request private resources.
    public Binding module(String id) {
        Binding binding = entries.get(id);
        if (binding == null) throw invalid("Unknown script module: " + id);
        return binding;
    }

    List<Binding> installationOrder() {
        return order;
    }

    /// Include imports discovered in generated JavaScript before any module executes.
    List<Binding> installationOrder(Function<Binding, List<String>> imports) {
        return order(order, imports);
    }

    private List<Binding> order(List<Binding> bindings, Function<Binding, List<String>> imports) {
        var ordered = new LinkedHashMap<String, Binding>();
        var path = new LinkedHashSet<String>();
        // Bootstrap roots and their dependencies run before any unrelated addon, regardless of priority.
        for (var binding : bindings) {
            if (binding.module().format() == ScriptModule.Format.BOOTSTRAP) {
                visit(binding, imports, ordered, path);
            }
        }
        for (var binding : bindings) {
            if (binding.module().format() != ScriptModule.Format.RESOURCE) visit(binding, imports, ordered, path);
        }
        return List.copyOf(ordered.values());
    }

    private void visit(Binding binding, Function<Binding, List<String>> imports,
                       Map<String, Binding> ordered, Set<String> path) {
        ScriptModule module = binding.module();
        if (ordered.containsKey(module.id())) return;
        if (!path.add(module.id())) {
            throw invalid("Script module dependency cycle: " + String.join(" -> ", path) + " -> " + module.id());
        }
        for (String name : module.requires()) {
            Binding required = entries.get(name);
            if (required == null || required.module().format() == ScriptModule.Format.RESOURCE) {
                throw invalid("Script module " + module.id() + " requires unavailable module " + name);
            }
            visit(required, imports, ordered, path);
        }
        for (String name : imports.apply(binding)) {
            if (!publicIds.contains(name)) {
                throw invalid("Script module " + module.id() + " imports unavailable module " + name);
            }
            visit(entries.get(name), imports, ordered, path);
        }
        path.remove(module.id());
        ordered.put(module.id(), binding);
    }

    public record Binding(ScriptModule module, ScriptCompilerRegistry.Capture capture) {
        public String compile(CompileOptions options) {
            return capture.compileResource(Path.of(module.filename()), module.source(), options);
        }

        private ModuleContract describe() {
            String frontendId = capture.frontend().id();
            try {
                var api = capture.compiler().describe(Path.of(module.filename()), module.source(),
                        CompileOptions.builtin(CompileOptions.Purpose.SCRIPT_MODULE));
                return new ModuleContract(module.id(), module.aliases(), module.filename(), frontendId,
                        module.format(), api.overlay(module.api(), module.format()), module.declarations());
            } catch (Exception cause) {
                throw new IllegalStateException("[NEKO-1037] Cannot describe script module " + module.id()
                        + " (" + module.filename() + ", frontend " + frontendId + "): " + cause.getMessage(), cause);
            }
        }
    }

    public static final class Builder implements Sealable {
        private final ScriptCompilerRegistry compilers;
        private final List<ScriptModule> contributions = new ArrayList<>();
        private final Map<String, String> owners = new LinkedHashMap<>();
        private boolean sealed;

        public Builder(ScriptCompilerRegistry compilers) {
            this.compilers = Objects.requireNonNull(compilers);
            if (!compilers.frozen()) throw invalid("Script modules require a frozen frontend registry");
        }

        public ScriptModuleRegistrar scopedTo(String owner) {
            Objects.requireNonNull(owner);
            return module -> register(owner, module);
        }

        private void register(String owner, ScriptModule module) {
            if (sealed) throw new IllegalStateException("[NEKO-1037] Script module registration is closed");
            String contributor = owner + " (" + module.id() + ")";
            for (String key : module.specifiers()) {
                if (ApiModuleNamespace.isReserved(key) || key.startsWith("java:")) {
                    throw new IllegalArgumentException("[NEKO-4057] Reserved script module route " + key + " from " + contributor);
                }
                if (owners.containsKey(key)) {
                    throw invalid("Duplicate script module specifier " + key + " from " + contributor
                            + ", already registered by " + owners.get(key));
                }
            }
            for (String key : module.specifiers()) owners.put(key, contributor);
            contributions.add(module);
        }

        @Override
        public void seal() {
            sealed = true;
        }

        public ScriptModuleCatalog freeze() {
            if (sealed) throw new IllegalStateException("[NEKO-1037] Script module catalog already sealed");
            seal();
            return new ScriptModuleCatalog(contributions.stream().map(this::bind).toList());
        }

        private Binding bind(ScriptModule module) {
            String filename = module.filename();
            String extension = NekoScriptLanguage.normalizeExtension(filename.substring(filename.lastIndexOf('.')));
            String id = module.frontend() == null ? SandboxConfig.DEFAULT_FRONTENDS.get(extension) : module.frontend();
            try {
                var frontend = compilers.capture(extension, id);
                var descriptor = frontend.frontend();
                if (descriptor == null || !FrontendSemantics.JAVASCRIPT_OUTPUT.equals(descriptor.semantics().output())) {
                    throw new IllegalArgumentException("Expected a named frontend emitting JavaScript for " + extension
                            + ", got " + (descriptor == null ? "an unnamed compiler" : descriptor.id()));
                }
                return new Binding(module, frontend);
            } catch (RuntimeException cause) {
                throw new IllegalArgumentException("[NEKO-1037] Cannot bind script module " + module.id()
                        + " (" + filename + ") from " + owners.get(module.id()) + ": " + cause.getMessage(), cause);
            }
        }
    }

    private static IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException("[NEKO-1037] " + message);
    }
}
