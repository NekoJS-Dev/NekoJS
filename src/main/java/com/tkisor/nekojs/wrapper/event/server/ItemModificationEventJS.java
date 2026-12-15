// 26.x uses Holder.Reference#bindComponents. The 1.21.1 implementation lives under versions/1.21.1/src.
//? if >=26 {
package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.api.annotation.ScriptInternalConstructor;
import com.tkisor.nekojs.api.data.ValueConversionException;
import com.tkisor.nekojs.core.modification.ModificationCandidatePlan;
import com.tkisor.nekojs.core.modification.ModificationDeclaration;
import com.tkisor.nekojs.js.type_adapter.ParseIds;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import java.util.function.Consumer;

/// Server-side `ItemEvents.modification`. [#modify] collects declarations without
/// changing live [Item] instances. Each declaration starts from the item's baseline,
/// so the last declaration for an item replaces earlier ones.
///
/// Changes take effect at commit. If collection or validation fails, the entire
/// batch is rejected and existing values remain in effect.
///
/// ```js
/// import { ItemEvents } from "nekojs:event/versioned";
/// ItemEvents.modification(event => {
///     event.modify('minecraft:diamond', item => {
///         item.maxStackSize = 16;
///     });
/// });
/// ```
public class ItemModificationEventJS {

    private final ModificationCandidatePlan plan;
    private int declaredCount;

    /// @param plan collects declarations for the current batch
    @ScriptInternalConstructor
    public ItemModificationEventJS(ModificationCandidatePlan plan) {
        this.plan = plan;
    }

    /// Records one declaration through an [ItemModificationJS] view. A callback
    /// exception aborts collection. `item.maxStackSize = 16` and `item.setMaxStackSize(16)`
    /// use the same setter.
    ///
    /// @param itemId item ID, e.g. `minecraft:diamond` (namespace optional)
    /// @param modifier script function or Java `Consumer` that sets the properties
    /// @see ModificationViewSurface
    /// @see graal.graalvm.polyglot.proxy.ProxyObject
    public void modify(String itemId, Consumer<ItemModificationJS> modifier) {
        Identifier id = parseItemId(itemId);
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

    static Identifier parseItemId(String itemId) {
        if (itemId == null || itemId.isBlank()) {
            throw new IllegalArgumentException("Item id must not be empty");
        }
        try {
            return ParseIds.parseItemOrBlockId(itemId);
        } catch (ValueConversionException e) {
            throw new IllegalArgumentException("Invalid item id: " + itemId, e);
        }
    }

    // builtInRegistryHolder() has no non-deprecated equivalent for rebinding default components.
    @SuppressWarnings("deprecation")
    static void applyComponents(Item item, DataComponentMap components) {
        item.builtInRegistryHolder().bindComponents(components);
    }
}
//?}
