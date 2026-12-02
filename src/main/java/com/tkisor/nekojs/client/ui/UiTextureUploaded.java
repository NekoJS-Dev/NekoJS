package com.tkisor.nekojs.client.ui;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.TextureFormat;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;

import java.io.IOException;

/// 26.1 owner-managed texture upload using the pre-26.2 `TextureFormat.RGBA8` API.
/// Shared by `26.1.2` and `26.1.2-fabric`; overridden on `26.2.0`, `26.2.0-fabric`, and `1.21.1`.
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
        texture = device.createTexture(resource::toString, 5, TextureFormat.RGBA8,
                image.getWidth(), image.getHeight(), 1, 1);
        textureView = device.createTextureView(texture);
        device.createCommandEncoder().writeToTexture(texture, image);
    }
}
