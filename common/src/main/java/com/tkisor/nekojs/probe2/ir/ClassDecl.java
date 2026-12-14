package com.tkisor.nekojs.probe2.ir;

import com.tkisor.nekojs.probe2.ir.type.Type;
import com.tkisor.nekojs.probe2.ir.type.VariableType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/// A type declaration: class, interface or enum.
///
/// Public non-final fields hold the mutable parts, so a plugin edits the declaration in place.
/// [#path] and [#source] are final: the identity of a declaration is not up for negotiation, only
/// its contents are.
///
/// [#parent] is the structural link to [IrRoot] and says nothing about where the type came from.
/// That is [#source]'s job — `null` means the declaration was created by a plugin and has no Java
/// class behind it.
///
/// # Inherited members
/// [#methods] and [#fields] hold the members this type declares, plus the inherited overloads that
/// the target language's own inheritance cannot express — an overload hidden by one declared here,
/// a default method behind an `implements` clause. It is not a full expansion of the ancestry: an
/// ordinary inherited method stays where it was declared, reachable through [#superType].
///
/// Each member reports the class that declared it through `ExecutableDecl#origin()`, so a backend
/// decides for itself whether to emit an inherited entry or let the language's inheritance cover it.
///
/// A backend whose target language has no inheritance must expand the ancestry itself, by walking
/// [#superType] and [#interfaces] to the declaration and reading [IrRoot]. The inherited types were
/// expressed in the declaring type's variables, so the expansion restates them in this type's terms
/// through [com.tkisor.nekojs.probe2.ir.transform.IrTransformContext#substitutions]; the IR does not
/// duplicate the ancestry to spare it that lookup.
public class ClassDecl implements Code {

    public enum Kind { CLASS, INTERFACE, ENUM, RECORD }

    /// Identity. Never a package path.
    public final CodePath path;

    /// The reflected Java class, `null` for a plugin-created declaration.
    public final @Nullable Class<?> source;

    public @Nullable IrRoot parent;

    public Kind kind;

    /// Declared type parameters, in declaration order.
    ///
    /// Each entry is the very node every use of that variable maps to:
    /// [com.tkisor.nekojs.probe2.ir.transform.TypeAdapter] keeps one node per reflected variable and
    /// [com.tkisor.nekojs.probe2.ir.transform.TypeAdapter#fromJavaVariable] hands that same node out
    /// for the declaration. A backend therefore answers "which `T` is this" by identity instead of
    /// by name, and a plugin renaming [VariableType#symbol] renames every use with it.
    /// [VariableType#equals] agrees with that identity, so two nodes for the same declared variable
    /// compare equal even when a caller built one of them itself.
    ///
    /// [VariableType#bounds] holds the whole constraint, including the implicit `Object` bound of an
    /// unbounded parameter. Java has no "no bound" state — erasure of a bare `T` is `Object` — and an
    /// empty bounds list would be the node's not-yet-mapped state, not a declaration.
    public final List<VariableType> typeParams = new ArrayList<>();

    /// Superclass, `null` for interfaces and for types extending nothing but `Object`.
    public @Nullable Type superType;

    /// Directly implemented or extended interfaces, in declaration order.
    public final List<Type> interfaces = new ArrayList<>();

    public final List<ConstructorDecl> constructors = new ArrayList<>();

    /// Methods and accessors visible on this type; see the class comment about inherited entries.
    public final List<MethodDecl> methods = new ArrayList<>();

    public final List<FieldDecl> fields = new ArrayList<>();

    /// Derived property views. Deliberately overlaps [#methods]: a bean getter stays callable as a
    /// method, so both lists describe the same accessor from different angles.
    public final List<BeanDecl> beans = new ArrayList<>();

    public final List<Comment> docs = new ArrayList<>();

    /// Member groups that reflection could not reach, recorded so a backend can mark the
    /// declaration as incomplete instead of silently under-reporting.
    public final List<String> memberOmissions = new ArrayList<>();

    public boolean hidden;

    /// @throws IllegalArgumentException if `path` describes a package
    public ClassDecl(@Nullable IrRoot parent, Kind kind, CodePath path, @Nullable Class<?> source) {
        this.parent = parent;
        this.kind = Objects.requireNonNull(kind, "kind == null");
        this.path = Objects.requireNonNull(path, "path == null");
        if (path.isPackage()) {
            throw new IllegalArgumentException("class declaration requires a type path: " + path);
        }
        this.source = source;
    }

    @Nullable
    @Override
    public IrRoot parent() {
        return parent;
    }

    /// Appends a method and adopts it, so [#methods] and `MethodDecl.parent` never disagree.
    public MethodDecl addMethod(MethodDecl decl) {
        Objects.requireNonNull(decl, "decl == null");
        decl.parent = this;
        methods.add(decl);
        return decl;
    }

    /// Appends a constructor and adopts it, so [#constructors] and `ConstructorDecl.parent` never
    /// disagree. Being in this list is the only statement that a member is a constructor.
    public ConstructorDecl addConstructor(ConstructorDecl decl) {
        Objects.requireNonNull(decl, "decl == null");
        decl.parent = this;
        constructors.add(decl);
        return decl;
    }

    /// Appends a field and adopts it.
    public FieldDecl addField(FieldDecl decl) {
        Objects.requireNonNull(decl, "decl == null");
        decl.parent = this;
        fields.add(decl);
        return decl;
    }

    /// Appends a property view and adopts it.
    public BeanDecl addBean(BeanDecl decl) {
        Objects.requireNonNull(decl, "decl == null");
        decl.parent = this;
        beans.add(decl);
        return decl;
    }

    /// @return `true` when [source] is a Java class and [path] describes that class
    public boolean isReflected() {
        return source != null;
    }
}
