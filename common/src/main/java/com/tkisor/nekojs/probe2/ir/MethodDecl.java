package com.tkisor.nekojs.probe2.ir;

import com.tkisor.nekojs.probe2.ir.type.Type;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Executable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/// A method or constructor declaration, including Bean accessors.
///
/// [#source] keeps the Java identity of the member. It is what makes an inherited copy
/// distinguishable from a declared one — see [#origin] — and it is the only thing that survives a
/// transformer rewriting the signature. It is final for the same reason [#ClassDecl#path] is.
///
/// The reflected type is [Executable] rather than [java.lang.reflect.Method] because a constructor
/// carries the same provenance and the same declaring class. [#isConstructor] tells the two apart.
///
/// Accessor flags live on [BeanDecl], not here: a method is a method, and the property it exposes
/// is a separate view over it.
public class MethodDecl implements Code {

    /// The reflected Java method or constructor, `null` for a plugin-created declaration.
    public final @Nullable Executable source;

    /// Java name. Rendered only when [#renameTo] is unset.
    public String name;

    /// JavaScript-side name from `@Remap` / `@RemapByPrefix`; `null` keeps [#name].
    public @Nullable String renameTo;

    public final List<Param> params = new ArrayList<>();

    /// Return type, `null` for a constructor.
    public @Nullable Type returnType;

    public final List<String> typeParams = new ArrayList<>();

    /// Bounds of [#typeParams], keyed by parameter name. Names without an explicit bound are absent.
    public final Map<String, List<Type>> typeParameterBounds = new LinkedHashMap<>();

    public boolean isStatic;

    public boolean isConstructor;

    /// `true` for a member excluded from the script surface, such as `@HideFromJS`.
    public boolean hidden;

    public final List<Comment> docs = new ArrayList<>();

    /// Hand-written overloads from `@Overload`, emitted in addition to the reflected signature.
    public final List<Overload> overloads = new ArrayList<>();

    public @Nullable ClassDecl parent;

    /// @throws IllegalArgumentException if `name` is blank
    public MethodDecl(@Nullable Executable source, String name) {
        Objects.requireNonNull(name, "name == null");
        if (name.isBlank()) {
            throw new IllegalArgumentException("method name is blank");
        }
        this.source = source;
        this.name = name;
    }

    /// @return [#renameTo] when set, otherwise [#name]
    public String effectiveName() {
        return renameTo != null ? renameTo : name;
    }

    /// The class that declared the underlying Java method, `null` for a plugin-created member.
    ///
    /// Derived from [source] rather than stored: a second copy would drift. A backend compares it
    /// with `parent.source` to tell a declared member from an inherited one.
    public @Nullable Class<?> origin() {
        return source == null ? null : source.getDeclaringClass();
    }

    @Nullable
    @Override
    public ClassDecl parent() {
        return parent;
    }

    /// A method parameter.
    public static final class Param {
        public String name;
        public @Nullable Type type;
        /// A varargs parameter is flattened to its component type; this flag records that it was
        /// declared with `...` so the backend can render the spread again.
        public boolean varargs;
        public boolean optional;

        public Param(String name, @Nullable Type type, boolean varargs) {
            this.name = Objects.requireNonNull(name, "name == null");
            this.type = type;
            this.varargs = varargs;
        }

        public Param(String name, @Nullable Type type) {
            this(name, type, false);
        }
    }

    /// One hand-written overload from `@Overload`.
    ///
    /// Parameter entries and the return expression are emitted verbatim: these signatures describe
    /// positions that reflection cannot express, so they never pass through the [Type] model. Empty
    /// [returns] keeps the reflected return type.
    public record Overload(List<String> params, String returns, List<Comment> docs) {
        public Overload {
            params = List.copyOf(Objects.requireNonNull(params, "params == null"));
            returns = returns == null ? "" : returns;
            docs = List.copyOf(Objects.requireNonNull(docs, "docs == null"));
        }

        public Overload(List<String> params) {
            this(params, "", List.of());
        }
    }
}
