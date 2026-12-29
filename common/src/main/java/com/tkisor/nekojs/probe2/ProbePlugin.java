package com.tkisor.nekojs.probe2;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.probe2.ir.transform.IrTransformer;
import com.tkisor.nekojs.probe2.ir.transform.TypeAdapterOverride;

import java.util.List;

/// A plugin that contributes to type declaration generation.
///
/// The two hooks here are the whole contribution surface for the IR stage. They are read once, when
/// [ProbePlugins#irGenerator] builds a generator, and copied into it — a plugin cannot observe or
/// mutate a run through statics afterwards.
///
/// Both default to empty, so a plugin that only wants to register probe backends stays unaffected.
public interface ProbePlugin extends NekoJSPlugin {

    /// Redirects how specific Java types map into the IR type model.
    ///
    /// Overrides run before the built-in mapping, so a plugin can replace a type it owns without
    /// touching anything else. Returned types must be erasable; a replacement that cannot be erased,
    /// such as a union or a raw name, belongs in an [IrTransformer] instead.
    default List<TypeAdapterOverride> typeOverrides() {
        return List.of();
    }

    /// Edits declarations after generation, in registration order.
    ///
    /// Transformers compose: each one sees what the previous one produced, and a failing transformer
    /// is reported as a diagnostic rather than aborting the run.
    default List<IrTransformer> transformers() {
        return List.of();
    }
}
