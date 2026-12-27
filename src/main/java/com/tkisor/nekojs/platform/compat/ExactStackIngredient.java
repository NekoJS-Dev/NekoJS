//? if >=26 {
package com.tkisor.nekojs.platform.compat;

import com.mojang.serialization.MapCodec;
import com.tkisor.nekojs.NekoJS;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.display.SlotDisplay;
//? if neoforge {
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.crafting.ICustomIngredient;
import net.neoforged.neoforge.common.crafting.IngredientType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
//?} else {
/*import net.fabricmc.fabric.api.recipe.v1.ingredient.CustomIngredient;
import net.fabricmc.fabric.api.recipe.v1.ingredient.CustomIngredientSerializer;
import net.minecraft.resources.Identifier;
*///?}

/// Stores only the template patch. Fabric's native components ingredient matches a subset.
/// NeoForge's exhaustive ingredient needs every default component, including holder sets
/// whose registry owner can differ from the one used to encode a recipe during reload.
//? if neoforge {
public record ExactStackIngredient(ItemStackTemplate template) implements ICustomIngredient {
//?} else {
/*public record ExactStackIngredient(ItemStackTemplate template) implements CustomIngredient {
*///?}
    private static final String ID = "exact_stack";
    private static final MapCodec<ExactStackIngredient> CODEC = ItemStackTemplate.CODEC.fieldOf("stack")
            .xmap(ExactStackIngredient::new, ExactStackIngredient::template);
    private static final StreamCodec<RegistryFriendlyByteBuf, ExactStackIngredient> STREAM_CODEC =
            ItemStackTemplate.STREAM_CODEC.map(ExactStackIngredient::new, ExactStackIngredient::template);

    public static Ingredient of(ItemStack stack) {
        return new ExactStackIngredient(new ItemStackTemplate(stack.getItem(), stack.getComponentsPatch())).toVanilla();
    }

    @Override
    public boolean test(ItemStack stack) {
        // Stacks of the same item share defaults. Compare the complete patch, including removals.
        return !stack.isEmpty() && stack.typeHolder().equals(template.item())
                && stack.getComponentsPatch().equals(template.components());
    }

    @Override
    public Stream<Holder<Item>> items() {
        return Stream.of(template.item());
    }

    @Override
    public SlotDisplay display() {
        return new SlotDisplay.ItemStackSlotDisplay(template);
    }

//? if neoforge {
    private static final IngredientType<ExactStackIngredient> TYPE = new IngredientType<>(CODEC, STREAM_CODEC);

    public static void register(IEventBus modBus) {
        var types = DeferredRegister.create(NeoForgeRegistries.INGREDIENT_TYPES, NekoJS.MODID);
        types.register(ID, () -> TYPE);
        types.register(modBus);
    }

    @Override
    public boolean isSimple() {
        return false;
    }

    @Override
    public IngredientType<ExactStackIngredient> getType() {
        return TYPE;
    }
//?} else {
/*    private static final CustomIngredientSerializer<ExactStackIngredient> SERIALIZER = new CustomIngredientSerializer<>() {
        @Override
        public Identifier getIdentifier() {
            return Identifier.fromNamespaceAndPath(NekoJS.MODID, ID);
        }

        @Override
        public MapCodec<ExactStackIngredient> getCodec() {
            return CODEC;
        }

        @Override
        public StreamCodec<RegistryFriendlyByteBuf, ExactStackIngredient> getStreamCodec() {
            return STREAM_CODEC;
        }
    };

    public static void register() {
        CustomIngredientSerializer.register(SERIALIZER);
    }

    @Override
    public boolean requiresTesting() {
        return true;
    }

    @Override
    public CustomIngredientSerializer<ExactStackIngredient> getSerializer() {
        return SERIALIZER;
    }
*///?}
}
//?}
