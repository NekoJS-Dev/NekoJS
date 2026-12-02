package com.tkisor.nekojs.client.ui;

import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;

interface UiTextureBackend {
    Size upload(Identifier slot, Identifier resource, byte[] bytes) throws Failure;

    void release(Identifier slot);

    record Size(int width, int height) { }

    final class Failure extends Exception {
        private static final long serialVersionUID = 1L;
        private final boolean decoding;

        Failure(boolean decoding, Throwable cause) {
            super(cause);
            this.decoding = decoding;
        }

        boolean decoding() { return decoding; }
    }

    static UiTextureBackend minecraft(TextureManager textures) {
        return new UiTextureBackend() {
            @Override
            public Size upload(Identifier slot, Identifier resource, byte[] bytes) throws Failure {
                return UiTextureUploaded.upload(textures, slot, resource, bytes);
            }

            @Override
            public void release(Identifier slot) {
                textures.release(slot);
            }
        };
    }
}
