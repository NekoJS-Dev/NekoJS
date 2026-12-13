package com.tkisor.nekojs.api.stage;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.HideFromJS;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/// Reads and updates stages for a player or server. Client handles and scripts
/// preparing a new generation cannot mutate live stages ([IllegalStateException]).
/// The server validates stage names before applying changes: names must be
/// nonblank and at most 256 characters after trimming.
@Doc("Mutable handle for reading, granting, revoking, and synchronizing stages on a player or server.")
public interface StageHandle extends StageReadView {

    /// No-op stage handle returned for fake, absent, or unresolved players/servers.
    @HideFromJS
    StageHandle EMPTY = new StageHandle() {
        @Override
        public boolean has(String stage) {
            return false;
        }

        @Override
        public List<String> getAll() {
            return List.of();
        }

        @Override
        public long remainingTicks(String stage) {
            return 0L;
        }

        @Override
        public boolean add(String stage, StageNotifyOptions options) {
            return false;
        }

        @Override
        public boolean addAll(Collection<String> stages, StageNotifyOptions options) {
            return false;
        }

        @Override
        public boolean grantTemporary(String stage, long ticks, StageNotifyOptions options) {
            return false;
        }

        @Override
        public boolean remove(String stage, StageNotifyOptions options) {
            return false;
        }

        @Override
        public boolean removeAll(Collection<String> stages, StageNotifyOptions options) {
            return false;
        }

        @Override
        public boolean clear() {
            return false;
        }

        @Override
        public boolean replace(Collection<String> stages) {
            return false;
        }

        @Override
        public boolean sync() {
            // No-op for empty handle.
            return false;
        }
    };

    /// Read-only no-op client stage handle returned for client events without a player UUID.
    @HideFromJS
    StageHandle CLIENT_EMPTY = clientReadOnly(EMPTY);

    /// Wraps a [StageReadView] into a client-side handle that permits reads and rejects all mutations.
    ///
    /// @param delegate non-null read view backing client stage queries
    /// @return read-only client stage handle
    @HideFromJS
    static StageHandle clientReadOnly(StageReadView delegate) {
        Objects.requireNonNull(delegate, "delegate");
        return new StageHandle() {
            private static IllegalStateException rejectClientMutation() {
                return new IllegalStateException(
                        "[NEKO-4070] Cannot mutate stages on a client player handle; mutate stages on the server");
            }

            @Override
            public boolean has(String stage) {
                return delegate.has(stage);
            }

            @Override
            public List<String> getAll() {
                return delegate.getAll();
            }

            @Override
            public long remainingTicks(String stage) {
                return delegate.remainingTicks(stage);
            }

            @Override
            public boolean add(String stage, StageNotifyOptions options) {
                throw rejectClientMutation();
            }

            @Override
            public boolean addAll(Collection<String> stages, StageNotifyOptions options) {
                throw rejectClientMutation();
            }

            @Override
            public boolean grantTemporary(String stage, long ticks, StageNotifyOptions options) {
                throw rejectClientMutation();
            }

            @Override
            public boolean remove(String stage, StageNotifyOptions options) {
                throw rejectClientMutation();
            }

            @Override
            public boolean removeAll(Collection<String> stages, StageNotifyOptions options) {
                throw rejectClientMutation();
            }

            @Override
            public boolean clear() {
                throw rejectClientMutation();
            }

            @Override
            public boolean replace(Collection<String> stages) {
                throw rejectClientMutation();
            }

            @Override
            public boolean sync() {
                throw rejectClientMutation();
            }
        };
    }

    /// Calls [#add(String,StageNotifyOptions)] with [StageNotifyOptions#DEFAULT].
    ///
    /// @param stage ID to grant
    /// @return `true` if the stage state changed
    @Doc("Grants a stage using default notification rules.")
    @Param(name = "stage", value = "stage identifier")
    @Return("true if the stage set changed")
    default boolean add(String stage) {
        return add(stage, StageNotifyOptions.DEFAULT);
    }

    /// Grants the stage using its configured duration, if any.
    ///
    /// @param stage ID to grant
    /// @param options notification overrides for this operation
    /// @return `true` if the stage state changed
    @Doc("Grants a stage with explicit notification options.")
    @Param(name = "stage", value = "stage identifier")
    @Param(name = "options", value = "notification overrides")
    @Return("true if the stage set changed")
    boolean add(String stage, StageNotifyOptions options);

    /// Calls [#addAll(Collection,StageNotifyOptions)] with [StageNotifyOptions#DEFAULT].
    ///
    /// @param stages IDs to grant
    /// @return `true` if at least one stage changed
    @Doc("Grants all stages in the collection using default notification rules.")
    @Param(name = "stages", value = "stage identifiers to grant")
    @Return("true if at least one stage changed")
    default boolean addAll(Collection<String> stages) {
        return addAll(stages, StageNotifyOptions.DEFAULT);
    }

    /// Validates all names before granting any stage.
    ///
    /// @param stages IDs to grant
    /// @param options notification overrides for this operation
    /// @return `true` if at least one stage changed
    @Doc("Grants all stages in the collection with explicit notification options.")
    @Param(name = "stages", value = "stage identifiers to grant")
    @Param(name = "options", value = "notification overrides")
    @Return("true if at least one stage changed")
    boolean addAll(Collection<String> stages, StageNotifyOptions options);

