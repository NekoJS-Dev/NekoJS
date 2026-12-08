package com.tkisor.nekujs;

import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.api.recipe.RecipeSchemaRegister;
import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.BindingRegistry;
import com.tkisor.nekojs.api.data.JSTypeAdapterRegistry;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekujs.bridge.LegacyItemPredicateAdapter;
import com.tkisor.nekujs.bridge.LegacyRuntimeBridge;
import com.tkisor.nekujs.bridge.LegacyTickDurationAdapter;


/** Publishes legacy plugin contributions through the existing NekoJS collection and lifecycle hooks. */
@RegisterNekoJSPlugin
public final class NekuJSPlugin implements NekoJSPlugin {
    private LegacyRuntimeBridge legacy;

    private LegacyRuntimeBridge legacy() {
        if (legacy == null) legacy = new LegacyRuntimeBridge();
        return legacy;
    }

    @Override
    public void registerEvents(EventGroupRegistry registry) {
        legacy().registerEvents(registry, false);
    }

    @Override
    public void registerClientEvents(EventGroupRegistry registry) {
        legacy().registerEvents(registry, true);
    }

    @Override
    public void registerBinding(BindingRegistry registry) {
        if (registry.scriptType() != ScriptType.TEST) legacy().registerBindings(registry);
    }

    @Override
    public void registerAdapters(JSTypeAdapterRegistry registry) {
        registry.register(new LegacyItemPredicateAdapter());
        registry.register(new LegacyTickDurationAdapter());
        legacy().registerAdapters(registry);
    }

    @Override public void init() { legacy().init(); }
    @Override public void initStartup() { legacy().initStartup(); }
    @Override public void afterInit() { legacy().afterInit(); }

    @Override
    public void registerRecipeSchemas(RecipeSchemaRegister registry) {
        legacy().registerRecipeSchemas(registry);
    }
}
