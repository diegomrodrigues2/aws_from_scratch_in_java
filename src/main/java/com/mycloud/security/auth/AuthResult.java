package com.mycloud.security.auth;

import java.util.Objects;

/**
 * Result of a successful authentication operation.
 *
 * @param accessToken  signed JWT access token
 * @param refreshToken signed JWT refresh token
 * @param expiresIn    access token lifetime in seconds
 */
public final class AuthResult {

    private final String accessToken;
    private final String refreshToken;
    private final long expiresIn;

    public AuthResult(String accessToken, String refreshToken, long expiresIn) {
        this.accessToken = Objects.requireNonNull(accessToken, "accessToken must not be null");
        this.refreshToken = Objects.requireNonNull(refreshToken, "refreshToken must not be null");
        this.expiresIn = expiresIn;
    }

    public String getAccessToken() { return accessToken; }
    public String getRefreshToken() { return refreshToken; }
    public long getExpiresIn() { return expiresIn; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AuthResult)) return false;
        AuthResult other = (AuthResult) o;
        return expiresIn == other.expiresIn
                && accessToken.equals(other.accessToken)
                && refreshToken.equals(other.refreshToken);
    }

    @Override
    public int hashCode() {
        return Objects.hash(accessToken, refreshToken, expiresIn);
    }

    @Override
    public String toString() {
        return "AuthResult{expiresIn=" + expiresIn + "}";
    }
}
