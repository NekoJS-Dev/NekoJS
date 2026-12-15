package com.tkisor.nekojs.api;

import com.tkisor.nekojs.api.annotation.HideFromJS;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.*;
import java.util.*;

/// Queries script-visible Java members. Each [JSBinding] pairs the remapped JavaScript name
/// with the original reflection member and its modifiers.
public final class MemberVisibilityQuery {

    private MemberVisibilityQuery() {}

    // ==================== Data structures ====================

    /**
     * Wraps the JS-side binding information and metadata of a member.
     *
     * @param jsName the name exposed to JS after remapping
     * @param member the original Java reflection member
     * @param <T>    the concrete Member type (Method, Field, Constructor)
     */
    public record JSBinding<T extends Member>(String jsName, T member) {

        public boolean isPublic() {
            return Modifier.isPublic(member.getModifiers());
        }

        public boolean isProtected() {
            return Modifier.isProtected(member.getModifiers());
        }

        public boolean isPrivate() {
            return Modifier.isPrivate(member.getModifiers());
        }

        public boolean isStatic() {
            return Modifier.isStatic(member.getModifiers());
        }

        /** Returns whether the field is final (can mark the .d.ts property readonly). */
        public boolean isFinal() {
            return Modifier.isFinal(member.getModifiers());
        }
    }

    // ==================== Class level ====================

    /// Returns `false` for classes marked with [HideFromJS].
    public static boolean isClassVisible(Class<?> clazz) {
        return !clazz.isAnnotationPresent(HideFromJS.class);
    }

    // ==================== Batch queries (walking the inheritance chain) ====================

    /// Collects static and instance methods from the class and its superclasses, including
    /// non-public methods. A subclass wins when remapped names collide.
    ///
    /// @param clazz the Java class to query
    /// @return an immutable map with one [JSBinding] per remapped method name
    public static Map<String, JSBinding<Method>> getVisibleMethods(Class<?> clazz) {
        Map<String, JSBinding<Method>> result = new LinkedHashMap<>();

        List<Class<?>> hierarchy = getHierarchy(clazz);

        for (Class<?> cls : hierarchy) {
            for (Method m : cls.getDeclaredMethods()) {
                if (m.isBridge() || m.isSynthetic()) continue;

                String jsName = remapMember(m);
                if (jsName != null) {
                    result.put(jsName, new JSBinding<>(jsName, m));
                }
            }
        }

        return Collections.unmodifiableMap(result);
    }

    /// Collects static fields, including inherited and non-public fields. The nearest declaration
    /// wins when remapped names collide.
    ///
    /// @param clazz the Java class to query
    /// @return an immutable map with one [JSBinding] per remapped field name
    public static Map<String, JSBinding<Field>> getVisibleFields(Class<?> clazz) {
        Map<String, JSBinding<Field>> result = new LinkedHashMap<>();

        Class<?> current = clazz;
        while (current != null && current != Object.class) {
            for (Field f : current.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) || f.isSynthetic()) continue;

                String jsName = remapMember(f);
                if (jsName != null) {
                    result.putIfAbsent(jsName, new JSBinding<>(jsName, f));
                }
            }
            current = current.getSuperclass();
        }

        return Collections.unmodifiableMap(result);
    }

    /**
     * Returns every constructor of a class that is exposed to JS, including non-public ones.
     *
     * @param clazz the Java class to query
     * @return an immutable list of bindings for the visible constructors
     */
    public static List<JSBinding<Constructor<?>>> getVisibleConstructors(Class<?> clazz) {
        if (!isClassVisible(clazz)) {
            return Collections.emptyList();
        }

        List<JSBinding<Constructor<?>>> result = new ArrayList<>();
        for (Constructor<?> ctor : clazz.getDeclaredConstructors()) {
            if (!ctor.isSynthetic()) {
                // Constructors need no remap: the name is always the class simple name, called with new from JS.
                String name = clazz.getSimpleName();
                result.add(new JSBinding<>(name, ctor));
            }
        }
        return Collections.unmodifiableList(result);
    }

    // ==================== Helpers and internals ====================

    /**
     * Returns the superclass chain of a class, from the topmost parent (excluding Object) down to
     * the class itself. Parents come before subclasses so that map overwrites work.
     */
    private static List<Class<?>> getHierarchy(Class<?> clazz) {
        List<Class<?>> hierarchy = new ArrayList<>();
        Class<?> current = clazz;
        while (current != null && current != Object.class) {
            hierarchy.add(current);
            current = current.getSuperclass();
        }
        Collections.reverse(hierarchy);
        return hierarchy;
    }

    /** Delegates to {@link JavaMemberIndex#remapName}: hidden members are dropped, unmapped ones keep their name. */
    private static @Nullable String remapMember(Member member) {
        return JavaMemberIndex.remapName(member, null, member.getName());
    }
}