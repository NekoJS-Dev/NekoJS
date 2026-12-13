package com.tkisor.nekojs.client.gui;

import com.tkisor.nekojs.core.error.ErrorOpenService;
import com.tkisor.nekojs.core.error.LocalErrorSource;
import com.tkisor.nekojs.core.error.VsCodeProcessOpener;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.network.ErrorSummaryDTO;
import net.minecraft.client.Minecraft;

import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Shared async location-check, editor-open, and verified-clipboard helper for
 * both the native and built-in JSX error dashboards.
 */
public final class ErrorDashboardActions {
    private static final Executor BACKGROUND = ForkJoinPool.commonPool();

    public record LocationCheck(boolean available, String key) {}

    public record OpenOutcome(boolean accepted, boolean lineRequested, String reasonKey, boolean ioFailure) {}

    private LocalErrorSource source;
    private ErrorOpenService opener;
    private long requestRevision;
    private boolean opening;

    public static String statusKey(LocalErrorSource.Status status) {
        return "location." + status.name().toLowerCase(Locale.ROOT);
    }

    public boolean isOpening() {
        return opening;
    }

    public boolean hasOpener() {
        return opener != null;
    }

    /// Invalidates both location checks and open requests, including callbacks already queued on the client.
    public void cancelPending() {
        opening = false;
        requestRevision++;
    }

    /// Cancels any pending request and returns the revision for a new location check.
    public long beginLocationCheck() {
        cancelPending();
        return requestRevision;
    }

    private void ensureServices() {
        if (source == null) {
            source = LocalErrorSource.forPaths(NekoJSPaths.get());
            opener = new ErrorOpenService(source, new VsCodeProcessOpener());
        }
    }

    /**
     * Resolves whether {@code error} can be opened locally on a background thread and delivers
     * the mapped status key on the client thread if the request is still current.
     */
    public void checkLocation(Minecraft client, ErrorSummaryDTO error, long request,
                              BooleanSupplier isCurrent, Consumer<LocationCheck> onResult) {
        ensureServices();
        // Only the actual integrated server permits mapping. File checks stay off the render thread.
        boolean local = client.hasSingleplayerServer();
        LocalErrorSource resolver = source;
        CompletableFuture.supplyAsync(() -> resolver.resolve(error, local), BACKGROUND)
                .whenComplete((result, failure) -> client.execute(() -> {
                    if (!isCurrent.getAsBoolean() || request != requestRevision) return;
                    if (failure != null || result == null) {
                        onResult.accept(new LocationCheck(false, statusKey(LocalErrorSource.Status.IO_ERROR)));
                        return;
                    }
                    boolean available = result.available();
                    String key = available
                            ? (result.target().gotoLine() ? "location_ready" : "file_only")
                            : statusKey(result.status());
                    onResult.accept(new LocationCheck(available, key));
                }));
    }

    /**
     * Dispatches an async editor-open request off the render thread and delivers the mapped
     * outcome on the client thread if the request is still current.
     */
    public void openSource(Minecraft client, ErrorSummaryDTO error,
                           BooleanSupplier isCurrent, Consumer<OpenOutcome> onResult) {
        opening = true;
        long request = ++requestRevision;
        opener.openAsync(error, client.hasSingleplayerServer(), BACKGROUND)
                .whenComplete((result, failure) -> client.execute(() -> {
                    if (!isCurrent.getAsBoolean() || request != requestRevision) return;
                    opening = false;
                    if (failure != null || result == null) {
                        onResult.accept(new OpenOutcome(false, false, "open_failed_note", true));
                        return;
                    }
                    boolean accepted = result.accepted();
                    String reasonKey = result.outcome() == ErrorOpenService.Outcome.LOCATION_UNAVAILABLE
                            ? statusKey(result.locationStatus())
                            : "open_failed_note";
                    onResult.accept(new OpenOutcome(accepted, accepted && result.lineRequested(), reasonKey, false));
                }));
    }

    /** Writes {@code raw} to the Minecraft clipboard and verifies the read-back matches verbatim. */
    public static boolean copyVerified(Minecraft client, String raw) {
        return copyVerified(raw, client.keyboardHandler::setClipboard, client.keyboardHandler::getClipboard);
    }

    /** Writes {@code raw} through the provided clipboard callbacks and verifies verbatim read-back. */
    public static boolean copyVerified(String raw, Consumer<String> writer, Supplier<String> reader) {
        try {
            writer.accept(raw);
            return raw.equals(reader.get());
        } catch (RuntimeException ignored) {
            return false;
        }
    }
}
