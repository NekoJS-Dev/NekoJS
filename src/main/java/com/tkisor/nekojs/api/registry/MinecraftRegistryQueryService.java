//~ mc_legacy_api
// File-level mc_legacy_api absorbs 1.21.1 vs 26.x renames (.identifier() <-> .location(),
// .listRegistryKeys() <-> .listRegistries(), and global Identifier <-> ResourceLocation).
// Two remaining version guards handle shape/method renames (Registry get/getTag and
// RegistryAccess lookup/registry).
package com.tkisor.nekojs.api.registry;

import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/// Loader-neutral read-only [RegistryQueryService] backed by vanilla `BuiltInRegistries`.
///
/// Used directly on Fabric and subclassed by `NeoForgeRegistryQueryService` to layer NeoForge
/// DataMap queries on top of the shared built-in registry lookup logic.
public class MinecraftRegistryQueryService implements RegistryQueryService {
    public static final MinecraftRegistryQueryService INSTANCE = new MinecraftRegistryQueryService();

    private static final RegistryAccess REGISTRY_ACCESS =
            RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);

    /// Process-wide immutable snapshot from registry id string to [ResourceKey]. Built once from
    /// the frozen built-in registry of registries so unknown ids fail in O(1) without scanning.
    private static volatile Map<String, ResourceKey<? extends Registry<?>>> registryKeysById;

    protected MinecraftRegistryQueryService() {
    }

    @Override
    public boolean hasRegistry(String registryId) {
        return resolveKey(registryId).isPresent();
    }

    @Override
    public List<String> all(String registryId) {
        return resolveKey(registryId)
                .map(key -> registry(key)
                        .map(Registry::keySet)
                        .orElseGet(Set::of)
                        .stream()
                        .map(Identifier::toString)
                        .toList())
                .orElseGet(List::of);
    }

    @Override
    public boolean has(String registryId, String id) {
        Identifier identifier = tryParse(id);
        if (identifier == null) {
            return false;
        }
        return resolveKey(registryId)
                .flatMap(this::registry)
                .map(registryValue -> registryValue.containsKey(identifier))
                .orElse(false);
    }

    @Override
    public List<String> tag(String registryId, String tagId) {
        Identifier identifier = tryParse(tagId);
        if (identifier == null) {
            return List.of();
        }
        return resolveKey(registryId)
                .flatMap(this::registry)
                .flatMap(registryValue -> tagInRegistry(registryValue, identifier))
                .orElseGet(List::of);
    }

    // Generic capture: key() on Registry<T> returns ResourceKey<? extends Registry<T>>, which fits
    // TagKey.create's signature cleanly once T is captured.
    private static <T> Optional<List<String>> tagInRegistry(Registry<T> registry, Identifier location) {
        TagKey<T> tagKey = TagKey.create(registry.key(), location);
//? if >=26 {
        return registry.get(tagKey)
//?} else {
        /*return registry.getTag(tagKey)
*///?}
                .map(holders -> holders.stream()
                        .map(holder -> holder.unwrapKey()
                                .map(key -> key.identifier().toString())
                                .orElse(null))
                        .filter(Objects::nonNull)
                        .toList());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    protected final Optional<Registry<?>> registry(ResourceKey<? extends Registry<?>> key) {
        // Narrowing to raw ResourceKey lets lookup/registry infer E as Object so callers only need
        // Registry<?> without an unchecked Optional cast.
        //? if >=26 {
        return REGISTRY_ACCESS.lookup((ResourceKey) key);
//?} else {
        /*return REGISTRY_ACCESS.registry((ResourceKey) key);
*///?}
    }

    protected final Optional<ResourceKey<? extends Registry<?>>> resolveKey(String registryId) {
        if (registryId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(registryKeysById().get(registryId));
    }

    private static Map<String, ResourceKey<? extends Registry<?>>> registryKeysById() {
        Map<String, ResourceKey<? extends Registry<?>>> map = registryKeysById;
        if (map == null) {
            synchronized (MinecraftRegistryQueryService.class) {
                map = registryKeysById;
                if (map == null) {
                    Map<String, ResourceKey<? extends Registry<?>>> built = new LinkedHashMap<>();
                    REGISTRY_ACCESS.listRegistryKeys().forEach(key -> built.put(key.identifier().toString(), key));
                    map = Map.copyOf(built);
                    registryKeysById = map;
                }
            }
        }
        return map;
    }

    /// Fault-tolerant identifier parser neutral across 1.21.1 and 26.x (`Identifier.parse` throws
    /// on invalid input on both versions).
    protected static Identifier tryParse(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Identifier.parse(value);
        } catch (RuntimeException error) {
            return null;
        }
    }
}
