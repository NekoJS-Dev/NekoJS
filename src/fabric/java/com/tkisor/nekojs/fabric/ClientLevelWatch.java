package com.tkisor.nekojs.fabric;

/// Signals a world exit when a non-null level is replaced by a different instance or by `null`.
/// The first join must not clear data already received from the server.
public final class ClientLevelWatch {

    private Object lastLevel;

    /**
     * Feeds the current level instance (possibly null) once per client tick and returns whether the
     * client left its previous level. When it returns true the caller must clear its own client-side
     * mirror or store; when false, leave that data alone.
     */
    public boolean leftPreviousLevel(Object currentLevel) {
        if (currentLevel == lastLevel) return false;
        boolean leftPrevious = lastLevel != null;
        lastLevel = currentLevel;
        return leftPrevious;
    }
}
