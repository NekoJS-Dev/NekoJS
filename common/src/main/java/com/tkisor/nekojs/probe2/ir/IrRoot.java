package com.tkisor.nekojs.probe2.ir;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/// The root of one generation run and the container of every declaration.
///
/// Declarations are keyed by [CodePath] in a [TreeMap]. That single structure provides the two
/// things a backend needs — lookup by identity and deterministic iteration — so iteration order of
/// transformers and of backends is defined in exactly one place. Packages are a derived view
/// ([#packages]) rather than nodes: a package tree would duplicate the ordering and force every
/// plugin that adds or removes a declaration to fix two structures.
public final class IrRoot implements Code {

    /// Every declaration in the run, ordered by [CodePath].
    public final TreeMap<CodePath, ClassDecl> types = new TreeMap<>();

    /// Adds a declaration and adopts it, replacing any previous entry with the same path.
    ///
    /// @return `decl`, so callers can chain construction
    public ClassDecl add(ClassDecl decl) {
        Objects.requireNonNull(decl, "decl == null");
        decl.parent = this;
        types.put(decl.path, decl);
        return decl;
    }

    public @Nullable ClassDecl get(CodePath path) {
        return types.get(path);
    }

    /// @return the declaration for `cls`, `null` when it is not part of this run
    public @Nullable ClassDecl get(Class<?> cls) {
        return types.get(new CodePath(Objects.requireNonNull(cls, "cls == null").getName()));
    }

    /// Declarations in `packagePath`, in path order.
    ///
    /// @throws IllegalArgumentException if `packagePath` describes a type
    public List<ClassDecl> inPackage(CodePath packagePath) {
        if (!packagePath.isPackage()) {
            throw new IllegalArgumentException("not a package path: " + packagePath);
        }
        List<ClassDecl> result = new ArrayList<>();
        for (ClassDecl decl : types.values()) {
            if (decl.path.asPackage().equals(packagePath)) {
                result.add(decl);
            }
        }
        return List.copyOf(result);
    }

    /// Package paths with their declarations, in path order.
    public Map<CodePath, List<ClassDecl>> packages() {
        Map<CodePath, List<ClassDecl>> result = new LinkedHashMap<>();
        for (ClassDecl decl : types.values()) {
            result.computeIfAbsent(decl.path.asPackage(), ignored -> new ArrayList<>()).add(decl);
        }
        result.replaceAll((ignored, decls) -> List.copyOf(decls));
        return result;
    }

    @Nullable
    @Override
    public Code parent() {
        return null;
    }
}
