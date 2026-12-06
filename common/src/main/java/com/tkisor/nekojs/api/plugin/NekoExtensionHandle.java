package com.tkisor.nekojs.api.plugin;

/// Handle returned by [NekoExtensionRegistry#register]: a lightweight token that exposes the
/// finisher product once bootstrap completes the corresponding extension point.
///
/// A handle belongs to a single bootstrap run; subsequent runs register points again and return
/// new handles. Calling [#result()] before the point finishes throws [IllegalStateException]. When
/// a point's environment predicate evaluates to `false`, its handle remains unfinished.
///
/// @param <R> type of the finished product produced by the extension point
public interface NekoExtensionHandle<R> {

    /// Extension point id this handle refers to.
    String pointId();

    /// Returns `true` once the point's finisher has run and published its product for this bootstrap.
    boolean isFinished();

    /// Returns the finisher product.
    ///
    /// @return the product (`null` if the finisher returned `null`)
    /// @throws IllegalStateException if the point has not finished (bootstrap incomplete or point
    ///                               skipped by its environment predicate)
    R result();
}
