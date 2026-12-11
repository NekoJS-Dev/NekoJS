package com.tkisor.nekojs.probe2.ir.sufficiency;

import com.tkisor.nekojs.probe2.ir.BeanDecl;
import com.tkisor.nekojs.probe2.ir.ClassDecl;
import com.tkisor.nekojs.probe2.ir.Comment;
import com.tkisor.nekojs.probe2.ir.FieldDecl;
import com.tkisor.nekojs.probe2.ir.IrRoot;
import com.tkisor.nekojs.probe2.ir.MethodDecl;
import com.tkisor.nekojs.probe2.ir.type.AndType;
import com.tkisor.nekojs.probe2.ir.type.JavaArrayType;
import com.tkisor.nekojs.probe2.ir.type.JavaClassType;
import com.tkisor.nekojs.probe2.ir.type.JavaParameterizedType;
import com.tkisor.nekojs.probe2.ir.type.JavaVariableType;
import com.tkisor.nekojs.probe2.ir.type.JavaWildCardType;
import com.tkisor.nekojs.probe2.ir.type.LiteralType;
import com.tkisor.nekojs.probe2.ir.type.OrType;
import com.tkisor.nekojs.probe2.ir.type.RawType;
import com.tkisor.nekojs.probe2.ir.type.Type;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;

/// A backend written for a language that does not exist.
///
/// Its product is worthless on purpose: the value is the proof it carries. This class sees only
/// [IrRoot] and the declaration model — no `java.lang.reflect`, no `Class#getMethods`, no signature
/// assembly. If writing it had required any of that, the IR would be missing a field.
///
/// It is the third oracle: structure assertions say the IR holds the right values, [IrDump] says the
/// whole declaration looks right, and this says a stranger can actually emit something from it.
///
/// The rendering below is deliberately plain. Every declaration position, every [Type] kind the IR
/// can produce, every [Comment] kind and both property directions are visited, and anything
/// unrecognised prints as `<unsupported>` so a gap shows up as text instead of an exception.
public final class ReferenceBackend {

    private ReferenceBackend() {
    }

    public static String render(IrRoot root) {
        List<String> lines = new ArrayList<>();
        root.packages().forEach((path, declarations) -> {
            lines.add("module " + path.joinBy("."));
            for (ClassDecl declaration : declarations) {
                renderDeclaration(declaration, "  ", lines);
            }
        });
        return String.join("\n", lines);
    }

    private static void renderDeclaration(ClassDecl decl, String indent, List<String> lines) {
        StringBuilder header = new StringBuilder(indent)
            .append(decl.kind.name().toLowerCase())
            .append(' ')
            .append(decl.path.parts().getLast());
        if (!decl.typeParams.isEmpty()) {
            StringJoiner params = new StringJoiner(", ", "<", ">");
            for (ClassDecl.TypeParam param : decl.typeParams) {
                StringJoiner bounds = new StringJoiner(" & ");
                for (Type bound : param.bounds()) {
                    bounds.add(type(bound));
                }
                params.add(bounds.length() == 0 ? param.name : param.name + " : " + bounds);
            }
            header.append(params);
        }
        if (decl.superType != null) {
            header.append(" extends ").append(type(decl.superType));
        }
        if (!decl.interfaces.isEmpty()) {
            StringJoiner implemented = new StringJoiner(", ", " implements ", "");
            for (Type contract : decl.interfaces) {
                implemented.add(type(contract));
            }
            header.append(implemented);
        }
        lines.add(header.toString());

        String body = indent + "  ";
        for (Comment doc : decl.docs) {
            lines.add(body + "doc " + doc(doc));
        }
        for (String omission : decl.memberOmissions) {
            lines.add(body + "incomplete " + omission);
        }
        for (MethodDecl constructor : decl.constructors) {
            renderCallable(constructor, decl, body, lines);
        }
        for (MethodDecl method : decl.methods) {
            renderCallable(method, decl, body, lines);
        }
        for (FieldDecl field : decl.fields) {
            StringBuilder line = new StringBuilder(body)
                .append("field ").append(field.effectiveName())
                .append(" : ").append(type(field.type));
            if (field.isStatic) {
                line.append(" static");
            }
            if (field.isFinal) {
                line.append(" final");
            }
            if (field.isEnumConstant) {
                line.append(" constant");
            }
            if (field.hidden) {
                line.append(" hidden");
            }
            lines.add(line.toString());
            for (Comment doc : field.docs) {
                lines.add(body + "  doc " + doc(doc));
            }
        }
        for (BeanDecl property : decl.beans) {
            StringBuilder line = new StringBuilder(body)
                .append(property instanceof BeanDecl.Getter ? "get " : "set ")
                .append(property.name);
            if (property.field != null) {
                line.append(" from field ").append(property.field.effectiveName());
            }
            if (property.readable()) {
                line.append(" readable");
            }
            if (property.writable()) {
                line.append(" writable");
            }
            lines.add(line.toString());
        }
    }

