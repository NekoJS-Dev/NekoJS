package com.tkisor.nekojs.platform.nbt;

import com.tkisor.nekojs.api.data.NbtValue;
import com.tkisor.nekojs.api.error.ApiErrorCodes;
import com.tkisor.nekojs.api.error.ApiInvocationException;
import com.tkisor.nekojs.api.nbt.NbtBinaryException;
import com.tkisor.nekojs.api.nbt.NbtBinaryLimits;
import com.tkisor.nekojs.core.api.facade.DefaultNbtFacade;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("nbt-smoke")
class MinecraftNbtBinaryCodecTest {
    private static final String STANDARD_FIXTURE =
            "H4sIAAAAAAAEAONiYOBgYMlLzE0FkqnZ+cwMrMn5pXklDAwMTAwAOXKi+x0AAAA=";
    private final MinecraftNbtBinaryCodec codec = MinecraftNbtBinaryCodec.INSTANCE;

    @Test
    void persistsThroughProductionFacadeAndNormalizesFilesystemErrors(@TempDir Path tempDir) throws Exception {
        Path dataRoot = tempDir.resolve("game").resolve("nekojs").resolve("data");
        NbtValue.CompoundValue expected = portableRoot();
        DefaultNbtFacade writer = new DefaultNbtFacade(dataRoot, codec);

        assertNull(writer.read("smoke/missing.nbt"));
        writer.write("smoke/player.nbt", expected);
        Path file = dataRoot.resolve("smoke/player.nbt");
        assertTrue(Files.isRegularFile(file));

        DefaultNbtFacade afterRestart = new DefaultNbtFacade(dataRoot, codec);
        assertEquals(expected, afterRestart.read("smoke/player.nbt"));
        assertCode(ApiErrorCodes.NBT_PATH_FORBIDDEN, () -> afterRestart.read("../escape.nbt"));
        assertCode(ApiErrorCodes.TYPE_MISMATCH,
                () -> afterRestart.write("smoke/not-compound.nbt", NbtValue.intValue(1)));

        Files.write(file, new byte[] {1, 2, 3, 4});
        assertCode(ApiErrorCodes.INVALID_NBT, () -> afterRestart.read("smoke/player.nbt"));
    }

    @Test
    void roundTripsEveryPortableTagKind() throws Exception {
        NbtValue.CompoundValue expected = portableRoot();

        byte[] compressed = codec.encodeCompressed(expected, NbtBinaryLimits.DEFAULT);

        assertEquals(expected, codec.decodeCompressed(compressed, NbtBinaryLimits.DEFAULT));
    }

    @Test
    void readsPlatformIndependentStandardBinaryFixture() throws Exception {
        NbtValue.CompoundValue expected = NbtValue.compound(Map.of(
                "name", NbtValue.string("neko"),
                "count", NbtValue.intValue(2)));

        assertEquals(expected, codec.decodeCompressed(
                Base64.getDecoder().decode(STANDARD_FIXTURE), NbtBinaryLimits.DEFAULT));
    }

    @Test
    void rejectsCompressedInputAboveTheConfiguredLimit() {
        NbtBinaryException error = assertThrows(NbtBinaryException.class,
                () -> codec.decodeCompressed(new byte[5], new NbtBinaryLimits(4, 1024)));

        assertEquals(NbtBinaryException.Reason.FILE_SIZE, error.reason());
    }

    @Test
    void distinguishesNativeIoFailuresFromPortableValidationErrors() {
        NbtBinaryException read = assertThrows(NbtBinaryException.class,
                () -> codec.decodeCompressed(new byte[] {1, 2}, NbtBinaryLimits.DEFAULT));
        assertEquals(NbtBinaryException.Reason.INVALID, read.reason());
        assertInstanceOf(IOException.class, read.getCause());

        NbtBinaryException write = assertThrows(NbtBinaryException.class,
                () -> codec.encodeCompressed(portableRoot(), new NbtBinaryLimits(1, 8192)));
        assertEquals(NbtBinaryException.Reason.FILE_SIZE, write.reason());
        assertInstanceOf(IOException.class, write.getCause());

        NbtBinaryException invalid = assertThrows(NbtBinaryException.class,
                () -> codec.encodeCompressed(null, NbtBinaryLimits.DEFAULT));
        assertEquals(NbtBinaryException.Reason.INVALID, invalid.reason());
        assertNull(invalid.getCause());
    }

