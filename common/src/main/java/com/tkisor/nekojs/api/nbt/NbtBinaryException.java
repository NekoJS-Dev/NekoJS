package com.tkisor.nekojs.api.nbt;

/// A checked NBT encoding or decoding failure classified by [Reason].
public final class NbtBinaryException extends Exception {
    private static final long serialVersionUID = 1L;

    public enum Reason { INVALID, LIMIT, FILE_SIZE, UNSUPPORTED }

    private final Reason reason;

    /// @param reason failure category
    /// @param message diagnostic detail
    /// @param cause underlying exception, or `null`
    public NbtBinaryException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    /// @param reason failure category
    /// @param message diagnostic detail
    public NbtBinaryException(Reason reason, String message) {
        this(reason, message, null);
    }

    public Reason reason() {
        return reason;
    }
}
