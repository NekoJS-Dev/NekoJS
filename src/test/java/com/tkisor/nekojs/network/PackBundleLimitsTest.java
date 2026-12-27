package com.tkisor.nekojs.network;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PackBundleLimitsTest {
    @Test
    void wireAcceptsTheEntireContentBudgetAndRejectsOveragesBeforeWriting() {
        for (int length : List.of(511, 512)) {
            String name = "assets/" + "f".repeat(length - 7);
            var file = new PackBundlePayload.FileEntry(name, new byte[] {1});
            var entry = new PackBundlePayload.PackEntry("packs:demo", "GLOBAL", new byte[0], List.of(file));
            var bundle = new PackBundlePayload(Collections.nCopies(64, entry));
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                PackBundlePayload.STREAM_CODEC.encode(buf, bundle);
                var decoded = PackBundlePayload.STREAM_CODEC.decode(buf);
                assertEquals(64, decoded.packs().size());
                assertEquals(name, decoded.packs().getLast().files().getFirst().relativePath());
                assertFalse(buf.isReadable());
                buf.writeVarInt(65);
                assertThrows(IllegalArgumentException.class, () -> PackBundlePayload.STREAM_CODEC.decode(buf));
            } finally {
                buf.release();
            }
            var countError = assertThrows(IllegalArgumentException.class,
                    () -> new PackBundlePayload(Collections.nCopies(65, entry)));
            assertTrue(countError.getMessage().contains("65"));
        }
        String invalid = "assets/" + "f".repeat(506);
        var pathError = assertThrows(IllegalArgumentException.class,
                () -> new PackBundlePayload.FileEntry(invalid, new byte[0]));
        assertTrue(pathError.getMessage().contains(invalid));
    }
}