    @Test
    void rejectsValuesOutsideBinaryStringAndPortableArrayLimits() {
        assertLimit(NbtValue.compound(Map.of("string", NbtValue.string("a".repeat(65_536)))));
        assertLimit(NbtValue.compound(Map.of("array", NbtValue.byteArray(new byte[10_001]))));
    }

    @Test
    void appliesPortableDepthFromRootDepthZero() throws Exception {
        NbtValue.CompoundValue maximum = nestedRoot(64);
        assertEquals(maximum, codec.decodeCompressed(
                codec.encodeCompressed(maximum, NbtBinaryLimits.DEFAULT), NbtBinaryLimits.DEFAULT));
        assertLimit(nestedRoot(65));
    }

    @Test
    void encodeChecksNativeAllocationsBeforeReturningOrReplacingAFile(@TempDir Path dataRoot) throws Exception {
        var rows = new LinkedHashMap<String, NbtValue>();
        var value = NbtValue.string("x".repeat(1_580));
        for (int i = 0; i < 1_600; i++) rows.put("row" + i, value);
        var small = NbtValue.compound(rows);
        var compressed = codec.encodeCompressed(small, NbtBinaryLimits.DEFAULT);
        assertEquals(small, codec.decodeCompressed(compressed, NbtBinaryLimits.DEFAULT));

        for (int i = 1_600; i < 5_000; i++) rows.put("row" + i, value);
        var reported = NbtValue.compound(rows);
        var relaxed = new NbtBinaryLimits(NbtBinaryLimits.DEFAULT.maxCompressedBytes(), 32L * 1_048_576);
        byte[] original = codec.encodeCompressed(reported, relaxed);
        // Each native read pass can charge strings differently. Follow the actual reader.
        boolean readable;
        try {
            assertEquals(reported, codec.decodeCompressed(original, NbtBinaryLimits.DEFAULT));
            readable = true;
        } catch (NbtBinaryException rejected) {
            assertEquals(NbtBinaryException.Reason.LIMIT, rejected.reason());
            readable = false;
        }
        if (readable) {
            assertEquals(reported, codec.decodeCompressed(
                    codec.encodeCompressed(reported, NbtBinaryLimits.DEFAULT), NbtBinaryLimits.DEFAULT));
        } else {
            var rejected = assertThrows(NbtBinaryException.class,
                    () -> codec.encodeCompressed(reported, NbtBinaryLimits.DEFAULT));
            assertEquals(NbtBinaryException.Reason.LIMIT, rejected.reason());
            assertTrue(rejected.getMessage().contains("allocation limit 8388608"));
        }

        // This is still under 8 MiB on disk before compression, but exceeds both allocation budgets.
        for (int i = 5_000; i < 5_200; i++) rows.put("row" + i, value);
        var large = NbtValue.compound(rows);
        var failure = assertThrows(NbtBinaryException.class, () -> codec.encodeCompressed(large, NbtBinaryLimits.DEFAULT));
        assertEquals(NbtBinaryException.Reason.LIMIT, failure.reason());
        assertTrue(failure.getMessage().contains("allocation limit 8388608"));
        byte[] encoded = codec.encodeCompressed(large, relaxed);
        var readFailure = assertThrows(NbtBinaryException.class,
                () -> codec.decodeCompressed(encoded, NbtBinaryLimits.DEFAULT));
        assertEquals(failure.reason(), readFailure.reason());
        assertEquals(large, codec.decodeCompressed(encoded, relaxed));

        var facade = new DefaultNbtFacade(dataRoot, codec);
        facade.write("probe.nbt", small);
        Path file = dataRoot.resolve("probe.nbt");
        byte[] before = Files.readAllBytes(file);
        var error = assertThrows(ApiInvocationException.class, () -> facade.write("probe.nbt", large));
        assertEquals(ApiErrorCodes.NBT_LIMIT_EXCEEDED, error.code());
        assertTrue(error.getMessage().contains("Native NBT read budget"));
        assertArrayEquals(before, Files.readAllBytes(file));
        assertEquals(small, facade.read("probe.nbt"));
    }

    @Test
    void rejectsUnreadableContainerDepthBeforeReplacingThePreviousFile(@TempDir Path dataRoot) throws Exception {
        DefaultNbtFacade facade = new DefaultNbtFacade(dataRoot, codec);
        Path path = dataRoot.resolve("value.nbt");
        for (NbtValue leaf : List.of(NbtValue.compound(Map.of()), NbtValue.list(List.of()))) {
            NbtValue.CompoundValue lastReadable = nestedRoot(63, leaf);
            facade.write("value.nbt", lastReadable);
            byte[] previous = Files.readAllBytes(path);

            for (int depth : List.of(64, 65)) {
                assertCode(ApiErrorCodes.NBT_LIMIT_EXCEEDED, () -> facade.write("value.nbt", nestedRoot(depth, leaf)));
                assertArrayEquals(previous, Files.readAllBytes(path));
                assertEquals(lastReadable, new DefaultNbtFacade(dataRoot, codec).read("value.nbt"));
            }
        }
    }

