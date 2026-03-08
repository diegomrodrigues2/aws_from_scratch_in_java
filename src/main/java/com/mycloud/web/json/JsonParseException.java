package com.mycloud.web.json;

/**
 * Exception thrown when JSON parsing fails due to invalid syntax.
 * Includes line and column information to help locate the error.
 */
public class JsonParseException extends RuntimeException {

    public JsonParseException(String message) {
        super(message);
    }

    public JsonParseException(String message, int line, int col) {
        super(String.format("%s at line %d, column %d", message, line, col));
    }
}
