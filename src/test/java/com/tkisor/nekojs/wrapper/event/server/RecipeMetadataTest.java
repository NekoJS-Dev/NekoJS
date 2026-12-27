package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.recipe.RecipeFilter;
import com.tkisor.nekojs.core.stage.gate.InlineRecipeStageRegistry;
//? if >=26 {
import com.tkisor.nekojs.api.recipe.IngredientActionRegistry;
import net.minecraft.resources.Identifier;
import java.util.HashMap;
//?}
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class RecipeMetadataTest {
    private static final List<Consumer<RecipeEventJS>> DELETE = List.of(
            event -> event.get("test:second").remove(),
            event -> event.removeById("test:second"),
            event -> event.remove(new RecipeFilter.ById("test:second")));

    @Test
    void renamesMoveStagesAndIdReuseStartsWithoutAStage() {
        for (var delete : DELETE) {
            var stages = new InlineRecipeStageRegistry();
            InlineRecipeStageRegistry.withDraft(stages, () -> {
                var event = new RecipeEventJS(Map.of(), null);
                event.builder("test:demo").stage("bronze").id("test:first");
                event.get("test:first").id("test:second");
                assertFalse(stages.snapshot().containsKey(NekoId.resource("test:first")));
                assertEquals("bronze", stages.snapshot().get(NekoId.resource("test:second")).stage());
                delete.accept(event);
                event.builder("test:other").id("test:second");
                assertTrue(stages.snapshot().isEmpty());
                return null;
            });
        }
    }

    //? if >=26 {
    @Test
    void removingByEntryIdOrFilterDiscardsOnlyThatRecipesActions() {
        for (var delete : DELETE) {
            var actions = new HashMap<Identifier, List<IngredientActionRegistry.Action>>();
            IngredientActionRegistry.withDraft(actions, () -> {
                var event = new RecipeEventJS(Map.of(), null);
                event.builder("test:demo").id("test:first");
                var action = new IngredientActionRegistry.Action(IngredientActionRegistry.Kind.KEEP, null, 1, null);
                IngredientActionRegistry.record(Identifier.parse("test:first"), action);
                IngredientActionRegistry.record(Identifier.parse("test:other"), action);
                event.get("test:first").id("test:second");
                assertEquals(List.of(action), actions.get(Identifier.parse("test:second")));
                delete.accept(event);
                event.builder("test:replacement").id("test:second");
                assertEquals(Map.of(Identifier.parse("test:other"), List.of(action)), actions);
                return null;
            });
        }
    }
    //?}
}
