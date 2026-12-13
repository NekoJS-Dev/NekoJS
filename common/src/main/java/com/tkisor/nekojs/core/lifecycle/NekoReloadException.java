package com.tkisor.nekojs.core.lifecycle;

/// A failed transactional reload. The exception carries the [ReloadFailureReport]
/// and uses [ReloadFailureReport#describe()] as its message.
public final class NekoReloadException extends RuntimeException {
    private final ReloadFailureReport report;

    public NekoReloadException(ReloadFailureReport report) {
        super(report.describe(), report.error());
        this.report = report;
    }

    public ReloadFailureReport report() {
        return report;
    }
}
