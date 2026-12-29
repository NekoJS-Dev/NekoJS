package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.JavaMemberIndex;
import com.tkisor.nekojs.api.event.ScriptBindingSchema;

import java.lang.reflect.Type;
import java.nio.file.Path;
import java.util.*;
import com.tkisor.nekojs.NekoJS;

/// Reports unknown binding members, including chained accesses, without blocking compilation or execution.
/// Checks for unknown receivers and call targets require a populated runtime global set.
public final class GlobalBindingMemberValidator {

    /// Control-flow syntax may appear as a call target in the preflight tree.
    private static final Set<String> JS_KEYWORDS = Set.of(
            "if", "else", "for", "while", "do", "switch", "case", "default", "try", "catch",
            "finally", "return", "throw", "break", "continue", "typeof", "instanceof", "in",
            "of", "new", "delete", "void", "await", "yield", "class", "function", "import",
            "export", "extends", "const", "let", "var", "enum", "this", "super");

    /// A binding schema describes the host. Standard ECMAScript globals remain
    /// available when the schema contains just a subset of the host globals.
    private static final Set<String> ECMASCRIPT_GLOBALS = Set.of(
            "globalThis", "Object", "Function", "Boolean", "Symbol", "Error", "AggregateError",
            "EvalError", "RangeError", "ReferenceError", "SyntaxError", "TypeError", "URIError",
            "Number", "BigInt", "Math", "Date", "String", "RegExp", "Array", "ArrayBuffer",
            "SharedArrayBuffer", "DataView", "Atomics", "Int8Array", "Uint8Array", "Uint8ClampedArray",
            "Int16Array", "Uint16Array", "Int32Array", "Uint32Array", "BigInt64Array", "BigUint64Array",
            "Float32Array", "Float64Array", "Map", "Set", "WeakMap", "WeakSet", "WeakRef",
            "FinalizationRegistry", "JSON", "Promise", "Reflect", "Proxy", "Intl",
            "decodeURI", "decodeURIComponent", "encodeURI", "encodeURIComponent", "eval", "isFinite",
            "isNaN", "parseFloat", "parseInt");

    private GlobalBindingMemberValidator() {}

    public static void validate(Path file, String source, ScriptBindingSchema.View view) {
        validate(file, source, view, new ScriptSourcePreflight.ParsedSource(source));
    }

    static void validate(Path file, String source, ScriptBindingSchema.View view,
                         ScriptSourcePreflight.ParsedSource parsed) {
        if (file == null || source == null || source.isEmpty()) return;
        Map<String, ScriptBindingSchema.BindingMembers> schema = ScriptBindingSchema.schemaForPath(file, view);
        if (schema.isEmpty()) return;

        ValNode.Block ast;
        try {
            ast = parsed.ast();
        } catch (Exception e) {
            NekoJS.LOGGER.warn(
                    "Binding preflight skipped for {}: source not parseable by ValParser ({}: {})",
                    file, e.getClass().getSimpleName(), e.getMessage());
            return;
        }

        var bindings = parsed.bindingFacts(ast);
        var known = new HashSet<>(view.knownGlobals());
        if (!known.isEmpty()) known.addAll(schema.keySet());
        checkBlock(ast, false, schema, bindings, known, file, source, new HashSet<>(), view);
    }

    private static void checkBlock(ValNode node, boolean callTarget,
                                   Map<String, ScriptBindingSchema.BindingMembers> schema,
                                   PreflightBindings bindings, Set<String> known,
                                   Path file, String source, Set<String> reported, ScriptBindingSchema.View view) {
        if (node == null) return;
        if (node instanceof ValNode.MemberAccess access) {
            checkMemberAccess(access, callTarget, schema, bindings, known, file, source, reported, view);
        }
        ValNode callee = node instanceof ValNode.CallExpr call ? call.callee() : null;
        if (callee instanceof ValNode.Identifier id) {
            checkUnknownIdentifier(id, bindings, known, file, source, reported, view);
        }
        node.forEachChild(child -> checkBlock(child, child == callee, schema, bindings, known,
                file, source, reported, view));
    }

