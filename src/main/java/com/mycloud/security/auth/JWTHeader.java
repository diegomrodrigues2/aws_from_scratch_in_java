package com.mycloud.security.auth;

import java.util.Objects;

/**
 * Immutable JWT header containing algorithm and token type.
 */
public final class JWTHeader {

    private final String alg;
    private final String typ;

    public JWTHeader(String alg, String typ) {
        this.alg = Objects.requireNonNull(alg, "alg must not be null");
        this.typ = Objects.requireNonNull(typ, "typ must not be null");
    }

    /** Creates a standard HS256 JWT header. */
    public static JWTHeader hs256() {
        return new JWTHeader("HS256", "JWT");
    }

    public String getAlg() {
        return alg;
    }

    public String getTyp() {
        return typ;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof JWTHeader)) return false;
        JWTHeader other = (JWTHeader) o;
        return alg.equals(other.alg) && typ.equals(other.typ);
    }

    @Override
    public int hashCode() {
        return Objects.hash(alg, typ);
    }

    @Override
    public String toString() {
        return "JWTHeader{alg='" + alg + "', typ='" + typ + "'}";
    }
}