    /// Calls [#grantTemporary(String,long,StageNotifyOptions)] with [StageNotifyOptions#DEFAULT].
    ///
    /// @param stage ID to grant temporarily
    /// @param ticks positive duration in server ticks
    /// @return `true` if the temporary stage was added or its duration changed
    /// @throws IllegalArgumentException if the server receives a nonpositive duration or an invalid name
    @Doc("Grants a temporary stage for the given number of ticks using default notification rules.")
    @Param(name = "stage", value = "stage identifier")
    @Param(name = "ticks", value = "positive duration in ticks")
    @Return("true if the stage state changed")
    default boolean grantTemporary(String stage, long ticks) {
        return grantTemporary(stage, ticks, StageNotifyOptions.DEFAULT);
    }

    /// Sets the remaining duration unless the stage is permanent.
    ///
    /// @param stage ID to grant temporarily
    /// @param ticks positive duration in server ticks
    /// @param options notification overrides for this operation
    /// @return `true` if the temporary stage was added or its duration changed
    /// @throws IllegalArgumentException if the server receives a nonpositive duration or an invalid name
    @Doc("Grants a temporary stage for the given number of ticks with explicit notification options.")
    @Param(name = "stage", value = "stage identifier")
    @Param(name = "ticks", value = "positive duration in ticks")
    @Param(name = "options", value = "notification overrides")
    @Return("true if the stage state changed")
    boolean grantTemporary(String stage, long ticks, StageNotifyOptions options);

    /// Calls [#remove(String,StageNotifyOptions)] with [StageNotifyOptions#DEFAULT].
    ///
    /// @param stage ID to revoke
    /// @return `true` if the stage was present and removed
    @Doc("Revokes a stage using default notification rules.")
    @Param(name = "stage", value = "stage identifier")
    @Return("true if the stage was present and removed")
    default boolean remove(String stage) {
        return remove(stage, StageNotifyOptions.DEFAULT);
    }

    /// Revokes a temporary or permanent stage.
    ///
    /// @param stage ID to revoke
    /// @param options notification overrides for this operation
    /// @return `true` if the stage was present and removed
    @Doc("Revokes a stage with explicit notification options.")
    @Param(name = "stage", value = "stage identifier")
    @Param(name = "options", value = "notification overrides")
    @Return("true if the stage was present and removed")
    boolean remove(String stage, StageNotifyOptions options);

    /// Calls [#removeAll(Collection,StageNotifyOptions)] with [StageNotifyOptions#DEFAULT].
    ///
    /// @param stages IDs to revoke
    /// @return `true` if at least one stage was removed
    @Doc("Revokes all stages in the collection using default notification rules.")
    @Param(name = "stages", value = "stage identifiers to revoke")
    @Return("true if at least one stage was removed")
    default boolean removeAll(Collection<String> stages) {
        return removeAll(stages, StageNotifyOptions.DEFAULT);
    }

    /// Validates all names before revoking any stage.
    ///
    /// @param stages IDs to revoke
    /// @param options notification overrides for this operation
    /// @return `true` if at least one stage was removed
    @Doc("Revokes all stages in the collection with explicit notification options.")
    @Param(name = "stages", value = "stage identifiers to revoke")
    @Param(name = "options", value = "notification overrides")
    @Return("true if at least one stage was removed")
    boolean removeAll(Collection<String> stages, StageNotifyOptions options);

    /**
     * Enables or disables a stage according to {@code enabled}.
     *
     * @param stage   stage identifier
     * @param enabled true to grant, false to revoke
     * @return true if the stage state changed
     */
    @Doc("Enables or disables a stage according to the boolean flag.")
    @Param(name = "stage", value = "stage identifier")
    @Param(name = "enabled", value = "true to grant, false to revoke")
    @Return("true if the stage state changed")
    default boolean set(String stage, boolean enabled) {
        return enabled ? add(stage) : remove(stage);
    }

    /**
     * Toggles whether the stage is currently granted.
     *
     * @param stage stage identifier
     * @return true if the stage state changed
     */
    @Doc("Toggles whether the stage is currently granted.")
    @Param(name = "stage", value = "stage identifier")
    @Return("true if the stage state changed")
    default boolean toggle(String stage) {
        return set(stage, !has(stage));
    }

    /**
     * Removes all stages from this target.
     *
     * @return true if at least one stage was cleared
     */
    @Doc("Removes all stages from this target.")
    @Return("true if at least one stage was cleared")
    boolean clear();

    /**
     * Replaces the entire stage set with {@code stages}.
     *
     * @param stages new collection of active stage identifiers
     * @return true if the resulting stage set differs from the previous state
     */
    @Doc("Replaces the entire stage set with the given collection of stages.")
    @Param(name = "stages", value = "new collection of active stage identifiers")
    @Return("true if the resulting stage set differs from the previous state")
    boolean replace(Collection<String> stages);

    /**
     * Synchronizes the current stage snapshot to relevant connected clients.
     */
    @Doc("Synchronizes the current stage snapshot to relevant connected clients.")
    boolean sync();
}
