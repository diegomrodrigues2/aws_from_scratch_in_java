package com.mycloud.web;

/**
 * Base exception for HTTP 404 Not Found errors.
 */
public class NotFoundException extends WebException {

    public NotFoundException(String code, String message) {
        super(code, message, 404);
    }
}
