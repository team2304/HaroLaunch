package com.harolaunch.common.api;

/** An external service (GitHub) rejected or failed a request. Mapped to HTTP 502. */
public class UpstreamException extends RuntimeException {
    private final int status;

    public UpstreamException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() { return status; }
}
