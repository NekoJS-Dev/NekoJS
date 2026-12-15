package com.tkisor.nekojs.core.api.nbt;

import com.tkisor.nekojs.api.data.NbtValue;
import com.tkisor.nekojs.api.error.ApiErrorCodes;
import com.tkisor.nekojs.api.error.ApiInvocationException;
import com.tkisor.nekojs.api.nbt.NbtBinaryCodec;
import com.tkisor.nekojs.api.nbt.NbtBinaryException;
import com.tkisor.nekojs.api.nbt.NbtBinaryLimits;
import com.tkisor.nekojs.core.api.storage.ManagedFileStore;
import com.tkisor.nekojs.core.api.storage.ManagedFileStore.ResolvedPath;

import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;

public final class NbtFileStore {
    private static final ManagedFileStore.Format FORMAT = new ManagedFileStore.Format(
            "NBT", ApiErrorCodes.NBT_PATH_FORBIDDEN, ApiErrorCodes.NBT_IO_ERROR,
            ApiErrorCodes.NBT_ATOMIC_WRITE_FAILED, ApiErrorCodes.NBT_FILE_TOO_LARGE,
            "NBT file exceeds the supported compressed size");

    private final ManagedFileStore files;
    private final NbtBinaryCodec codec;
    private final NbtBinaryLimits limits;

    public NbtFileStore(Path dataRoot, NbtBinaryCodec codec) {
        this(dataRoot, codec, NbtBinaryLimits.DEFAULT, ManagedFileStore::atomicReplace);
    }

    NbtFileStore(Path dataRoot, NbtBinaryCodec codec, NbtBinaryLimits limits, AtomicMover atomicMover) {
        this.codec = Objects.requireNonNull(codec, "codec");
        this.limits = Objects.requireNonNull(limits, "limits");
        this.files = new ManagedFileStore(dataRoot, FORMAT, limits.maxCompressedBytes(), atomicMover);
    }

    public NbtValue.CompoundValue read(String rawPath) {
        return files.read(rawPath, (path, content) -> {
            try {
                NbtValue.CompoundValue value = codec.decodeCompressed(content, limits);
                if (value == null) {
                    throw path.error(ApiErrorCodes.INVALID_NBT, "NBT codec returned no value", null);
                }
                return value;
            } catch (NbtBinaryException error) {
                throw codecError(path, error);
            }
        });
    }

    public void write(String rawPath, NbtValue.CompoundValue value) {
        files.write(rawPath, path -> {
            try {
                byte[] content = codec.encodeCompressed(Objects.requireNonNull(value, "value"), limits);
                if (content == null) {
                    throw path.error(ApiErrorCodes.INVALID_NBT, "NBT codec returned no data", null);
                }
                if (content.length > limits.maxCompressedBytes()) throw files.fileTooLarge(path, null);
                if (!value.equals(codec.decodeCompressed(content, limits))) {
                    throw path.error(ApiErrorCodes.INVALID_NBT, "Encoded NBT did not preserve the value", null);
                }
                return content;
            } catch (NbtBinaryException error) {
                throw codecError(path, error);
            }
        });
    }

    private ApiInvocationException codecError(ResolvedPath path, NbtBinaryException error) {
        return switch (error.reason()) {
            case INVALID -> path.error(ApiErrorCodes.INVALID_NBT, "NBT file is not valid", error);
            case LIMIT -> path.error(ApiErrorCodes.NBT_LIMIT_EXCEEDED, "NBT file exceeds portable limits", error);
            case FILE_SIZE -> files.fileTooLarge(path, error);
            case UNSUPPORTED -> new ApiInvocationException(ApiErrorCodes.UNSUPPORTED_CAPABILITY,
                    "NBT binary I/O is unavailable on this platform",
                    Map.of("path", path.value(), "operation", path.operation(), "requiredCapability", "nbt-binary-io"), error);
        };
    }

    @FunctionalInterface
    interface AtomicMover extends ManagedFileStore.AtomicMover {}
}
