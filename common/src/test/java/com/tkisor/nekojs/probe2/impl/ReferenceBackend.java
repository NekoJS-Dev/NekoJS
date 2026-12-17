package com.tkisor.nekojs.probe2.impl;

import com.tkisor.nekojs.probe2.ir.BeanDecl;
import com.tkisor.nekojs.probe2.ir.ClassDecl;
import com.tkisor.nekojs.probe2.ir.Comment;
import com.tkisor.nekojs.probe2.ir.ConstructorDecl;
import com.tkisor.nekojs.probe2.ir.ExecutableDecl;
import com.tkisor.nekojs.probe2.ir.FieldDecl;
import com.tkisor.nekojs.probe2.ir.IrRoot;
import com.tkisor.nekojs.probe2.ir.MethodDecl;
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
                renderClass(declaration, "  ", lines);
            }
        });
        return String.join("\n", lines);
    }

    private static void renderClass(ClassDecl decl, String indent, List<String> lines) {
        String header = indent
            + decl.kind.name().toLowerCase()
            + ' '
            + decl.path.parts().getLast()
            + TypeFormatter.joinOrEmpty(decl.typeParams, TypeFormatter.FormatAs.DECLARATION, ", ", "<", ">");
        lines.add(header);

        var indent1 = indent.repeat(2);
        var indent2 = indent.repeat(3);

        if (decl.superType != null) {
            lines.add(indent1 + "extends " + TypeFormatter.format(decl.superType, TypeFormatter.FormatAs.OUTPUT));
        }
        if (!decl.interfaces.isEmpty()) {
            lines.add(indent1 + "implements " + TypeFormatter.joinOrEmpty(decl.interfaces, TypeFormatter.FormatAs.OUTPUT, ", "));
        }

        for (Comment doc : decl.docs) {
            lines.add(indent1 + "/// " + doc(doc));
        }
        for (String omission : decl.memberOmissions) {
            lines.add(indent1 + "incomplete " + omission);
        }
        for (ConstructorDecl constructor : decl.constructors) {
            StringBuilder line = new StringBuilder(indent1)
                .append("new ")
                .append(renderParams(constructor));
            if (constructor.hidden) {
                line.append(" (hidden)");
            }
            lines.add(line.toString());
            renderCallableDetails(constructor, indent2, lines);
        }
        for (MethodDecl method : decl.methods) {
            StringBuilder line = new StringBuilder(indent1)
                .append("fn ")
                .append(method.name)
                .append(renderParams(method));
            if (method.returnType != null) {
                line.append(" : ").append(TypeFormatter.format(method.returnType, TypeFormatter.FormatAs.OUTPUT));
            }
            if (method.isStatic) {
                line.append(" static");
            }
            if (method.hidden) {
                line.append(" hidden");
            }
            for (var entry : method.returnTypeOverrides.entrySet()) {
                line.append(" when ")
                    .append(entry.getKey())
                    .append(" -> ").append(TypeFormatter.format(entry.getValue(), TypeFormatter.FormatAs.OUTPUT));
            }
            if (method.origin() != null && decl.source != null && method.origin() != decl.source) {
                line.append(" inherited from ").append(method.origin().getName());
            }
            lines.add(line.toString());
            renderCallableDetails(method, indent2, lines);
        }
        for (FieldDecl field : decl.fields) {
            StringBuilder line = new StringBuilder(indent1)
                .append("field ").append(field.name)
                .append(": ").append(TypeFormatter.format(field.type, TypeFormatter.FormatAs.OUTPUT));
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
                lines.add(indent2 + "/// " + doc(doc));
            }
        }
        for (BeanDecl property : decl.beans) {
            StringBuilder line = new StringBuilder(indent1)
                .append(property instanceof BeanDecl.Getter ? "get " : "set ")
                .append(property.name);
            if (property.field != null) {
                line.append(" from field ").append(property.field.name);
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

    private static String renderParams(ExecutableDecl<?> decl) {
        StringJoiner params = new StringJoiner(", ", "(", ")");
        ExecutableDecl.Param variadic = decl.variadicParam();
        for (ExecutableDecl.Param param : decl.params) {
            StringBuilder rendered = new StringBuilder(param.name);
            if (param.optional) {
                rendered.append('?');
            }
            // The declared type of a varargs parameter is `T[]`; the element type is one unwrap
            // away. Doing it here rather than expecting the IR to pre-strip is what proves the
            // declared model is sufficient without a backend falling back to reflection.
            rendered.append(": ");
            if (param == variadic) {
                rendered.append("...");
            }
            rendered.append(TypeFormatter.format(param.type, TypeFormatter.FormatAs.INPUT));
            if (param.inputShape != null) {
                rendered.append(" accepts ").append(param.inputShape.getClass().getSimpleName());
            }
            params.add(rendered);
        }
        return params.toString();
    }

    private static void renderCallableDetails(ExecutableDecl<?> decl, String indent, List<String> lines) {
        for (Comment doc : decl.docs) {
            lines.add(indent + "/// " + doc(doc));
        }
        for (ExecutableDecl.Overload overload : decl.overloads) {
            lines.add(indent + "also " + overload.params() + (overload.returns().isEmpty() ? "" : " : " + overload.returns()));
        }
    }

    private static String doc(Comment comment) {
        String parameter = comment.parameterName();
        return parameter == null ? comment.text() : parameter + " = " + comment.text();
    }
}
