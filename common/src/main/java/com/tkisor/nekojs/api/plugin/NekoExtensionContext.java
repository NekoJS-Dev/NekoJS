package com.tkisor.nekojs.api.plugin;

/// Provides the bootstrap environment and the results of earlier extension points.
/// Both [#result] and [#resultOrThrow] throw [IllegalStateException] when a registered,
/// active point has not finished. Declare `dependsOn` or `dependsOnOptional` to order the read.
public interface NekoExtensionContext {

    /// Returns `true` on a client process and `false` on a dedicated server.
    boolean client();

    /// @return the finished product, or `null` if the point is missing, skipped or returned `null`
    /// @throws IllegalStateException if the point is unfinished
    <R> R result(NekoExtensionPoint<R> point);

    /// @return the finished product, or `null` if the point is missing, skipped or returned `null`
    /// @throws IllegalStateException if the point is unfinished or the product does not match `type`
    <R> R result(String pointId, Class<R> type);

    /// @return the finished product, which may be `null`
    /// @throws IllegalStateException if the point is missing, skipped or unfinished
    <R> R resultOrThrow(NekoExtensionPoint<R> point);

    /// @return the finished product, which may be `null`
    /// @throws IllegalStateException if the point is missing, skipped or unfinished, or if the
    ///         product does not match `type`
    <R> R resultOrThrow(String pointId, Class<R> type);
}
