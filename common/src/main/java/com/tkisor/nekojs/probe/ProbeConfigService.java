package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.fs.NekoJSPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;

/// Caches `probe.toml` per service instance and persists the probe switch.
final class ProbeConfigService {

    private final NekoJSPaths paths;
    private final ProbeConfigLoader configLoader = new ProbeConfigLoader();
    private volatile CachedConfig cached;

    /// Size catches some edits that preserve the modification time.
    private record ConfigStamp(long mtime, long size) {
        static final ConfigStamp MISSING = new ConfigStamp(Long.MIN_VALUE, -1L);
    }

    private record CachedConfig(ProbeConfig config, ConfigStamp stamp) {}

    ProbeConfigService(NekoJSPaths paths) {
        this.paths = paths;
    }

    /// Loads the config when the cache is empty or the modification time or size changes.
    /// Concurrent readers may load the same file independently.
    ProbeConfig readConfig() {
        CachedConfig entry = cached;
        ConfigStamp stamp = configStamp();
        if (entry == null || !stamp.equals(entry.stamp())) {
            ProbeConfig loaded = configLoader.load(paths.probeConfig());
            // Loading may create the file or write defaults, so cache the resulting stamp.
            cached = new CachedConfig(loaded, configStamp());
            return loaded;
        }
        return entry.config();
    }

    /// Missing files and unreadable attributes share the same `MISSING` stamp.
    /// Consecutive missing stamps compare equal.
    private ConfigStamp configStamp() {
        try {
            BasicFileAttributes attrs = Files.readAttributes(paths.probeConfig(), BasicFileAttributes.class);
            return new ConfigStamp(attrs.lastModifiedTime().toMillis(), attrs.size());
        } catch (IOException e) {
            return ConfigStamp.MISSING;
        }
    }

    /// Forces the next [#readConfig()] to reload even if the stamp has not changed.
    void reloadConfigCache() {
        cached = null;
    }

    /// Attempts to persist `enabled` and invalidates the cache for the next read.
    /// A write failure logs a warning rather than propagating to the caller.
    void applyEnabled(boolean enabled) {
        try {
            ProbeConfigLoader.setEnabled(paths.probeConfig(), enabled);
        } catch (Exception e) {
            NekoJS.LOGGER.warn("Failed to persist probe enabled={} into {}; the setting will be lost on next reload",
                    enabled, paths.probeConfig(), e);
        }
        reloadConfigCache();
    }

    /** Current probe master switch ({@code == readConfig().enabled()}). */
    boolean isProbeEnabled() {
        return readConfig().enabled();
    }
}
