package com.tkisor.nekojs.mixinjs;

import com.tkisor.nekojs.core.module.LanguagePipelineSelection;

/// The legacy loader requires an explicitly installed, dependency-bearing carrier mod.
public final class MixinWorkspace {
    private MixinWorkspace() {}
    public static void prepare(LanguagePipelineSelection pipelines) {}
}
