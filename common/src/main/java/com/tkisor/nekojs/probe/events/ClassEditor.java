package com.tkisor.nekojs.probe.events;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.probe.ir.FieldDecl;
import com.tkisor.nekojs.probe.ir.MethodDecl;
import com.tkisor.nekojs.probe.ir.TypeDecl;
import com.tkisor.nekojs.probe.ir.TypeSlot;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/// Edits one [TypeDecl] in `probe.modify_type` via [ProbeModifyTypeEventJS#forClass(String)].
/// A method name selects all matching method and constructor overloads. Missing members
/// leave the declaration unchanged.
///
/// Type arguments accept [com.tkisor.nekojs.api.surface.ApiTypeRef] or a string.
/// Dotted strings name Java classes; other strings name primitive types. For composite
/// types use [ProbeModifyTypeEventJS#array] or [ProbeModifyTypeEventJS#union].
public final class ClassEditor {
    private final Supplier<TypeDecl> target;

    ClassEditor(TypeDecl decl) {
        this(() -> decl);
    }

    ClassEditor(Supplier<TypeDecl> target) {
        this.target = target;
    }

    private TypeDecl touched() {
        TypeDecl decl = target.get();
        decl.mutated = true;
        return decl;
    }

    // ==================== Class level ====================

    /** Hides the whole class (rendered as an empty declaration). */
    public ClassEditor hide() {
        touched().hidden = true;
        return this;
    }

    /** Replaces the class documentation. */
    public ClassEditor setDoc(String doc) {
        TypeDecl decl = touched();
        decl.docs.clear();
        if (doc != null) decl.docs.add(doc);
        return this;
    }

    /** Renames the class: the TS/Python output uses the new name, and an enum's self-references are renamed too. */
    public ClassEditor renameClass(String newName) {
        touched().renameTo = newName;
        return this;
    }

    /** Changes the superclass type. */
    public ClassEditor changeSuper(Object type) {
        TypeDecl decl = touched();
        decl.superType = ProbeModifyTypeEventJS.override(decl.superType, type);
        return this;
    }

    // ==================== Method level ====================

    public boolean hasMethod(String name) {
        return !matchingMethods(name).isEmpty();
    }

    /** Renames a method (affects every overload with that name). */
    public ClassEditor renameMethod(String name, String newName) {
        return editMethods(name, m -> m.renameTo = newName);
    }

    /** Hides a method (all overloads with that name). */
    public ClassEditor hideMethod(String name) {
        return editMethods(name, m -> m.hidden = true);
    }

    /** Replaces a method's documentation (all overloads with that name). */
    public ClassEditor setMethodDoc(String name, String doc) {
        return editMethods(name, m -> {
            m.docs.clear();
            if (doc != null) m.docs.add(doc);
        });
    }

    /** Changes a method's return type (all overloads with that name). */
    public ClassEditor changeReturnType(String name, Object type) {
        return editMethods(name, m -> m.returnType = ProbeModifyTypeEventJS.override(m.returnType, type));
    }

    /** Changes the type of the parameter at the given position (every overload with that name that has a parameter there). */
    public ClassEditor changeParamType(String name, int index, Object type) {
        return editMethods(name, m -> index >= 0 && index < m.params.size(), m -> {
            if (index >= 0 && index < m.params.size()) {
                var p = m.params.get(index);
                p.type = ProbeModifyTypeEventJS.override(p.type, type);
            }
        });
    }

    /** Changes a parameter type by name (every parameter with that name in all overloads). */
    public ClassEditor changeParamType(String name, String paramName, Object type) {
        if (paramName == null) return this;
        return editMethods(name, m -> m.params.stream().anyMatch(p -> paramName.equals(p.name)), m -> {
            for (var p : m.params) {
                if (paramName.equals(p.name)) {
                    p.type = ProbeModifyTypeEventJS.override(p.type, type);
                }
            }
        });
    }

    /** Renames a method parameter by name. */
    public ClassEditor renameParam(String name, String paramName, String newName) {
        if (paramName == null) return this;
        return editMethods(name, m -> m.params.stream().anyMatch(p -> paramName.equals(p.name)), m -> {
            for (var p : m.params) if (paramName.equals(p.name)) p.name = newName;
        });
    }

    /** Removes a method parameter by index. */
    public ClassEditor removeParam(String name, int index) {
        return editMethods(name, m -> index >= 0 && index < m.params.size(), m -> {
            if (index >= 0 && index < m.params.size()) m.params.remove(index);
        });
    }

    /// Marks the named parameter as optional (`name?: type` in TypeScript).
    ///
    /// @throws IllegalStateException if a required parameter follows an optional or varargs parameter
    public ClassEditor markOptional(String name, String paramName) {
        if (paramName == null) return this;
        return editMethods(name, m -> m.params.stream().anyMatch(p -> paramName.equals(p.name)), m -> {
            for (var p : m.params) if (paramName.equals(p.name)) p.optional = true;
            validateOptionalParamsTrail(m, "markOptional('" + name + "', '" + paramName + "')");
        });
    }

    /// Appends a required parameter to each matching overload.
    ///
    /// @throws IllegalStateException if an optional or varargs parameter precedes it
    public ClassEditor addParam(String name, String paramName, Object type) {
        return editMethods(name, m -> {
            TypeSlot slot = ProbeModifyTypeEventJS.override(null, type);
            m.params.add(new MethodDecl.MethodParam(paramName, slot, false));
            validateOptionalParamsTrail(m, "addParam('" + name + "', '" + paramName + "')");
        });
    }

