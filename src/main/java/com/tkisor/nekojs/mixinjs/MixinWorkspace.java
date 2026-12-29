package com.tkisor.nekojs.mixinjs;

import com.tkisor.nekojs.core.mixin.MixinCarriers;
import com.tkisor.nekojs.core.mixin.tool.MixinPreparation;
import com.tkisor.nekojs.core.module.LanguagePipelineSelection;
import com.tkisor.nekojs.platform.Platform;

/// Owns next-launch MixinJS preparation on modern NeoForge and Fabric nodes, before any script
/// generation or runtime root is created.
public final class MixinWorkspace {
    private MixinWorkspace() {}

    public static void prepare(LanguagePipelineSelection pipelines) {
        var platform = Platform.instance();
        if (!platform.isMixinJsEnabled()) return;
        try {
            boolean restart = MixinPreparation.prepare(platform.getGameDir(), MixinCarriers.currentProfile(),
                    platform.isDevelopment(), MixinCarriers.readAdmittedForPreparation(), name -> {
                        String resource = name.replace('.', '/') + ".class";
                        try (var input = MixinWorkspace.class.getClassLoader().getResourceAsStream(resource)) {
                            if (input == null) throw new IllegalArgumentException("[NEKO-4090] Mixin target bytecode is unavailable: " + name);
                            return input.readAllBytes();
                        }
                    }, pipelines);
            if (restart) throw new IllegalStateException("[NEKO-4090] Managed MixinJS library updated; restart Minecraft before scripts can load");
        } catch (Exception failure) {
            throw new IllegalStateException("[NEKO-4090] MixinJS workspace preparation stopped startup: " + failure.getMessage(), failure);
        }
    }
}
