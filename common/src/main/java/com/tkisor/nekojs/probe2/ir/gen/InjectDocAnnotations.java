package com.tkisor.nekojs.probe2.ir.gen;

import com.tkisor.nekojs.api.annotation.DeprecatedNekojs;
import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;
import com.tkisor.nekojs.probe2.ir.ClassDecl;
import com.tkisor.nekojs.probe2.ir.Commentable;
import com.tkisor.nekojs.probe2.ir.ConstructorDecl;
import com.tkisor.nekojs.probe2.ir.FieldDecl;
import com.tkisor.nekojs.probe2.ir.MethodDecl;
import com.tkisor.nekojs.probe2.ir.transform.IrTransformContext;
import com.tkisor.nekojs.probe2.ir.transform.IrTransformer;

import java.lang.reflect.AnnotatedElement;

public class InjectDocAnnotations implements IrTransformer {

    @Override
    public void transformClass(IrTransformContext context, ClassDecl decl) {
        if (decl.source != null) {
            injectDoc(decl.source, decl);
            injectDeprecated(decl.source, decl);
        }
    }

    @Override
    public void transformField(IrTransformContext context, FieldDecl decl) {
        if (decl.source != null) {
            injectDoc(decl.source, decl);
            injectDeprecated(decl.source, decl);
        }
    }

    @Override
    public void transformMethod(IrTransformContext context, MethodDecl decl) {
        if (decl.source != null) {
            injectDoc(decl.source, decl);
            injectParam(decl.source, decl);
            injectReturn(decl.source, decl);
            injectDeprecated(decl.source, decl);
        }
    }

    @Override
    public void transformConstructor(IrTransformContext context, ConstructorDecl decl) {
        if (decl.source != null) {
            injectDoc(decl.source, decl);
            injectParam(decl.source, decl);
            injectDeprecated(decl.source, decl);
        }
    }

    private static void injectDoc(AnnotatedElement annotated, Commentable commentable) {
        var docs = annotated.getAnnotationsByType(Doc.class);
        for (var doc : docs) {
            commentable.addComment(doc.value());
        }
    }

    private static void injectParam(AnnotatedElement annotated, Commentable commentable) {
        var params = annotated.getAnnotationsByType(Param.class);
        for (var param : params) {
            commentable.comments.add("@param " + param.name() + " " + param.value());
        }
    }

    private static void injectReturn(AnnotatedElement annotated, Commentable commentable) {
        var ret = annotated.getAnnotation(Return.class);
        if (ret != null) {
            commentable.comments.add("@returns " + ret.value());
        }
    }

    private static void injectDeprecated(AnnotatedElement annotated, Commentable commentable) {
        var deprecated = annotated.getAnnotation(DeprecatedNekojs.class);
        if (deprecated != null) {
            var reason = deprecated.value().trim();
            var replacement = deprecated.replacedBy().trim().isEmpty()
                ? ""
                : " Use " + deprecated.replacedBy().trim() + " instead.";
            if (reason.isEmpty()) {
                commentable.addComment("@deprecated" + replacement);
            } else {
                commentable.addComment("@deprecated " + reason + replacement);
            }
        }
    }
}