    /// Varargs count as optional when checking that required parameters come first.
    private void validateOptionalParamsTrail(MethodDecl m, String op) {
        boolean seenOptional = false;
        for (var p : m.params) {
            if (p.optional || p.varargs) {
                seenOptional = true;
            } else if (seenOptional) {
                throw new IllegalStateException("probe.modify_type " + op + " on " + target.get().fqn
                        + " would place required parameter '" + p.name + "' of method '" + m.name
                        + "' after an optional parameter; optional parameters must be trailing");
            }
        }
    }

    /// Adds an instance method. Each parameter is `name:type` (split at the first colon)
    /// or `type` with a generated name (`arg0`, `arg1`, ...). A `null` array means no parameters.
    /// Callers are responsible for valid identifiers.
    ///
    /// @throws IllegalArgumentException for a non-string entry, empty name or blank type
    public ClassEditor addMethod(String name, Object returnType, Object... paramSpecs) {
        return addMethodInternal(name, returnType, false, paramSpecs);
    }

    /** Adds a static method (same semantics as {@link #addMethod}, with isStatic = true). */
    public ClassEditor addStaticMethod(String name, Object returnType, Object... paramSpecs) {
        return addMethodInternal(name, returnType, true, paramSpecs);
    }

    private ClassEditor addMethodInternal(String name, Object returnType, boolean isStatic, Object[] paramSpecs) {
        TypeDecl decl = touched();
        MethodDecl m = new MethodDecl(name);
        m.isStatic = isStatic;
        m.returnType = ProbeModifyTypeEventJS.override(null, returnType);
        if (paramSpecs != null) {
            for (int i = 0; i < paramSpecs.length; i++) {
                Object spec = paramSpecs[i];
                if (!(spec instanceof String text)) {
                    throw new IllegalArgumentException("param spec must be a String, got: "
                            + (spec == null ? "null" : spec.getClass().getName()));
                }
                int colon = text.indexOf(':');
                String pName;
                String pType;
                if (colon >= 0) {
                    pName = text.substring(0, colon);
                    pType = text.substring(colon + 1);
                } else {
                    pName = "arg" + i;
                    pType = text;
                }
                if (pName.isEmpty()) {
                    throw new IllegalArgumentException("param name must not be empty: '" + text + "'");
                }
                if (pType.isBlank()) {
                    throw new IllegalArgumentException("param type must not be blank: '" + text + "'");
                }
                TypeSlot slot = ProbeModifyTypeEventJS.override(null, pType);
                m.params.add(new MethodDecl.MethodParam(pName, slot, false));
            }
        }
        decl.methods.add(m);
        return this;
    }

    // ==================== Field level ====================

    public boolean hasField(String name) {
        for (FieldDecl f : target.get().fields) if (f.name.equals(name)) return true;
        return false;
    }

    public ClassEditor renameField(String name, String newName) {
        return editField(name, f -> f.renameTo = newName);
    }

    public ClassEditor hideField(String name) {
        return editField(name, f -> f.hidden = true);
    }

    public ClassEditor changeFieldType(String name, Object type) {
        return editField(name, f -> f.type = ProbeModifyTypeEventJS.override(f.type, type));
    }

    /** Attaches a documentation comment to the named field in the generated declaration. */
    public ClassEditor setFieldDoc(String name, String doc) {
        return editField(name, f -> {
            f.docs.clear();
            if (doc != null) f.docs.add(doc);
        });
    }

    // ==================== Internals ====================

    private List<MethodDecl> matchingMethods(String name) {
        TypeDecl decl = target.get();
        List<MethodDecl> out = new ArrayList<>();
        for (MethodDecl m : decl.methods) if (m.name.equals(name)) out.add(m);
        for (MethodDecl c : decl.constructors) if (c.name.equals(name)) out.add(c);
        return out;
    }

    private ClassEditor editMethods(String name, Consumer<MethodDecl> op) {
        return editMethods(name, method -> true, op);
    }

    private ClassEditor editMethods(String name, Predicate<MethodDecl> hasTarget, Consumer<MethodDecl> op) {
        List<MethodDecl> matches = matchingMethods(name);
        if (matches.isEmpty()) {
            NekoJS.LOGGER.debug("probe.modify_type: method '{}' not found in {}", name, target.get().fqn);
            return this;
        }
        TypeDecl decl = touched();
        boolean matched = false;
        for (MethodDecl m : matches) {
            // Missing parameter selectors remain no-ops, while existing edit validation still runs.
            if (hasTarget.test(m)) {
                m.explicitlyEdited = true;
                matched = true;
            }
            op.accept(m);
        }
        if (!matched) {
            NekoJS.LOGGER.debug("probe.modify_type: no overload of '{}' in {} matches the selector", name, decl.fqn);
        }
        return this;
    }

    private ClassEditor editField(String name, Consumer<FieldDecl> op) {
        TypeDecl decl = target.get();
        FieldDecl found = null;
        for (FieldDecl f : decl.fields) if (f.name.equals(name)) { found = f; break; }
        if (found == null) {
            NekoJS.LOGGER.debug("probe.modify_type: field '{}' not found in {}", name, decl.fqn);
            return this;
        }
        touched();
        op.accept(found);
        return this;
    }
}
