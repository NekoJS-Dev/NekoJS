package com.tkisor.nekojs.api.stage.gate;

import com.tkisor.nekojs.api.annotation.Doc;

/// Discriminator for declarative stage gate categories supported by `StageEvents.gates`.
@Doc("Discriminator for declarative stage gate categories supported by StageEvents.gates.")
public enum StageGateKind {
    ITEM,
    BLOCK,
    RECIPE,
    CONTAINER,
    DIMENSION,
    REGION,
    ENTITY,
    EFFECT,
    ENCHANT,
    LOOT
}
