package com.mycloud.security.auth;

import java.util.Collections;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable JWT payload containing identity claims.
 */
public final class JWTPayload {

    private final String sub;
    private final String iss;
    private final String orgId;
    private final String accountId;
    private final Set<String> roles;
    private final long iat;
    private final long exp;
    private final String jti;

    public JWTPayload(String sub, String iss, String orgId, String accountId,
                      Set<String> roles, long iat, long exp, String jti) {
        this.sub = Objects.requireNonNull(sub, "sub must not be null");
        this.iss = Objects.requireNonNull(iss, "iss must not be null");
        this.orgId = Objects.requireNonNull(orgId, "orgId must not be null");
        this.accountId = Objects.requireNonNull(accountId, "accountId must not be null");
        this.roles = Collections.unmodifiableSet(
                Objects.requireNonNull(roles, "roles must not be null"));
        this.iat = iat;
        this.exp = exp;
        this.jti = Objects.requireNonNull(jti, "jti must not be null");
    }

    public String getSub() { return sub; }
    public String getIss() { return iss; }
    public String getOrgId() { return orgId; }
    public String getAccountId() { return accountId; }
    public Set<String> getRoles() { return roles; }
    public long getIat() { return iat; }
    public long getExp() { return exp; }
    public String getJti() { return jti; }

    public boolean isExpired() {
        return System.currentTimeMillis() / 1000L > exp;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof JWTPayload)) return false;
        JWTPayload other = (JWTPayload) o;
        return iat == other.iat
                && exp == other.exp
                && sub.equals(other.sub)
                && iss.equals(other.iss)
                && orgId.equals(other.orgId)
                && accountId.equals(other.accountId)
                && roles.equals(other.roles)
                && jti.equals(other.jti);
    }

    @Override
    public int hashCode() {
        return Objects.hash(sub, iss, orgId, accountId, roles, iat, exp, jti);
    }

    @Override
    public String toString() {
        return "JWTPayload{sub='" + sub + "', iss='" + iss + "', jti='" + jti + "'}";
    }
}
