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

    /**
     * Runs {@code fn} {@code runs} times and returns the statistics (runs/total/mean/min/max).
     *
     * <p>Negative {@code runs} is clamped to {@code 0}.
     */
    PerfStat bench(Object fn, int runs);

    /** Starts a labelled timer; the label is optional. Returns an immutable {@link PerfTimerValue} handle. */
    PerfTimerValue start(String label);
}
