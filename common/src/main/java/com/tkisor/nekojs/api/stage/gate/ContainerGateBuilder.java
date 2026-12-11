package com.tkisor.nekojs.api.stage.gate;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.HideFromJS;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;
import com.tkisor.nekojs.api.annotation.ScriptInternalConstructor;
import com.tkisor.nekojs.api.data.NekoId;

import java.util.LinkedHashSet;
import java.util.Set;

/// Fluent builder for container menu stage gate declarations.
@Doc("Fluent builder for container menu stage gate declarations.")
public final class ContainerGateBuilder extends AbstractGateBuilder<ContainerGateBuilder> {
    private final Set<NekoId> menus = new LinkedHashSet<>();

    @ScriptInternalConstructor
    public ContainerGateBuilder(NekoId id, String stage) {
        super(id, stage);
    }

    @Doc("Adds target menu type identifiers to this gate.")
    @Param(name = "menuIds", value = "One or more menu type ids.")
    @Return("This builder for chaining.")
    public ContainerGateBuilder menus(NekoId... menuIds) {
        StageGateSupport.addIds(this.menus, menuIds, "menus");
        return this;
    }

    @Doc("Adds target container menu type identifiers to this gate.")
    @Param(name = "menuIds", value = "One or more menu type ids.")
    @Return("This builder for chaining.")
    public ContainerGateBuilder containers(NekoId... menuIds) {
        return menus(menuIds);
    }

    @Doc("Adds a single target menu type identifier to this gate.")
    @Param(name = "menuId", value = "Target menu type id.")
    @Return("This builder for chaining.")
    public ContainerGateBuilder menu(NekoId menuId) {
        return menus(menuId);
    }

    @Override
    @HideFromJS
    public StageGateDeclaration.ContainerGate buildDeclaration() {
        return new StageGateDeclaration.ContainerGate(
                id,
                stage,
                priority,
                scope,
                lockedMessage,
                menus
        );
    }
}
