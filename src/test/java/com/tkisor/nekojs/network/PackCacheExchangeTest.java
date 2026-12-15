package com.tkisor.nekojs.network;

import com.tkisor.nekojs.core.pack.sync.SyncedPack;
import io.netty.buffer.Unpooled;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.PacketFlow;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class PackCacheExchangeTest {
    @Test void fixedWidthConfigurationPayloadsRoundTrip() {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var query = new PackCacheExchange.Query(7);
            var reply = new PackCacheExchange.Reply(7, Long.MIN_VALUE | 1L);
            assertEquals("nekojs:pack_cache_query", query.type().id().toString());
            assertEquals("nekojs:pack_cache_reply", reply.type().id().toString());
            PackCacheExchange.Query.STREAM_CODEC.encode(buffer, query);
            PackCacheExchange.Reply.STREAM_CODEC.encode(buffer, reply);
            assertEquals(24, buffer.readableBytes());
            assertEquals(query, PackCacheExchange.Query.STREAM_CODEC.decode(buffer));
            assertEquals(reply, PackCacheExchange.Reply.STREAM_CODEC.decode(buffer));
            assertFalse(buffer.isReadable());
        } finally {
            buffer.release();
        }
    }

    @Test void repliesSelectOnlyTheOfferedConnectionSnapshotOnce() {
        var connection = new Connection(PacketFlow.SERVERBOUND);
        var other = new Connection(PacketFlow.SERVERBOUND);
        var offered = IntStream.range(0, 64)
                .mapToObj(i -> SyncedPack.of("packs:item" + i, "GLOBAL", "hash" + i, "{}", List.of())).toList();
        var query = new AtomicReference<PackCacheExchange.Query>();
        PackCacheExchange.begin(connection, offered, query::set);
        var reply = new PackCacheExchange.Reply(query.get().id(), Long.MIN_VALUE | 2L);
        assertNull(PackCacheExchange.respond(other, reply));
        assertNull(PackCacheExchange.respond(connection, new PackCacheExchange.Reply(reply.id() + 1, -1L)));
        var response = PackCacheExchange.respond(connection, reply);
        assertEquals(List.of("packs:item1", "packs:item63"),
                response.packs().stream().map(PackBundlePayload.PackEntry::syncId).toList());
        assertNull(PackCacheExchange.respond(connection, reply));
        PackCacheExchange.begin(connection, offered, query::set);
        assertNull(PackCacheExchange.respond(connection, reply));
        assertTrue(PackCacheExchange.respond(connection, new PackCacheExchange.Reply(query.get().id(), 0)).packs().isEmpty());
        PackCacheExchange.begin(connection, offered, query::set);
        PackCacheExchange.cancel(connection);
        assertNull(PackCacheExchange.respond(connection, new PackCacheExchange.Reply(query.get().id(), -1L)));
    }
}
