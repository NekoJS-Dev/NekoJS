package com.tkisor.nekojs.api.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// English documentation for a script-facing type, method, constructor or field.
/// Each annotation becomes a separate JSDoc paragraph in the generated `.d.ts` file.
/// Documentation edits from `modify_type` take precedence over annotations.
///
/// ```java
/// @Doc("Creates an item stack from an id or item-like value.")
/// @Doc("Accepts plain ids like 'minecraft:stone' or '#minecraft:planks' tags.")
/// @Param(name = "id", value = "Item id, tag, or item-like object.")
/// @Return("The resolved ItemStack; never null.")
/// public ItemStack of(Object id) { ... }
/// ```
@Documented
@Repeatable(Doc.Container.class)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
public @interface Doc {

    /** Documentation text. May contain {@code \n} for multi-line paragraphs. */
    String value();

    /** Repeatable container. */
    @Documented
    @Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD})
    @Retention(RetentionPolicy.RUNTIME)
    @interface Container {
        Doc[] value();
    }
}
