package com.tkisor.nekojs.probe2.ir;

import com.tkisor.nekojs.probe2.ir.type.AndType;
import com.tkisor.nekojs.probe2.ir.type.JavaArrayType;
import com.tkisor.nekojs.probe2.ir.type.JavaClassType;
import com.tkisor.nekojs.probe2.ir.type.JavaParameterizedType;
import com.tkisor.nekojs.probe2.ir.type.JavaType;
import com.tkisor.nekojs.probe2.ir.type.JavaVariableType;
import com.tkisor.nekojs.probe2.ir.type.JavaWildCardType;
import com.tkisor.nekojs.probe2.ir.type.LiteralType;
import com.tkisor.nekojs.probe2.ir.type.OrType;
import com.tkisor.nekojs.probe2.ir.type.RawType;
import com.tkisor.nekojs.probe2.ir.type.Type;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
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
            head.append(" source=").append(decl.source.getName());
        }
        if (decl.hidden) {
            head.append(" hidden");
        }
        lines.add(head.toString());

        String body = indent + "  ";
        for (Comment doc : decl.docs) {
            lines.add(body + "doc: " + renderComment(doc));
        }
        for (ClassDecl.TypeParam param : decl.typeParams) {
            List<Type> bounds = param.bounds();
            lines.add(body + "param " + param.name
                + (bounds.isEmpty() ? "" : ": " + joinTypes(bounds, " & ")));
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
        for (MethodDecl constructor : decl.constructors) {
            printMethod(constructor, body, lines);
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

    private static void printMethod(MethodDecl decl, String indent, List<String> lines) {
        StringJoiner params = new StringJoiner(", ", "(", ")");
        MethodDecl.Param variadic = decl.variadicParam();
        for (MethodDecl.Param param : decl.params) {
            String rendered = param.name + (param.optional ? "?" : "") + ": " + printType(param.type);
            params.add(param == variadic ? "..." + rendered : rendered);
        }
        StringBuilder line = new StringBuilder(indent)
            .append(decl.isConstructor ? "constructor " : "method ")
            .append(decl.effectiveName())
            .append(params);
        if (decl.returnType != null) {
            line.append(": ").append(printType(decl.returnType));
        }
        if (!decl.typeParams.isEmpty()) {
            line.append(" generic ").append(decl.typeParams);
        }
        appendFlags(line, decl.isStatic ? "static" : null, decl.hidden ? "hidden" : null);
        lines.add(line.toString());

        String body = indent + "  ";
        for (Comment doc : decl.docs) {
            lines.add(body + "doc: " + renderComment(doc));
        }
        for (MethodDecl.Overload overload : decl.overloads) {
            lines.add(body + "overload " + overload.params()
                + (overload.returns().isEmpty() ? "" : ": " + overload.returns()));
        }
    }

    private static void printField(FieldDecl decl, String indent, List<String> lines) {
        StringBuilder line = new StringBuilder(indent)
            .append("field ").append(decl.effectiveName())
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
            .append(" -> ").append(accessor == null ? "<none>" : accessor.effectiveName());
        if (decl.field != null) {
            line.append(" field=").append(decl.field.effectiveName());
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
        StringJoiner joiner = new StringJoiner(separator);
        for (Type type : types) {
            joiner.add(printType(type));
        }
        return joiner.toString();
    }

    public static String printType(@Nullable Type type) {
        if (type == null) {
            return "<none>";
        }
        if (type instanceof JavaClassType cls) {
            return "java:" + cls.clazz.getName();
        }
        if (type instanceof JavaArrayType array) {
            return printType(array.component) + "[]";
        }
        if (type instanceof JavaParameterizedType parameterized) {
            StringBuilder text = new StringBuilder(printType(parameterized.base)).append('<');
            StringJoiner args = new StringJoiner(", ");
            for (JavaType param : parameterized.params) {
                args.add(printType(param));
            }
            return text.append(args).append('>').toString();
        }
        if (type instanceof JavaVariableType variable) {
            return variable.symbol + " extends " + joinTypes(variable.bounds, " & ");
        }
        if (type instanceof JavaWildCardType wildcard) {
            if (!wildcard.lowerBounds.isEmpty()) {
                return "? super " + joinTypes(wildcard.lowerBounds, " & ");
            }
            List<JavaType> upper = wildcard.upperBounds;
            if (upper.size() == 1 && upper.getFirst() instanceof JavaClassType cls && cls.clazz == Object.class) {
                return "?";
            }
            return "? extends " + joinTypes(upper, " & ");
        }
        if (type instanceof AndType and) {
            return "and(" + joinTypes(and.members, " & ") + ")";
        }
        if (type instanceof OrType or) {
            return "or(" + joinTypes(or.members, " | ") + ")";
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
