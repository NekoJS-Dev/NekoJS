package com.tkisor.nekojs.probe2.ir;

import com.tkisor.nekojs.probe2.ir.type.Type;
import java.lang.reflect.Method;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Executable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/// A method declaration, including Bean accessors.
///
/// See [ExecutableDecl] for what seems to be missing on a method. What is left here is what only
/// a method has: name, return type and a receiver.
///
/// Accessor flags live on [BeanDecl], not here: a method is a method, and the property it exposes
/// is a separate view over it.
public class MethodDecl extends ExecutableDecl<Method> {

    /// The name the script surface sees: the Java name, or the one `@Remap` / `@RemapByPrefix`
    /// declared, already resolved during generation.
    ///
    /// One field, because the two names are one decision. Keeping a Java name plus a `renameTo`
    /// override forces every reader to pick between them — the sort key, the Bean pairing, the
    /// diagnostics and the renderer all had to know which one they wanted — and a synthetic member,
    /// which has no Java name to fall back to, had to leave one of the two unset. A reflected
    /// member that a transformer renames keeps its Java identity in [source], reachable through
    /// [#javaName]; a synthetic member has no other name to preserve.
    public String name;

    /// Return type, `null` when a plugin has not decided it yet.
    ///
    /// Every Java method has one; the field is nullable because a synthetic method may be built
    /// before its type is known. A constructor has no such field at all — see [ConstructorDecl].
    public @Nullable Type returnType;

    public boolean isStatic;

    /// Return type replacements for specific backends, keyed by a backend identifier.
    ///
    /// This is the only place a backend identifier is allowed to appear, and the IR itself assigns
    /// no meaning to the key: an entry exists because some annotation declared that a particular
    /// backend must render a different type than [#returnType]. A backend that finds no entry for
    /// itself keeps [#returnType], so a hint meant for one language never leaks into another.
    public final Map<String, Type> returnTypeOverrides = new LinkedHashMap<>();

    /// @throws IllegalArgumentException if `name` is blank
    public MethodDecl(@Nullable Method source, String name) {
        super(source);
        Objects.requireNonNull(name, "name == null");
        if (name.isBlank()) {
            throw new IllegalArgumentException("method name is blank");
        }
        this.name = name;
    }

    @Override
    public String targetName() {
        return name;
    }

    /// The name Java gave this member, `null` for a plugin-created one.
    ///
    /// The only thing a rename could otherwise destroy: [name] is what the script sees, so a member
    /// remapped by an annotation or renamed by a transformer still answers its Java name here. It is
    /// also the tie-breaker that keeps ordering deterministic when two members remap to one name.
    public @Nullable String javaName() {
        return source == null ? null : source.getName();
    }
}
