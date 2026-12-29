package com.example.addon;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.api.compiler.ScriptCompilerRegistrar;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.data.BindingRegistry;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.api.module.ModuleApi;
import com.tkisor.nekojs.api.module.ModuleType;
import com.tkisor.nekojs.api.module.ScriptModule;
import com.tkisor.nekojs.api.plugin.NekoExtensionContext;
import com.tkisor.nekojs.api.plugin.NekoExtensionHandle;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;
import com.tkisor.nekojs.api.plugin.NekoExtensionProvider;
import com.tkisor.nekojs.api.plugin.NekoExtensionRegistry;
import com.tkisor.nekojs.api.plugin.ScriptModuleRegistrar;
import com.tkisor.nekojs.api.plugin.Sealable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/// Fixture addon compiled against the public engine API and packaged with both loaders' metadata.
@RegisterNekoJSPlugin(priority = 1200)
public final class ExampleAddonPlugin implements NekoExtensionProvider, GreetingContributor {

    /** Extension point id owned by this fixture addon (namespaced by its mod id). */
    public static final String POINT_ID = "exampleaddon:greetings";

    /** Global binding name contributed through the hook projection. */
    public static final String BINDING_NAME = "ExampleAddon";

    /** Event group contributed by this fixture addon across versioned and stable event modules. */
    public static final EventGroup ADDON_EVENTS = EventGroup.of("AddonEvents");

    /** Server event bus published to both the versioned and SERVER-scoped stable addon event modules. */
    public static final EventBusJS<String, Void> PINGED = ADDON_EVENTS.server("pinged", String.class, api -> {
        api.versioned();
        api.stable().scriptTypes(ScriptType.SERVER);
    });

    /// Handle of [#POINT_ID], captured at registration (readable after finish).
    public static final AtomicReference<NekoExtensionHandle<Greetings>> GREETINGS_HANDLE =
            new AtomicReference<>();

    /** Accumulator handed to the last collection round. */
    public static final AtomicReference<GreetingAccumulator> LAST_ACCUMULATOR =
            new AtomicReference<>();

    /** Frozen product of {@code exampleaddon:greetings}: collected greetings plus the bindings count. */
    public record Greetings(List<String> greetings, int serverBindingCount) {
        public Greetings {
            greetings = List.copyOf(greetings);
        }
    }

    /** Sealable accumulator: after the finisher runs, further collection is rejected. */
    public static final class GreetingAccumulator extends ArrayList<String> implements Sealable {
        /** Server binding count observed through the frozen nekojs:bindings product. */
        public final int knownServerBindings;
        private boolean sealed;

        public GreetingAccumulator(int knownServerBindings) {
            this.knownServerBindings = knownServerBindings;
        }

        @Override
        public void seal() {
            sealed = true;
        }

        @Override
        public boolean add(String greeting) {
            if (sealed) {
                throw new IllegalStateException(
                        "exampleaddon:greetings accumulator is sealed after finish");
            }
            return super.add(greeting);
        }
    }

    @Override
    public void registerPluginExtensionPoints(NekoExtensionRegistry registry) {
        ExampleAddonSurface.get().noteRegistration();
        GREETINGS_HANDLE.set(registry.register(
                NekoExtensionPoint.builder(POINT_ID, GreetingContributor.class)
                        // The initializer reads the binding map only after it freezes.
                        .dependsOn("nekojs:bindings")
                        .initializer(ExampleAddonPlugin::newAccumulator)
                        .collector((plugin, accumulator) -> {
                            LAST_ACCUMULATOR.set(accumulator);
                            accumulator.add(plugin.greeting());
                        })
                        .finisher(ExampleAddonPlugin::finishGreetings)
                        .build()));
    }

    private static GreetingAccumulator newAccumulator(NekoExtensionContext context) {
        Map<ScriptType, Map<String, Binding>> bindings = context.result("nekojs:bindings", mapType());
        int serverBindings = bindings == null ? 0
                : bindings.getOrDefault(ScriptType.SERVER, Map.of()).size();
        return new GreetingAccumulator(serverBindings);
    }

