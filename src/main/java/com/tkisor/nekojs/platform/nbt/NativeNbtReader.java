package com.tkisor.nekojs.platform.nbt;

import com.tkisor.nekojs.api.data.NbtValue;
import com.tkisor.nekojs.api.nbt.NbtBinaryException;
import com.tkisor.nekojs.api.nbt.NbtBinaryLimits;
import net.minecraft.nbt.NbtAccounterException;

final class NativeNbtReader {
    private NativeNbtReader() {}

    static void checkBudgetFailure(Throwable failure, NbtBinaryLimits limits) throws NbtBinaryException {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof NbtAccounterException) {
                throw new NbtBinaryException(NbtBinaryException.Reason.LIMIT,
                        "Native NBT read budget exceeded (allocation limit " + limits.maxDecodedBytes()
                                + " bytes, depth limit " + NbtValue.MAX_DEPTH + "): " + current.getMessage(), failure);
            }
        }
    }
}
