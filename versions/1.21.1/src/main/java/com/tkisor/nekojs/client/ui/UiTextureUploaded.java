package com.tkisor.nekojs.client.ui;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.function.Function;

/// 1.21.1 owner-managed texture upload backed by [DynamicTexture].
///
/// Ownership rule: on success, [DynamicTexture] takes ownership of the [NativeImage] and closes it
/// inside `DynamicTexture#close()`. Only close `image` when constructing [DynamicTexture] fails,
/// and close `texture` when `TextureManager#register` fails.
final class UiTextureUploaded {

    private UiTextureUploaded() { }

    static UiTextureBackend.Size upload(TextureManager textures, ResourceLocation slot,
                                        ResourceLocation resource, byte[] bytes)
            throws UiTextureBackend.Failure {
        NativeImage image;
        try {
            image = NativeImage.read(new ByteArrayInputStream(bytes));
        } catch (IOException | RuntimeException failure) {
            throw new UiTextureBackend.Failure(true, failure);
        }
        return register(textures, slot, image, DynamicTexture::new);
    }

    static UiTextureBackend.Size register(TextureManager textures, ResourceLocation slot,
                                          NativeImage image, Function<NativeImage, DynamicTexture> factory)
            throws UiTextureBackend.Failure {
        UiTextureBackend.Size size = new UiTextureBackend.Size(image.getWidth(), image.getHeight());
        DynamicTexture texture;
        try {
            texture = factory.apply(image);
        } catch (RuntimeException | Error failure) {
            try {
                image.close();
            } catch (RuntimeException | Error cleanupFailure) {
                if (cleanupFailure != failure) failure.addSuppressed(cleanupFailure);
            }
            if (failure instanceof Error fatal) throw fatal;
            throw new UiTextureBackend.Failure(false, failure);
        }
        try {
            textures.register(slot, texture);
            return size;
        } catch (RuntimeException | Error failure) {
            try {
                texture.close();
            } catch (RuntimeException | Error cleanupFailure) {
                if (cleanupFailure != failure) failure.addSuppressed(cleanupFailure);
            }
            if (failure instanceof Error fatal) throw fatal;
            throw new UiTextureBackend.Failure(false, failure);
        }
    }
}
