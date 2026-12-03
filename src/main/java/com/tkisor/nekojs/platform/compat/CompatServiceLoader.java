package com.tkisor.nekojs.platform.compat;

import java.util.List;
import java.util.ServiceLoader;
import java.util.stream.Collectors;

/// Resolves a single required compat provider via [ServiceLoader], failing fast on missing or
/// duplicate registrations instead of silently picking an arbitrary first match.
final class CompatServiceLoader {

    private CompatServiceLoader() {}

    static <T> T loadUnique(Class<T> serviceType, ClassLoader classLoader, String expectedHint) {
        return selectUnique(
                serviceType,
                ServiceLoader.load(serviceType, classLoader).stream().toList(),
                expectedHint);
    }

    static <T> T selectUnique(Class<T> serviceType, List<ServiceLoader.Provider<T>> providers, String expectedHint) {
        if (providers.isEmpty()) {
            throw new IllegalStateException(
                    "No " + serviceType.getName() + " provider on classpath: expected " + expectedHint);
        }
        if (providers.size() > 1) {
            String conflicting = providers.stream()
                    .map(provider -> provider.type().getName())
                    .collect(Collectors.joining(", "));
            throw new IllegalStateException(
                    "Multiple " + serviceType.getName() + " providers on classpath: [" + conflicting
                            + "]; expected exactly one from " + expectedHint);
        }
        return providers.get(0).get();
    }
}
