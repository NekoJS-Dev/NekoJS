package com.tkisor.nekojs.api.ui;

import java.util.concurrent.CompletableFuture;

/// Exposes read-only measurements of one JSX UI root in the [InspectorSnapshot] format.
public interface UiInspector {
    /// Latest frozen measurement, or `null` when the root has not rendered a frame yet.
    InspectorSnapshot inspect();

    /// Captures a live framebuffer screenshot (when supported by the host) and returns the
    /// resulting decorated inspector snapshot.
    default CompletableFuture<InspectorSnapshot> inspectWithScreenshot() {
        return CompletableFuture.completedFuture(inspect());
    }
}
