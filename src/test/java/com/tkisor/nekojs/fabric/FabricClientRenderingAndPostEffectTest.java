//? if fabric {
/*package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.data.BindingRegistry;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.client.posteffect.NekoPostEffectPlugin;
import com.tkisor.nekojs.client.posteffect.PostEffectDomainOwner;
import com.tkisor.nekojs.client.posteffect.PostEffectEventJS;
import com.tkisor.nekojs.client.posteffect.PostEffectManager;
import com.tkisor.nekojs.client.posteffect.PostEffectsJS;
import com.tkisor.nekojs.client.render.ClientRenderDomainOwner;
import com.tkisor.nekojs.client.render.ClientRenderRegistry;
import com.tkisor.nekojs.client.render.RenderRegistrationBusJS;
import com.tkisor.nekojs.core.DefaultScriptEventBridge;
import com.tkisor.nekojs.core.NekoCoreContext;
import com.tkisor.nekojs.core.NekoSandboxFactory;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.core.posteffect.PostEffectChainJson;
import com.tkisor.nekojs.fabric.event.FabricClientEventBindings;
import com.tkisor.nekojs.script.ScriptTypeEnv;
import com.tkisor.nekojs.script.prop.ScriptProperty;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import graal.graalvm.polyglot.Engine;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Verifies Fabric Wave 1B client rendering and post-effect wiring, builtin plugin registration,
/// initial client load collection, and dedicated-server classfile safety.
class FabricClientRenderingAndPostEffectTest {

    private static final List<String> FORBIDDEN_SERVER_TOKENS = List.of(
            "net/minecraft/client/",
            "HudElementRegistry",
            "LevelRenderEvents",
            "FabricClientRenderEvents",
            "PostEffectDomainOwner",
            "ClientRenderDomainOwner"
    );

    @BeforeAll
    static void ensurePlatformInitialized() throws Exception {
        Field instance = com.tkisor.nekojs.platform.Platform.class.getDeclaredField("INSTANCE");
        instance.setAccessible(true);
        if (instance.get(null) == null) {
            Path gameDir = com.tkisor.nekojs.TestGameDirs.unique("nekojs-fabric-render-posteffect");
            gameDir.toFile().mkdirs();
            com.tkisor.nekojs.platform.Platform.init(new com.tkisor.nekojs.platform.IPlatform() {
                @Override public boolean isClient() { return true; }
                @Override public boolean isDevelopment() { return true; }
                @Override public String getMcVersion() { return "26.1.2"; }
                @Override public Path getGameDir() { return gameDir; }
                @Override public Map<String, com.tkisor.nekojs.platform.IModInfo> getMods() { return Map.of(); }
                @Override public com.tkisor.nekojs.platform.IModInfo getInfo(String modID) { return null; }
                @Override public String getLoaderId() { return "fabric"; }
                @Override public String getLoaderVersion() { return "0.0.0"; }
            });
        }
    }

    @AfterEach
    void cleanUpStaticState() throws Exception {
        ClientRenderRegistry.clearAll();
        Set<Identifier> installed = new LinkedHashSet<>(PostEffectManager.installedDefinitions().keySet());
        PostEffectManager.installGeneration(-1L, Map.of(), installed);
        FabricClientEventBindings.CLIENT_EVENTS.clearListeners(ScriptType.CLIENT);
        clearClientScripts();
    }

    @Test
    void clientEventsExposesHudRenderWorldRenderAndPostEffects() {
        var registry = new EventGroupRegistry.Impl().scopedTo("nekojs");
        new FabricCorePlugin().registerClientEvents(registry);

        EventGroup client = registry.view().get("nekojs:ClientEvents");
        assertNotNull(client, "FabricCorePlugin must register ClientEvents");

        assertSame(FabricClientEventBindings.HUD_RENDER,
                client.getBusHolder("hudRender").getBus(ScriptType.CLIENT));
        assertSame(FabricClientEventBindings.WORLD_RENDER,
                client.getBusHolder("worldRender").getBus(ScriptType.CLIENT));
        assertSame(FabricClientEventBindings.POST_EFFECTS,
                client.getBusHolder("postEffects").getBus(ScriptType.CLIENT));

        assertInstanceOf(RenderRegistrationBusJS.class, FabricClientEventBindings.HUD_RENDER);
        assertInstanceOf(RenderRegistrationBusJS.class, FabricClientEventBindings.WORLD_RENDER);
        assertEquals(PostEffectEventJS.class, FabricClientEventBindings.POST_EFFECTS.eventType());

        for (var bus : List.of(
                FabricClientEventBindings.HUD_RENDER,
                FabricClientEventBindings.WORLD_RENDER,
                FabricClientEventBindings.POST_EFFECTS)) {
            assertEquals(ScriptType.CLIENT, bus.scriptType());
            assertFalse(bus.canDispatch());
        }
    }

    @Test
    void fabricPluginLoaderRegistersClientOnlyPostEffectPlugin() throws Exception {
        Field field = FabricPluginLoader.class.getDeclaredField("BUILTIN_PLUGINS");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<Class<?>> plugins = (List<Class<?>>) field.get(null);
        assertTrue(plugins.contains(NekoPostEffectPlugin.class),
                "FabricPluginLoader.BUILTIN_PLUGINS must include NekoPostEffectPlugin");

        RegisterNekoJSPlugin annotation = NekoPostEffectPlugin.class.getAnnotation(RegisterNekoJSPlugin.class);
        assertNotNull(annotation);
        assertTrue(annotation.clientOnly(), "NekoPostEffectPlugin must remain clientOnly=true");

        var clientBindings = new BindingRegistry.BindingRegistryImpl(ScriptType.CLIENT).scopedTo("nekojs");
        var serverBindings = new BindingRegistry.BindingRegistryImpl(ScriptType.SERVER).scopedTo("nekojs");
        var plugin = new NekoPostEffectPlugin();
        plugin.registerBinding(clientBindings);
        plugin.registerBinding(serverBindings);

        Binding binding = clientBindings.viewRegistered().get("PostEffects");
        assertNotNull(binding, "NekoPostEffectPlugin must register PostEffects for CLIENT scripts");
        assertEquals(PostEffectsJS.class, binding.valueType());
        assertNull(serverBindings.viewRegistered().get("PostEffects"),
                "NekoPostEffectPlugin must not register PostEffects for SERVER scripts");
    }

    @Test
    void fabricClientSetupRegistersDomainCollectorsAndAppliesInitialPostEffects() throws Exception {
        clearClientScripts();
        String chain = PostEffectChainJson.simpleBlitChainModern("minecraft:post/invert", null);
        Path clientDir = ScriptTypeEnv.scriptsDir(ScriptType.CLIENT);
        Files.createDirectories(clientDir);
        Files.writeString(clientDir.resolve("wave1b.js"), """
                const { ClientEvents } = require('nekojs:event/versioned');
                ClientEvents.postEffects(event => event.register('nekojs:fabric_setup_gray', { chainJson: '%s' }));
                ClientEvents.hudRender('fabric_hud', { layer: 'normal' }, ctx => ctx.add('fabric_hud'));
                """.formatted(chain));

        Map<String, EventGroup> groups = new LinkedHashMap<>();
        groups.put("ClientEvents", FabricClientEventBindings.CLIENT_EVENTS);
        var bridge = new DefaultScriptEventBridge(null);
        var runtime = new StubPluginRuntime(groups);
        bridge.setPluginRuntime(runtime);

        try (Engine engine = Engine.newBuilder().build()) {
            NekoJSPaths paths = NekoJSPaths.get();
            SandboxConfig config = new SandboxConfig(false, false, false, false, true, true, false, true);
            DefaultErrorTracker tracker = new DefaultErrorTracker(paths, config);
            NekoCoreContext core = new NekoCoreContext(engine, config, new ClassFilter(config), tracker);
            ScriptCompilerRegistry compilers = ScriptCompilerRegistry.createRuntimeRegistry();
            var cache = com.tkisor.nekojs.testfixture.NekoModuleTestFixtures.newCache(paths, compilers, config);
            var sandboxFactory = new NekoSandboxFactory(core, paths, compilers, runtime, cache);
            NekoRuntimeRoot root = new NekoRuntimeRoot(core, runtime, bridge, newPropertyRegistry(), sandboxFactory, cache);
            try {
                NekoJSFabricClient.registerClientDomainCollectors(root);
                assertInstanceOf(PostEffectDomainOwner.class, root.domainCollector(PostEffectDomainOwner.DOMAIN));
                assertInstanceOf(ClientRenderDomainOwner.class, root.domainCollector(ClientRenderDomainOwner.DOMAIN));
                root.createScriptManager(ScriptType.CLIENT).discoverScripts();

                NekoJSFabricClient.loadClientScriptsAndApplyInitialDomains(root);

                PostEffectDomainOwner owner = (PostEffectDomainOwner) root.domainCollector(PostEffectDomainOwner.DOMAIN);
                assertEquals(PostEffectDomainOwner.Outcome.APPLIED, owner.lastDiagnostics().outcome(),
                        "Fabric client startup must apply the initial post-effect plan after CLIENT load");
                assertTrue(PostEffectManager.hasDefinition(Identifier.parse("nekojs:fabric_setup_gray")));

                List<String> hudCalls = new ArrayList<>();
                ClientRenderRegistry.dispatchHud(ClientRenderRegistry.HudLayer.NORMAL, hudCalls, "gui");
                assertEquals(List.of("fabric_hud"), hudCalls);
            } finally {
                root.closeSilently();
            }
        }
    }

    @Test
    void serverLoadedFabricClassesDoNotLeakClientOnlyDescriptors() throws Exception {
        for (Class<?> serverLoaded : List.of(
                NekoJSFabricMod.class,
                FabricPluginLoader.class,
                NekoPostEffectPlugin.class)) {
            List<String> utf8Entries = readClassConstantPoolUtf8(serverLoaded);
            for (String entry : utf8Entries) {
                for (String forbidden : FORBIDDEN_SERVER_TOKENS) {
                    assertFalse(entry.contains(forbidden),
                            serverLoaded.getName() + " must not reference client-only symbol '" + forbidden
                                    + "' in constant pool entry: " + entry);
                }
            }
        }
    }

    @Test
    void fabricMixinAndAccessWidenerResourcesWirePostEffectsOnClientOnly() throws Exception {
        String sharedMixins = readResource("/nekojs-fabric-shared.mixins.json");
        int clientIndex = sharedMixins.indexOf("\"client\"");
        int shaderIndex = sharedMixins.indexOf("\"ShaderManagerMixin\"");
        assertTrue(clientIndex >= 0 && shaderIndex > clientIndex,
                "ShaderManagerMixin must be declared in the client array of nekojs-fabric-shared.mixins.json");

        String accessWidener = readResource("/nekojs-fabric.accesswidener");
        //? if >=26.3 {
        //String expectedMethod = "setSpectatedEntityPostEffect";
        //?} else {
        String expectedMethod = "setPostEffect";
        //?}
        assertTrue(accessWidener.contains(
                        "accessible method net/minecraft/client/renderer/GameRenderer " + expectedMethod + " (Lnet/minecraft/resources/Identifier;)V"),
                "nekojs-fabric.accesswidener must widen GameRenderer#" + expectedMethod);
    }

    private static String readResource(String path) throws IOException {
        try (InputStream stream = FabricClientRenderingAndPostEffectTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, "missing classpath resource: " + path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /// Reads every CONSTANT_Utf8 entry from the compiled classfile so client-only descriptors
    /// cannot silently slip into dedicated-server entrypoints.
    private static List<String> readClassConstantPoolUtf8(Class<?> type) throws IOException {
        String resource = "/" + type.getName().replace('.', '/') + ".class";
        byte[] bytes;
        try (InputStream stream = type.getResourceAsStream(resource)) {
            assertNotNull(stream, "missing classfile: " + resource);
            bytes = stream.readAllBytes();
        }
        List<String> strings = new ArrayList<>();
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            assertEquals(0xCAFEBABE, in.readInt());
            in.readUnsignedShort();
            in.readUnsignedShort();
            int count = in.readUnsignedShort();
            for (int i = 1; i < count; i++) {
                int tag = in.readUnsignedByte();
                switch (tag) {
                    case 1 -> strings.add(in.readUTF());
                    case 3, 4, 9, 10, 11, 12, 17, 18 -> in.skipBytes(4);
                    case 5, 6 -> {
                        in.skipBytes(8);
                        i++;
                    }
                    case 7, 8, 16, 19, 20 -> in.skipBytes(2);
                    case 15 -> in.skipBytes(3);
                    default -> throw new IllegalStateException("Unsupported constant pool tag " + tag + " in " + type.getName());
                }
            }
        }
        return strings;
    }

    private static void clearClientScripts() throws Exception {
        Path dir = ScriptTypeEnv.scriptsDir(ScriptType.CLIENT);
        Files.createDirectories(dir);
        try (var stream = Files.list(dir)) {
            for (Path path : stream.toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static ScriptPropertyRegistry newPropertyRegistry() {
        var impl = new ScriptPropertyRegistry.Impl();
        impl.register(ScriptProperty.AFTER);
        impl.register(ScriptProperty.MODLOADED);
        impl.register(ScriptProperty.DISABLE);
        impl.register(ScriptProperty.PRIORITY);
        impl.freeze();
        return impl;
    }

    private static final class StubPluginRuntime implements IPluginRuntime {
        private final Map<String, EventGroup> groups;

        StubPluginRuntime(Map<String, EventGroup> groups) {
            this.groups = groups;
        }

        @Override public Map<String, Binding> bindings(ScriptType type) { return Map.of(); }
        @Override public Map<String, EventGroup> eventGroups() { return groups; }

        @Override
        public List<com.tkisor.nekojs.api.event.ModuleEventGroup> moduleEventGroups() {
            var registry = new com.tkisor.nekojs.api.event.EventGroupRegistry.Impl().scopedTo("nekojs");
            groups.values().forEach(registry::register);
            return registry.moduleGroups();
        }

        @Override public List<com.tkisor.nekojs.api.JSTypeAdapter<?>> adapters() { return List.of(); }
        @Override public List<com.tkisor.nekojs.api.catalog.TypeDocCatalogEntry> typeDocs() { return List.of(); }
        @Override public List<com.tkisor.nekojs.api.catalog.ManualDeclarationCatalogEntry> manualDeclarations() { return List.of(); }
        @Override public Map<String, String> nodeModules() { return Map.of(); }
        @Override public Map<String, com.tkisor.nekojs.api.recipe.RecipeNamespaceEntry> recipeNamespaces() { return Map.of(); }
        @Override public void beforeRecipeLoading(com.tkisor.nekojs.api.recipe.RecipeLifecycleContext context) {}
        @Override public void afterRecipes(com.tkisor.nekojs.api.recipe.RecipeLifecycleContext context) {}
        @Override public void fireInit() {}
        @Override public void fireInitStartup() {}
        @Override public void fireAfterInit() {}
        @Override public void fireBeforeScriptsLoaded(ScriptType type) {}
        @Override public void fireAfterScriptsLoaded(ScriptType type) {}
        @Override public com.tkisor.nekojs.api.surface.ApiRuntimeView apiRuntime(com.tkisor.nekojs.api.surface.EnvironmentKey environment) { return null; }
        @Override public Object managedApiImplementation(com.tkisor.nekojs.api.surface.ApiSymbolId globalId) { return null; }
    }
}
*///?}
