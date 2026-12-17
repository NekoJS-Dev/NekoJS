package com.tkisor.nekojs.probe2.ir;

import com.tkisor.nekojs.api.AdapterInputShape;
import com.tkisor.nekojs.probe2.ir.type.Type;
import com.tkisor.nekojs.probe2.ir.type.VariableType;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Executable;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/// What a [MethodDecl] and a [ConstructorDecl] have in common.
///
/// Java models both as [Executable], and so does the IR: the provenance, the parameters, the declared
/// type variables, the `...` flag, the hidden flag and the docs are stated once here instead of
/// twice. [#parent] belongs here too, because every hook that receives a member needs the same way
/// back to the owner.
///
/// The base is deliberately not a substitute for either subclass. A constructor has no name of its
/// own and no return type, so [ConstructorDecl] states neither, and a name exists only on
/// [MethodDecl]. A backend that needs a constructor's class name reads it from the owner, exactly as
/// it renders the type's own name.
///
/// [Param] and [Overload] live here because both kinds carry them. Java inherits static nested types,
/// so the historical spelling `MethodDecl.Param` still resolves to the same class.
public abstract class ExecutableDecl<E extends Executable> implements Code {

    /// The reflected Java member, `null` for a plugin-created declaration.
    ///
    /// It is final for the same reason [ClassDecl#path] is.
    public final @Nullable E source;

    public final List<Param> params = new ArrayList<>();

    public final List<VariableType> typeParams = new ArrayList<>();

    /// `true` when the declaration was written with a variable-arity last parameter.
    public boolean varargs;

    /// `true` for a member excluded from the script surface, such as `@HideFromJS`.
    public boolean hidden;

    public final List<Comment> docs = new ArrayList<>();

    /// Hand-written overloads from `@Overload`, emitted in addition to the reflected signature.
    public final List<Overload> overloads = new ArrayList<>();

    public @Nullable ClassDecl parent;

    protected ExecutableDecl(@Nullable E source) {
        this.source = source;
    }

    /// The name a diagnostic prints — not a script-visible name.
    ///
    /// A method answers its [MethodDecl#name]. A constructor has no name of its own, so it answers
    /// `<init>`, which is what the JVM itself calls it; anything else would be a second copy of the
    /// owning class's name.
    public abstract String targetName();

    /// The class that declared the underlying Java member, `null` for a plugin-created member.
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
        /// [ExecutableDecl#varargs] records the `...` separately instead of the type system
        /// collapsing the two. A declared type is the more faithful thing to store: it is what
        /// `Method#getGenericParameterTypes()` answers, so a restored contract and a reflected
        /// signature agree without a translation step, and two overloads never collide on a key.
        /// A backend that needs the element type unwraps one level, which is a structural test
        /// (`ArrayType#component`), not string surgery.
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