    private static void renderCallable(MethodDecl decl, ClassDecl owner, String indent, List<String> lines) {
        StringJoiner params = new StringJoiner(", ", "(", ")");
        MethodDecl.Param variadic = decl.variadicParam();
        for (MethodDecl.Param param : decl.params) {
            StringBuilder rendered = new StringBuilder(param.name);
            if (param.optional) {
                rendered.append('?');
            }
            // The declared type of a varargs parameter is `T[]`; the element type is one unwrap
            // away. Doing it here rather than expecting the IR to pre-strip is what proves the
            // declared model is sufficient without a backend falling back to reflection.
            rendered.append(" : ").append(type(param == variadic ? elementType(param) : param.type));
            if (param == variadic) {
                rendered.append("...");
            }
            if (param.inputShape != null) {
                rendered.append(" accepts ").append(param.inputShape.getClass().getSimpleName());
            }
            params.add(rendered);
        }
        StringBuilder line = new StringBuilder(indent)
            .append(decl.isConstructor ? "new" : "fn")
            .append(' ').append(decl.effectiveName()).append(params);
        if (decl.returnType != null) {
            line.append(" : ").append(type(decl.returnType));
        }
        if (decl.isStatic) {
            line.append(" static");
        }
        if (decl.hidden) {
            line.append(" hidden");
        }
        decl.returnTypeOverrides.forEach((backend, replacement) ->
            line.append(" when ").append(backend).append(" -> ").append(type(replacement)));
        if (decl.origin() != null && owner.source != null && decl.origin() != owner.source) {
            line.append(" inherited from ").append(decl.origin().getName());
        }
        lines.add(line.toString());

        for (Comment doc : decl.docs) {
            lines.add(indent + "  doc " + doc(doc));
        }
        for (MethodDecl.Overload overload : decl.overloads) {
            lines.add(indent + "  also " + overload.params()
                + (overload.returns().isEmpty() ? "" : " : " + overload.returns()));
        }
    }

    private static String doc(Comment comment) {
        String parameter = comment.parameterName();
        return parameter == null ? comment.text() : parameter + " = " + comment.text();
    }

    /// @return the element type for the variadic parameter, the declared type otherwise
    private static Type elementType(MethodDecl.Param param) {
        if (param.type instanceof JavaArrayType array) {
            return array.component;
        }
        return param.type;
    }

    private static String type(Type type) {
        if (type == null) {
            return "?";
        }
        if (type instanceof JavaClassType cls) {
            return cls.clazz.getName();
        }
        if (type instanceof JavaArrayType array) {
            return type(array.component) + "[]";
        }
        if (type instanceof JavaParameterizedType parameterized) {
            StringJoiner args = new StringJoiner(", ", "<", ">");
            for (Type argument : parameterized.params) {
                args.add(type(argument));
            }
            return type(parameterized.base) + args;
        }
        if (type instanceof JavaVariableType variable) {
            return variable.symbol;
        }
        if (type instanceof JavaWildCardType wildcard) {
            if (!wildcard.lowerBounds.isEmpty()) {
                return "? super " + type(wildcard.lowerBounds.getFirst());
            }
            if (wildcard.upperBounds.size() == 1
                && wildcard.upperBounds.getFirst() instanceof JavaClassType cls
                && cls.clazz == Object.class) {
                return "?";
            }
            return "? extends " + type(wildcard.upperBounds.getFirst());
        }
        if (type instanceof AndType and) {
            StringJoiner members = new StringJoiner(" & ");
            for (Type member : and.members) {
                members.add(type(member));
            }
            return "(" + members + ")";
        }
        if (type instanceof OrType or) {
            StringJoiner members = new StringJoiner(" | ");
            for (Type member : or.members) {
                members.add(type(member));
            }
            return "(" + members + ")";
        }
        if (type instanceof LiteralType literal) {
            return literal.value == null ? "null" : literal.value instanceof String text ? '"' + text + '"'
                : String.valueOf(literal.value);
        }
        if (type instanceof RawType raw) {
            return raw.text;
        }
        return "<unsupported " + type.getClass().getSimpleName() + ">";
    }
}
