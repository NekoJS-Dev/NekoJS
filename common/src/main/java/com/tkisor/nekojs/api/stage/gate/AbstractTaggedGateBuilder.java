package com.tkisor.nekojs.api.stage.gate;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;
import com.tkisor.nekojs.api.annotation.ScriptInternalConstructor;
import com.tkisor.nekojs.api.data.NekoId;

import java.util.LinkedHashSet;
import java.util.Set;

/// Shared fluent builder base for declarative stage gate rules supporting tag and mod-namespace targets.
@Doc("Shared fluent builder base for stage gate rules targeting tags and mod namespaces.")
public abstract class AbstractTaggedGateBuilder<SELF extends AbstractTaggedGateBuilder<SELF>>
        extends AbstractGateBuilder<SELF> {
    protected final Set<NekoId> tags = new LinkedHashSet<>();
    protected final Set<String> namespaces = new LinkedHashSet<>();

    @ScriptInternalConstructor
    protected AbstractTaggedGateBuilder(NekoId id, String stage) {
        super(id, stage);
    }

    @Doc("Adds target tag identifiers to this gate.")
    @Param(name = "tags", value = "One or more tag ids.")
    @Return("This builder for chaining.")
    public SELF tags(NekoId... tags) {
        StageGateSupport.addTagIds(this.tags, tags);
        return self();
    }

    @Doc("Adds a single target tag identifier to this gate.")
    @Param(name = "tag", value = "Target tag id.")
    @Return("This builder for chaining.")
    public SELF tag(NekoId tag) {
        return tags(tag);
    }

    @Doc("Adds target mod namespaces to match all entries belonging to those namespaces.")
    @Param(name = "modIds", value = "One or more namespace strings matching [a-z0-9_.-]+.")
    @Return("This builder for chaining.")
    public SELF namespaces(String... modIds) {
        StageGateSupport.addNamespaces(this.namespaces, modIds);
        return self();
    }

    @Doc("Adds a single target mod namespace to this gate.")
    @Param(name = "modId", value = "Namespace string matching [a-z0-9_.-]+.")
    @Return("This builder for chaining.")
    public SELF namespace(String modId) {
        return namespaces(modId);
    }
}
