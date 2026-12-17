package com.tkisor.nekojs.probe2.ir;

import com.tkisor.nekojs.probe2.ir.type.Type;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/// A field declaration, including enum constants.
///
/// An enum constant keeps the enum class itself as its [type]: the constant is a value of that
/// enum, not a value of some separate type.
public class FieldDecl implements Code {

    /// The reflected Java field, `null` for a plugin-created declaration.
    public final @Nullable Field source;

    /// The name the script surface sees; see [MethodDecl#name] for why there is only one field.
    public String name;

    public @Nullable Type type;

    public boolean isStatic;

    public boolean isFinal;

    /// `true` for an enum constant, so a backend can render the enum body instead of a field.
    public boolean isEnumConstant;

    public boolean hidden;

    public final List<Comment> docs = new ArrayList<>();

    public @Nullable ClassDecl parent;

    /// @throws IllegalArgumentException if `name` is blank
    public FieldDecl(@Nullable Field source, String name) {
        Objects.requireNonNull(name, "name == null");
        if (name.isBlank()) {
            throw new IllegalArgumentException("field name is blank");
        }
        this.source = source;
        this.name = name;
    }

    /// The name Java gave this field, `null` for a plugin-created one. See [MethodDecl#javaName].
    public @Nullable String javaName() {
        return source == null ? null : source.getName();
    }

    /// The class that declared the underlying Java field, `null` for a plugin-created member.
    public @Nullable Class<?> origin() {
        return source == null ? null : source.getDeclaringClass();
    }

    @Nullable
    @Override
    public ClassDecl parent() {
        return parent;
    }
}
