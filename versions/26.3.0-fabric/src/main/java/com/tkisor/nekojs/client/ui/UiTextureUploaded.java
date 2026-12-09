package com.tkisor.nekojs.client.ui;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;

import java.io.IOException;

/// Fabric 26.3 owner-managed texture upload using `GpuFormat.RGBA8_UNORM`.
final class UiTextureUploaded extends AbstractTexture {

    static UiTextureBackend.Size upload(TextureManager textures, Identifier slot, Identifier resource, byte[] bytes)
            throws UiTextureBackend.Failure {
        NativeImage image;
        try {
            image = NativeImage.read(bytes);
        } catch (IOException | RuntimeException failure) {
            throw new UiTextureBackend.Failure(true, failure);
        }
        UiTextureUploaded texture = null;
        try (image) {
            UiTextureBackend.Size size = new UiTextureBackend.Size(image.getWidth(), image.getHeight());
            texture = new UiTextureUploaded();
            texture.uploadImage(resource, image);
            textures.register(slot, texture);
            return size;
        } catch (RuntimeException | Error failure) {
            if (texture != null) {
                try {
                    texture.close();
                } catch (RuntimeException | Error cleanupFailure) {
                    if (cleanupFailure != failure) failure.addSuppressed(cleanupFailure);
                }
            }
            if (failure instanceof Error fatal) throw fatal;
            throw new UiTextureBackend.Failure(false, failure);
        }
    }

    private void uploadImage(Identifier resource, NativeImage image) {
        var device = RenderSystem.getDevice();
        sampler = RenderSystem.getSamplerCache().getSampler(AddressMode.CLAMP_TO_EDGE,
                AddressMode.CLAMP_TO_EDGE, FilterMode.NEAREST, FilterMode.NEAREST, false);
        texture = device.createTexture(resource::toString, 5, GpuFormat.RGBA8_UNORM,
                image.getWidth(), image.getHeight(), 1, 1);
        textureView = device.createTextureView(texture);
        device.createCommandEncoder().writeToTexture(texture, image);
    }
}
