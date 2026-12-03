package com.tkisor.nekojs.api.spec;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Declares which loader and Minecraft version targets a spec interface or method applies to.
///
/// On a spec interface, this defines the availability envelope checked at compile time by
/// `SpecCoverageProcessor` and at test time by `PlatformSpecContractGateTest`:
/// - `loaders`: case-insensitive loader IDs (for example `"neoforge"`, `"fabric"`, `"cleanroom"`);
///   empty means all loaders.
/// - `minMc`: inclusive minimum dot-separated numeric Minecraft version (for example `"26.1"`,
///   `"1.21.1"`); empty means no lower bound.
/// - `maxMc`: inclusive maximum dot-separated numeric Minecraft version; empty means no upper bound.
///
/// On a single method, it documents that method's availability outside the spec interface level.
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface PlatformAvailability {

    /// Case-insensitive loader IDs required to implement this spec or method. Empty means all loaders.
    String[] loaders() default {};

    /// Inclusive minimum dot-separated numeric Minecraft version (for example `"26.1"` or `"1.21.1"`).
    /// Empty means no lower version bound.
    String minMc() default "";

    /// Inclusive maximum dot-separated numeric Minecraft version. Empty means no upper version bound.
    String maxMc() default "";
}
