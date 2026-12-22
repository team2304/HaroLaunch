package com.harolaunch.common.api;

/** The request clashes with the current state, such as an email address that is already taken. Mapped to HTTP 409. */
public class ConflictException extends RuntimeException {
    public ConflictException(String message) { super(message); }
}
