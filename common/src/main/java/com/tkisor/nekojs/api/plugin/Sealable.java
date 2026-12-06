package com.tkisor.nekojs.api.plugin;

/// Implemented by an extension point accumulator that can be sealed once its finisher returns.
///
/// Immediately after a point's finisher completes, [NekoExtensionPoint#collect] calls [#seal()]
/// when the accumulator implements this interface. Subsequent mutation attempts should throw
/// [IllegalStateException] so late writes fail loudly rather than being silently ignored.
public interface Sealable {

    /// Seals this accumulator so further collection calls throw [IllegalStateException].
    void seal();
}
