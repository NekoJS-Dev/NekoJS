package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.core.compiler.source.SourceText;
import com.tkisor.nekojs.core.types.TypeRef;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/// JSDoc tags from scanner-owned leading block comments. Type expressions use the same
/// grammar as TypeScript. Invalid hints leave the declaration's static information intact.
final class EcmaDocumentation {
    private static final EcmaDocumentation EMPTY = new EcmaDocumentation();
    private final Map<String, TypeRef.Parameter> parameters = new HashMap<>();
    private final List<String> generics = new ArrayList<>();
    private String text = "";
    private TypeRef annotation;
    private TypeRef returns;

    static EcmaDocumentation read(String comment) {
        if (comment == null || comment.isBlank()) return EMPTY;
        var doc = new EcmaDocumentation();
        var content = new StringBuilder();
        for (String line : comment.lines().toList()) {
            String body = line.strip();
            if (body.startsWith("*")) body = body.substring(1).stripLeading();
            if (!content.isEmpty()) content.append('\n');
            content.append(body);
        }
        String body = content.toString().strip();
        int marker = tagStart(body, 0);
        doc.text = body.substring(0, marker).strip();
        while (marker < body.length()) {
            int end = tagStart(body, marker + 1);
            doc.tag(body.substring(marker + 1, end));
            marker = end;
        }
        return doc;
    }

    private static int tagStart(String text, int from) {
        for (int i = from; i < text.length(); i++) {
            if (text.charAt(i) == '@' && (i == 0 || Character.isWhitespace(text.charAt(i - 1)))) return i;
        }
        return text.length();
    }

    private void tag(String tag) {
        var cursor = new EcmaScanner(new SourceText(null, tag, false));
        try {
            String kind = cursor.name().text();
            if (kind.equals("template")) {
                do { generics.add(cursor.name().text()); } while (cursor.eat(","));
                return;
            }
            if (!cursor.eat("{")) return;
            boolean variadic = cursor.eat("...");
            boolean nullable = cursor.eat("?");
            cursor.eat("!");
            var types = new TypeParser(cursor);
            types.retainSignatures();
            TypeRef ref = types.type();
            if (nullable) ref = new TypeRef.Union(0, List.of(ref, new TypeRef.Literal(0, null)));
            boolean optional = cursor.eat("=");
            cursor.require("}");
            switch (kind) {
                case "param", "arg", "argument" -> {
                    optional |= cursor.eat("[");
                    String name = cursor.name().text();
                    parameters.put(name, new TypeRef.Parameter(name, ref, optional, variadic));
                }
                case "returns", "return" -> returns = ref;
                case "type" -> annotation = ref;
            }
        } catch (NekoCompileException ignored) {
            // Unsupported JSDoc syntax does not invalidate executable JavaScript.
        }
    }

    String text() { return text; }

    Syntax.Value enrich(Syntax.Value value, int start, Scope scope) {
        if (annotation != null) return new Syntax.Typed(start, scope, annotation);
        if (!(value instanceof Syntax.Typed typed) || !(typed.type() instanceof TypeRef.Callable call)) return value;
        if (parameters.isEmpty() && returns == null && generics.isEmpty()) return value;
        var params = new ArrayList<TypeRef.Parameter>();
        for (var param : call.parameters()) {
            var hint = parameters.get(param.name());
            if (hint == null || !(param.type() instanceof TypeRef.Opaque)) params.add(param);
            else params.add(new TypeRef.Parameter(param.name(), hint.type(), param.optional() || hint.optional(),
                    param.variadic() || hint.variadic()));
        }
        return new Syntax.Typed(typed.at(), typed.scope(), new TypeRef.Callable(call.at(),
                call.typeParameters().isEmpty() ? generics : call.typeParameters(), params,
                call.returns() == null ? returns : call.returns()), typed.directReturn());
    }
}
