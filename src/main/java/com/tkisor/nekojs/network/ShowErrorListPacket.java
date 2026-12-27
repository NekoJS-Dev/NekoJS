//~ mc_legacy_api
package com.tkisor.nekojs.network;

import com.tkisor.nekojs.NekoJS;
import io.netty.buffer.ByteBufUtil;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

public record ShowErrorListPacket(List<ErrorSummaryDTO> errors, boolean openIfMissing) implements CustomPacketPayload {

    private static final int STRING_MAX_LENGTH = 262_144;
    private static final int MAX_PAYLOAD_BYTES = 1 << 20;
    private static final String TRUNCATED = "[truncated] ";

    public ShowErrorListPacket {
        errors = List.copyOf(errors);
    }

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
        // Each record needs four length prefixes and two integers. Leave room for the final flag.
        int remaining = buf.readableBytes();
        if (size < 0 || remaining == 0 || size > (remaining - 1) / 12) {
            throw new DecoderException("[NEKO-3018] Invalid error snapshot size: " + size);
        }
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

    private static String clipped(String value, int limit) {
        if (value.length() <= limit) return value;
        int end = limit - TRUNCATED.length();
        if (Character.isHighSurrogate(value.charAt(end - 1))) end--;
        return TRUNCATED + value.substring(0, end);
    }

    // Bound only the wire copy. A single error often repeats its message in the details.
    // Reduce the shared ceiling if necessary so later short diagnostics still get through.
    private List<ErrorSummaryDTO> wireErrors() {
        var result = new ArrayList<ErrorSummaryDTO>();
        for (int limit = STRING_MAX_LENGTH; ; limit /= 2) {
            result.clear();
            int remaining = MAX_PAYLOAD_BYTES - 6; // Count VarInt and open flag.
            for (var error : errors) {
                var item = new ErrorSummaryDTO(clipped(error.id(), limit), clipped(error.path(), limit),
                        error.line(), error.count(), clipped(error.message(), limit), clipped(error.fullDetails(), limit));
                // Two integers and at most three bytes for each of the four UTF lengths.
                remaining -= 20 + ByteBufUtil.utf8Bytes(item.id()) + ByteBufUtil.utf8Bytes(item.path())
                        + ByteBufUtil.utf8Bytes(item.message()) + ByteBufUtil.utf8Bytes(item.fullDetails());
                if (remaining < 0) break;
                result.add(item);
            }
            if (remaining >= 0) return result;
            if (limit / 2 <= TRUNCATED.length()) {
                int last = result.size() - 1;
                result.set(last, new ErrorSummaryDTO("...", "", -1, errors.size() - last, TRUNCATED, ""));
                return result;
            }
        }
    }

    public void write(FriendlyByteBuf buf) {
        var snapshot = wireErrors();
        buf.writeVarInt(snapshot.size());
        for (ErrorSummaryDTO e : snapshot) {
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
