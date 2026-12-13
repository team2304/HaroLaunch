package com.harolaunch.common.api;

/** A requested resource does not exist or is not owned by the caller. Mapped to HTTP 404. */
public class NotFoundException extends RuntimeException {
    public NotFoundException(String message) { super(message); }
}
