//~ mc_legacy_api
package com.tkisor.nekojs.network;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.network.ErrorSummaryDTO;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

public record ShowErrorListPacket(List<ErrorSummaryDTO> errors, boolean openIfMissing) implements CustomPacketPayload {

    /** Wire strings share one explicit ceiling so long paths/summaries cannot hit UTF's implicit default limit. */
    private static final int STRING_MAX_LENGTH = 262_144;

    public ShowErrorListPacket(List<ErrorSummaryDTO> errors) {
        this(errors, true);
    }

    public static final Type<ShowErrorListPacket> TYPE = new Type<>(Identifier.fromNamespaceAndPath(NekoJS.MODID, "show_error_list"));

    public static final StreamCodec<FriendlyByteBuf, ShowErrorListPacket> STREAM_CODEC = StreamCodec.ofMember(
            ShowErrorListPacket::write,
            ShowErrorListPacket::new
    );

    public ShowErrorListPacket(FriendlyByteBuf buf) {
        this(readErrors(buf), buf.readBoolean());
    }

    private static List<ErrorSummaryDTO> readErrors(FriendlyByteBuf buf) {
        int size = buf.readVarInt();
        List<ErrorSummaryDTO> list = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            list.add(new ErrorSummaryDTO(
                    buf.readUtf(STRING_MAX_LENGTH),
                    buf.readUtf(STRING_MAX_LENGTH),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readUtf(STRING_MAX_LENGTH),
                    buf.readUtf(STRING_MAX_LENGTH)
            ));
        }
        return list;
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeVarInt(this.errors.size());
        for (ErrorSummaryDTO e : this.errors) {
            buf.writeUtf(e.id(), STRING_MAX_LENGTH);
            buf.writeUtf(e.path(), STRING_MAX_LENGTH);
            buf.writeInt(e.line());
            buf.writeInt(e.count());
            buf.writeUtf(e.message(), STRING_MAX_LENGTH);
            buf.writeUtf(e.fullDetails(), STRING_MAX_LENGTH);
        }
        buf.writeBoolean(this.openIfMissing);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
