package com.tkisor.nekojs.api.data;

import com.tkisor.nekojs.api.annotation.ContractReceiver;
import java.util.List;
import java.util.Objects;
import java.util.ArrayList;

/// Immutable timer created by `Performance.start(label)`. Reports use [System#nanoTime()]
/// until [#end()] returns a timer with a fixed end time.
@ContractReceiver("PerfTimer")
public final class PerfTimerValue {
    private final String label;
    private final long startNano;
    private final long endNano;
    private final List<Mark> marks;
    private final boolean ended;

    public PerfTimerValue(String label, long startNano, long endNano, List<Mark> marks, boolean ended) {
        this.label = label;
        this.startNano = startNano;
        this.endNano = endNano;
        this.marks = List.copyOf(marks);
        this.ended = ended;
    }

    public static PerfTimerValue start(String label) {
        return new PerfTimerValue(
                label == null || label.isBlank() ? null : label,
                System.nanoTime(),
                0L,
                List.of(),
                false);
    }

    /// Returns a copy with one more mark, or this timer if already ended.
    public PerfTimerValue mark(String markLabel) {
        if (ended) {
            return this;
        }
        Mark m = new Mark(markLabel, System.nanoTime());
        var next = new ArrayList<Mark>(this.marks.size() + 1);
        next.addAll(this.marks);
        next.add(m);
        return new PerfTimerValue(this.label, this.startNano, this.endNano, next, false);
    }

    /// Returns a copy stopped at the current instant, or this timer if already ended.
    public PerfTimerValue end() {
        return ended ? this : new PerfTimerValue(this.label, this.startNano, System.nanoTime(), this.marks, true);
    }

    /** Milliseconds from the start to now, or to the {@code end()} call if the timer has ended. */
    public double elapsedMillis() {
        long until = ended ? endNano : System.nanoTime();
        return (until - startNano) / 1_000_000.0;
    }

    /** Builds the structured report. */
    public PerfTimerReport report() {
        double total = elapsedMillis();
        var reportMarks = new ArrayList<MarkReport>(marks.size());
        long prevNano = startNano;
        for (Mark m : marks) {
            double sincePrev = (m.nano() - prevNano) / 1_000_000.0;
            double at = (m.nano() - startNano) / 1_000_000.0;
            reportMarks.add(new MarkReport(m.label(), at, sincePrev));
            prevNano = m.nano();
        }
        return new PerfTimerReport(label, total, reportMarks);
    }

    public String label() { return label; }
    public List<Mark> marks() { return marks; }
    public boolean ended() { return ended; }

    /** A raw mark point: its label plus the absolute {@code nano} timestamp. */
    public record Mark(String label, long nano) {
        public Mark {
            Objects.requireNonNull(label, "label");
        }
    }

    /** The structured result returned by {@link #report()}. */
    public record PerfTimerReport(String label, double total, List<MarkReport> marks) {
        public PerfTimerReport {
            marks = List.copyOf(marks);
        }
    }

    /** One mark in the report: {@code at} is milliseconds since the start, {@code sincePrev} is
     * milliseconds since the previous mark. */
    public record MarkReport(String label, double at, double sincePrev) {
        public MarkReport {
            Objects.requireNonNull(label, "label");
        }
    }
}
