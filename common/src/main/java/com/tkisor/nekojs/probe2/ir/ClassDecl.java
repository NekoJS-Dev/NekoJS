package com.tkisor.nekojs.probe2.ir;

import com.tkisor.nekojs.probe2.ir.type.Type;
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
/// Each member reports the class that declared it through `MethodDecl#origin()`, so a backend
/// decides for itself whether to emit an inherited entry or let the language's inheritance cover it.
public class ClassDecl implements Code {

    public enum Kind { CLASS, INTERFACE, ENUM, RECORD }

    /// Identity. Never a package path.
    public final CodePath path;

    /// The reflected Java class, `null` for a plugin-created declaration.
    public final @Nullable Class<?> source;

    public @Nullable IrRoot parent;

    public Kind kind;

    public final List<TypeParam> typeParams = new ArrayList<>();

    /// Superclass, `null` for interfaces and for types extending nothing but `Object`.
    public @Nullable Type superType;

    /// Directly implemented or extended interfaces, in declaration order.
    public final List<Type> interfaces = new ArrayList<>();

    public final List<MethodDecl> constructors = new ArrayList<>();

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

    /// Appends a constructor and adopts it, marking it as a constructor so backends can rely on
    /// the flag instead of on which list the entry came from.
    public MethodDecl addConstructor(MethodDecl decl) {
        Objects.requireNonNull(decl, "decl == null");
        decl.isConstructor = true;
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

    /// A class-level type parameter and its constraints.
    public static final class TypeParam {
        public final String name;

        /// Primary constraint, `null` for an unbounded parameter.
        public @Nullable Type bound;

        /// Additional intersection bounds from reflection, in declaration order.
        public final List<Type> additionalBounds;

        private final Type originalBound;

        public TypeParam(String name, @Nullable Type bound) {
            this(name, bound, List.of());
        }

        /// @throws IllegalArgumentException if `name` is blank
        public TypeParam(String name, @Nullable Type bound, List<Type> additionalBounds) {
            Objects.requireNonNull(name, "name == null");
            if (name.isBlank()) {
                throw new IllegalArgumentException("type parameter name is blank");
            }
            this.name = name;
            this.bound = bound;
            this.originalBound = bound;
            this.additionalBounds = List.copyOf(Objects.requireNonNull(additionalBounds, "additionalBounds == null"));
        }

        /// The effective constraint.
        ///
        /// Replacing [bound] replaces the whole constraint, so reflected secondary bounds do not
        /// reappear after an explicit edit. Mutation in place of the bound object is not detected:
        /// only reassignment of the field drops the additional bounds.
        public List<Type> bounds() {
            if (bound == null) {
                return List.of();
            }
            if (additionalBounds.isEmpty() || bound != originalBound) {
                return List.of(bound);
            }
            List<Type> all = new ArrayList<>(additionalBounds.size() + 1);
            all.add(bound);
            all.addAll(additionalBounds);
            return List.copyOf(all);
        }
    }
}
