package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.bindings.event.ItemEvents;
import com.tkisor.nekojs.api.annotation.ScriptInternalConstructor;
import com.tkisor.nekojs.core.modification.ModificationCandidatePlan;
import com.tkisor.nekojs.core.modification.ModificationDeclaration;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import java.lang.reflect.Field;
import java.util.function.Consumer;

/// `ItemEvents.modification` records changes in a [ModificationCandidatePlan].
/// The adapter applies them to items only at commit.
public class ItemModificationEventJS {

    private final ModificationCandidatePlan plan;
    private int declaredCount;

    private static final Field COMPONENTS_FIELD = componentsField();

    /// @param plan the candidate plan for this generation
    @ScriptInternalConstructor
    public ItemModificationEventJS(ModificationCandidatePlan plan) {
        this.plan = plan;
    }

    /// Records the callback's changes only if it returns normally. Exceptions propagate to the collector.
    ///
    /// @param itemId item ID, e.g. `minecraft:diamond`; the namespace defaults to `minecraft`
    /// @param modifier property callback supplied as a script function or Java [Consumer]
    public void modify(String itemId, Consumer<ItemModificationJS> modifier) {
        ResourceLocation id = parseItemId(itemId);
        Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
        if (item == null) {
            throw new IllegalArgumentException("Unknown item: " + itemId);
        }
        if (modifier == null) {
            throw new IllegalArgumentException("Modifier must not be null");
        }
        ItemModificationJS view = new ItemModificationJS();
        modifier.accept(view);
        plan.add(new ModificationDeclaration("item", id.toString(), view.normalizedProperties(), null));
        declaredCount++;
    }

    /** Number of declarations recorded so far during this event. */
    public int getModifiedCount() {
        return declaredCount;
    }

    static ResourceLocation parseItemId(String itemId) {
        if (itemId == null || itemId.isBlank()) {
            throw new IllegalArgumentException("Item id must not be empty");
        }
        String id = itemId.trim();
        if (!id.contains(":")) {
            id = "minecraft:" + id;
        }
        ResourceLocation location = ResourceLocation.tryParse(id);
        if (location == null) {
            throw new IllegalArgumentException("Invalid item id: " + itemId);
        }
        return location;
    }

    static void applyComponents(Item item, DataComponentMap components) {
        try {
            COMPONENTS_FIELD.set(item, components);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Failed to write item components of " + BuiltInRegistries.ITEM.getKey(item), e);
        }
    }

    private static Field componentsField() {
        try {
            Field field = Item.class.getDeclaredField("components");
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }
}
