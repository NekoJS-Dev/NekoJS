//? if fabric {
/*package com.tkisor.nekojs.fabric.mixin;

import com.tkisor.nekojs.api.recipe.definition.MinecraftRecipeSchemaScanner;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionRegistry;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionStorage;
import com.tkisor.nekojs.resource.RecipeTypeDefinitionResources;
import net.minecraft.server.packs.resources.ResourceManager;
//? if <26.3 {
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.item.crafting.RecipeMap;
//?}
import net.minecraft.world.item.crafting.RecipeManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
//? if <26.3 {
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
//?}

/// Keeps data-pack recipe schema definitions with the incoming [RecipeManager] until the server
/// binds those resources.
///
/// On MC 26.3+, `RecipeManager` is no longer a `SimplePreparableReloadListener`, so
/// `ReloadableServerResourcesMixin` invokes [#nekojs$prepareDataPackSchemas(ResourceManager)]
/// during `ReloadableServerResources#loadResources`.
@Mixin(RecipeManager.class)
public abstract class RecipeSchemaResourcesMixin implements RecipeTypeDefinitionResources.Prepared {
    @Unique
    private RecipeTypeDefinitionRegistry nekojs$dataPackSchemas = RecipeTypeDefinitionRegistry.EMPTY;

    //? if >=26.3 {
    //@Unique
    //@Override
    //public void nekojs$prepareDataPackSchemas(ResourceManager manager) {
    //    this.nekojs$dataPackSchemas = RecipeTypeDefinitionResources.load(manager);
    //}
    //?} else {
    @Inject(method = "prepare(Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)Lnet/minecraft/world/item/crafting/RecipeMap;", at = @At("HEAD"))
    private void nekojs$prepareDataPackSchemas(ResourceManager manager, ProfilerFiller profiler,
                                               CallbackInfoReturnable<RecipeMap> callback) {
        this.nekojs$dataPackSchemas = RecipeTypeDefinitionResources.load(manager);
    }
    //?}

    @Unique
    @Override
    public void nekojs$publishDataPackSchemas() {
        MinecraftRecipeSchemaScanner.install();
        RecipeTypeDefinitionStorage.replace(this.nekojs$dataPackSchemas);
    }
}
*///?}
