package com.mycloud.web;

/**
 * Exception for HTTP 400 Bad Request — invalid input or failed validation.
 */
public class ValidationException extends WebException {

    public ValidationException(String message) {
        super("ValidationException", message, 400);
    }
}
