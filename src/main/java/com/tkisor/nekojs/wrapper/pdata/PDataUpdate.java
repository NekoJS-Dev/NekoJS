package com.tkisor.nekojs.wrapper.pdata;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.network.PDataDeltaPacket;
import com.tkisor.nekojs.network.PDataSyncPacket;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/// A full snapshot doubles as the next baseline and as a fallback for peers without delta support.
record PDataUpdate(PDataSyncPacket full, CustomPacketPayload payload) {
    static final int MAX_BYTES = 32768;

    static PDataUpdate prepare(int id, int revision, CompoundTag previous, CompoundTag next) {
        if (next.equals(previous)) return null;
        var full = new PDataSyncPacket(id, revision, next);
        int bytes = encodedSize(full);
        if (bytes > MAX_BYTES) {
            NekoJS.LOGGER.warn("[NEKO-3010] PData exceeds {} encoded bytes for entity {}, clearing client mirror", MAX_BYTES, id);
            var clear = new PDataSyncPacket(id, revision, new CompoundTag());
            return new PDataUpdate(clear, clear);
        }
        if (previous == null || next.isEmpty() || previous.isEmpty()) return new PDataUpdate(full, full);
        CompoundTag changed = new CompoundTag();
        CompoundTag removed = new CompoundTag();
        for (String key : PersistentDataJS.keys(next)) {
            if (!next.get(key).equals(previous.get(key))) changed.put(key, next.get(key));
        }
        for (String key : PersistentDataJS.keys(previous)) {
            if (!next.contains(key)) removed.putBoolean(key, true);
        }
        var delta = new PDataDeltaPacket(id, revision, changed, removed);
        return new PDataUpdate(full, encodedSize(delta) < bytes ? delta : full);
    }

    /// Measure the exact payload with the same codec as the connection, using bounded storage.
    static int encodedSize(CustomPacketPayload packet) {
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(256, MAX_BYTES), RegistryAccess.EMPTY);
        try {
            if (packet instanceof PDataSyncPacket full) PDataSyncPacket.STREAM_CODEC.encode(buf, full);
            else PDataDeltaPacket.STREAM_CODEC.encode(buf, (PDataDeltaPacket) packet);
            return buf.readableBytes();
        } catch (IndexOutOfBoundsException | io.netty.handler.codec.EncoderException tooLarge) {
            return MAX_BYTES + 1;
        } finally {
            buf.release();
        }
    }
}
