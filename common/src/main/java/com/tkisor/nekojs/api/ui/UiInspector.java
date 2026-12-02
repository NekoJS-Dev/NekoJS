package com.tkisor.nekojs.api.ui;

import java.util.concurrent.CompletableFuture;

/// Read-only measurement interface for one JSX UI root. Implementations return a frozen
/// [InspectorSnapshot]; fake hosts and live Minecraft hosts collect through the same
/// [InspectorSnapshots] code, so their records match by construction.
public interface UiInspector {
    /// Latest frozen measurement, or `null` when the root has not rendered a frame yet.
    InspectorSnapshot inspect();

    /// Captures a live framebuffer screenshot (when supported by the host) and returns the
    /// resulting decorated inspector snapshot.
    default CompletableFuture<InspectorSnapshot> inspectWithScreenshot() {
        return CompletableFuture.completedFuture(inspect());
    }
}
