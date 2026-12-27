package com.tkisor.nekojs.network;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The read-only panel preserves snapshots that fit and labels truncated wire copies.
class ShowErrorListPacketReadOnlyContractTest {

    @Test
    void invalidRecordCountsAndMissingFlagsFailBeforeDecodingEntries() {
        for (int count : List.of(-1, 0, 1, Integer.MAX_VALUE)) {
            var buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                buf.writeVarInt(count);
                if (count == 1) buf.writeZero(12);
                if (count < 0 || count > 1) buf.writeBoolean(true);
                var error = assertThrows(DecoderException.class, () -> ShowErrorListPacket.STREAM_CODEC.decode(buf));
                assertTrue(error.getMessage().contains("[NEKO-3018]"));
            } finally {
                buf.release();
            }
        }
        var empty = new ErrorSummaryDTO("", "", 0, 0, "", "");
        assertEquals(List.of(empty), roundTrip(List.of(empty)));
    }

    @Test
    void emptySnapshotKeepsExplicitOpenAndPassiveRefreshDistinct() {
        for (boolean open : new boolean[] { true, false }) {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                new ShowErrorListPacket(List.of(), open).write(buf);
                ShowErrorListPacket decoded = new ShowErrorListPacket(buf);
                assertEquals(List.of(), decoded.errors());
                assertEquals(open, decoded.openIfMissing());
            } finally {
                buf.release();
            }
        }
    }

    @Test
    void longIdentityPathAndSummaryRoundTripWithoutImplicitUtfLimit() {
        String longSuffix = "x".repeat(600);
        ErrorSummaryDTO error = new ErrorSummaryDTO(
                "nekojs/rt/server_scripts/" + longSuffix,
                "server_scripts/" + longSuffix,
                1,
                1,
                "TypeError: " + longSuffix,
                "frozen details"
        );

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            new ShowErrorListPacket(List.of(error), false).write(buf);
            ShowErrorListPacket decoded = new ShowErrorListPacket(buf);

            assertEquals(error, decoded.errors().get(0), "long display fields must not fall into FriendlyByteBuf UTF default limits");
        } finally {
            buf.release();
        }
    }
    @Test
    void fullDetailsSnapshotAndPassiveRefreshFlagRoundTrip() {
        String details = "脚本: server_scripts/demo.js\n    1 | throw new Error(\"demo\")\n位置: 1";
        ErrorSummaryDTO error = new ErrorSummaryDTO(
                "nekojs/rt/server_scripts/demo.js",
                "server_scripts/demo.js",
                1,
                3,
                "demo error",
                details
        );

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            new ShowErrorListPacket(List.of(error), false).write(buf);
            ShowErrorListPacket decoded = new ShowErrorListPacket(buf);

            assertEquals(false, decoded.openIfMissing(), "passive dashboard updates must not force a closed screen open");
            assertEquals(details, decoded.errors().get(0).fullDetails(), "read-only details must stay a frozen snapshot");
            assertEquals(3, decoded.errors().get(0).count());
        } finally {
            buf.release();
        }
    }

    @Test
    void detailsAtTheWireCeilingRemainIntactAndOneExtraCharacterIsMarked() {
        String limit = "d".repeat(262_144);
        var exact = new ErrorSummaryDTO("a", "a.js", 1, 1, "ok", limit);
        var over = new ErrorSummaryDTO("b", "b.js", 1, 1, "over", limit + "x");
        var decoded = roundTrip(List.of(exact, over));
        assertEquals(exact, decoded.getFirst());
        assertEquals(262_144, decoded.getLast().fullDetails().length());
        assertTrue(decoded.getLast().fullDetails().startsWith("[truncated] "));
    }

    @Test
    void repeatedOversizedMessagesDoNotHideOtherRecordsOrSplitSurrogatePairs() {
        var shortError = new ErrorSummaryDTO("a", "a.js", 2, 3, "short", "whole");
        String longText = "x".repeat(262_144 - "[truncated] ".length() - 1)
                + "\uD83D\uDE00" + "m".repeat(24_000);
        var largeError = new ErrorSummaryDTO("b", "b.js", 3, 1, longText, longText);
        var decoded = roundTrip(List.of(largeError, shortError));
        assertEquals(shortError, decoded.getLast());
        assertTrue(decoded.getFirst().message().startsWith("[truncated] "));
        assertTrue(decoded.getFirst().message().endsWith("x"));
        assertEquals(decoded.getFirst().message(), decoded.getFirst().fullDetails());
        assertEquals(longText, largeError.message());

        String unicode = "\u2603".repeat(286_000);
        var multiByte = new ErrorSummaryDTO("c", "c.js", 4, 1, unicode, unicode);
        decoded = roundTrip(List.of(multiByte, shortError, multiByte));
        assertEquals(shortError, decoded.get(1));
        assertTrue(decoded.getFirst().fullDetails().startsWith("[truncated] "));
        assertEquals(decoded.getFirst(), decoded.getLast());
    }

    private static List<ErrorSummaryDTO> roundTrip(List<ErrorSummaryDTO> errors) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            ShowErrorListPacket.STREAM_CODEC.encode(buf, new ShowErrorListPacket(errors, false));
            assertTrue(buf.readableBytes() <= 1 << 20);
            var packet = ShowErrorListPacket.STREAM_CODEC.decode(buf);
            assertFalse(packet.openIfMissing());
            assertFalse(buf.isReadable());
            assertEquals(errors.size(), packet.errors().size());
            return packet.errors();
        } finally {
            buf.release();
        }
    }
}
