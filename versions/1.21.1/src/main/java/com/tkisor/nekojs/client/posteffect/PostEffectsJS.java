// The 1.21.1 Probe baseline checks version-specific @Doc and @Param text.
package com.tkisor.nekojs.client.posteffect;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;
import com.tkisor.nekojs.api.data.Binding;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import java.util.ArrayList;
import java.util.List;

/// Client scripts can activate effects backed by `shaders/post` resources at runtime.
/// Definitions from `ClientEvents.postEffects` take effect only when their generation
/// commits. Declaring an ID does not supply the resource required for activation.
@Doc("Client-side post effects: runtime set/clear/toggle/current plus read-only queries for effects declared through ClientEvents.postEffects.")
public final class PostEffectsJS implements Binding {

    /// Built-in effect IDs for `set` and `toggle`.
    @Doc("Vanilla preset effect ids usable with set/toggle: minecraft:invert, minecraft:spider, minecraft:creeper, minecraft:blur, minecraft:entity_outline, minecraft:transparency.")
    public static final List<String> PRESETS = List.of(
            "minecraft:invert",
            "minecraft:spider",
            "minecraft:creeper",
            "minecraft:blur",
            "minecraft:entity_outline",
            "minecraft:transparency"
    );

    @Override
    public String name() {
        return "PostEffects";
    }

    @Override
    public Object value() {
        return this;
    }

    /** Activates the effect on the client thread. Declaration-only ids warn and return false. */
    @Doc("Activates a post effect (e.g. 'minecraft:invert'); executed on the client thread.")
    @Param(name = "id", value = "effect id; must exist as a shaders/post chain resource")
    @Return("true when accepted")
    public boolean set(String id) {
        ResourceLocation effectId = ResourceLocation.tryParse(id == null ? "" : id);
        return effectId != null && PostEffectManager.set(effectId);
    }

    /** Deactivates the active post effect. */
    @Doc("Clears the active post effect.")
    @Return("true")
    public boolean clear() {
        return PostEffectManager.clear();
    }

    /** Toggles: activates {@code id} when idle or different, clears when {@code id} is active. */
    @Doc("Toggles a post effect: set when idle/different, clear when it is already active.")
    @Param(name = "id", value = "effect id")
    @Return("true when accepted")
    public boolean toggle(String id) {
        ResourceLocation effectId = ResourceLocation.tryParse(id == null ? "" : id);
        return effectId != null && PostEffectManager.toggle(effectId);
    }

    /** Currently active effect id, or null. */
    @Doc("Returns the id last activated through this binding, or null when none is active.")
    @Return("effect id string or null")
    @Nullable
    public String current() {
        ResourceLocation current = PostEffectManager.current();
        return current == null ? null : current.toString();
    }

    /// Returns whether the client renderer has an active effect.
    @Doc("Returns whether a post effect is currently applied.")
    @Return("true when GameRenderer.effectActive is set")
    public boolean isActive() {
        return PostEffectManager.isActive();
    }

    /// Checks for a definition in the active generation, not resource availability.
    @Doc("Returns whether the active declaration generation installed a definition for the id.")
    @Param(name = "id", value = "effect id")
    @Return("true when declared through ClientEvents.postEffects by the active generation")
    public boolean hasDefinition(String id) {
        ResourceLocation effectId = ResourceLocation.tryParse(id == null ? "" : id);
        return effectId != null && PostEffectManager.hasDefinition(effectId);
    }

    /// Returns a sorted snapshot of the current generation's effect IDs.
    @Doc("Lists the effect ids installed by the active declaration generation.")
    @Return("effect id list")
    public List<String> installed() {
        List<String> ids = new ArrayList<>();
        PostEffectManager.installedDefinitions().keySet().forEach(id -> ids.add(id.toString()));
        ids.sort(String::compareTo);
        return ids;
    }

    /// Returns the generation that installed the active definitions, or `-1` before the first commit.
    @Doc("Returns the client generation that installed the active post-effect declarations (-1 when none).")
    @Return("generation number")
    public long activeGeneration() {
        return PostEffectManager.activeGeneration();
    }

    /// Checks for a `shaders/post` chain in the active resource packs.
    @Doc("Returns whether the effect exists as a shaders/post chain resource in the active resource packs (activatable without mixins).")
    @Param(name = "id", value = "effect id")
    @Return("true when resource-backed")
    public boolean isAvailable(String id) {
        ResourceLocation effectId = ResourceLocation.tryParse(id == null ? "" : id);
        return effectId != null && PostEffectManager.isResourceAvailable(effectId);
    }

    /** Vanilla preset ids usable with set/toggle. */
    @Doc("Lists vanilla preset ids usable with set/toggle.")
    @Return("preset id list")
    public List<String> presets() {
        return new ArrayList<>(PRESETS);
    }
}
