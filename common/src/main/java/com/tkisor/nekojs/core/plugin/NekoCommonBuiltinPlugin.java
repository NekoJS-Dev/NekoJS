package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.api.catalog.ManualDeclarationCatalogEntry;
import com.tkisor.nekojs.api.catalog.TypeDocCatalogEntry;
import com.tkisor.nekojs.api.catalog.TypeDocsRegister;
import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.compiler.ScriptCompilerRegistrar;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.data.BindingRegistry;
import com.tkisor.nekojs.api.facade.IdFacade;
import com.tkisor.nekojs.api.plugin.ScriptModuleRegistrar;
import com.tkisor.nekojs.api.preflight.ScriptPreflightRegistry;
import com.tkisor.nekojs.bindings.static_access.ClientDataJS;
import com.tkisor.nekojs.bindings.static_access.OnceJS;
import com.tkisor.nekojs.core.api.facade.DefaultIdFacade;
import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;
import com.tkisor.nekojs.core.node.BundledModules;
import com.tkisor.nekojs.core.preflight.BuiltinJavaScriptPreflight;
import com.tkisor.nekojs.script.prop.ScriptProperty;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/// Registers platform-independent bindings, compilers, preflights, script properties and type docs.
/// Platform plugins supply game- and loader-specific registrations.
@RegisterNekoJSPlugin
public final class NekoCommonBuiltinPlugin implements NekoJSPlugin, BindingsPoint.Contributor, ScriptCompilersPoint.Contributor, ScriptPropertiesPoint.Contributor, TypeDocsPoint.Contributor, ScriptModulesPoint.Contributor, ScriptPreflightsPoint.Contributor {

    private static final String CJS_GLOBALS_DECLARATION = """
            declare function require(id: string): any;
            declare const module: { exports: any };
            declare const exports: any;
            """;

    private static final String CONSOLE_GLOBAL_DECLARATION = """
            interface Console {
                log(...values: unknown[]): void;
                info(...values: unknown[]): void;
                debug(...values: unknown[]): void;
                dir(...values: unknown[]): void;
                error(...values: unknown[]): void;
                warn(...values: unknown[]): void;
                assert(condition?: unknown, ...values: unknown[]): void;
                clear(): void;
                count(label?: unknown): void;
                countReset(label?: unknown): void;
                group(...values: unknown[]): void;
                groupCollapsed(...values: unknown[]): void;
                groupEnd(): void;
                time(label?: unknown): void;
                timeEnd(label?: unknown): void;
                timeLog(label?: unknown, ...values: unknown[]): void;
            }
            declare var console: Console;
            """;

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
        registrar.registerFrontend("nekojs:javascript", "3", "javascript",
                new LinkedHashSet<>(List.of(".js", ".mjs", ".cjs")),
                EcmaDialect.JAVASCRIPT,
                semantics(FrontendSemantics.JAVASCRIPT_SOURCE));
        registerDialect(registrar, "typescript", EcmaDialect.TYPESCRIPT, ".ts", ".mts", ".cts");
        registerDialect(registrar, "jsx", EcmaDialect.JSX, ".jsx");
        registerDialect(registrar, "tsx", EcmaDialect.TSX, ".tsx");
    }

    private static void registerDialect(ScriptCompilerRegistrar registrar, String language, EcmaDialect dialect,
                                        String... extensions) {
        String id = "nekojs:" + language;
        registrar.registerFrontend(id, "5", language, new LinkedHashSet<>(List.of(extensions)), dialect,
                semantics(new FrontendSemantics.Input(FrontendSemantics.SOURCE_TEXT, id)));
    }

    private static FrontendSemantics semantics(FrontendSemantics.Input source) {
        return new FrontendSemantics(source, FrontendSemantics.JAVASCRIPT_OUTPUT,
                Set.of(FrontendSemantics.TYPESCRIPT_AUTHORING), FrontendSemantics.CachePolicy.REUSABLE);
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
    public void registerScriptModules(ScriptModuleRegistrar registrar) {
        BundledModules.register(registrar);
    }

    @Override
    public void registerTypeDocs(TypeDocsRegister registry) {
        registry.registerManualDeclaration(ManualDeclarationCatalogEntry.of(
                "nekojs.node-auto.cjs-globals",
                CJS_GLOBALS_DECLARATION,
                "CommonJS interop globals provided by the script engine (require/module/exports).",
                List.of()));
        registry.registerManualDeclaration(ManualDeclarationCatalogEntry.of(
                "nekojs.node-auto.console-global",
                CONSOLE_GLOBAL_DECLARATION,
                "GraalJS console methods available in script contexts.",
                List.of("console.info('ready')")));
        registry.register(TypeDocCatalogEntry.binding(ScriptType.CLIENT,
                "I18n", "{ translate(key: string, ...args: (string | number | boolean | null)[]): string; "
                        + "has(key: string): boolean; translateWithFallback(key: string, fallback: string, ...args: (string | number | boolean | null)[]): string; "
                        + "readonly languageCode: string; readonly rightToLeft: boolean }",
                "Translates text, checks keys, formats missing-key fallbacks and reads current client language metadata. CLIENT only; metadata is read-only.",
                List.of("I18n.translate('gui.done')", "I18n.has('example.title')",
                        "I18n.translateWithFallback('example.count', 'Saved %s times', 3)", "I18n.languageCode")));
    }
}
