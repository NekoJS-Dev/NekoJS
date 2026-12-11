package com.tkisor.nekojs.fabric.integration.jei;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.integration.jei.JeiStageVisibilityCoordinator;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.resources.Identifier;

/// Fabric JEI plugin delegating dynamic stage-gated item and recipe visibility to
/// [JeiStageVisibilityCoordinator].
@JeiPlugin
public final class FabricJeiStagePlugin implements IModPlugin {
    private static final Identifier ID = Identifier.fromNamespaceAndPath(NekoJS.MODID, "fabric_jei_stage_visibility");
    private static final JeiStageVisibilityCoordinator STAGE_VISIBILITY = new JeiStageVisibilityCoordinator();

    @Override
    public Identifier getPluginUid() {
        return ID;
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime runtime) {
        STAGE_VISIBILITY.onRuntimeAvailable(runtime);
    }

    @Override
    public void onRuntimeUnavailable() {
        STAGE_VISIBILITY.onRuntimeUnavailable();
    }
}
