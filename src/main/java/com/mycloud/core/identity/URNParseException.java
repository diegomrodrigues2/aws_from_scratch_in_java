package com.mycloud.core.identity;

/**
 * Thrown when a URN string cannot be parsed due to a format violation.
 * Includes the position and nature of the violation for clear diagnostics.
 */
public class URNParseException extends Exception {

    private final int position;
    private final String violation;

    public URNParseException(String message, int position, String violation) {
        super(message);
        this.position = position;
        this.violation = violation;
    }

    /** Zero-based character position in the input string where the violation was detected. */
    public int getPosition() {
        return position;
    }

    /** Human-readable description of the format violation. */
    public String getViolation() {
        return violation;
    }
}
