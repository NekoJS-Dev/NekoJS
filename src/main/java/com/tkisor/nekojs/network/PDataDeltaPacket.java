package com.tkisor.nekojs.network;

import com.tkisor.nekojs.NekoJS;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/// Replaces changed top-level values in full. Removed keys are separate so all user keys remain legal.
public record PDataDeltaPacket(int entityId, int revision, CompoundTag changed, CompoundTag removed)
        implements CustomPacketPayload {
    public static final Type<PDataDeltaPacket> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(NekoJS.MODID, "pdata_delta"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PDataDeltaPacket> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, PDataDeltaPacket::entityId,
            ByteBufCodecs.VAR_INT, PDataDeltaPacket::revision,
            ByteBufCodecs.COMPOUND_TAG, PDataDeltaPacket::changed,
            ByteBufCodecs.COMPOUND_TAG, PDataDeltaPacket::removed,
            PDataDeltaPacket::new
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
