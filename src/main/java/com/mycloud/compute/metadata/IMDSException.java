package com.mycloud.compute.metadata;

/**
 * Exception thrown by IMDSHandler for protocol-level errors.
 * The httpStatus mirrors the HTTP status code that would be returned
 * by a real IMDS endpoint (401 Unauthorized, 404 Not Found).
 */
public class IMDSException extends RuntimeException {

    private final int httpStatus;

    public IMDSException(int httpStatus, String message) {
        super(message);
        this.httpStatus = httpStatus;
    }

    public int getHttpStatus() {
        return httpStatus;
    }
}
