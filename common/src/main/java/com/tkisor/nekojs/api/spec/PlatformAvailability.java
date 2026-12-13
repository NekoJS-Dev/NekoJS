package com.tkisor.nekojs.api.spec;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Declares the platform targets of a spec. Interface-level availability is
/// checked at compile time and in contract tests. Method-level annotations
/// document the availability of individual operations.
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
