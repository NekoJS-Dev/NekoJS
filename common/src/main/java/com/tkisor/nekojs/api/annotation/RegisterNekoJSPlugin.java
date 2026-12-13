package com.tkisor.nekojs.api.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Marks a concrete [com.tkisor.nekojs.api.NekoJSPlugin] implementation for discovery.
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface RegisterNekoJSPlugin {
    /** Only load this plugin on the client process (skipped on a dedicated server). */
    boolean clientOnly() default false;

    /** Only load this plugin when all of the listed mods are present (AND semantics). */
    String[] requiredMods() default {};

    /// The plugin manager lists higher priorities first. Ties sort by fully qualified
    /// implementation class name, then owner ID, both lexicographically.
    /// [com.tkisor.nekojs.api.NekoJSPlugin#CORE_PRIORITY] is reserved for the core plugin.
    int priority() default 1000;
}
