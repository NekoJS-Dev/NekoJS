package com.tkisor.nekojs.core.api;

import com.tkisor.nekojs.api.plugin.PluginIdentity;
import com.tkisor.nekojs.api.surface.ApiContribution;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/// Core-internal builder that collects [ApiContribution] entries for managed API surface resolution.
public final class ApiContributionRegistry {

    private static final PluginIdentity EMPTY_OWNER = new PluginIdentity(
            "nekojs-core", ApiContributionRegistry.class.getName(), URI.create("nekojs://core/empty"));

    private final PluginIdentity owner;
    private final List<ApiContribution> symbolContributions = new ArrayList<>();

    private ApiContributionRegistry(PluginIdentity owner) {
        this.owner = Objects.requireNonNull(owner, "owner");
    }

    public static ApiContributionRegistry ownedBy(PluginIdentity identity) {
        return new ApiContributionRegistry(identity);
    }

    public static ApiContributionRegistry empty() {
        return new ApiContributionRegistry(EMPTY_OWNER);
    }

    public void registerSymbol(ApiContribution contribution) {
        Objects.requireNonNull(contribution, "contribution");
        symbolContributions.add(contribution);
    }

    public PluginIdentity owner() {
        return owner;
    }

    public List<ApiContribution> symbolContributions() {
        return List.copyOf(symbolContributions);
    }
}
