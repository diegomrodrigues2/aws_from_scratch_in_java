package com.mycloud.security.auth;

import java.util.Objects;

/**
 * Validates JWT access tokens.
 *
 * <p>Checks performed in order:
 * <ol>
 *   <li>Structural integrity (parseable Base64URL JWT)</li>
 *   <li>HMAC-SHA256 signature (REQ 3.6)</li>
 *   <li>Expiration — {@code exp} claim (REQ 3.5)</li>
 *   <li>Issuer — {@code iss} must equal {@value #EXPECTED_ISSUER} (REQ 3.4)</li>
 *   <li>Blacklist — jti must not be revoked (REQ 3.10)</li>
 * </ol>
 */
public final class TokenValidator {

    static final String EXPECTED_ISSUER = "mycloud";

    private final byte[] verificationKey;
    private final TokenBlacklist blacklist;

    public TokenValidator(byte[] verificationKey, TokenBlacklist blacklist) {
        this.verificationKey = Objects.requireNonNull(verificationKey, "verificationKey must not be null");
        this.blacklist = Objects.requireNonNull(blacklist, "blacklist must not be null");
    }

    /**
     * Validates the token and returns its payload on success.
     *
     * @param token compact JWT string
     * @return the validated {@link JWTPayload}
     * @throws TokenValidationException if any check fails
     */
    public JWTPayload validate(String token) throws TokenValidationException {
        // 1. Parse structure
        JWT jwt;
        try {
            jwt = JWTCodec.decode(token);
        } catch (JWTParseException e) {
            throw new TokenValidationException(
                    "Malformed token: " + e.getMessage(),
                    TokenValidationException.Reason.MALFORMED, e);
        }

        // 2. Verify signature
        if (!JWTCodec.verify(token, verificationKey)) {
            throw new TokenValidationException(
                    "Invalid token signature",
                    TokenValidationException.Reason.INVALID_SIGNATURE);
        }

        JWTPayload payload = jwt.getPayload();

        // 3. Check expiration
        if (payload.isExpired()) {
            throw new TokenValidationException(
                    "Token has expired (exp=" + payload.getExp() + ")",
                    TokenValidationException.Reason.EXPIRED);
        }

        // 4. Check issuer
        if (!EXPECTED_ISSUER.equals(payload.getIss())) {
            throw new TokenValidationException(
                    "Invalid issuer: expected '" + EXPECTED_ISSUER + "' but got '" + payload.getIss() + "'",
                    TokenValidationException.Reason.INVALID_ISSUER);
        }

        // 5. Check blacklist
        if (blacklist.isRevoked(payload.getJti())) {
            throw new TokenValidationException(
                    "Token has been revoked (jti=" + payload.getJti() + ")",
                    TokenValidationException.Reason.REVOKED);
        }

        return payload;
    }
}
