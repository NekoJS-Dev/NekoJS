package com.tkisor.nekojs.core;

import com.tkisor.nekojs.api.ScriptType;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/// Thread-safe [JavaClassLoadTelemetrySink] for [JavaClassLoadTelemetry#setSink].
/// Counts observations by script type, relative script ID, Java class name, and
/// access decision. Telemetry excludes script contents, absolute paths, and environment data.
///
/// At capacity (default [#MAX_ENTRIES]), a new key evicts the oldest key.
/// Repeated observations increment the count without changing insertion order.
/// [#snapshot()] returns a consistent copy in that order, even during recording.
public final class JavaClassLoadTelemetryRecorder implements JavaClassLoadTelemetrySink {
    /** Upper bound on retained distinct entries; oldest entries are evicted beyond it. */
    public static final int MAX_ENTRIES = 8192;

    /** One retained observation row: type, script id, class name, allowed flag and count. */
    public record Row(ScriptType scriptType, String scriptId, String className, boolean allowed, long count) {
        @Override
        public String toString() {
            return String.format(Locale.ROOT, "%s %s %s allowed=%s count=%d",
                    scriptType, scriptId, className, allowed, count);
        }
    }

    private record Key(ScriptType scriptType, String scriptId, String className, boolean allowed) {}

    private final int maxEntries;
    /** Guards the ordered map and the per-entry counters. */
    private final Object lock = new Object();
    private final LinkedHashMap<Key, long[]> orderedEntries;

    public JavaClassLoadTelemetryRecorder() {
        this(MAX_ENTRIES);
    }

    JavaClassLoadTelemetryRecorder(int maxEntries) {
        if (maxEntries <= 0) {
            throw new IllegalArgumentException("maxEntries must be positive: " + maxEntries);
        }
        this.maxEntries = maxEntries;
        this.orderedEntries = new LinkedHashMap<>(Math.min(maxEntries, 256) * 2);
    }

    @Override
    public void recordAttempt(ScriptType scriptType, String scriptId, String className, boolean allowed) {
        record(scriptType, scriptId, className, allowed);
    }

    @Override
    public void recordLoad(ScriptType scriptType, String scriptId, String className) {
        record(scriptType, scriptId, className, true);
    }

    private void record(ScriptType scriptType, String scriptId, String className, boolean allowed) {
        if (scriptType == null || scriptId == null || className == null) {
            return;
        }
        Key key = new Key(scriptType, scriptId, className, allowed);
        synchronized (lock) {
            long[] counter = orderedEntries.get(key);
            if (counter != null) {
                counter[0]++;
                return;
            }
            orderedEntries.put(key, new long[] {1L});
            while (orderedEntries.size() > maxEntries) {
                Iterator<Map.Entry<Key, long[]>> eldest = orderedEntries.entrySet().iterator();
                if (eldest.hasNext()) {
                    eldest.next();
                    eldest.remove();
                } else {
                    break;
                }
            }
        }
    }

    /** Retained entries in recording order; a point-in-time copy, safe to iterate freely. */
    public List<Row> snapshot() {
        synchronized (lock) {
            List<Row> rows = new ArrayList<>(orderedEntries.size());
            for (Map.Entry<Key, long[]> entry : orderedEntries.entrySet()) {
                Key key = entry.getKey();
                rows.add(new Row(key.scriptType(), key.scriptId(), key.className(), key.allowed(),
                        entry.getValue()[0]));
            }
            return List.copyOf(rows);
        }
    }

    /** Number of retained distinct entries (bounded by the constructor cap). */
    public int retainedEntries() {
        synchronized (lock) {
            return orderedEntries.size();
        }
    }

    @Override
    public String toString() {
        return "JavaClassLoadTelemetryRecorder[retained=" + retainedEntries() + ", max=" + maxEntries + "]";
    }
}
