package com.tkisor.nekojs.probe.events;

import com.tkisor.nekojs.api.surface.ApiTypeRef;
import com.tkisor.nekojs.probe.ir.FieldDecl;
import com.tkisor.nekojs.probe.ir.MethodDecl;
import com.tkisor.nekojs.probe.ir.TypeDecl;
import com.tkisor.nekojs.probe.ir.TypeSlot;

import java.util.LinkedHashMap;
import java.util.Map;

/// The `probe.assign_type` event redirects matching Java types globally with
/// [#assign(String, Object)]. A later explicit `modify_type` assignment takes precedence.
///
/// @see #applyTo
public final class ProbeAssignTypeEventJS {
    private final Map<String, ApiTypeRef> assignments = new LinkedHashMap<>();

    /** Registers a redirect: rewrites every occurrence of the Java fully qualified name {@code javaFqn} to
     *  {@code typeDesc} (a string or an ApiTypeRef). */
    public void assign(String javaFqn, Object typeDesc) {
        if (javaFqn == null || javaFqn.isBlank()) return;
        assignments.put(javaFqn, ProbeModifyTypeEventJS.resolveType(typeDesc));
    }

    public boolean has(String javaFqn) {
        return assignments.containsKey(javaFqn);
    }

    public Map<String, ApiTypeRef> assignments() {
        return assignments;
    }

    /// Applies the redirects and returns the number of replaced slots. Marks changed
    /// declarations for TypeScript re-rendering.
    public static int applyTo(TypeDecl d, Map<String, ApiTypeRef> map) {
        if (map == null || map.isEmpty() || d == null) return 0;
        int count = 0;
        if (d.superType != null) count += applySlot(d, d.superType, map);
        for (TypeSlot s : d.interfaces) count += applySlot(d, s, map);
        for (MethodDecl c : d.constructors) count += applyMethod(d, c, map);
        for (MethodDecl m : d.methods) count += applyMethod(d, m, map);
        for (FieldDecl f : d.fields) if (f.type != null) count += applySlot(d, f.type, map);
        for (TypeDecl.TypeParam parameter : d.typeParams) {
            for (TypeSlot bound : parameter.bounds()) count += applySlot(d, bound, map);
        }
        return count;
    }

    private static int applyMethod(TypeDecl d, MethodDecl m, Map<String, ApiTypeRef> map) {
        int c = 0;
        if (m.returnType != null) c += applySlot(d, m.returnType, map);
        if (m.setterParamType != null) c += applySlot(d, m.setterParamType, map);
        for (MethodDecl.MethodParam p : m.params) if (p.type != null) c += applySlot(d, p.type, map);
        for (var bounds : m.typeParameterBounds.values()) {
            for (TypeSlot bound : bounds) c += applySlot(d, bound, map);
        }
        return c;
    }

    private static int applySlot(TypeDecl d, TypeSlot slot, Map<String, ApiTypeRef> map) {
        if (slot.ref == null || slot.ref.kind() != ApiTypeRef.Kind.SYMBOL) return 0;
        String fqn = extractFqn(slot.ref.name());
        ApiTypeRef replacement = map.get(fqn);
        if (replacement == null) return 0;
        slot.ref = replacement;
        slot.overridden = true;
        d.mutated = true;
        return 1;
    }

    private static String extractFqn(String symbolName) {
        int colon = symbolName.indexOf(':');
        return colon >= 0 ? symbolName.substring(colon + 1) : symbolName;
    }
}