    private static Greetings finishGreetings(GreetingAccumulator accumulator) {
        Greetings greetings = new Greetings(List.copyOf(accumulator), accumulator.knownServerBindings);
        ExampleAddonSurface.get().publishSummary("greetings=" + greetings.greetings()
                + ", serverBindings=" + greetings.serverBindingCount());
        return greetings;
    }

    @SuppressWarnings("unchecked")
    private static Class<Map<ScriptType, Map<String, Binding>>> mapType() {
        return (Class<Map<ScriptType, Map<String, Binding>>>) (Class<?>) Map.class;
    }

    /// A small alternate frontend, compiled exclusively against the public plugin API.
    @Override
    public void registerScriptCompilers(ScriptCompilerRegistrar registrar) {
        var semantics = new FrontendSemantics(
                new FrontendSemantics.Input(FrontendSemantics.SOURCE_TEXT, "exampleaddon:tags"),
                FrontendSemantics.JAVASCRIPT_OUTPUT, Set.of(FrontendSemantics.TYPESCRIPT_AUTHORING),
                FrontendSemantics.CachePolicy.REUSABLE);
        registrar.registerFrontend("exampleaddon:jsx", "7", "jsx", Set.of(".jsx", ".tsx"), new TagCompiler(), semantics);
    }

    @Override
    public void registerScriptModules(ScriptModuleRegistrar registrar) {
        registrar.register(ScriptModule.builder("exampleaddon:tags")
                .resource(ExampleAddonPlugin.class, "/exampleaddon/tags.jsx")
                .frontend("exampleaddon:jsx")
                .alias("exampleaddon-tags")
                .build());
    }

    private static final class TagCompiler implements IScriptCompiler {
        private static String tag(String source) {
            String text = source.strip();
            if (!text.matches("<[a-z]+/>")) throw new IllegalArgumentException("Expected a self-closing tag");
            return text.substring(1, text.length() - 2);
        }

        @Override
        public ModuleApi describe(Path file, String source, CompileOptions options) {
            var value = new ModuleApi.Value(tag(source), ModuleType.Primitive.STRING);
            return new ModuleApi(List.of(value), List.of());
        }

        @Override
        public ScriptCompileResult compile(Path file, String source, CompileOptions options) throws Exception {
            if (options.purpose() == CompileOptions.Purpose.SCRIPT_MODULE) {
                String tag = tag(source);
                return ScriptCompileResult.codeOnly("export const " + tag + " = '" + tag + "';");
            }
            if (source.contains("<broken")) throw new NekoCompileException("Unclosed tag", 2, 4);
            String code = "globalThis.addonView = '" + options.jsxRuntime() + "/" + options.modulesAllowed()
                    + "/" + options.purpose() + "/" + options.checkTypes() + "';";
            String map = """
                    {"version":3,"sources":["entry.jsx"],"names":[],"mappings":"AACA"}
                    """;
            var findings = options.checkTypes() && source.contains("<warn")
                    ? List.of(new ScriptCompileResult.Finding("ADDON-001", "addon-tag",
                            new ScriptCompileResult.Position(1, 0, source.indexOf("<warn")), null, "Tag warning"))
                    : List.<ScriptCompileResult.Finding>of();
            return new ScriptCompileResult(code, map, findings);
        }
    }

    @Override
    public void registerEvents(EventGroupRegistry registry) {
        registry.register(ADDON_EVENTS);
    }

    @Override
    public void registerBinding(BindingRegistry registry) {
        // contributes the same frozen surface for the script types visible to the collector
        registry.register(ScriptType.SERVER, BINDING_NAME, ExampleAddonSurface.get());
        registry.register(ScriptType.STARTUP, BINDING_NAME, ExampleAddonSurface.get());
    }

    @Override
    public String greeting() {
        return "primary";
    }

    @Override
    public void init() {
        ExampleAddonSurface.get().noteInit();
    }
}
