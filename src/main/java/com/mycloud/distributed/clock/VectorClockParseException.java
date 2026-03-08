package com.mycloud.distributed.clock;

/**
 * Thrown when a JSON string cannot be parsed into a {@link VectorClock} due to a syntax error.
 * Includes the position and nature of the error for clear diagnostics.
 */
public class VectorClockParseException extends Exception {

    private final int position;
    private final String nature;

    public VectorClockParseException(String message, int position, String nature) {
        super(message);
        this.position = position;
        this.nature = nature;
    }

    /** Zero-based character position in the JSON input where the error was detected. */
    public int getPosition() {
        return position;
    }

    /** Human-readable description of the syntax error nature. */
    public String getNature() {
        return nature;
    }
}
