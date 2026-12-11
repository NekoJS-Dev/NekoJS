package com.tkisor.nekojs.api.stage.gate;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.HideFromJS;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;
import com.tkisor.nekojs.api.annotation.ScriptInternalConstructor;
import com.tkisor.nekojs.api.data.NekoId;

import java.util.LinkedHashSet;
import java.util.Set;

/// Fluent builder for mob effect stage gate declarations.
@Doc("Fluent builder for mob effect stage gate declarations.")
public final class EffectGateBuilder extends AbstractGateBuilder<EffectGateBuilder> {
    private final Set<NekoId> effects = new LinkedHashSet<>();

    @ScriptInternalConstructor
    public EffectGateBuilder(NekoId id, String stage) {
        super(id, stage);
    }

    @Doc("Adds target mob effect identifiers to this gate.")
    @Param(name = "effects", value = "One or more mob effect ids.")
    @Return("This builder for chaining.")
    public EffectGateBuilder effects(NekoId... effects) {
        StageGateSupport.addIds(this.effects, effects, "effects");
        return this;
    }

    @Doc("Adds a single target mob effect identifier to this gate.")
    @Param(name = "effect", value = "Target mob effect id.")
    @Return("This builder for chaining.")
    public EffectGateBuilder effect(NekoId effect) {
        return effects(effect);
    }

    @Override
    @HideFromJS
    public StageGateDeclaration.EffectGate buildDeclaration() {
        return new StageGateDeclaration.EffectGate(
                id,
                stage,
                priority,
                scope,
                lockedMessage,
                effects
        );
    }
}
