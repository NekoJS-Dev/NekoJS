package com.tkisor.nekojs.api.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Marks a data or facade type as a receiver for script extension methods.
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface ContractReceiver {

    /** Contract name exposed to JS; empty (default) means "use the class simple name". */
    String value() default "";
}
