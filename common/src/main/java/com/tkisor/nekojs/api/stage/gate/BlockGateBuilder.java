package com.tkisor.nekojs.api.stage.gate;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.HideFromJS;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;
import com.tkisor.nekojs.api.annotation.ScriptInternalConstructor;
import com.tkisor.nekojs.api.data.NekoId;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashSet;
import java.util.Set;

/// Fluent builder for block and crop stage gate declarations.
@Doc("Fluent builder for block and crop stage gate declarations.")
public final class BlockGateBuilder extends AbstractTaggedGateBuilder<BlockGateBuilder> {
    private final Set<NekoId> blocks = new LinkedHashSet<>();
    private boolean allowBreak = false;
    private boolean allowPlace = false;
    private boolean allowInteract = false;
    private boolean allowToolModify = false;
    private @Nullable Integer minAge = null;

    @ScriptInternalConstructor
    public BlockGateBuilder(NekoId id, String stage) {
        super(id, stage);
    }

    /// Creates a builder initialized with crop preset defaults (`minAge = 0`, overridable via [#minAge(int)]).
    @HideFromJS
    public static BlockGateBuilder cropPreset(NekoId id, String stage) {
        BlockGateBuilder builder = new BlockGateBuilder(id, stage);
        builder.minAge = 0;
        return builder;
    }

    @Doc("Adds target block identifiers to this gate.")
    @Param(name = "blocks", value = "One or more block ids.")
    @Return("This builder for chaining.")
    public BlockGateBuilder blocks(NekoId... blocks) {
        StageGateSupport.addIds(this.blocks, blocks, "blocks");
        return this;
    }

    @Doc("Adds a single target block identifier to this gate.")
    @Param(name = "block", value = "Target block id.")
    @Return("This builder for chaining.")
    public BlockGateBuilder block(NekoId block) {
        return blocks(block);
    }

    @Doc("Allows breaking gated blocks without the required stage.")
    @Return("This builder for chaining.")
    public BlockGateBuilder allowBreak() {
        return allowBreak(true);
    }

    @Doc("Configures whether breaking gated blocks is allowed.")
    @Param(name = "allow", value = "True to allow breaking; false to deny.")
    @Return("This builder for chaining.")
    public BlockGateBuilder allowBreak(boolean allow) {
        this.allowBreak = allow;
        return this;
    }

    @Doc("Denies breaking gated blocks without the required stage.")
    @Return("This builder for chaining.")
    public BlockGateBuilder denyBreak() {
        return allowBreak(false);
    }

    @Doc("Allows placing gated blocks without the required stage.")
    @Return("This builder for chaining.")
    public BlockGateBuilder allowPlace() {
        return allowPlace(true);
    }

    @Doc("Configures whether placing gated blocks is allowed.")
    @Param(name = "allow", value = "True to allow placing; false to deny.")
    @Return("This builder for chaining.")
    public BlockGateBuilder allowPlace(boolean allow) {
        this.allowPlace = allow;
        return this;
    }

    @Doc("Denies placing gated blocks without the required stage.")
    @Return("This builder for chaining.")
    public BlockGateBuilder denyPlace() {
        return allowPlace(false);
    }

    @Doc("Allows right-click interacting with gated blocks without the required stage.")
    @Return("This builder for chaining.")
    public BlockGateBuilder allowInteract() {
        return allowInteract(true);
    }

    @Doc("Configures whether right-click interacting with gated blocks is allowed.")
    @Param(name = "allow", value = "True to allow interaction; false to deny.")
    @Return("This builder for chaining.")
    public BlockGateBuilder allowInteract(boolean allow) {
        this.allowInteract = allow;
        return this;
    }

    @Doc("Denies right-click interacting with gated blocks without the required stage.")
    @Return("This builder for chaining.")
    public BlockGateBuilder denyInteract() {
        return allowInteract(false);
    }

    @Doc("Allows tool state modifications (tilling, stripping, flattening) on gated blocks without the stage.")
    @Return("This builder for chaining.")
    public BlockGateBuilder allowToolModify() {
        return allowToolModify(true);
    }

    @Doc("Configures whether tool modifications on gated blocks are allowed.")
    @Param(name = "allow", value = "True to allow tool modification; false to deny.")
    @Return("This builder for chaining.")
    public BlockGateBuilder allowToolModify(boolean allow) {
        this.allowToolModify = allow;
        return this;
    }

    @Doc("Denies tool state modifications on gated blocks without the required stage.")
    @Return("This builder for chaining.")
    public BlockGateBuilder denyToolModify() {
        return allowToolModify(false);
    }

    @Doc("Restricts crop breaking/harvesting when the crop block age property is >= minAge.")
    @Param(name = "minAge", value = "Minimum crop age threshold (>= 0).")
    @Return("This builder for chaining.")
    public BlockGateBuilder minAge(int minAge) {
        if (minAge < 0) {
            throw new IllegalArgumentException(
                    "[NEKO-4071] Stage gate '" + id + "' minAge cannot be negative: " + minAge);
        }
        this.minAge = minAge;
        return this;
    }

    @Override
    @HideFromJS
    public StageGateDeclaration.BlockGate buildDeclaration() {
        return new StageGateDeclaration.BlockGate(
                id,
                stage,
                priority,
                scope,
                lockedMessage,
                blocks,
                tags,
                namespaces,
                allowBreak,
                allowPlace,
                allowInteract,
                allowToolModify,
                minAge
        );
    }
}
