package com.mycloud.web;

/**
 * Exception for HTTP 405 Method Not Allowed.
 */
public class MethodNotAllowedException extends WebException {

    public MethodNotAllowedException(String method) {
        super("MethodNotAllowedException", "Method '" + method + "' not allowed", 405);
    }
}
