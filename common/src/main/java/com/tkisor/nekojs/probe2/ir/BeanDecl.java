package com.tkisor.nekojs.probe2.ir;

import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/// A property view over a method or field.
///
/// JavaBeans accessors expose a property whose read and write types genuinely differ, so the two
/// directions are distinct nodes: [Getter] and [Setter]. A read-write property therefore owns up
/// to two nodes sharing one [#name] and, when a field backs it, one [#field] reference. Backends
/// group by [#name] to emit the property once.
///
/// [#name] is stored rather than derived on read. Deriving it would make a property disappear
/// silently as soon as a transformer renamed the accessor to something the bean rules no longer
/// recognise; [#resyncName] makes that an explicit request instead.
public abstract class BeanDecl implements Code {

    /// Property name.
    public String name;

    /// The field backing this property, `null` when the property lives only in accessors.
    ///
    /// Shared by the [Getter] and [Setter] of the same property: it is a reference to an entry in
    /// [ClassDecl#fields], not a copy.
    public final @Nullable FieldDecl field;

    public @Nullable ClassDecl parent;

    /// @throws IllegalArgumentException if `name` is blank
    protected BeanDecl(@Nullable FieldDecl field, String name) {
        Objects.requireNonNull(name, "name == null");
        if (name.isBlank()) {
            throw new IllegalArgumentException("property name is blank");
        }
        this.field = field;
        this.name = name;
    }

    /// The accessor that introduces this property.
    public abstract @Nullable MethodDecl accessor();

    /// Whether this node exposes reading.
    ///
    /// A [Getter] answers `true`. A [Setter] answers `true` only when a field backs the property,
    /// which is the one read path visible from the write side.
    public abstract boolean readable();

    /// Whether this node exposes writing.
    ///
    /// A [Setter] answers `true`. A [Getter] answers `true` only when a non-final field backs the
    /// property, which is the write path available without a setter.
    public abstract boolean writable();

    /// @return the name the current accessor implies, `null` when it no longer follows the bean
    ///         naming rules
    protected abstract @Nullable String derivedName();

    /// Recomputes [#name] from the current accessor name.
    ///
    /// @return `true` when the name changed or already matched, `false` when the accessor no
    ///         longer implies a property name, in which case [#name] is left untouched
    public boolean resyncName() {
        String derived = derivedName();
        if (derived == null || derived.isEmpty()) {
            return false;
        }
        name = derived;
        return true;
    }

    /// The class that declared the underlying accessor, `null` for a plugin-created property.
    public @Nullable Class<?> origin() {
        MethodDecl accessor = accessor();
        return accessor == null ? null : accessor.origin();
    }

    @Nullable
    @Override
    public ClassDecl parent() {
        return parent;
    }

    /// @throws IllegalArgumentException when the accessor name does not imply a property name
    protected static String requireDerivedName(@Nullable String derived, MethodDecl accessor) {
        if (derived == null || derived.isEmpty()) {
            throw new IllegalArgumentException("accessor does not follow the bean naming rules: "
                + accessor.effectiveName());
        }
        return derived;
    }

    /// The read side of a property.
    public static final class Getter extends BeanDecl {

        public final MethodDecl getter;

        public Getter(MethodDecl getter) {
            this(getter, null);
        }

        public Getter(MethodDecl getter, @Nullable FieldDecl field) {
            this(getter, field, requireDerivedName(
                BeanNaming.propertyNameFromGetter(requireAccessor(getter).effectiveName()), getter));
        }

        public Getter(MethodDecl getter, @Nullable FieldDecl field, String name) {
            super(field, name);
            this.getter = requireAccessor(getter);
        }

        private static MethodDecl requireAccessor(MethodDecl getter) {
            return Objects.requireNonNull(getter, "getter == null");
        }

        @Override
        public MethodDecl accessor() {
            return getter;
        }

        @Override
        public boolean readable() {
            return true;
        }

        @Override
        public boolean writable() {
            return field != null && !field.isFinal;
        }

        @Override
        protected @Nullable String derivedName() {
            return BeanNaming.propertyNameFromGetter(getter.effectiveName());
        }
    }

    /// The write side of a property.
    public static final class Setter extends BeanDecl {

        public final MethodDecl setter;

        public Setter(MethodDecl setter) {
            this(setter, null);
        }

        public Setter(MethodDecl setter, @Nullable FieldDecl field) {
            this(setter, field, requireDerivedName(
                BeanNaming.propertyNameFromSetter(requireAccessor(setter).effectiveName()), setter));
        }

        public Setter(MethodDecl setter, @Nullable FieldDecl field, String name) {
            super(field, name);
            this.setter = requireAccessor(setter);
        }

        private static MethodDecl requireAccessor(MethodDecl setter) {
            return Objects.requireNonNull(setter, "setter == null");
        }

        @Override
        public MethodDecl accessor() {
            return setter;
        }

        @Override
        public boolean readable() {
            return field != null;
        }

        @Override
        public boolean writable() {
            return true;
        }

        @Override
        protected @Nullable String derivedName() {
            return BeanNaming.propertyNameFromSetter(setter.effectiveName());
        }
    }
}
