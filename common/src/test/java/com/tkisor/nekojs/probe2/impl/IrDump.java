package com.tkisor.nekojs.probe2.impl;

import com.tkisor.nekojs.probe2.ir.*;
import com.tkisor.nekojs.probe2.ir.type.AndType;
import com.tkisor.nekojs.probe2.ir.type.ArrayType;
import com.tkisor.nekojs.probe2.ir.type.ClassType;
import com.tkisor.nekojs.probe2.ir.type.ParamType;
import com.tkisor.nekojs.probe2.ir.type.Type;
import com.tkisor.nekojs.probe2.ir.type.VariableType;
import com.tkisor.nekojs.probe2.ir.type.WildType;
import com.tkisor.nekojs.probe2.ir.type.LiteralType;
import com.tkisor.nekojs.probe2.ir.type.OrType;
import com.tkisor.nekojs.probe2.ir.type.RawType;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;

/// Renders IR into a canonical indented text form so a test can compare a whole declaration against
/// an inline golden string.
///
/// This lives in the test source set on purpose. Formatting is the probe backends' job, and this is
/// not a backend: it is a debugging and review aid for structural tests. It never ships, and it is
/// not part of the public API.
///
/// The output is canonical rather than pretty: types are fully qualified so the dump is
/// unambiguous, list order is the IR's own order so ordering regressions show up, and nothing is
/// sorted here.
public final class IrDump {
    private IrDump() {
    }

    public static String print(IrRoot root) {
        List<String> lines = new ArrayList<>();
        root.packages().forEach((path, decls) -> {
            lines.add("package " + path.joinBy("."));
            for (ClassDecl decl : decls) {
                printDecl(decl, "  ", lines);
            }
        });
        return String.join("\n", lines);
    }

    public static String print(ClassDecl decl) {
        List<String> lines = new ArrayList<>();
        printDecl(decl, "", lines);
        return String.join("\n", lines);
    }

    private static void printDecl(ClassDecl decl, String indent, List<String> lines) {
        StringBuilder head = new StringBuilder(indent)
            .append("type ").append(decl.path.joinBy("."))
            .append(' ').append(decl.kind);
        if (decl.source != null) {
            head.append(" source=").append(decl.source.toGenericString());
        }
        if (decl.hidden) {
            head.append(" hidden");
        }
        lines.add(head.toString());

        String body = indent + "  ";
        for (Comment doc : decl.docs) {
            lines.add(body + "doc: " + renderComment(doc));
        }
        for (VariableType param : decl.typeParams) {
            lines.add(body + "param " + param.symbol
                + (param.bounds.isEmpty() ? "" : ": " + joinTypes(param.bounds, " & ")));
        }
        if (decl.superType != null) {
            lines.add(body + "extends " + printType(decl.superType));
        }
        if (!decl.interfaces.isEmpty()) {
            lines.add(body + "implements " + joinTypes(decl.interfaces, ", "));
        }
        for (String omission : decl.memberOmissions) {
            lines.add(body + "omission: " + omission);
        }
        for (ConstructorDecl constructor : decl.constructors) {
            printConstructor(constructor, body, lines);
        }
        for (MethodDecl method : decl.methods) {
            printMethod(method, body, lines);
        }
        for (FieldDecl field : decl.fields) {
            printField(field, body, lines);
        }
        for (BeanDecl bean : decl.beans) {
            printBean(bean, body, lines);
        }
    }

    /// A constructor has no name of its own, so the dump takes the owner's last path segment — which
    /// is what a backend would render as the type's name too.
    private static void printConstructor(ConstructorDecl decl, String indent, List<String> lines) {
        StringBuilder line = new StringBuilder(indent)
            .append("constructor ")
            .append(decl.parent == null ? "<detached>" : decl.parent.path.parts().getLast())
            .append(renderParams(decl));
        appendFlags(line, decl.hidden ? "hidden" : null);
        lines.add(line.toString());
        printCallableDetails(decl, indent + "  ", lines);
    }

    private static void printMethod(MethodDecl decl, String indent, List<String> lines) {
        StringBuilder line = new StringBuilder(indent)
            .append("method ")
            .append(decl.name)
            .append(renderParams(decl));
        if (decl.returnType != null) {
            line.append(": ").append(printType(decl.returnType));
        }
        if (!decl.typeParams.isEmpty()) {
            line.append(" generic ").append(decl.typeParams);
        }
        appendFlags(line, decl.isStatic ? "static" : null, decl.hidden ? "hidden" : null);
        lines.add(line.toString());
        printCallableDetails(decl, indent + "  ", lines);
    }

    private static String renderParams(ExecutableDecl<?> decl) {
        StringJoiner params = new StringJoiner(", ", "(", ")");
        ExecutableDecl.Param variadic = decl.variadicParam();
        for (ExecutableDecl.Param param : decl.params) {
            String rendered = param.name + (param.optional ? "?" : "") + ": " + printType(param.type);
            params.add(param == variadic ? "..." + rendered : rendered);
        }
        return params.toString();
    }

