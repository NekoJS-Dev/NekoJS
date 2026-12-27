package com.tkisor.nekojs.api.facade;

/// Statistics from [PerformanceFacade#bench]. Times exclude the warm-up call.
///
/// @param runs number of measured calls
/// @param total total elapsed milliseconds
/// @param mean mean milliseconds per measured call
/// @param min fastest measured call in milliseconds
/// @param max slowest measured call in milliseconds
public record PerfStat(int runs, double total, double mean, double min, double max) {
    /// Calculates the mean duration as `total / runs`, or zero for nonpositive run counts.
    public static PerfStat of(int runs, double total, double min, double max) {
        double mean = runs > 0 ? total / runs : 0.0;
        return new PerfStat(runs, total, mean, min, max);
    }
}
