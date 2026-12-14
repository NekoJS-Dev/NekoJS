package com.tkisor.nekojs.integration.jei;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.bindings.event.RecipeViewerEvents;
import com.tkisor.nekojs.core.plugin.ClientEventsPoint;
import com.tkisor.nekojs.core.plugin.EventsPoint;

/// Only the NeoForge JEI integration posts [RecipeViewerEvents].
@RegisterNekoJSPlugin(clientOnly = true, requiredMods = {"jei", "neoforge"})
public class RecipeViewerEventsPlugin implements NekoJSPlugin, EventsPoint.Contributor, ClientEventsPoint.Contributor {

    @Override
    public void registerClientEvents(EventGroupRegistry registry) {
        registry.register(RecipeViewerEvents.GROUP);
    }
}
