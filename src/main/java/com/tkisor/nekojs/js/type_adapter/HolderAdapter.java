package com.tkisor.nekojs.js.type_adapter;

import com.tkisor.nekojs.api.AdapterInputShape;
import com.tkisor.nekojs.api.data.AbstractJSTypeAdapter;
import com.tkisor.nekojs.api.data.ValueConversionException;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static com.tkisor.nekojs.api.AdapterInputShape.*;

/// Resolves an ID to a [Holder.Reference]. The raw [Holder] type loses its registry
/// argument, so the ID must match exactly one built-in registry. An omitted namespace
/// defaults to `minecraft`. For ambiguous IDs use the registry-specific binding.
public final class HolderAdapter extends AbstractJSTypeAdapter<Holder<?>> {

    private static final String EXPECTED = "unique built-in registry entry id such as 'minecraft:stick', or a Holder for dynamic registries";

    // Resolve on first use; loading this adapter must not trigger registry bootstrap.
    private static volatile RegistryAccess registryAccess;

    private static RegistryAccess registryAccess() {
        RegistryAccess access = registryAccess;
        if (access == null) {
            access = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
            registryAccess = access;
        }
        return access;
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Class<Holder<?>> getTargetClass() {
        return (Class) Holder.class;
    }

    @Override
    public List<AdapterInputShape> inputShapes() {
        // The shared Holder alias cannot express registry-specific IDs. Validate them at runtime.
        return List.of(
                self(),
                string());
    }

    @Override
    public Optional<String> syntaxDoc() {
        return Optional.of(EXPECTED + " (namespace defaults to minecraft)");
    }

    @Override
    protected Holder<?> fromString(String id) {
        String normalized = id.contains(":") ? id : "minecraft:" + id;
//? if >=26 {
        Identifier identifier = Identifier.tryParse(normalized);
        if (identifier == null) {
//?} else {
        /*Identifier location = Identifier.tryParse(normalized);
        if (location == null) {
*///?}
            throw new ValueConversionException(Holder.class, EXPECTED, id, "invalid id");
        }
        List<String> registries = new ArrayList<>();
        Holder<?> resolved = null;
//? if >=26 {
        for (ResourceKey<? extends Registry<?>> registryKey : registryAccess().listRegistryKeys().toList()) {
//?} else {
        /*for (ResourceKey<? extends Registry<?>> registryKey : registryAccess().listRegistries().toList()) {
*///?}
            Registry<?> registry = lookup(registryKey);
//? if >=26 {
            if (registry == null || !registry.containsKey(identifier)) continue;
            registries.add(registryKey.identifier().toString());
            if (resolved == null) resolved = holderOf(registry, identifier);
//?} else {
            /*if (registry == null || !registry.containsKey(location)) continue;
            registries.add(registryKey.location().toString());
            if (resolved == null) resolved = holderOf(registry, location);
*///?}
        }
        if (registries.isEmpty()) {
            throw new ValueConversionException(Holder.class, EXPECTED, id,
                    "[NEKO-4056] No built-in registry contains id '" + normalized + "'");
        }
        if (registries.size() > 1) {
            throw new ValueConversionException(Holder.class, EXPECTED, id,
                    "id '" + normalized + "' is ambiguous, present in registries " + registries
                            + "; a Holder parameter cannot pick a registry — use the registry-specific binding API");
        }
        return resolved;
    }

    @Override
    protected Holder<?> fromHostObject(Object host) {
        return host instanceof Holder<?> holder ? holder : null;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Registry<?> lookup(ResourceKey<? extends Registry<?>> registryKey) {
        // Same raw narrowing as NeoForgeRegistryQueryService.registry: lookup returns
        // Optional<Registry<E>> (E is a captured type), and only the Registry<?> abilities are needed
        //? if >=26 {
        Optional<Registry<?>> result = registryAccess().lookup((ResourceKey) registryKey);
//?} else {
        /*Optional<Registry<?>> result = registryAccess().registry((ResourceKey) registryKey);
*///?}
        return result.orElse(null);
    }

//? if >=26 {
    private static <T> Holder<T> holderOf(Registry<T> registry, Identifier identifier) {
        return registry.get(identifier).orElse(null);
//?} else {
    /*private static <T> Holder<T> holderOf(Registry<T> registry, Identifier location) {
        return registry.getHolder(ResourceKey.create(registry.key(), location)).orElse(null);
*///?}
    }
}
