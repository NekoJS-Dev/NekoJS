package com.tkisor.nekojs.core.api.nbt;

import com.tkisor.nekojs.api.data.NbtValue;
import com.tkisor.nekojs.api.nbt.NbtBinaryCodec;
import com.tkisor.nekojs.api.nbt.NbtBinaryException;
import com.tkisor.nekojs.api.nbt.NbtBinaryLimits;

/// Round-trip encoded values through the actual reader. Native allocation costs differ by
/// loader, version and even the kind of pass the reader performs over the same bytes.
public abstract class VerifiedNbtBinaryCodec implements NbtBinaryCodec {
    protected abstract byte[] encodePayload(NbtValue.CompoundValue value, NbtBinaryLimits limits)
            throws NbtBinaryException;

    @Override
    public final byte[] encodeCompressed(NbtValue.CompoundValue value, NbtBinaryLimits limits)
            throws NbtBinaryException {
        return encodeVerified(this, value, limits);
    }

    /// The file store also verifies third-party codecs. Use only one readback for native codecs.
    static byte[] encodeVerified(NbtBinaryCodec codec, NbtValue.CompoundValue value, NbtBinaryLimits limits)
            throws NbtBinaryException {
        byte[] content = codec instanceof VerifiedNbtBinaryCodec verified
                ? verified.encodePayload(value, limits)
                : codec.encodeCompressed(value, limits);
        if (content == null) {
            throw new NbtBinaryException(NbtBinaryException.Reason.INVALID, "NBT codec returned no data");
        }
        if (content.length > limits.maxCompressedBytes()) {
            throw new NbtBinaryException(NbtBinaryException.Reason.FILE_SIZE, "Compressed NBT exceeds the size limit");
        }
        if (!value.equals(codec.decodeCompressed(content, limits))) {
            throw new NbtBinaryException(NbtBinaryException.Reason.INVALID, "Encoded NBT did not preserve the value");
        }
        return content;
    }
}