    private static void printCallableDetails(ExecutableDecl<?> decl, String body, List<String> lines) {
        for (Comment doc : decl.docs) {
            lines.add(body + "doc: " + renderComment(doc));
        }
        for (ExecutableDecl.Overload overload : decl.overloads) {
            lines.add(body + "overload " + overload.params()
                + (overload.returns().isEmpty() ? "" : ": " + overload.returns()));
        }
    }

    private static void printField(FieldDecl decl, String indent, List<String> lines) {
        StringBuilder line = new StringBuilder(indent)
            .append("field ").append(decl.name)
            .append(": ").append(printType(decl.type));
        appendFlags(line, decl.isStatic ? "static" : null, decl.isFinal ? "final" : null,
            decl.isEnumConstant ? "enum-constant" : null, decl.hidden ? "hidden" : null);
        lines.add(line.toString());
        for (Comment doc : decl.docs) {
            lines.add(indent + "  doc: " + renderComment(doc));
        }
    }

    private static void printBean(BeanDecl decl, String indent, List<String> lines) {
        MethodDecl accessor = decl.accessor();
        StringBuilder line = new StringBuilder(indent)
            .append("bean ").append(decl.name)
            .append(decl instanceof BeanDecl.Getter ? " getter" : " setter")
            .append(" -> ").append(accessor == null ? "<none>" : accessor.name);
        if (decl.field != null) {
            line.append(" field=").append(decl.field.name);
        }
        appendFlags(line, decl.readable() ? "readable" : null, decl.writable() ? "writable" : null);
        lines.add(line.toString());
    }

    private static void appendFlags(StringBuilder line, String... flags) {
        List<String> present = new ArrayList<>();
        for (String flag : flags) {
            if (flag != null) {
                present.add(flag);
            }
        }
        if (!present.isEmpty()) {
            line.append(" [").append(String.join(" ", present)).append(']');
        }
    }

    private static String renderComment(Comment comment) {
        if (comment instanceof Comment.Param param) {
            return "@param " + param.name() + ": " + param.text();
        }
        if (comment instanceof Comment.Return returns) {
            return "@return: " + returns.text();
        }
        return comment.text();
    }

    private static String joinTypes(List<? extends Type> types, String separator) {
        return joinTypes(types, separator, Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    private static String joinTypes(List<? extends Type> types, String separator, Set<Type> visiting) {
        StringJoiner joiner = new StringJoiner(separator);
        for (Type type : types) {
            joiner.add(printType(type, visiting));
        }
        return joiner.toString();
    }

    public static String printType(@Nullable Type type) {
        return printType(type, Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    /// @param visiting variable nodes already being printed; a bound may name the variable it bounds
    private static String printType(@Nullable Type type, Set<Type> visiting) {
        if (type == null) {
            return "<none>";
        }
        if (type instanceof ClassType cls) {
            return "java:" + cls.clazz.getName();
        }
        if (type instanceof ArrayType array) {
            return printType(array.component, visiting) + "[]";
        }
        if (type instanceof ParamType parameterized) {
            StringBuilder text = new StringBuilder(printType(parameterized.base, visiting)).append('<');
            StringJoiner args = new StringJoiner(", ");
            for (Type param : parameterized.params) {
                args.add(printType(param, visiting));
            }
            return text.append(args).append('>').toString();
        }
        if (type instanceof VariableType variable) {
            if (!visiting.add(variable)) {
                return variable.symbol;
            }
            return variable.symbol + " extends " + joinTypes(variable.bounds, " & ", visiting);
        }
        if (type instanceof WildType wildcard) {
            if (!wildcard.lowerBounds.isEmpty()) {
                return "? super " + joinTypes(wildcard.lowerBounds, " & ", visiting);
            }
            List<Type> upper = wildcard.upperBounds;
            if (upper.size() == 1 && upper.getFirst() instanceof ClassType cls && cls.clazz == Object.class) {
                return "?";
            }
            return "? extends " + joinTypes(upper, " & ", visiting);
        }
        if (type instanceof AndType and) {
            return "and(" + joinTypes(and.members, " & ", visiting) + ")";
        }
        if (type instanceof OrType or) {
            return "or(" + joinTypes(or.members, " | ", visiting) + ")";
        }
        if (type instanceof LiteralType literal) {
            return "literal(" + renderLiteral(literal.value) + ")";
        }
        if (type instanceof RawType raw) {
            return "raw(" + raw.text + ")";
        }
        throw new IllegalArgumentException("[NEKO-4141] IrDump cannot render type: " + type.getClass().getName());
    }

    private static String renderLiteral(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof String text) {
            return '"' + text + '"';
        }
        return String.valueOf(value);
    }
}
