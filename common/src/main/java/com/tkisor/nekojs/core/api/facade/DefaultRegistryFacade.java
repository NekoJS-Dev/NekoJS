package com.tkisor.nekojs.core.api.facade;

import com.tkisor.nekojs.api.error.ApiErrorCodes;
import com.tkisor.nekojs.api.error.ApiInvocationException;
import com.tkisor.nekojs.api.facade.RegistryFacade;
import com.tkisor.nekojs.api.facade.RegistryView;
import com.tkisor.nekojs.api.registry.RegistryQueryService;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class DefaultRegistryFacade implements RegistryFacade {
    /// Bounds this facade's view cache because scripts can supply arbitrarily many registry IDs.
    private static final int MAX_CACHED_VIEWS = 256;

    private final RegistryQueryService service;
    private final Map<String, RegistryView> viewCache =
            Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, RegistryView> eldest) {
                    return size() > MAX_CACHED_VIEWS;
                }
            });

    public DefaultRegistryFacade(RegistryQueryService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @Override
    public RegistryView get(String registryId) {
        String id = requireRegistryId(registryId);
        return viewCache.computeIfAbsent(id, key -> new DefaultRegistryView(service, key));
    }

    private static String requireRegistryId(String registryId) {
        Objects.requireNonNull(registryId, "registryId");
        if (registryId.isBlank()) {
            throw new ApiInvocationException(ApiErrorCodes.TYPE_MISMATCH, "Registry id cannot be blank");
        }
        return registryId;
    }
}
