package com.tkisor.nekojs.api.ui;

import java.util.List;
import java.util.Optional;

/// Compares an inspector capture with a reference. Added and missing nodes
/// rank first, then measurements in descending order of deviation.
///
/// @param matches true when there are no differences
/// @param entries ranked differences
/// @param referenceSource baseline snapshot source
/// @param actualSource captured snapshot source
/// @param referenceProfile baseline measurement profile
/// @param actualProfile capture profile
/// @param referenceViewport reference dimensions used for comparison
/// @param actualViewport captured viewport
/// @param referenceImage reference image ID, or `null` if omitted
/// @param actualScreenshot capture metadata, or `null` if no screenshot was taken
public record SnapshotDiff(
        boolean matches,
        List<Entry> entries,
        String referenceSource,
        String actualSource,
        int referenceProfile,
        int actualProfile,
        InspectorViewport referenceViewport,
        InspectorViewport actualViewport,
        String referenceImage,
        InspectorScreenshot actualScreenshot) {
    public SnapshotDiff {
        entries = List.copyOf(entries);
    }

    /** Entry with the largest deviation, when anything differed. */
    public Optional<Entry> largest() {
        return entries.stream().findFirst();
    }

    /**
     * One measured difference.
     *
     * @param nodePath path of the node the field belongs to, empty for frame-level fields
     * @param field    field name, e.g. {@code rect.width} or {@code node}
     * @param expected value on the reference side, in canonical text form
     * @param actual   value on the actual side, in canonical text form
     * @param deviation absolute distance for numbers, 1 for discrete changes,
     *                  {@link Double#MAX_VALUE} for structural breaks
     */
    public record Entry(String nodePath, String field, String expected, String actual, double deviation) {
    }
}
