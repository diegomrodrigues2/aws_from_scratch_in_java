package com.mycloud.security.auth;

import com.mycloud.core.identity.ServicePrincipal;
import com.mycloud.core.identity.User;
import com.mycloud.core.repository.ServicePrincipalRepository;
import com.mycloud.core.repository.UserRepository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Handles authentication for Users and ServicePrincipals, issuing signed JWTs.
 *
 * <p>Responsibilities:
 * <ul>
 *   <li>REQ 3.1 — authenticate User with userId/password → access + refresh tokens</li>
 *   <li>REQ 3.2 — authenticate ServicePrincipal via Client Credentials → access token</li>
 *   <li>REQ 3.7 — refresh access token using a valid refresh token</li>
 *   <li>REQ 3.8 — reject expired or revoked refresh tokens</li>
 *   <li>REQ 3.9/3.10 — maintain O(1) token blacklist; revoke tokens</li>
 *   <li>REQ 3.14 — publish JWKS endpoint metadata</li>
 * </ul>
 *
 * <p>Password hashing uses SHA-256 via {@link MessageDigest}.
 * Token signing uses HMAC-SHA256 via {@link JWTCodec}.
 */
public final class AuthenticationService {

    /** Default access token TTL: 15 minutes in seconds. */
    public static final long DEFAULT_ACCESS_TOKEN_TTL = 15 * 60L;

    /** Default refresh token TTL: 24 hours in seconds. */
    public static final long DEFAULT_REFRESH_TOKEN_TTL = 24 * 60 * 60L;

    private static final String ISSUER = "mycloud";
    private static final String REFRESH_TOKEN_ROLE = "refresh";

    private final byte[] signingKey;
    private final TokenBlacklist blacklist;
    private final long accessTokenTTL;
    private final long refreshTokenTTL;
    private final UserRepository userRepository;
    private final ServicePrincipalRepository servicePrincipalRepository;

    // -------------------------------------------------------------------------
    // Constructors
    // -------------------------------------------------------------------------

    /**
     * Full constructor.
     *
     * @param signingKey                   HMAC-SHA256 key bytes
     * @param blacklist                    shared token blacklist
     * @param accessTokenTTL               access token lifetime in seconds
     * @param refreshTokenTTL              refresh token lifetime in seconds
     * @param userRepository               repository for user credential lookup
     * @param servicePrincipalRepository   repository for service principal lookup
     */
    public AuthenticationService(byte[] signingKey,
                                  TokenBlacklist blacklist,
                                  long accessTokenTTL,
                                  long refreshTokenTTL,
                                  UserRepository userRepository,
                                  ServicePrincipalRepository servicePrincipalRepository) {
        this.signingKey = Objects.requireNonNull(signingKey, "signingKey must not be null");
        this.blacklist = Objects.requireNonNull(blacklist, "blacklist must not be null");
        this.accessTokenTTL = accessTokenTTL;
        this.refreshTokenTTL = refreshTokenTTL;
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.servicePrincipalRepository = Objects.requireNonNull(servicePrincipalRepository, "servicePrincipalRepository must not be null");
    }

    /**
     * Convenience constructor using default TTLs.
     * Repositories must be provided; use empty in-memory implementations for testing.
     */
    public AuthenticationService(byte[] signingKey,
                                  TokenBlacklist blacklist,
                                  UserRepository userRepository,
                                  ServicePrincipalRepository servicePrincipalRepository) {
        this(signingKey, blacklist,
                DEFAULT_ACCESS_TOKEN_TTL, DEFAULT_REFRESH_TOKEN_TTL,
                userRepository, servicePrincipalRepository);
    }

    // -------------------------------------------------------------------------
    // Authentication
    // -------------------------------------------------------------------------

    /**
     * Authenticates a User with userId and plaintext password.
     *
     * @param userId   the user's identifier
     * @param password the plaintext password
     * @return {@link AuthResult} containing access and refresh tokens
     * @throws AuthenticationException if credentials are invalid
     */
    public AuthResult authenticateUser(String userId, String password)
            throws AuthenticationException {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AuthenticationException("Unknown user: " + userId));

        String expectedHash = userRepository.findPasswordHash(userId)
                .orElseThrow(() -> new AuthenticationException("Invalid credentials for user: " + userId));

        if (!expectedHash.equals(hashPassword(password))) {
            throw new AuthenticationException("Invalid credentials for user: " + userId);
        }

        String accessToken = issueAccessToken(
                user.getId(), user.getOrgId(), user.getAccountId(), user.getRoles());
        String refreshToken = issueRefreshToken(
                user.getId(), user.getOrgId(), user.getAccountId(), user.getRoles());