    @Test
    void rejectsNonFiniteNumbersAndLongArraysFromNativeData() throws Exception {
        CompoundTag nonFinite = new CompoundTag();
        nonFinite.put("bad", DoubleTag.valueOf(Double.NaN));
        assertInvalid(nativeCompressed(nonFinite));

        CompoundTag longArray = new CompoundTag();
        longArray.put("unsupported", new LongArrayTag(new long[] {1L}));
        assertInvalid(nativeCompressed(longArray));
    }

    @Test
    void rejectsEmptyNativeListsWithNonEndElementTypes() throws Exception {
        assertInvalid(compressedRootWithEmptyTypedList());
    }

    private void assertInvalid(byte[] compressed) {
        NbtBinaryException error = assertThrows(NbtBinaryException.class,
                () -> codec.decodeCompressed(compressed, NbtBinaryLimits.DEFAULT));
        assertEquals(NbtBinaryException.Reason.INVALID, error.reason());
    }

    private void assertLimit(NbtValue.CompoundValue value) {
        NbtBinaryException error = assertThrows(NbtBinaryException.class,
                () -> codec.encodeCompressed(value, NbtBinaryLimits.DEFAULT));
        assertEquals(NbtBinaryException.Reason.LIMIT, error.reason());
    }

    private static void assertCode(String expected, ThrowingOperation operation) {
        ApiInvocationException error = assertThrows(ApiInvocationException.class, operation::run);
        assertEquals(expected, error.code());
    }

    private static byte[] nativeCompressed(CompoundTag root) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        NbtIo.writeCompressed(root, output);
        return output.toByteArray();
    }

    /**
     * Hand-builds gzip'd compressed NBT whose root compound holds a single empty
     * list with a non-END element type (TAG_Byte, count 0). The native tag APIs
     * offer no portable way to construct that shape, so the bytes are written
     * directly with JDK gzip only, which works on every platform this test
     * compiles against.
     */
    private static byte[] compressedRootWithEmptyTypedList() throws Exception {
        byte[] payload = {
                0x0A, 0x00, 0x00,                    // root TAG_Compound named ""
                0x09, 0x00, 0x03, 'b', 'a', 'd',     // entry "bad": TAG_List
                0x01,                                // element type TAG_Byte
                0x00, 0x00, 0x00, 0x00,              // count = 0
                0x00                                 // root TAG_END
        };
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
            gzip.write(payload);
        }
        return compressed.toByteArray();
    }

    private static NbtValue.CompoundValue portableRoot() {
        Map<String, NbtValue> nested = new LinkedHashMap<>();
        nested.put("byte", NbtValue.byteValue((byte) 1));
        nested.put("short", NbtValue.shortValue((short) 2));
        nested.put("int", NbtValue.intValue(3));
        nested.put("long", NbtValue.longValue(4L));
        nested.put("float", NbtValue.floatValue(5.5F));
        nested.put("double", NbtValue.doubleValue(6.5D));
        nested.put("string", NbtValue.string("neko"));
        nested.put("bytes", NbtValue.byteArray(new byte[] {1, -2}));
        nested.put("ints", NbtValue.intArray(new int[] {3, -4}));
        nested.put("list", NbtValue.list(List.of(NbtValue.intValue(7), NbtValue.intValue(8))));
        nested.put("empty", NbtValue.list(List.of()));
        nested.put("compound", NbtValue.compound(Map.of("value", NbtValue.string("nested"))));
        return NbtValue.compound(nested);
    }

    private static NbtValue.CompoundValue nestedRoot(int valueDepth) {
        return nestedRoot(valueDepth, NbtValue.intValue(1));
    }

    private static NbtValue.CompoundValue nestedRoot(int valueDepth, NbtValue value) {
        for (int depth = 0; depth < valueDepth; depth++) {
            value = NbtValue.compound(Map.of("child", value));
        }
        return (NbtValue.CompoundValue) value;
    }

    @FunctionalInterface
    private interface ThrowingOperation {
        void run() throws Exception;
    }
}
