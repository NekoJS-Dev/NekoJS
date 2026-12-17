package com.tkisor.nekojs.probe2.ir.gen;

import com.tkisor.nekojs.api.annotation.DeprecatedNekojs;
import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Overload;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;
import com.tkisor.nekojs.probe2.ir.Comment;
import com.tkisor.nekojs.probe2.ir.ExecutableDecl;

import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Executable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/// Reads the documentation annotations into structured [Comment] entries and `@Overload` into
/// [ExecutableDecl.Overload] nodes.
///
/// Entries keep declaration order: paragraphs first, then parameters, then the return description,
/// then a deprecation note. An unannotated member yields an empty list, which backends skip
/// entirely.
final class Docs {
    private Docs() {
    }

    /// Type-level `@Doc` paragraphs plus a deprecation note.
    static List<Comment> type(Class<?> cls) {
        return simple(cls);
    }

    /// Field and enum-constant `@Doc` paragraphs plus a deprecation note.
    static List<Comment> field(java.lang.reflect.Field field) {
        return simple(field);
    }

    /// Method and constructor docs: paragraphs, then `@param` entries, then the `@return` entry,
    /// then a deprecation note.
    static List<Comment> executable(Executable exec) {
        List<Comment> docs = new ArrayList<>();
        for (Doc doc : exec.getAnnotationsByType(Doc.class)) {
            docs.add(new Comment.Text(doc.value()));
        }
        for (Param param : exec.getAnnotationsByType(Param.class)) {
            docs.add(new Comment.Param(param.name(), param.value()));
        }
        Return returns = exec.getAnnotation(Return.class);
        if (returns != null) {
            docs.add(new Comment.Return(returns.value()));
        }
        addDeprecation(docs, exec.getAnnotation(DeprecatedNekojs.class));
        return docs;
    }

    /// `@Overload` annotations in declaration order.
    static List<ExecutableDecl.Overload> overloads(Executable exec) {
        List<ExecutableDecl.Overload> overloads = new ArrayList<>();
        for (Overload overload : exec.getAnnotationsByType(Overload.class)) {
            List<Comment> docs = overload.doc().isEmpty()
                ? List.of()
                : List.of(new Comment.Text(overload.doc()));
            overloads.add(new ExecutableDecl.Overload(Arrays.asList(overload.value()), overload.returns(), docs));
        }
        return overloads;
    }

    private static List<Comment> simple(AnnotatedElement element) {
        List<Comment> docs = new ArrayList<>();
        for (Doc doc : element.getAnnotationsByType(Doc.class)) {
            docs.add(new Comment.Text(doc.value()));
        }
        addDeprecation(docs, element.getAnnotation(DeprecatedNekojs.class));
        return docs;
    }

    private static void addDeprecation(List<Comment> docs, DeprecatedNekojs deprecation) {
        if (deprecation == null) {
            return;
        }
        String reason = deprecation.value().trim();
        String replacement = deprecation.replacedBy().trim().isEmpty()
            ? ""
            : "Use " + deprecation.replacedBy().trim() + " instead.";
        if (reason.isEmpty()) {
            docs.add(new Comment.Text(replacement.isEmpty() ? "@deprecated" : "@deprecated " + replacement));
        } else {
            docs.add(new Comment.Text(replacement.isEmpty()
                ? "@deprecated " + reason
                : "@deprecated " + reason + " " + replacement));
        }
    }
}
