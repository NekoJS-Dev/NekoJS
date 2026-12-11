//? if >=26 {
package com.tkisor.nekojs.mixin;

//? if >=26.4 {
/*import com.mojang.blaze3d.pipeline.ShaderSource;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import org.spongepowered.asm.mixin.injection.ModifyArg;
*///?} elif >=26.3 {
/*import com.mojang.renderpearl.api.pipeline.ShaderSource;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import org.spongepowered.asm.mixin.injection.ModifyArg;
*///?} else {
import com.mojang.blaze3d.shaders.ShaderType;
//?}
import com.tkisor.nekojs.client.posteffect.PostEffectManager;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.ProjectionMatrixBuffer;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

/**
 * Serves active-generation shader sources and cached post chains declared through
 * {@code ClientEvents.postEffects}.
 *
 * <ul>
 *   <li>{@code getShader} HEAD returns an installed shader source when present.</li>
 *   <li>{@code getPostChain} HEAD returns a lazily loaded runtime chain or defers to vanilla.</li>
 *   <li>{@code apply}/{@code close} invalidates cached chains and releases GPU resources.</li>
 * </ul>
 */
@Mixin(ShaderManager.class)
public abstract class ShaderManagerMixin {

    @Shadow @Final private TextureManager textureManager;
    @Shadow @Final private Projection postChainProjection;
    @Shadow @Final private ProjectionMatrixBuffer postChainProjectionMatrixBuffer;

//? if >=26.3 {
/*    @ModifyArg(
            method = "apply",
            at = @At(
                    value = "INVOKE",
//? if >=26.4 {
//                    target = "Lcom/mojang/blaze3d/pipeline/PipelineCache;<init>(Lcom/mojang/blaze3d/pipeline/PipelineBuilder;Lcom/mojang/blaze3d/pipeline/ShaderSource;)V"
//?} else {
                    target = "Lcom/mojang/blaze3d/pipeline/PipelineCache;<init>(Lcom/mojang/renderpearl/api/device/GpuDevice;Lcom/mojang/renderpearl/api/pipeline/ShaderSource;)V"
//?}
            ),
            index = 1
    )
    private ShaderSource nekojs$wrapRuntimeShaderSource(ShaderSource delegate) {
        return new ShaderSource() {
            @Override
            public String getShader(Identifier id, ShaderType type) {
                String runtime = type == ShaderType.FRAGMENT
                        ? PostEffectManager.getRuntimeFragmentShader(id)
                        : type == ShaderType.VERTEX
                                ? PostEffectManager.getRuntimeVertexShader(id)
                                : null;
                return runtime != null ? runtime : delegate.getShader(id, type);
            }

            @Override
            public CachedIncludeSource getInclude(Identifier id) {
                return delegate.getInclude(id);
            }

            @Override
            public void close() {
                delegate.close();
            }
        };
    }
*///?} else {
    @Inject(method = "getShader", at = @At("HEAD"), cancellable = true)
    private void nekojs$getRuntimeShader(Identifier id, ShaderType type, CallbackInfoReturnable<String> cir) {
        String source = switch (type) {
            case FRAGMENT -> PostEffectManager.getRuntimeFragmentShader(id);
            case VERTEX -> PostEffectManager.getRuntimeVertexShader(id);
        };
        if (source != null) {
            cir.setReturnValue(source);
        }
    }
//?}

    @Inject(method = "getPostChain", at = @At("HEAD"), cancellable = true)
    private void nekojs$getRuntimePostChain(Identifier id, Set<Identifier> allowedTargets, CallbackInfoReturnable<PostChain> cir) {
        PostChain chain = PostEffectManager.getOrCreatePostChain(id, allowedTargets,
                this.textureManager, this.postChainProjection, this.postChainProjectionMatrixBuffer);
        if (chain != null) {
            cir.setReturnValue(chain);
        }
    }

    @Inject(method = "apply", at = @At("HEAD"))
    private void nekojs$invalidateOnReload(CallbackInfo ci) {
        PostEffectManager.invalidatePostChainCache();
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void nekojs$invalidateOnClose(CallbackInfo ci) {
        PostEffectManager.invalidatePostChainCache();
    }
}
//?}
