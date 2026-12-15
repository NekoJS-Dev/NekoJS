package com.tkisor.nekojs.core.lifecycle;

/// Identifies the phase responsible for a reload failure. [#STARTUP] and [#FILE]
/// describe paths that do not build a transactional candidate.
public enum ReloadPhase {
    /** Creates the candidate Context and node runtime. */
    PREPARATION,
    /** Installs event groups, plugin bindings, managed globals and binding schemas into the candidate Context. */
    BINDING,
    /** Discovers candidate scripts and runs their entry points, which also collects listeners and timers. */
    EXECUTION,
    /// Validates pending registrations and resolves dispatch keys before activation.
    EVENT_PLAN,
    /// Collects domain plans from candidate listeners. Collection failures reject the candidate.
    DOMAIN_PLAN,
    /// Checks global and shared writes together with candidate plans for conflicts.
    STATE_PLAN,
    /** The single commit point: switches production routing and releases the old generation. */
    COMMIT,
    /** STARTUP non-transactional reload (reset+load): an explicit restart/unsupported case, not a candidate path. */
    STARTUP,
    /** Reload of a single file target; reuses the active environment and is a non-candidate path. */
    FILE
}
