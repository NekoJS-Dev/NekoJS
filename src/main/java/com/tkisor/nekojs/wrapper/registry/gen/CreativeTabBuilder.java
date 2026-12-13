package com.tkisor.nekojs.wrapper.registry.gen;
//~ mc_legacy_api

import com.tkisor.nekojs.js.type_adapter.ItemStackAdapter;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

/// Builds a creative tab whose entries are resolved each time `displayItems` runs.
///
/// ```js
/// import { StartupEvents } from "nekojs:event/versioned";
///
/// StartupEvents.registry("creative_mode_tab", event => {
///   event.create("mymod:main", tab => {
///     tab.title = "My Mod";
///     tab.icon = "mymod:ruby";
///     tab.add("mymod:ruby");
///   });
/// });
/// ```
public class CreativeTabBuilder extends RegistryObjectBuilder<CreativeModeTab> {

    private String title = "NekoJS";
    private Object icon = null;

    /// Item IDs or stacks, including entries added after registration.
    private final List<Object> items = new ArrayList<>();

    public CreativeTabBuilder(Identifier id) {
        super(id);
    }

    /** Title; null or blank falls back to 'NekoJS'. The setter normalizes the value on write. */
    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title == null || title.isBlank() ? "NekoJS" : title;
    }

    /** Icon: an item id string or an ItemStack; null falls back to the barrier icon. */
    public Object getIcon() {
        return icon;
    }

    public void setIcon(Object icon) {
        this.icon = icon;
    }

    /** Adds an entry: an item id string or an ItemStack. */
    public void add(Object item) {
        if (item != null) {
            items.add(item);
        }
    }

    @Override
    public CreativeModeTab build() {
        // Defer stack creation until Fabric has bound item components. The icon value
        // is captured here, but the display callback reads the current entry list.
        final Object iconValue = icon;
        CreativeModeTab.Builder tabBuilder;
//? if neoforge {
        tabBuilder = CreativeModeTab.builder();
//?} else {
/*        tabBuilder = net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab.builder();
*///?}
        return tabBuilder
                .title(Component.literal(title))
                .icon(() -> {
                    ItemStack stack = resolveStack(iconValue);
                    return stack != null ? stack : new ItemStack(Items.BARRIER);
                })
                .displayItems((parameters, output) -> {
                    for (Object item : items) {
                        ItemStack stack = resolveStack(item);
                        if (stack != null) {
                            output.accept(stack);
                        }
                    }
                })
                .build();
    }

    private static ItemStack resolveStack(Object value) {
        if (value instanceof ItemStack stack) {
            return stack;
        }
        if (value instanceof String itemId) {
            return ItemStackAdapter.stringToItemStack(itemId);
        }
        return null;
    }
}
