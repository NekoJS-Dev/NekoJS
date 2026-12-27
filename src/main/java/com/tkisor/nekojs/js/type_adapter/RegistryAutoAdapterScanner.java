//~ mc_legacy_api
package com.tkisor.nekojs.js.type_adapter;

import com.tkisor.nekojs.api.JSTypeAdapter;
import com.tkisor.nekojs.api.data.JSTypeAdapterRegistry;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/// Scans public static `Registry<T>` and `ResourceKey<Registry<T>>` fields to install
/// a [SimpleRegistryBasedAdapter] for each uncovered value type. Existing adapters win.
/// Unresolved types and missing registries are skipped. Field access and adapter
/// construction failures are logged at debug level.
public final class RegistryAutoAdapterScanner {
    private static final Logger LOGGER = LoggerFactory.getLogger(RegistryAutoAdapterScanner.class);

    private RegistryAutoAdapterScanner() {}

    public static void installInto(JSTypeAdapterRegistry registry, List<Class<?>> holderClasses) {
        Set<Class<?>> covered = new HashSet<>();
        for (JSTypeAdapter<?> adapter : registry.view()) {
            covered.add(adapter.getTargetClass());
        }
        for (Class<?> holder : holderClasses) {
            for (Field field : holder.getDeclaredFields()) {
                installField(registry, covered, field);
            }
        }
    }

    private static void installField(JSTypeAdapterRegistry registry, Set<Class<?>> covered, Field field) {
        int mods = field.getModifiers();
        if (!Modifier.isStatic(mods) || !Modifier.isPublic(mods)) return;
        if (Registry.class.isAssignableFrom(field.getType())) {
            registerFromHolder(registry, covered, field.getGenericType(), () -> readStatic(field, Registry.class));
        } else if (ResourceKey.class.isAssignableFrom(field.getType())) {
            // Some holders expose only keys. Resolve them through the root registry.
            registerFromHolder(registry, covered, keyTargetRegistryType(field.getGenericType()),
                    () -> resolveFromRoot(readStatic(field, ResourceKey.class)));
        }
    }

    private static void registerFromHolder(JSTypeAdapterRegistry registry, Set<Class<?>> covered,
            Type registryType, Supplier<Registry<?>> source) {
        Class<?> valueType = registryValueType(registryType);
        if (valueType == null) return; // Raw generic, or a type argument that is not a Class
        if (Registry.class.isAssignableFrom(valueType)) return; // The root registry and the like
        if (covered.contains(valueType)) return;

        Registry<?> registryObject;
        try {
            registryObject = source.get();
        } catch (Throwable inaccessible) {
            LOGGER.debug("registry auto-adapter: skip field {}", valueType, inaccessible);
            return;
        }
        if (registryObject == null) return;

        if (register(registry, registryObject, valueType)) covered.add(valueType);
    }

    @SuppressWarnings("unchecked")
    private static <H> H readStatic(Field field, Class<H> expected) {
        try {
            return (H) field.get(null);
        } catch (Throwable inaccessible) {
            LOGGER.debug("registry auto-adapter: field {} unreadable", field, inaccessible);
            return null;
        }
    }

    private static Registry<?> resolveFromRoot(ResourceKey<?> key) {
        // getOptional returns registry values on both loaders, including versions where get returns a holder.
        return key == null ? null : BuiltInRegistries.REGISTRY.getOptional(key.identifier()).orElse(null);
    }

    /** Returns the inner {@code Registry<T>} type of {@code ResourceKey<Registry<T>>}; null if the shape differs. */
    private static Type keyTargetRegistryType(Type genericType) {
        if (genericType instanceof ParameterizedType parameterized
                && parameterized.getActualTypeArguments()[0] instanceof ParameterizedType inner
                && Registry.class.isAssignableFrom((Class<?>) inner.getRawType())) {
            return inner;
        }
        return null;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static boolean register(JSTypeAdapterRegistry registry, Registry<?> registryObject, Class<?> valueType) {
        try {
            registry.register(new SimpleRegistryBasedAdapter<>(
                    (Registry) registryObject, (Class) valueType, valueType.getSimpleName()));
            LOGGER.debug("registry auto-adapter: registered {} for {}", valueType.getName(),
                    valueType.getSimpleName());
            return true;
        } catch (Throwable constructionFailure) {
            LOGGER.debug("registry auto-adapter: failed to construct adapter for {}", valueType, constructionFailure);
            return false;
        }
    }

    /** Returns the first type argument of {@code Registry<T>}; returns null when it cannot be resolved. */
    private static Class<?> registryValueType(Type genericType) {
        if (genericType instanceof ParameterizedType parameterized) {
            Type argument = parameterized.getActualTypeArguments()[0];
            if (argument instanceof Class<?> valueClass) return valueClass;
        }
        return null;
    }
}
