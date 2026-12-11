package com.tkisor.nekojs.fabric.mixin;

import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionRegistry;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionStorage;
import com.tkisor.nekojs.resource.RecipeTypeDefinitionResources;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.crafting.RecipeManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/// Fabric 26.3 recipe schema holder attached to [RecipeManager].
///
/// On MC 26.3+, `RecipeManager` is no longer a `SimplePreparableReloadListener`, so
/// `ReloadableServerResourcesMixin` invokes [#nekojs$prepareDataPackSchemas(ResourceManager)]
/// during `ReloadableServerResources#loadResources`.
@Mixin(RecipeManager.class)
public abstract class RecipeSchemaResourcesMixin implements RecipeTypeDefinitionResources.Prepared {
    @Unique
    private RecipeTypeDefinitionRegistry nekojs$dataPackSchemas = RecipeTypeDefinitionRegistry.EMPTY;

    @Unique
    @Override
    public void nekojs$prepareDataPackSchemas(ResourceManager manager) {
        this.nekojs$dataPackSchemas = RecipeTypeDefinitionResources.load(manager);
    }

    @Unique
    @Override
    public void nekojs$publishDataPackSchemas() {
        RecipeTypeDefinitionStorage.replace(this.nekojs$dataPackSchemas);
    }
}
