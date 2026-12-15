package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.api.annotation.Doc;
import lombok.Getter;
import net.minecraft.core.RegistryAccess;

/// `ServerEvents.tagsUpdated` is a non-cancellable notification after tag loading.
/// Fabric exposes the boolean `shouldUpdateStaticData` rather than NeoForge's
/// detailed update cause.
@Doc("Fired after tags have been (re)loaded on the server.")
@Getter
public class TagUpdatedEventJS {

    @Doc("The registry access holding the updated tags.")
    private final RegistryAccess registries;

    @Doc("Whether the tag contents actually changed (fabric semantics).")
    private final boolean shouldUpdateStaticData;

    public TagUpdatedEventJS(RegistryAccess registries, boolean shouldUpdateStaticData) {
        this.registries = registries;
        this.shouldUpdateStaticData = shouldUpdateStaticData;
    }
}
