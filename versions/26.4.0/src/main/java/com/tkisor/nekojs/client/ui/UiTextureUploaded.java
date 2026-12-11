package com.tkisor.nekojs.client.ui;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.IOException;
import java.nio.file.Path;

/// 26.4 `TextureProvider` for UI textures backed by validated encoded bytes.
/// Allocates GPU resources lazily in `createTexture` and releases each instance in `releaseTexture`,
/// so F3+T reloads cleanly replace GPU handles and unread entries never leak GPU textures or views.
final class UiTextureUploaded implements TextureProvider<TextureContents, TextureResources> {

    private final Identifier resource;
    private final byte[] encodedBytes;

    private UiTextureUploaded(Identifier resource, byte[] encodedBytes) {
        this.resource = resource;
        this.encodedBytes = encodedBytes;
    }

    @Override
    public TextureContents prepareState(ResourceManager resourceManager, Identifier identifier) throws IOException {
        NativeImage image = NativeImage.read(encodedBytes);
        return new TextureContents(image, new TextureMetadataSection(false, true, MipmapStrategy.AUTO, 0.0F));
    }

    @Override
    public TextureContents missingState() {
        return TextureContents.createMissing();
    }

    @Override
    public TextureResources createTexture(TextureContents state, Identifier identifier) {
        var sampler = RenderSystem.getSamplerCache().getSampler(
                AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE,
                FilterMode.NEAREST, FilterMode.NEAREST, false);
        return TextureResources.from2dImage(resource::toString, state.image(), sampler);
    }

    @Override
    public void dumpContents(Identifier identifier, Path outputDirectory, TextureResources texture) {
        texture.dumpContents(identifier, outputDirectory);
    }

    @Override
    public void releaseTexture(TextureResources texture) {
        texture.close();
    }

    static UiTextureBackend.Size upload(TextureManager textures, Identifier slot, Identifier resource, byte[] bytes)
            throws UiTextureBackend.Failure {
        byte[] copy = bytes.clone();
        UiTextureBackend.Size size;
        try (NativeImage image = NativeImage.read(copy)) {
            size = new UiTextureBackend.Size(image.getWidth(), image.getHeight());
        } catch (IOException | RuntimeException failure) {
            throw new UiTextureBackend.Failure(true, failure);
        }
        try {
            textures.registerProvider(slot, new UiTextureUploaded(resource, copy));
            return size;
        } catch (RuntimeException failure) {
            throw new UiTextureBackend.Failure(false, failure);
        }
    }
}
