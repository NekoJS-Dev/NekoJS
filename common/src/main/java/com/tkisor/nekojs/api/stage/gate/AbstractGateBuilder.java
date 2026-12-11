package com.tkisor.nekojs.api.stage.gate;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.HideFromJS;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;
import com.tkisor.nekojs.api.annotation.ScriptInternalConstructor;
import com.tkisor.nekojs.api.annotation.ScriptNullable;
import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.stage.StageScope;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/// Shared fluent builder base for declarative stage gate rules.
@Doc("Shared fluent builder base for declarative stage gate rules.")
public abstract class AbstractGateBuilder<SELF extends AbstractGateBuilder<SELF>> {
    protected final NekoId id;
    protected final String stage;
    protected int priority = 0;
    protected StageScope scope = StageScope.PLAYER;
    protected String lockedMessage = "";

    @ScriptInternalConstructor
    protected AbstractGateBuilder(NekoId id, String stage) {
        this.id = StageGateSupport.requireRuleId(id);
        this.stage = StageGateSupport.requireStage(stage);
    }

    @SuppressWarnings("unchecked")
    protected final SELF self() {
        return (SELF) this;
    }

    @Doc("Returns the unique stage gate rule id.")
    @Return("Rule id.")
    public NekoId getId() {
        return id;
    }

    @Doc("Returns the required stage name.")
    @Return("Stage name.")
    public String getStage() {
        return stage;
    }

    @Doc("Sets the evaluation priority for this rule (default 0).")
    @Param(name = "priority", value = "Rule priority; higher values take precedence on specificity ties.")
    @Return("This builder for chaining.")
    public SELF priority(int priority) {
        this.priority = priority;
        return self();
    }

    @Doc("Sets the stage evaluation scope ('player', 'server', 'either', or 'both').")
    @Param(name = "scope", value = "Scope name.")
    @Return("This builder for chaining.")
    public SELF scope(String scope) {
        this.scope = StageScope.fromString(scope);
        return self();
    }

    @HideFromJS
    public SELF scope(StageScope scope) {
        this.scope = StageGateSupport.requireScope(scope);
        return self();
    }

    @Doc("Sets a custom feedback message displayed when a gated action is blocked.")
    @Param(name = "message", value = "Custom locked message, or empty to use default feedback.")
    @Return("This builder for chaining.")
    public SELF lockedMessage(@ScriptNullable @Nullable String message) {
        this.lockedMessage = Objects.requireNonNullElse(message, "");
        return self();
    }

    @HideFromJS
    public abstract StageGateDeclaration buildDeclaration();
}