        return new AuthResult(accessToken, refreshToken, accessTokenTTL);
    }

    /**
     * Authenticates a ServicePrincipal via Client Credentials flow.
     *
     * @param clientId     the service principal's client ID
     * @param clientSecret the plaintext client secret
     * @return {@link AuthResult} containing access and refresh tokens
     * @throws AuthenticationException if credentials are invalid
     */
    public AuthResult authenticateServicePrincipal(String clientId, String clientSecret)
            throws AuthenticationException {
        ServicePrincipal sp = servicePrincipalRepository.findByClientId(clientId)
                .orElseThrow(() -> new AuthenticationException("Unknown client: " + clientId));

        if (!sp.getClientSecretHash().equals(hashPassword(clientSecret))) {
            throw new AuthenticationException("Invalid credentials for client: " + clientId);
        }

        String accessToken = issueAccessToken(
                sp.getId(), sp.getOrgId(), sp.getAccountId(), sp.getRoles());
        String refreshToken = issueRefreshToken(
                sp.getId(), sp.getOrgId(), sp.getAccountId(), sp.getRoles());

        return new AuthResult(accessToken, refreshToken, accessTokenTTL);
    }

    // -------------------------------------------------------------------------
    // Refresh & Revocation
    // -------------------------------------------------------------------------

    /**
     * Issues a new access token from a valid refresh token.
     *
     * @param refreshToken the compact refresh JWT string
     * @return new {@link AuthResult} with a fresh access token
     * @throws AuthenticationException if the refresh token is expired, revoked, or invalid
     */
    public AuthResult refreshToken(String refreshToken) throws AuthenticationException {
        JWTPayload payload = validateRefreshToken(refreshToken);

        Set<String> roles = payload.getRoles();
        String newAccessToken = issueAccessToken(
                payload.getSub(), payload.getOrgId(), payload.getAccountId(), roles);
        String newRefreshToken = issueRefreshToken(
                payload.getSub(), payload.getOrgId(), payload.getAccountId(), roles);

        return new AuthResult(newAccessToken, newRefreshToken, accessTokenTTL);
    }

    /**
     * Revokes a token by adding its jti to the blacklist.
     *
     * @param jti the JWT ID to revoke
     */
    public void revokeToken(String jti) {
        long expiry = (System.currentTimeMillis() / 1000L) + refreshTokenTTL;
        blacklist.revoke(jti, expiry);
    }

    // -------------------------------------------------------------------------
    // JWKS
    // -------------------------------------------------------------------------

    /**
     * Returns JWKS metadata for the signing key.
     *
     * <p>Since HMAC-SHA256 is a symmetric algorithm, the "public" key cannot be
     * shared externally. This endpoint exposes key metadata (kid, alg, kty) so
     * that internal validators can identify which key to use.
     *
     * <p>REQ 3.14 — publish verification key metadata via JWKS endpoint.
     *
     * @return a map representing the JWKS document
     */
    public Map<String, Object> getJWKS() {
        Map<String, Object> key = new LinkedHashMap<>();
        key.put("kty", "oct");
        key.put("alg", "HS256");
        key.put("use", "sig");
        key.put("kid", "mycloud-signing-key-1");

        Map<String, Object> jwks = new LinkedHashMap<>();
        jwks.put("keys", Collections.singletonList(key));
        return Collections.unmodifiableMap(jwks);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private String issueAccessToken(String sub, String orgId, String accountId,
                                     Set<String> roles) {
        long now = System.currentTimeMillis() / 1000L;
        JWTPayload payload = new JWTPayload(
                sub, ISSUER, orgId, accountId, roles,
                now, now + accessTokenTTL, UUID.randomUUID().toString());
        JWT jwt = new JWT(JWTHeader.hs256(), payload, new byte[0]);
        return JWTCodec.encode(jwt, signingKey);
    }

    private String issueRefreshToken(String sub, String orgId, String accountId,
                                      Set<String> roles) {
        long now = System.currentTimeMillis() / 1000L;
        Set<String> refreshRoles = new java.util.HashSet<>(roles);
        refreshRoles.add(REFRESH_TOKEN_ROLE);
        JWTPayload payload = new JWTPayload(
                sub, ISSUER, orgId, accountId, refreshRoles,
                now, now + refreshTokenTTL, UUID.randomUUID().toString());
        JWT jwt = new JWT(JWTHeader.hs256(), payload, new byte[0]);
        return JWTCodec.encode(jwt, signingKey);
    }

    private JWTPayload validateRefreshToken(String token) throws AuthenticationException {
        JWT jwt;
        try {
            jwt = JWTCodec.decode(token);
        } catch (JWTParseException e) {
            throw new AuthenticationException("Malformed refresh token: " + e.getMessage(), e);
        }

        if (!JWTCodec.verify(token, signingKey)) {
            throw new AuthenticationException("Invalid refresh token signature");
        }

        JWTPayload payload = jwt.getPayload();

        if (payload.isExpired()) {
            throw new AuthenticationException(
                    "Refresh token has expired — full re-authentication required");
        }

        if (blacklist.isRevoked(payload.getJti())) {
            throw new AuthenticationException(
                    "Refresh token has been revoked — full re-authentication required");
        }

        return payload;
    }

    /**
     * Hashes a plaintext password using SHA-256, returning a lowercase hex string.
     */
    public static String hashPassword(String password) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(
                    Objects.requireNonNull(password).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
