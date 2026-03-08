package com.mycloud.web;

/**
 * Base exception for all web layer errors.
 * Carries an error code used in ApiError responses.
 */
public class WebException extends RuntimeException {

    private final String code;
    private final int statusCode;

    public WebException(String code, String message) {
        this(code, message, 400);
    }

    public WebException(String code, String message, int statusCode) {
        super(message);
        this.code = code;
        this.statusCode = statusCode;
    }

    public String getCode() {
        return code;
    }

    public int getStatusCode() {
        return statusCode;
    }
}
