package com.tkisor.nekojs.probe2.ir.gen;

import com.tkisor.nekojs.api.AdapterInputShape;
import com.tkisor.nekojs.api.ScriptInputShapeProvider;
import com.tkisor.nekojs.api.annotation.ScriptInput;
import com.tkisor.nekojs.api.annotation.ScriptOutput;
import com.tkisor.nekojs.probe2.ir.ExecutableDecl;
import com.tkisor.nekojs.probe2.ir.MethodDecl;
import com.tkisor.nekojs.probe2.ir.transform.IrTransformContext;
import com.tkisor.nekojs.probe2.ir.transform.IrTransformer;
import com.tkisor.nekojs.probe2.ir.type.RawType;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/// Applies the two script annotations that describe a position rather than a type.
///
/// Both are hints a backend consumes, not facts about Java, which is why they are applied here
/// instead of while the declaration is built:
///
/// - `@ScriptInput` replaces what a parameter accepts, so the result lands on
///   [ExecutableDecl.Param#inputShape] as pure data;
/// - `@ScriptOutput` replaces the rendered return type of one specific backend, so the result lands
///   in [MethodDecl#returnTypeOverrides] under that backend's identifier and no other backend sees
///   it.
///
/// [IrGen] prepends this transformer to every chain, so plugins observe the result rather than
/// having to reproduce it. Provider instances are cached per generation run.
public final class ScriptAnnotations implements IrTransformer {

    /// The backend identifier `@ScriptOutput` writes to.
    ///
    /// The annotation declares a TypeScript expression and is documented as not affecting other
    /// backends, so the key is the only place that fact is recorded.
    public static final String TYPESCRIPT = "typescript";

    private final Map<Class<? extends ScriptInputShapeProvider>, AdapterInputShape> shapes = new HashMap<>();

    @Override
    public void transformMethod(IrTransformContext context, MethodDecl decl) {
        if (!(decl.source instanceof Method method)) {
            return;
        }
        ScriptOutput output = method.getAnnotation(ScriptOutput.class);
        if (output == null) {
            return;
        }
        if (output.value().isBlank()) {
            context.error(decl, "NEKO-4064", "Script output declaration is blank: " + method);
            return;
        }
        decl.returnTypeOverrides.put(TYPESCRIPT, new RawType(output.value()));
    }

    @Override
    public void transformParameter(IrTransformContext context, ExecutableDecl<?> member, ExecutableDecl.Param param) {
        Parameter source = param.source;
        if (source == null) {
            return;
        }
        ScriptInput input = source.getAnnotation(ScriptInput.class);
        if (input == null) {
            return;
        }
        try {
            param.inputShape = shapes.computeIfAbsent(input.value(), ScriptAnnotations::instantiate);
        } catch (RuntimeException failure) {
            context.error(member, "NEKO-4063",
                "cannot resolve input shape for " + source + ": " + failure);
        }
    }

    private static AdapterInputShape instantiate(Class<? extends ScriptInputShapeProvider> provider) {
        try {
            return Objects.requireNonNull(provider.getConstructor().newInstance().inputShape(), "inputShape");
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
