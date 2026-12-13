package com.tkisor.nekojs.api.error;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/// API failure with a stable error code and read-only diagnostics.
/// Scripts can compare `err.code` with the values in [ApiErrorCodes].
public class ApiInvocationException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final String code;
    @SuppressWarnings("serial")
    private final Map<String, String> details;

    /// @param code non-blank error code
    /// @param message non-null description
    public ApiInvocationException(String code, String message) {
        this(code, message, Map.of(), null);
    }

    /// @param code non-blank error code
    /// @param message non-null description
    /// @param details non-null map with non-blank keys and non-null values
    public ApiInvocationException(String code, String message, Map<String, String> details) {
        this(code, message, details, null);
    }

    /// @param code non-blank error code
    /// @param message non-null description
    /// @param details non-null map with non-blank keys and non-null values
    /// @param cause underlying failure, or `null`
    public ApiInvocationException(
            String code,
            String message,
            Map<String, String> details,
            Throwable cause) {
        super(Objects.requireNonNull(message, "message"), cause);
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("code must not be blank");
        }
        this.code = code;
        this.details = immutableDetails(details);
    }

    /// The stable code identifying this failure.
    public String code() {
        return code;
    }

    /// The read-only diagnostic details.
    public Map<String, String> details() {
        return details;
    }

    private static Map<String, String> immutableDetails(Map<String, String> details) {
        Objects.requireNonNull(details, "details");
        Map<String, String> copy = new LinkedHashMap<>();
        details.forEach((key, value) -> {
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("detail key must not be blank");
            }
            copy.put(key, Objects.requireNonNull(value, "detail value for " + key));
        });
        return Map.copyOf(copy);
    }
}
