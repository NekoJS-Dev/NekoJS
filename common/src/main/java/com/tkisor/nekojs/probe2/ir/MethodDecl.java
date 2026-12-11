package com.tkisor.nekojs.probe2.ir;

import com.tkisor.nekojs.api.AdapterInputShape;
import com.tkisor.nekojs.probe2.ir.type.Type;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Executable;
import java.lang.reflect.Parameter;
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

    /// `true` when the declaration was written with a variable-arity last parameter.
    ///
    /// Java permits at most one such parameter and only in the last position, so the flag belongs
    /// to the declaration: a per-parameter flag would also allow stating two, and every reader
    /// would have to search the parameter list for the marked one. [#variadicParam] is the single
    /// definition of which parameter that is.
    ///
    /// The flag is not derivable from the types: `f(int[])` and `f(int...)` are different
    /// signatures with identical parameter types, and `...` is what a backend must render.
    public boolean varargs;

    /// `true` for a member excluded from the script surface, such as `@HideFromJS`.
    public boolean hidden;

    public final List<Comment> docs = new ArrayList<>();

    /// Hand-written overloads from `@Overload`, emitted in addition to the reflected signature.
    public final List<Overload> overloads = new ArrayList<>();

    /// Return type replacements for specific backends, keyed by a backend identifier.
    ///
    /// This is the only place a backend identifier is allowed to appear, and the IR itself assigns
    /// no meaning to the key: an entry exists because some annotation declared that a particular
    /// backend must render a different type than [#returnType]. A backend that finds no entry for
    /// itself keeps [#returnType], so a hint meant for one language never leaks into another.
    public final Map<String, Type> returnTypeOverrides = new LinkedHashMap<>();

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

    /// @return the variable-arity parameter — the last one — or `null` when [#varargs] is unset or
    ///     there are no parameters at all
    public @Nullable Param variadicParam() {
        return varargs && !params.isEmpty() ? params.getLast() : null;
    }

    @Nullable
    @Override
    public ClassDecl parent() {
        return parent;
    }

    /// A method parameter.
    public static final class Param {
        /// The reflected parameter, `null` for a plugin-created or hand-built parameter.
        ///
        /// Kept because a parameter carries metadata of its own — an annotation that replaces its
        /// declared shape lives on the [java.lang.reflect.Parameter], not on the executing method.
        public final @Nullable Parameter source;

        public String name;
        /// The declared type, as reflection reports it — for a varargs parameter that is the array
        /// type `T[]`, not its component.
        ///
        /// [#MethodDecl#varargs] records the `...` separately instead of the type system collapsing
        /// the two. A declared type is the more faithful thing to store: it is what
        /// `Method#getGenericParameterTypes()` answers, so a restored contract and a reflected
        /// signature agree without a translation step, and two overloads never collide on a key.
        /// A backend that needs the element type unwraps one level, which is a structural test
        /// (`JavaArrayType#component`), not string surgery.
        public @Nullable Type type;
        public boolean optional;

        /// The input shape a script may pass instead of the declared type.
        ///
        /// A shape describes accepted values — a string, a host object, an object with slots — not
        /// syntax, so it stays outside the [Type] model and no backend has to understand it unless
        /// it renders input declarations.
        public @Nullable AdapterInputShape inputShape;

        public Param(@Nullable Parameter source, String name, @Nullable Type type) {
            this.source = source;
            this.name = Objects.requireNonNull(name, "name == null");
            this.type = type;
        }

        public Param(String name, @Nullable Type type) {
            this(null, name, type);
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