    /**
     * Member access check: when the object side has a type flow (schema-bound {@code valueClasses}) the
     * member is looked up reflectively (second chain level and deeper); otherwise this falls back to the
     * existing binding-name + member-table check. An unknown identifier is reported when globals are registered.
     */
    private static void checkMemberAccess(ValNode.MemberAccess access, boolean callTarget,
                                          Map<String, ScriptBindingSchema.BindingMembers> schema,
                                          PreflightBindings bindings, Set<String> known,
                                           Path file, String source, Set<String> reported,
                                           ScriptBindingSchema.View view) {
        String member = access.member();
        if (member == null || member.isEmpty()) return;

        Set<Class<?>> objectClasses = resolveType(access.object(), schema, bindings, 0);
        if (objectClasses != null && !objectClasses.isEmpty()) {
            for (Class<?> cls : objectClasses) {
                if (GuestMembers.stringMember(cls, member) || !callTarget && Map.class.isAssignableFrom(cls)) return;
                if (JavaMemberIndex.exposedMembersOf(cls).hasMember(member)) return;
            }
            Set<String> knownMembers = new LinkedHashSet<>();
            for (Class<?> cls : objectClasses) {
                JavaMemberIndex.ExposedMembers exposed = JavaMemberIndex.exposedMembersOf(cls);
                knownMembers.addAll(exposed.methods().keySet());
                knownMembers.addAll(exposed.propertyGetters().keySet());
                knownMembers.addAll(exposed.fields().keySet());
            }
            report(file, source, reported, access.start(), member.length(),
                    "Type chain: no member '" + member + "' on " + classNames(objectClasses)
                            + suggestion(knownMembers, member), "chain-member " + member, view);
            return;
        }

        if (access.object() instanceof ValNode.Identifier id) {
            String resolved = bindings.hostName(id);
            if (resolved == null) return;
            ScriptBindingSchema.BindingMembers bm = schema.get(resolved);
            if (bm != null) {
                if (!bm.contains(member)) {
                    report(file, source, reported, access.start(), member.length(),
                            "Binding '" + resolved + "' has no member '" + member + "'."
                                    + suggestion(bm.memberNames(), member), "binding-member " + resolved + "." + member, view);
                }
                return;
            }
            checkUnknownIdentifier(id, bindings, known, file, source, reported, view);
        }
    }

    /** Chained type flow: identifier -> schema-bound valueClasses; the return type of a property read or a call propagates along the chain. */
    private static Set<Class<?>> resolveType(ValNode node,
                                             Map<String, ScriptBindingSchema.BindingMembers> schema,
                                             PreflightBindings bindings, int depth) {
        if (depth > 64) return null;
        if (node instanceof ValNode.Identifier id) {
            ValNode origin = bindings.origin(id);
            if (!(origin instanceof ValNode.Identifier root)) {
                return origin == null ? null : resolveType(origin, schema, bindings, depth + 1);
            }
            ScriptBindingSchema.BindingMembers bm = schema.get(root.name());
            if (bm != null && !bm.valueClasses().isEmpty()) {
                return bm.valueClasses();
            }
            return null;
        }
        if (node instanceof ValNode.MemberAccess access) {
            Set<Class<?>> obj = resolveType(access.object(), schema, bindings, depth + 1);
            if (obj == null) return null;
            Set<Class<?>> out = new LinkedHashSet<>();
            for (Class<?> cls : obj) {
                for (Type type : JavaMemberIndex.exposedMembersOf(cls).propertyTypes(access.member())) {
                    out.addAll(JavaMemberIndex.typeClasses(type));
                }
            }
            return out.isEmpty() ? null : out;
        }
        if (node instanceof ValNode.CallExpr call && call.callee() instanceof ValNode.MemberAccess access) {
            Set<Class<?>> obj = resolveType(access.object(), schema, bindings, depth + 1);
            if (obj == null) return null;
            Set<Class<?>> out = new LinkedHashSet<>();
            for (Class<?> cls : obj) {
                for (Type type : JavaMemberIndex.exposedMembersOf(cls).callReturnTypes(access.member(), call.args().size())) {
                    out.addAll(JavaMemberIndex.typeClasses(type));
                }
            }
            return out.isEmpty() || GuestMembers.dynamic(out) ? null : out;
        }
        return null;
    }

    /// Checks only receivers and call targets. The parser can emit the operand of `typeof`
    /// as a bare statement, so reporting bare identifiers would produce false positives.
    private static void checkUnknownIdentifier(ValNode.Identifier id, PreflightBindings bindings,
                                               Set<String> known,
                                               Path file, String source, Set<String> reported,
                                               ScriptBindingSchema.View view) {
        if (known.isEmpty() || bindings.origin(id) != id || id.name().isEmpty()
                || JS_KEYWORDS.contains(id.name()) || ECMASCRIPT_GLOBALS.contains(id.name()) || known.contains(id.name())) return;
        String suggest = JavaMemberIndex.suggestMember(known, id.name());
        report(file, source, reported, id.start(), id.name().length(),
                "Unknown identifier '" + id.name() + "'."
                        + (suggest != null ? " Did you mean '" + suggest + "'?" : ""),
                "unknown-identifier " + id.name(), view);
    }

    // ==================== Reporting ====================

    private static String suggestion(Set<String> candidates, String member) {
        return SourceValidationReporter.suggestion(candidates, member, " ");
    }

    private static String classNames(Set<Class<?>> classes) {
        return SourceValidationReporter.classNames(classes);
    }

    private static void report(Path file, String source, Set<String> reported,
                               int offset, int length, String msg, String dedupKey,
                               ScriptBindingSchema.View view) {
        if (!reported.add(dedupKey)) return;
        SourceValidationReporter.report(file, source, offset, length, msg,
                "binding-preflight " + dedupKey, view,
                "Binding preflight report failed for " + dedupKey);
    }
}
