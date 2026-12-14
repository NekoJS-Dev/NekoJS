package com.tkisor.nekojs.probe2.ir.transform;

import com.tkisor.nekojs.probe2.ir.BeanDecl;
import com.tkisor.nekojs.probe2.ir.ClassDecl;
import com.tkisor.nekojs.probe2.ir.ConstructorDecl;
import com.tkisor.nekojs.probe2.ir.ExecutableDecl;
import com.tkisor.nekojs.probe2.ir.FieldDecl;
import com.tkisor.nekojs.probe2.ir.MethodDecl;

/// A plugin hook that edits declarations after they have been built.
///
/// Transformers run in registration order over declarations in [com.tkisor.nekojs.probe2.ir.IrRoot]
/// path order, so the result does not depend on the order a plugin happened to be registered in.
/// Several transformers may act on the same declaration; each sees what the previous one produced.
///
/// Everything a transformer needs beyond the declaration itself is on [IrTransformContext]:
/// the type adapter for mapping further reflection types, the root for looking other declarations
/// up, and an error sink.
///
/// A transformer may add, remove or replace members, rename them and retype them. It may not
/// change identity: `ClassDecl.path` and every `source` field are final.
public interface IrTransformer {

    /// Called once per type declaration, before its members are visited individually.
    default void transformClass(IrTransformContext context, ClassDecl decl) {
    }

    /// Called once per entry in [ClassDecl#methods], accessors included.
    default void transformMethod(IrTransformContext context, MethodDecl decl) {
    }

    /// Called once per parameter of every method and constructor. The `member` is an instance of
    /// [MethodDecl] or [ConstructorDecl].
    ///
    /// Parameters carry their own metadata — an annotation that replaces the accepted input shape
    /// lives on the [java.lang.reflect.Parameter] and nowhere else — so they need their own hook
    /// instead of being buried inside the member hook.
    default void transformParameter(IrTransformContext context, ExecutableDecl<?> member, ExecutableDecl.Param param) {
    }

    /// Called once per entry in [ClassDecl#constructors].
    default void transformConstructor(IrTransformContext context, ConstructorDecl decl) {
    }

    /// Called once per entry in [ClassDecl#fields].
    default void transformField(IrTransformContext context, FieldDecl decl) {
    }

    /// Called once per entry in [ClassDecl#beans].
    default void transformBean(IrTransformContext context, BeanDecl decl) {
    }
}
