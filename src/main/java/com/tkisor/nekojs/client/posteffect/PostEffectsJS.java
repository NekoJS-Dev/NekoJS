// Keep behavior aligned with 1.21.1, but preserve the version-specific @Doc
// and @Param text checked by the probe declaration snapshots.
package com.tkisor.nekojs.client.posteffect;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;
import com.tkisor.nekojs.api.data.Binding;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;
import java.util.ArrayList;
import java.util.List;

/// Client scripts use `PostEffects` to set, clear or toggle resource-backed effects
/// on the client thread, including [#PRESETS]. These operations do not wait for a reload.
///
/// Declare chains through `ClientEvents.postEffects` with `event.register` or
/// `event.unregister`. Declarations take effect at commit. [#hasDefinition],
/// [#installed()] and [#activeGeneration()] report the committed definitions.
@Doc("Client-side post effects: runtime set/clear/toggle/current plus read-only queries for effects declared through ClientEvents.postEffects.")
public final class PostEffectsJS implements Binding {

    /** Vanilla preset ids usable with {@link #set} on every supported version. */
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
    @Param(name = "id", value = "effect id; must exist as a post_effect resource")
    @Return("true when accepted")
    public boolean set(String id) {
        Identifier effectId = Identifier.tryParse(id == null ? "" : id);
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
        Identifier effectId = Identifier.tryParse(id == null ? "" : id);
        return effectId != null && PostEffectManager.toggle(effectId);
    }

    /** Currently active effect id, or null. */
    @Doc("Returns the currently active effect id, or null when none is active.")
    @Return("effect id string or null")
    @Nullable
    public String current() {
        Identifier current = PostEffectManager.current();
        return current == null ? null : current.toString();
    }

    /// Reports whether the renderer is applying a post effect.
    @Doc("Returns whether a post effect is currently applied.")
    @Return("true when GameRenderer.effectActive is set")
    public boolean isActive() {
        return PostEffectManager.isActive();
    }

    /// Returns `true` only for an ID installed by the active declaration generation.
    @Doc("Returns whether the active declaration generation installed a definition for the id.")
    @Param(name = "id", value = "effect id")
    @Return("true when declared through ClientEvents.postEffects by the active generation")
    public boolean hasDefinition(String id) {
        Identifier effectId = Identifier.tryParse(id == null ? "" : id);
        return effectId != null && PostEffectManager.hasDefinition(effectId);
    }

    /// Returns a sorted copy of the effect IDs installed by the active generation.
    @Doc("Lists the effect ids installed by the active declaration generation.")
    @Return("effect id list")
    public List<String> installed() {
        List<String> ids = new ArrayList<>();
        PostEffectManager.installedDefinitions().keySet().forEach(id -> ids.add(id.toString()));
        ids.sort(String::compareTo);
        return ids;
    }

    /// The client generation that installed the declarations, or `-1` before the first commit.
    @Doc("Returns the client generation that installed the active post-effect declarations (-1 when none).")
    @Return("generation number")
    public long activeGeneration() {
        return PostEffectManager.activeGeneration();
    }

    /** Whether the effect exists as a post_effect resource (activatable in v1). */
    @Doc("Returns whether the effect exists as a post_effect resource in the active resource packs (activatable without mixins).")
    @Param(name = "id", value = "effect id")
    @Return("true when resource-backed")
    public boolean isAvailable(String id) {
        Identifier effectId = Identifier.tryParse(id == null ? "" : id);
        return effectId != null && PostEffectManager.isResourceAvailable(effectId);
    }

    /** Vanilla preset ids usable with set/toggle. */
    @Doc("Lists vanilla preset ids usable with set/toggle.")
    @Return("preset id list")
    public List<String> presets() {
        return new ArrayList<>(PRESETS);
    }
}
