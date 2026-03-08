package com.mycloud.security.auth;

/**
 * Thrown when a JWT token fails validation.
 *
 * <p>Carries a {@link Reason} enum so callers can distinguish between
 * expired tokens, invalid signatures, revoked tokens, etc.
 */
public class TokenValidationException extends Exception {

    /** Categorises the cause of the validation failure. */
    public enum Reason {
        /** The token's {@code exp} claim is in the past. */
        EXPIRED,
        /** The HMAC-SHA256 signature does not match. */
        INVALID_SIGNATURE,
        /** The {@code iss} claim does not equal the expected issuer. */
        INVALID_ISSUER,
        /** The token's jti is present in the revocation blacklist. */
        REVOKED,
        /** The token string is structurally malformed. */
        MALFORMED
    }

    private final Reason reason;

    public TokenValidationException(String message, Reason reason) {
        super(message);
        this.reason = reason;
    }

    public TokenValidationException(String message, Reason reason, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
