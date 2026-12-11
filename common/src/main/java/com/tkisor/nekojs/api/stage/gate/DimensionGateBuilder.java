package com.tkisor.nekojs.api.stage.gate;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.HideFromJS;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;
import com.tkisor.nekojs.api.annotation.ScriptInternalConstructor;
import com.tkisor.nekojs.api.data.NekoId;

import java.util.LinkedHashSet;
import java.util.Set;

/// Fluent builder for dimension stage gate declarations.
@Doc("Fluent builder for dimension stage gate declarations.")
public final class DimensionGateBuilder extends AbstractGateBuilder<DimensionGateBuilder> {
    private final Set<NekoId> dimensions = new LinkedHashSet<>();

    @ScriptInternalConstructor
    public DimensionGateBuilder(NekoId id, String stage) {
        super(id, stage);
    }

    @Doc("Adds target dimension identifiers to this gate.")
    @Param(name = "dimensions", value = "One or more dimension ids.")
    @Return("This builder for chaining.")
    public DimensionGateBuilder dimensions(NekoId... dimensions) {
        StageGateSupport.addIds(this.dimensions, dimensions, "dimensions");
        return this;
    }

    @Doc("Adds a single target dimension identifier to this gate.")
    @Param(name = "dimension", value = "Target dimension id.")
    @Return("This builder for chaining.")
    public DimensionGateBuilder dimension(NekoId dimension) {
        return dimensions(dimension);
    }

    @Override
    @HideFromJS
    public StageGateDeclaration.DimensionGate buildDeclaration() {
        return new StageGateDeclaration.DimensionGate(
                id,
                stage,
                priority,
                scope,
                lockedMessage,
                dimensions
        );
    }
}
