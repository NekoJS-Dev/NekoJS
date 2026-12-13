package com.tkisor.nekojs.api.surface;

import java.util.Map;
import java.util.Objects;

/// Reports an API resolution failure with an error code and immutable details.
public class ApiResolutionException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    private final String code;
    // These details are for in-process diagnostics.
    @SuppressWarnings("serial")
    private final Map<String, String> details;

    /** @param code error code, must not be {@code null} */
    public ApiResolutionException(String code, String message) {
        this(code, message, Map.of());
    }

    /**
     * @param code    error code, must not be {@code null}
     * @param message description
     * @param details detail map, must not be {@code null} (copied into an immutable map)
     */
    public ApiResolutionException(String code, String message, Map<String, String> details) {
        super(message);
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(details, "details");
        this.code = code;
        this.details = Map.copyOf(details);
    }

    /** Returns the error code. */
    public String code() {
        return code;
    }

    /** Returns the details (an immutable map). */
    public Map<String, String> details() {
        return details;
    }
}
