package com.tkisor.nekojs.network;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.pack.sync.PackSyncClient;
import com.tkisor.nekojs.core.pack.sync.SyncedPack;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/// Optional configuration round trip after the hash list. A reply can only select indices
/// in the exact snapshot offered to this connection. It cannot request paths or other packs.
public final class PackCacheExchange {
    private static final AtomicLong SEQUENCE = new AtomicLong();
    private static final ConcurrentHashMap<Connection, Pending> WAITING = new ConcurrentHashMap<>();

    private PackCacheExchange() {}

    public record Query(long id) implements CustomPacketPayload {
        public static final Type<Query> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(NekoJS.MODID, "pack_cache_query"));
        public static final StreamCodec<FriendlyByteBuf, Query> STREAM_CODEC = StreamCodec.of(
                (buf, query) -> buf.writeLong(query.id()), buf -> new Query(buf.readLong()));

        @Override public Type<Query> type() { return TYPE; }

        public Reply answer() { return new Reply(id, PackSyncClient.cacheMissMask()); }
    }

    public record Reply(long id, long missing) implements CustomPacketPayload {
        public static final Type<Reply> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(NekoJS.MODID, "pack_cache_reply"));
        public static final StreamCodec<FriendlyByteBuf, Reply> STREAM_CODEC = StreamCodec.of(
                (buf, reply) -> buf.writeLong(reply.id()).writeLong(reply.missing()),
                buf -> new Reply(buf.readLong(), buf.readLong()));

        @Override public Type<Reply> type() { return TYPE; }
    }

    private record Pending(long id, List<SyncedPack> packs) {}

    /// Keep the task open until the matching reply arrives. Never negotiate a truncated bitmap.
    public static void begin(Connection connection, List<SyncedPack> packs, Consumer<Query> sender) {
        if (packs.size() > Long.SIZE) throw new IllegalArgumentException("[NEKO-3017] Too many packs to negotiate");
        long id = SEQUENCE.incrementAndGet();
        var pending = new Pending(id, List.copyOf(packs));
        WAITING.put(connection, pending);
        try {
            // Retain neither the payload nor the connection in the timer after a successful exchange.
            var reference = new WeakReference<>(connection);
            CompletableFuture.delayedExecutor(30, TimeUnit.SECONDS).execute(() -> timeout(reference.get(), id));
            sender.accept(new Query(id));
        } catch (RuntimeException failure) {
            WAITING.remove(connection, pending);
            throw failure;
        }
    }

    private static Pending take(Connection connection, long id) {
        Pending pending = WAITING.get(connection);
        return pending != null && pending.id() == id && WAITING.remove(connection, pending) ? pending : null;
    }

    private static void timeout(Connection connection, long id) {
        if (connection != null && take(connection, id) != null && connection.isConnected()) {
            connection.disconnect(Component.literal("[NEKO-3017] NekoJS script pack cache negotiation timed out"));
        }
    }

    /// Release the connection snapshot immediately if configuration ends without a reply.
    public static void cancel(Connection connection) {
        WAITING.remove(connection);
    }

    /// Ignore unsolicited, duplicate and stale replies. Even a complete cache hit receives an
    /// empty bundle, so the client still verifies and activates the advertised set.
    public static PackBundlePayload respond(Connection connection, Reply reply) {
        Pending pending = take(connection, reply.id());
        if (pending == null) return null;
        List<SyncedPack> changes = new ArrayList<>();
        for (int i = 0; i < pending.packs().size(); i++) {
            if ((reply.missing() & (1L << i)) != 0) changes.add(pending.packs().get(i));
        }
        return PackBundlePayload.of(changes);
    }
}
