package com.tkisor.nekojs.core.state;

/// Reports a failed candidate write set or joint state plan.
/// [#domain()] identifies the failure in the reload report.
public class GlobalStateException extends RuntimeException {

    private final String domain;

    public GlobalStateException(String domain, String message) {
        super(message);
        this.domain = domain;
    }

    public GlobalStateException(String domain, String message, Throwable cause) {
        super(message, cause);
        this.domain = domain;
    }

    public String domain() {
        return domain;
    }
}
