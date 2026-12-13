package com.tkisor.nekojs.core.villager;

/// Trade mutation is unavailable when the platform lacks support or its reloadable trade
/// registries are not ready.
public final class VillagerTradeUnavailableException extends IllegalStateException {

    private final String reason;

    public VillagerTradeUnavailableException(String reason) {
        super(reason);
        this.reason = reason;
    }

    public VillagerTradeUnavailableException(String reason, Throwable cause) {
        super(reason, cause);
        this.reason = reason;
    }

    /** Short machine-readable reason suitable for logs and diagnostics. */
    public String reason() {
        return reason;
    }
}
