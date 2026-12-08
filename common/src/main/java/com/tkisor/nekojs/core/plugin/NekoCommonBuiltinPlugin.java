package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.api.catalog.TypeDocsRegister;
import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.compiler.ScriptCompilerRegistrar;
import com.tkisor.nekojs.api.data.BindingRegistry;
import com.tkisor.nekojs.api.preflight.ScriptPreflightRegistry;
import com.tkisor.nekojs.bindings.static_access.ClientDataJS;
import com.tkisor.nekojs.bindings.static_access.OnceJS;
import com.tkisor.nekojs.core.compiler.NekoJsxLanguagePlugin;
import com.tkisor.nekojs.core.compiler.NekoTsxLanguagePlugin;
import com.tkisor.nekojs.core.compiler.NekoTypeScriptLanguagePlugin;
import com.tkisor.nekojs.core.compiler.NodeModuleTypeDocs;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.preflight.BuiltinJavaScriptPreflight;
import com.tkisor.nekojs.script.prop.ScriptProperty;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.catalog.TypeDocCatalogEntry;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.facade.IdFacade;
import com.tkisor.nekojs.core.api.facade.DefaultIdFacade;
import java.util.List;
import java.util.Set;

/**
 * Self-registering built-in plugin for the pure-common registrations that used
 * to be duplicated verbatim in every platform {@code NekoJSCorePlugin}
 * (neoforge-26-shared / neoforge-1.21.1): the TypeScript and
 * JSX language plugins, the four built-in script properties, the built-in
 * node module type declarations, and the platform-agnostic global bindings.
 *
 * <p>Platform core plugins keep only platform-tailored registrations
 * (bindings / adapters / event groups / platform-specific type docs).
 *
 * <p>Lives under {@code com.tkisor.nekojs.*} so it is auto-discovered on every
 * platform. Uses the default priority (1000): compilers are looked up
 * post-bootstrap (registry reverse iteration, last-wins — third-party
 * same-extension overrides behave the same as before), script properties and
 * type docs are consumed after bootstrap as well.
 */
@RegisterNekoJSPlugin
public final class NekoCommonBuiltinPlugin implements NekoJSPlugin, BindingsPoint.Contributor, ScriptCompilersPoint.Contributor, ScriptPropertiesPoint.Contributor, TypeDocsPoint.Contributor, NodeTypeDocsPoint.Contributor, ScriptPreflightsPoint.Contributor {

    /**
     * Platform-independent global bindings. The run-once guard ({@code once}/{@code clearOnce})
     * binds ProxyExecutable functions and marks liveness at process level. The client data
     * read-only view ({@code clientData}) is stored in common and written by the platform
     * network layer. The {@code ClientData} binding used for server-side pushes depends on the
     * platform network layer, so each platform's core plugin registers it.
     */
    @Override
    public void registerBinding(BindingRegistry registry) {
        registry.register("once", OnceJS.ONCE);
        registry.register("clearOnce", OnceJS.CLEAR_ONCE);
        registry.register("clientData", new ClientDataJS());
        registry.register(Binding.of("ID",
                new DefaultIdFacade(),
                IdFacade.class), expose -> expose.stable());
    }

    @Override
    public void registerScriptCompilers(ScriptCompilerRegistrar registrar) {
        if (!(registrar instanceof ScriptCompilerRegistry registry)) {
            throw new IllegalStateException(
                    "Built-in AST frontends require ScriptCompilerRegistry, got: "
                            + (registrar == null ? "null" : registrar.getClass().getName()));
        }
        registry.registerFrontend("nekojs:typescript", "1", NekoTypeScriptLanguagePlugin.INSTANCE,
                typedFrontend("nekojs:typescript"));
        registry.registerFrontend("nekojs:jsx", "1", NekoJsxLanguagePlugin.INSTANCE, typedFrontend("nekojs:jsx"));
        registry.registerFrontend("nekojs:tsx", "1", NekoTsxLanguagePlugin.INSTANCE, typedFrontend("nekojs:tsx"));
    }

    private static FrontendSemantics typedFrontend(String dialect) {
        return new FrontendSemantics(new FrontendSemantics.Input(FrontendSemantics.SOURCE_TEXT, dialect),
                FrontendSemantics.JAVASCRIPT_OUTPUT, Set.of(FrontendSemantics.TYPESCRIPT_AUTHORING));
    }

    @Override
    public void registerScriptPreflights(ScriptPreflightRegistry registry) {
        registry.register(BuiltinJavaScriptPreflight.INSTANCE);
    }

    @Override
    public void registerScriptProperties(ScriptPropertyRegistry registry) {
        registry.register(ScriptProperty.AFTER);
        registry.register(ScriptProperty.MODLOADED);
        registry.register(ScriptProperty.DISABLE);
        registry.register(ScriptProperty.PRIORITY);
    }

    @Override
    public void registerNodeTypeDocs(TypeDocsRegister registry) {
        NodeModuleTypeDocs.registerBuiltin(registry);
    }

    @Override
    public void registerTypeDocs(TypeDocsRegister registry) {
        registry.register(TypeDocCatalogEntry.binding(ScriptType.CLIENT,
                "I18n", "{ translate(key: string, ...args: (string | number | boolean | null)[]): string; "
                        + "has(key: string): boolean; translateWithFallback(key: string, fallback: string, ...args: (string | number | boolean | null)[]): string; "
                        + "readonly languageCode: string; readonly rightToLeft: boolean }",
                "Translates text, checks keys, formats missing-key fallbacks and reads current client language metadata. CLIENT only; metadata is read-only.",
                List.of("I18n.translate('gui.done')", "I18n.has('example.title')",
                        "I18n.translateWithFallback('example.count', 'Saved %s times', 3)", "I18n.languageCode")));
    }
}
