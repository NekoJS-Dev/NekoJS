package com.tkisor.nekojs.resource;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.recipe.RecipeJsonTypeCatalog;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionJsonLoader;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionRegistry;
//? if neoforge {
import com.tkisor.nekojs.platform.compat.McRecipeConditions;
//?}
import java.io.Reader;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

/** Reads data-driven recipe type definitions from the selected server packs. */
public final class RecipeTypeDefinitionResources {
    private static final FileToIdConverter FILES = FileToIdConverter.json("nekojs/recipe_types");

    private RecipeTypeDefinitionResources() {}

    public static RecipeTypeDefinitionRegistry load(ResourceManager manager) {
        var definitions = RecipeTypeDefinitionRegistry.builder();
        for (var entry : FILES.listMatchingResources(manager).entrySet()) {
            var resourceId = entry.getKey();
            try (Reader reader = entry.getValue().openAsReader()) {
                var id = FILES.fileToId(resourceId);
                var json = JsonParser.parseReader(reader).getAsJsonObject();
                definitions.add(RecipeTypeDefinitionJsonLoader.parse(id.getNamespace(), id.getPath(), json));
            } catch (Exception failure) {
                NekoJS.LOGGER.error("[NEKO-5004] Skipped unreadable or invalid recipe type definition {}", resourceId, failure);
            }
        }
        return definitions.build();
    }

    /// Lets a loader's recipe manager publish its prepared definitions at resource binding.
    public interface Prepared {
        /// Loads definitions from the incoming server resource manager on MC 26.3+ where `RecipeManager`
        /// is no longer a `SimplePreparableReloadListener`.
        default void nekojs$prepareDataPackSchemas(ResourceManager manager) {}

        void nekojs$publishDataPackSchemas();
    }

    /// Index the serializer, which may come from a different namespace than the recipe file.
    public static void publishJsonTypes(Iterable<JsonElement> sources) {
        Map<String, Set<String>> types = new HashMap<>();
        for (JsonElement json : sources) {
            //? if neoforge {
            json = McRecipeConditions.recipeBody(json);
            //?}
            if (json == null || !json.isJsonObject()) continue;
            JsonElement type = json.getAsJsonObject().get("type");
            if (type == null || !type.isJsonPrimitive() || !type.getAsJsonPrimitive().isString()) continue;
            Identifier id = Identifier.tryParse(type.getAsString());
            if (id == null || id.getPath().isEmpty()) continue;
            types.computeIfAbsent(id.getNamespace(), ignored -> new HashSet<>()).add(id.getPath());
        }
        RecipeJsonTypeCatalog.setCatalog(types);
    }

    /// Exposes the manager's raw recipe cache at resource binding, before scripts run.
    public interface RecipeSourceCache {
        /// MC 26.3+ no longer prepares recipe JSON through a reload listener.
        default void nekojs$prepareRecipeSources(ResourceManager manager) {}

        void nekojs$publishJsonTypes();
    }
}
