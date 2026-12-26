package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.api.recipe.RecipeFilter;
import com.tkisor.nekojs.wrapper.event.server.RecipeEventJS;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FabricRecipeInputFilterTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void removesSmithingTransformsByEachPresentInputOnly() {
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        for (String input : List.of("netherite_upgrade_smithing_template", "diamond_sword", "netherite_ingot")) {
            var event = new RecipeEventJS(Map.of(), registries);
            event.setJson("test:upgrade", """
                    {"type":"minecraft:smithing_transform","template":"minecraft:netherite_upgrade_smithing_template",
                     "base":"minecraft:diamond_sword","addition":"minecraft:netherite_ingot",
                     "result":{"id":"minecraft:netherite_sword"}}
                    """);
            event.setJson("test:base_only", """
                    {"type":"minecraft:smithing_transform","base":"minecraft:iron_sword",
                     "result":{"id":"minecraft:diamond_sword"}}
                    """);
            assertEquals(1, event.count(new RecipeFilter.ByInput("iron_sword")));
            assertEquals(0, event.count(new RecipeFilter.ByInput("netherite_sword")));
            event.remove(new RecipeFilter.ByInput(input));
            assertFalse(event.exists("test:upgrade"), input);
            assertTrue(event.exists("test:base_only"), input);
        }
    }
}
