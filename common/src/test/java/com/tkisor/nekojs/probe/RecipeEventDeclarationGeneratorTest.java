package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.testfixture.TestPlatformInit;
import com.tkisor.nekojs.probe.backend.typescript.RecipeEventDeclarationGenerator;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.catalog.RecipeHandlerMethodEntry;
import com.tkisor.nekojs.api.catalog.RecipeNamespaceCatalogEntry;
import com.tkisor.nekojs.api.catalog.RecipeSchemaTypeEntry;
import com.tkisor.nekojs.api.recipe.RecipeFieldRoles;
import com.tkisor.nekojs.api.recipe.definition.RecipeFieldDefinition;
import com.tkisor.nekojs.api.recipe.definition.RecipeFieldKind;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinition;
import com.tkisor.nekojs.platform.IModInfo;
import com.tkisor.nekojs.platform.IPlatform;
import com.tkisor.nekojs.platform.Platform;
import com.tkisor.nekojs.probe.types.TypeAliasRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/// Recipe declarations must use the host platform's package names and import each type once.
class RecipeEventDeclarationGeneratorTest {

    /// Switches schema package names without changing the platform of subsequent tests.
    private static final class StubPlatform implements IPlatform {
        private final boolean legacy12;
        StubPlatform(boolean legacy12) { this.legacy12 = legacy12; }

        @Override public boolean isClient() { return false; }
        @Override public boolean isDevelopment() { return true; }
        @Override public String getMcVersion() { return "0.0.0"; }
        @Override public Path getGameDir() { return TestPlatformInit.defaultGameDir(); }
        @Override public Map<String, IModInfo> getMods() { return Map.of(); }
        @Override public IModInfo getInfo(String modID) { return null; }
        @Override public String getLoaderId() { return "test"; }
        @Override public String getLoaderVersion() { return "0.0.0"; }

        @Override
        public String recipeFieldKindPackage(RecipeFieldKind kind) {
            if (!legacy12) return IPlatform.super.recipeFieldKindPackage(kind);
            return switch (kind) {
                case INGREDIENT -> "net.minecraft.item.crafting";
                case ITEM_STACK -> "net.minecraft.item";
                default -> IPlatform.super.recipeFieldKindPackage(kind);
            };
        }
    }

    private Field platformField;
    private IPlatform previousPlatform;

    private void setPlatform(boolean legacy12) throws ReflectiveOperationException {
        platformField = Platform.class.getDeclaredField("INSTANCE");
        platformField.setAccessible(true);
        previousPlatform = (IPlatform) platformField.get(null);
        platformField.set(null, new StubPlatform(legacy12));
    }

    @AfterEach
    void restorePlatform() throws IllegalAccessException {
        platformField.set(null, previousPlatform);
    }

    /// Combines platform-mapped schema fields with a handler that specifies its own package.
    private static RecipeNamespaceCatalogEntry mixedNamespace(String ns, String itemStackFqn) {
        RecipeFieldDefinition input = new RecipeFieldDefinition("input", "input", RecipeFieldKind.INGREDIENT,
                false, false, null, RecipeFieldRoles.roleOfName("input"));
        RecipeFieldDefinition result = new RecipeFieldDefinition("result", "result", RecipeFieldKind.ITEM_STACK,
                false, false, null, RecipeFieldRoles.roleOfName("result"));
        RecipeTypeDefinition def = new RecipeTypeDefinition(ns, "machine", ns + ":machine", ns + "_machine",
                List.of(List.of("input", "result")), Map.of("input", input, "result", result), List.of("result"));
        RecipeHandlerMethodEntry craft = new RecipeHandlerMethodEntry("craft",
                List.of(new RecipeHandlerMethodEntry.HandlerParam("output", "ItemStack", itemStackFqn,
                        itemStackFqn, false)), 1);
        return new RecipeNamespaceCatalogEntry(ns, RecipeEventDeclarationGeneratorTest.class,
                List.of("machine", "craft"), true, List.of(), List.of(craft),
                List.of(RecipeSchemaTypeEntry.from(def)));
    }

    @Test
    void legacy12PlatformMapsSchemaKindsToItemPackages() throws ReflectiveOperationException {
        setPlatform(true);
        String out = new RecipeEventDeclarationGenerator(new TypeAliasRegistry())
                .generate(List.of(mixedNamespace("testmod", "net.minecraft.item.ItemStack")), ScriptType.SERVER);

        // The handler and schema refer to the same type.
        assertEquals(1, out.lines().filter(l -> l.contains("from \"java:net/minecraft/item\"")).count(),
                "ItemStack 只应 import 一次且来自 net.minecraft.item\n" + out);
        assertEquals(1, out.lines().filter(l -> l.contains("from \"java:net/minecraft/item/crafting\"")).count(),
                "Ingredient 只应 import 一次且来自 net.minecraft.item.crafting\n" + out);
        assertFalse(out.contains("world/item"), "1.12.2 平台不得出现 NeoForge 包路径\n" + out);
    }

    @Test
    void defaultPlatformUsesNeoForgePackagePaths() throws ReflectiveOperationException {
        setPlatform(false);
        String out = new RecipeEventDeclarationGenerator(new TypeAliasRegistry())
                .generate(List.of(mixedNamespace("testmod", "net.minecraft.world.item.ItemStack")), ScriptType.SERVER);

        assertEquals(1, out.lines().filter(l -> l.contains("from \"java:net/minecraft/world/item\"")).count(),
                "默认平台（NeoForge）应为 world.item 包且只 import 一次\n" + out);
        assertEquals(1, out.lines().filter(l -> l.contains("from \"java:net/minecraft/world/item/crafting\"")).count());
        assertTrue(out.contains("export class Testmod$Machine extends $RecipeJsonBuilder"));
        assertTrue(out.contains("input(input: $Ingredient_): this;"));
    }
}
