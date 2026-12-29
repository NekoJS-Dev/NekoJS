package com.tkisor.nekojs.probe2.ir;

import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/// The JavaBeans naming rules that decide which accessor exposes which property.
///
/// Shared by the generation pass, which pairs accessors, and by [BeanDecl#resyncName], which
/// recomputes a property name after a transformer renamed its accessor. Keeping one implementation
/// prevents the two from drifting apart.
///
/// Case mapping uses [Locale#ROOT] explicitly: the default locale (Turkish, for instance) maps
/// `I` to a dotless letter and would otherwise change the result.
public final class BeanNaming {
    private BeanNaming() {
    }

    /// @return `true` for `getX` with a suffix, and for `isX` with a suffix
    public static boolean isGetterName(@Nullable String name) {
        if (name == null) {
            return false;
        }
        return name.startsWith("get") && name.length() > 3 || name.startsWith("is") && name.length() > 2;
    }

    /// @return `true` for `setX` with a suffix
    public static boolean isSetterName(@Nullable String name) {
        return name != null && name.startsWith("set") && name.length() > 3;
    }

    /// @return the property exposed by a getter name, `null` when the name is not a getter
    public static @Nullable String propertyNameFromGetter(@Nullable String name) {
        if (name == null) {
            return null;
        }
        if (name.startsWith("get") && name.length() > 3) {
            return decapitalize(name.substring(3));
        }
        if (name.startsWith("is") && name.length() > 2) {
            return decapitalize(name.substring(2));
        }
        return null;
    }

    /// @return the property exposed by a setter name, `null` when the name is not a setter
    public static @Nullable String propertyNameFromSetter(@Nullable String name) {
        if (!isSetterName(name)) {
            return null;
        }
        return decapitalize(name.substring(3));
    }

    /// @return the canonical setter name for `property`
    public static String setterNameOf(String property) {
        return "set" + capitalize(property);
    }

    /// @return `text` with its first character lower-cased under [Locale#ROOT]
    public static String decapitalize(String text) {
        if (text.isEmpty()) {
            return text;
        }
        return text.substring(0, 1).toLowerCase(Locale.ROOT) + text.substring(1);
    }

    /// @return `text` with its first character upper-cased under [Locale#ROOT]
    public static String capitalize(String text) {
        if (text.isEmpty()) {
            return text;
        }
        return text.substring(0, 1).toUpperCase(Locale.ROOT) + text.substring(1);
    }
}
