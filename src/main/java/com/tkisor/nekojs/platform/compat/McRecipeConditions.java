package com.tkisor.nekojs.platform.compat;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.mojang.serialization.JsonOps;
import com.tkisor.nekojs.NekoJS;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;
//? if neoforge {
import java.util.Collection;
import java.util.List;
import net.minecraft.core.Holder;
//? if >=26 {
import net.minecraft.core.HolderSet;
//? if <26.3 {
import java.util.ArrayList;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
//?}
//?} else {
/*import java.util.stream.Collectors;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
*///?}
import net.minecraft.tags.TagKey;
import net.minecraft.util.Unit;
import net.neoforged.neoforge.common.conditions.ConditionalOps;
import net.neoforged.neoforge.common.conditions.ICondition;
//?} else {
/*import net.fabricmc.fabric.api.resource.conditions.v1.ResourceCondition;
import net.fabricmc.fabric.api.resource.conditions.v1.ResourceConditions;
*///?}
//? if fabric && <26.4 {
/*import net.minecraft.resources.RegistryOps;
*///?}
//? if fabric && <26.3 {
/*import java.util.Optional;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
*///?}

/// Checks loader conditions without decoding the recipe body. A condition can guard a missing serializer.
public final class McRecipeConditions {
    private McRecipeConditions() {}

    /// The second pass only checks conditions added or changed by scripts.
    public static void filter(Map<Identifier, JsonElement> recipes, HolderLookup.Provider registries,
                              @Nullable Map<Identifier, JsonElement> checked) {
        var matches = evaluator(registries);
        recipes.entrySet().removeIf(entry -> {
            var json = entry.getValue();
            var conditions = conditionsOf(json);
            if (conditions == null) return false;
            try {
                boolean changed = checked == null || !conditions.equals(conditionsOf(checked.get(entry.getKey())));
                if (changed && !matches.test(json.getAsJsonObject())) return true;
                //? if neoforge {
                entry.setValue(recipeBody(json));
                //?}
                return false;
            } catch (JsonParseException | IllegalArgumentException failure) {
                if (checked != null) {
                    throw new JsonParseException("[NEKO-1008] Invalid recipe conditions after script processing (id="
                            + entry.getKey() + ")", failure);
                }
                NekoJS.LOGGER.warn("[NEKO-5007] Skipped recipe {} with invalid load conditions", entry.getKey(), failure);
                return true;
            }
        });
    }

    private static @Nullable JsonElement conditionsOf(@Nullable JsonElement json) {
        return json != null && json.isJsonObject() ? json.getAsJsonObject().get(KEY) : null;
    }

//? if neoforge {
    private static final String KEY = ConditionalOps.DEFAULT_CONDITIONS_KEY;

    /// NeoForge can wrap the entire recipe in neoforge:value alongside the conditions.
    public static JsonElement recipeBody(JsonElement json) {
        if (conditionsOf(json) == null) return json;
        var body = json.getAsJsonObject().get(ConditionalOps.CONDITIONAL_VALUE_KEY);
        return body != null ? body : json;
    }

    private static Predicate<JsonObject> evaluator(HolderLookup.Provider registries) {
        var ops = createOps(registries);
        var codec = ConditionalOps.createConditionalCodec(Unit.CODEC);
        return json -> ICondition.getWithConditionalCodec(codec, ops, json).isPresent();
    }

    static ConditionalOps<JsonElement> createOps(HolderLookup.Provider registries) {
        return new ConditionalOps<>(registries.createSerializationContext(JsonOps.INSTANCE), new BoundTags(registries));
    }

    // Script replay runs after tags are bound and NeoForge has cleared the reload listener's context.
    //? if >=26 && <26.3 {
    private static final class BoundTags implements ICondition.IContext {
        private final HolderLookup.Provider registries;
        private @Nullable RegistryAccess access;

        private BoundTags(HolderLookup.Provider registries) {
            this.registries = registries;
        }

        // RegisteredCondition still requires RegistryAccess on these versions. The reload lookup
        // wraps registries with pending tags in delegates, so recover their parents once on demand.
        @Override
        @SuppressWarnings("removal")
        public RegistryAccess registryAccess() {
            if (registries instanceof RegistryAccess direct) return direct;
            if (access == null) {
                var values = new ArrayList<Registry<?>>();
                registries.listRegistries().forEach(lookup -> {
                    var source = lookup instanceof HolderLookup.RegistryLookup.Delegate<?> delegate
                            ? delegate.parent() : lookup;
                    if (source instanceof Registry<?> registry) values.add(registry);
                });
                access = new RegistryAccess.ImmutableRegistryAccess(values);
            }
            return access;
        }
    //?} else {
    /*private record BoundTags(HolderLookup.Provider registries) implements ICondition.IContext {
    *///?}
        //? if >=26 {
        @Override
        public <T> boolean isTagLoaded(TagKey<T> key) {
            return registries.get(key).isPresent();
        }

        @Override
        public <T> Collection<Holder<T>> getTag(TagKey<T> key) {
            return registries.get(key).filter(HolderSet.Named::isBound)
                    .map(tag -> tag.stream().toList()).orElseGet(List::of);
        }
        //?} else {
        /*@Override
        public <T> Collection<Holder<T>> getTag(TagKey<T> key) {
            return registries.lookup(key.registry()).flatMap(registry -> registry.get(key))
                    .map(tag -> tag.stream().toList()).orElseGet(List::of);
        }

        @Override
        public <T> Map<Identifier, Collection<Holder<T>>> getAllTags(ResourceKey<? extends Registry<T>> key) {
            return registries.lookup(key).stream().flatMap(HolderLookup::listTags)
                    .collect(Collectors.toUnmodifiableMap(tag -> tag.key().location(), tag -> tag.stream().toList()));
        }
        *///?}
    }
//?} else {
/*    private static final String KEY = ResourceConditions.CONDITIONS_KEY;

    private static Predicate<JsonObject> evaluator(HolderLookup.Provider registries) {
        //? if >=26.4 {
        //var lookup = registries;
        //?} else if >=26.3 {
        //RegistryOps.RegistryInfoLookup lookup = registries.createSerializationContext(JsonOps.INSTANCE)::getter;
        //?} else {
        var lookup = new RegistryOps.RegistryInfoLookup() {
            @Override
            public <T> Optional<RegistryOps.RegistryInfo<T>> lookup(ResourceKey<? extends Registry<? extends T>> key) {
                return registries.lookup(key).map(RegistryOps.RegistryInfo::fromRegistryLookup);
            }
        };
        //?}
        return json -> ResourceCondition.CONDITION_CODEC.parse(JsonOps.INSTANCE, json.get(KEY))
                .getOrThrow(JsonParseException::new).test(lookup);
    }
*///?}
}
