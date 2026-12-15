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
import com.tkisor.nekojs.core.compiler.NekoBuiltinCompilers;
import com.tkisor.nekojs.core.compiler.NodeModuleTypeDocs;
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

/// Registers platform-independent bindings, compilers, preflights, script properties and type docs.
/// Platform plugins supply game- and loader-specific registrations. Automatic compiler lookup
/// prefers the last registration matching the requested extension.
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
        if (registrar == null) {
            throw new IllegalArgumentException("ScriptCompilerRegistrar must not be null");
        }
        registrar.registerFrontend("nekojs:typescript", "1", "typescript", Set.of(".ts"),
                NekoBuiltinCompilers.TYPESCRIPT, typedFrontend("nekojs:typescript"));
        registrar.registerFrontend("nekojs:jsx", "1", "jsx", Set.of(".jsx"),
                NekoBuiltinCompilers.JSX, typedFrontend("nekojs:jsx"));
        registrar.registerFrontend("nekojs:tsx", "1", "tsx", Set.of(".tsx"),
                NekoBuiltinCompilers.TSX, typedFrontend("nekojs:tsx"));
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
