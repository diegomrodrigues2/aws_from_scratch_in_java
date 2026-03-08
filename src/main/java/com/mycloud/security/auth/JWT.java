package com.mycloud.security.auth;

import java.util.Arrays;
import java.util.Objects;

/**
 * Immutable JSON Web Token containing header, payload and signature.
 */
public final class JWT {

    private final JWTHeader header;
    private final JWTPayload payload;
    private final byte[] signature;

    public JWT(JWTHeader header, JWTPayload payload, byte[] signature) {
        this.header = Objects.requireNonNull(header, "header must not be null");
        this.payload = Objects.requireNonNull(payload, "payload must not be null");
        this.signature = Arrays.copyOf(
                Objects.requireNonNull(signature, "signature must not be null"),
                signature.length);
    }

    public JWTHeader getHeader() { return header; }
    public JWTPayload getPayload() { return payload; }

    /** Returns a defensive copy of the signature bytes. */
    public byte[] getSignature() { return Arrays.copyOf(signature, signature.length); }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof JWT)) return false;
        JWT other = (JWT) o;
        return header.equals(other.header)
                && payload.equals(other.payload)
                && Arrays.equals(signature, other.signature);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(header, payload);
        result = 31 * result + Arrays.hashCode(signature);
        return result;
    }

    @Override
    public String toString() {
        return "JWT{header=" + header + ", payload=" + payload + "}";
    }
}
