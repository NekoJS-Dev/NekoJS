package com.tkisor.nekojs.api.facade;

import com.tkisor.nekojs.api.data.PerfTimerValue;

/// Provides high-resolution timing, labelled timers and callback benchmarks for scripts.
public interface PerformanceFacade {

    /**
     * Current timestamp of the monotonic clock in milliseconds ({@code double}, sub-millisecond
     * precision). Matches Web {@code performance.now()}.
     */
    double now();

    /** Runs {@code fn} once and returns the elapsed milliseconds. */
    double time(Object fn);

    /// Calls `fn` once to warm up, then measures `runs` calls. Only measured calls count toward
    /// the returned statistics. If `runs <= 0`, skips all calls and returns zero statistics.
    PerfStat bench(Object fn, int runs);

    /** Starts a labelled timer; the label is optional. Returns an immutable {@link PerfTimerValue} handle. */
    PerfTimerValue start(String label);
}
