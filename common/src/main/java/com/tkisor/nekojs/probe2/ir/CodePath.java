package com.tkisor.nekojs.probe2.ir;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/// The identity of a declaration: either a type or a package.
///
/// - type: `com.example.ExampleClass`
/// - package: `com.example.*`
///
/// ## Immutability
/// A `CodePath` is read-only after construction. There is deliberately no `resolve` or `child`
/// factory: deriving a path from an existing one is rare, and one method serving both "descend
/// into a type" and "descend into a sub-package" cannot express which one the caller meant.
/// Callers that need a sub-path build it from a Java binary name.
///
/// ## Package marker
/// [#PACKAGE_MARKER] is the last segment of a package path. It is not a legal Java identifier, so
/// there is no ambiguity between the package `a.b` and the type `a.b`. [#asPackage] is the only
/// operation that produces one.
///
/// ## Nesting
/// `$` is not interpreted: `Class#getName` reports a nested type as `a.b.Outer$Inner`, so [#parts]
/// returns `[a, b, Outer$Inner]` and the last segment stays opaque. Splitting it would stop
/// [#joinBy] from round-tripping the binary name, and the reverse mapping is unreliable anyway
/// (anonymous and local classes carry `$1` suffixes and have a `null` canonical name). Nested
/// naming is a rendering concern and belongs to the probe backends.
///
/// ## Ordering
/// [#compareTo] is a total order consistent with [#equals], so a `TreeMap` keyed by `CodePath`
/// iterates deterministically. The package marker sorts before any name, which places `a.b.*`
/// ahead of `a.b.C`.
public final class CodePath implements Comparable<CodePath> {

    /// Last segment of a package path.
    public static final String PACKAGE_MARKER = "*";

    private final String[] parts;
    private final int hash;

    /// @throws IllegalArgumentException if the path is empty, has an empty segment, or uses the
    /// package marker anywhere but the last segment
    public CodePath(String path) {
        Objects.requireNonNull(path, "path == null");
        if (path.isEmpty()) {
            throw new IllegalArgumentException("path is empty");
        }
        String[] split = path.split("\\.", -1);
        for (int index = 0; index < split.length; index++) {
            String part = split[index];
            if (part.isEmpty()) {
                throw new IllegalArgumentException("path has an empty segment: " + path);
            }
            if (PACKAGE_MARKER.equals(part) && index != split.length - 1) {
                throw new IllegalArgumentException("package marker must be the last segment: " + path);
            }
        }
        this.parts = split;
        this.hash = Arrays.hashCode(split);
    }

    public List<String> parts() {
        return List.of(parts);
    }

    public String joinBy(CharSequence delimiter) {
        return String.join(delimiter, parts);
    }

    /// @return `true` when this path describes a package, that is when it ends with
    /// [#PACKAGE_MARKER]
    public boolean isPackage() {
        return PACKAGE_MARKER.equals(parts[parts.length - 1]);
    }

    /// @return `this` when the path already describes a package, otherwise the path of the
    /// package the type belongs to
    public CodePath asPackage() {
        if (isPackage()) {
            return this;
        }
        String[] copied = parts.clone();
        copied[copied.length - 1] = PACKAGE_MARKER;
        return new CodePath(String.join(".", copied));
    }

    @Override
    public int compareTo(CodePath other) {
        int shared = Math.min(parts.length, other.parts.length);
        for (int index = 0; index < shared; index++) {
            int order = comparePart(parts[index], other.parts[index]);
            if (order != 0) {
                return order;
            }
        }
        return Integer.compare(parts.length, other.parts.length);
    }

    private static int comparePart(String left, String right) {
        boolean leftMarker = PACKAGE_MARKER.equals(left);
        boolean rightMarker = PACKAGE_MARKER.equals(right);
        if (leftMarker != rightMarker) {
            return leftMarker ? -1 : 1;
        }
        return left.compareTo(right);
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof CodePath other && Arrays.equals(parts, other.parts);
    }

    @Override
    public int hashCode() {
        return hash;
    }

    @Override
    public String toString() {
        return "CodePath[" + joinBy(".") + "]";
    }
}
