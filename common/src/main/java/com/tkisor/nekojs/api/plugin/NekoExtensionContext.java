package com.tkisor.nekojs.api.plugin;

/// Bootstrap context available while extension points collect: environment flags plus the
/// finished products of earlier points.
///
/// Two access tiers are provided:
/// - [#result] for optional reads: returns `null` when the target point is unregistered or skipped
///   by its environment predicate, leaving the caller to decide how to proceed.
/// - [#resultOrThrow] for required reads: throws [IllegalStateException] whenever the target point
///   is unregistered, skipped by the environment, or not finished yet.
///
/// Out-of-order data reads always fail fast: when a target point is registered in the current
/// bootstrap but has not finished yet (missing `dependsOn` / `dependsOnOptional` declaration),
/// both [#result] and [#resultOrThrow] throw [IllegalStateException] with a fix hint.
public interface NekoExtensionContext {

    /// Returns `true` on a client process and `false` on a dedicated server.
    boolean client();

    /// Looks up the finished product of an earlier point by extension point instance (optional read).
    ///
    /// @return the product, or `null` when the point is unregistered or skipped by the environment
    /// @throws IllegalStateException if the point is registered but has not finished yet
    <R> R result(NekoExtensionPoint<R> point);

    /// Looks up the finished product of an earlier point by extension point id (optional read).
    ///
    /// @return the product, or `null` when the point is unregistered, skipped by the environment,
    ///         or its finisher returned `null`
    /// @throws IllegalStateException if the point is registered but has not finished yet, or if
    ///                               the product does not match `type`
    <R> R result(String pointId, Class<R> type);

    /// Looks up the finished product of an earlier point by extension point instance (required read).
    ///
    /// @return the product
    /// @throws IllegalStateException if the point is unregistered, skipped by the environment, or
    ///                               not finished yet
    <R> R resultOrThrow(NekoExtensionPoint<R> point);

    /// Looks up the finished product of an earlier point by extension point id (required read).
    ///
    /// @return the product
    /// @throws IllegalStateException if the point is unregistered, skipped by the environment, not
    ///                               finished yet, or if the product does not match `type`
    <R> R resultOrThrow(String pointId, Class<R> type);
}
