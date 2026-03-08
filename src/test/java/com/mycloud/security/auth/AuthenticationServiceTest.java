package com.mycloud.security.auth;

import com.mycloud.core.identity.ServicePrincipal;
import com.mycloud.core.identity.User;
import com.mycloud.core.repository.InMemoryServicePrincipalRepository;
import com.mycloud.core.repository.InMemoryUserRepository;
import com.mycloud.security.repository.InMemoryRevokedTokenRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link AuthenticationService} and {@link TokenValidator}.
 *
 * <p>Covers requirements: 3.1, 3.2, 3.4, 3.5, 3.6, 3.7, 3.8, 3.9, 3.10
 */
class AuthenticationServiceTest {

    private static final byte[] SIGNING_KEY = "test-signing-key-32-bytes-long!!".getBytes(StandardCharsets.UTF_8);
    private static final byte[] WRONG_KEY   = "wrong-signing-key-32-bytes-long!".getBytes(StandardCharsets.UTF_8);

    private static final String USER_ID       = "user-alice";
    private static final String USER_PASSWORD = "secret123";
    private static final String ORG_ID        = "org-1";
    private static final String ACCOUNT_ID    = "acc-1";

    private static final String CLIENT_ID     = "svc-client-id";
    private static final String CLIENT_SECRET = "client-secret-xyz";

    private TokenBlacklist blacklist;
    private AuthenticationService authService;
    private TokenValidator tokenValidator;

    @BeforeEach
    void setUp() {
        InMemoryRevokedTokenRepository revokedTokenRepository = new InMemoryRevokedTokenRepository();
        blacklist = new TokenBlacklist(revokedTokenRepository);

        InMemoryUserRepository userRepository = new InMemoryUserRepository();
        User alice = new User(USER_ID, ACCOUNT_ID, ORG_ID,
                Set.of("admin", "viewer"), Collections.emptyMap());
        userRepository.save(alice, AuthenticationService.hashPassword(USER_PASSWORD));

        InMemoryServicePrincipalRepository servicePrincipalRepository = new InMemoryServicePrincipalRepository();
        ServicePrincipal sp = new ServicePrincipal(
                "sp-1", ACCOUNT_ID, ORG_ID,
                CLIENT_ID, AuthenticationService.hashPassword(CLIENT_SECRET),
                Set.of("service-role"));
        servicePrincipalRepository.save(sp);

        authService = new AuthenticationService(
                SIGNING_KEY, blacklist, userRepository, servicePrincipalRepository);

        tokenValidator = new TokenValidator(SIGNING_KEY, blacklist);
    }

    // -------------------------------------------------------------------------
    // REQ 3.1 — User authentication with valid credentials
    // -------------------------------------------------------------------------

    @Test
    void authenticateUser_withValidCredentials_returnsAccessAndRefreshTokens()
            throws AuthenticationException {
        AuthResult result = authService.authenticateUser(USER_ID, USER_PASSWORD);

        assertNotNull(result.getAccessToken(), "access token must not be null");
        assertNotNull(result.getRefreshToken(), "refresh token must not be null");
        assertEquals(AuthenticationService.DEFAULT_ACCESS_TOKEN_TTL, result.getExpiresIn());
    }

    @Test
    void authenticateUser_withValidCredentials_accessTokenContainsIdentityClaims()
            throws AuthenticationException, TokenValidationException {
        AuthResult result = authService.authenticateUser(USER_ID, USER_PASSWORD);

        JWTPayload payload = tokenValidator.validate(result.getAccessToken());

        assertEquals(USER_ID, payload.getSub());
        assertEquals(ORG_ID, payload.getOrgId());
        assertEquals(ACCOUNT_ID, payload.getAccountId());
        assertTrue(payload.getRoles().contains("admin"));
        assertTrue(payload.getRoles().contains("viewer"));
    }

    // -------------------------------------------------------------------------
    // REQ 3.1 — User authentication with invalid credentials
    // -------------------------------------------------------------------------

    @Test
    void authenticateUser_withWrongPassword_throwsAuthenticationException() {
        assertThrows(AuthenticationException.class,
                () -> authService.authenticateUser(USER_ID, "wrong-password"));
    }

    @Test
    void authenticateUser_withUnknownUserId_throwsAuthenticationException() {
        assertThrows(AuthenticationException.class,
                () -> authService.authenticateUser("unknown-user", USER_PASSWORD));
    }

    // -------------------------------------------------------------------------
    // REQ 3.2 — ServicePrincipal authentication via Client Credentials
    // -------------------------------------------------------------------------

    @Test
    void authenticateServicePrincipal_withValidCredentials_returnsAccessToken()
            throws AuthenticationException {
        AuthResult result = authService.authenticateServicePrincipal(CLIENT_ID, CLIENT_SECRET);

        assertNotNull(result.getAccessToken(), "access token must not be null");
    }

    @Test
    void authenticateServicePrincipal_withValidCredentials_accessTokenContainsServicePrincipalClaims()
            throws AuthenticationException, TokenValidationException {
        AuthResult result = authService.authenticateServicePrincipal(CLIENT_ID, CLIENT_SECRET);

        JWTPayload payload = tokenValidator.validate(result.getAccessToken());

        assertEquals("sp-1", payload.getSub());
        assertEquals(ORG_ID, payload.getOrgId());
        assertEquals(ACCOUNT_ID, payload.getAccountId());
        assertTrue(payload.getRoles().contains("service-role"));
    }

    @Test
    void authenticateServicePrincipal_withWrongSecret_throwsAuthenticationException() {
        assertThrows(AuthenticationException.class,
                () -> authService.authenticateServicePrincipal(CLIENT_ID, "wrong-secret"));
    }

    @Test
    void authenticateServicePrincipal_withUnknownClientId_throwsAuthenticationException() {
        assertThrows(AuthenticationException.class,
                () -> authService.authenticateServicePrincipal("unknown-client", CLIENT_SECRET));
    }

    // -------------------------------------------------------------------------
    // REQ 3.4 — TokenValidator verifies signature, expiration and issuer
    // -------------------------------------------------------------------------

    @Test
    void validate_withValidToken_returnsPayload()
            throws AuthenticationException, TokenValidationException {
        AuthResult result = authService.authenticateUser(USER_ID, USER_PASSWORD);

        JWTPayload payload = tokenValidator.validate(result.getAccessToken());

        assertNotNull(payload);
        assertEquals(USER_ID, payload.getSub());
    }

    // -------------------------------------------------------------------------
    // REQ 3.5 — Expired token is rejected
    // -------------------------------------------------------------------------

    @Test
    void validate_withExpiredToken_throwsExpiredReason() {
        String expiredToken = buildExpiredToken(USER_ID, SIGNING_KEY);

        TokenValidationException ex = assertThrows(TokenValidationException.class,
                () -> tokenValidator.validate(expiredToken));

        assertEquals(TokenValidationException.Reason.EXPIRED, ex.getReason());
    }

    // -------------------------------------------------------------------------
    // REQ 3.6 — Token with invalid signature is rejected
    // -------------------------------------------------------------------------

    @Test
    void validate_withInvalidSignature_throwsInvalidSignatureReason()
            throws AuthenticationException {
        TokenValidator validatorWithWrongKey = new TokenValidator(WRONG_KEY, blacklist);
        AuthResult result = authService.authenticateUser(USER_ID, USER_PASSWORD);

        TokenValidationException ex = assertThrows(TokenValidationException.class,
                () -> validatorWithWrongKey.validate(result.getAccessToken()));

        assertEquals(TokenValidationException.Reason.INVALID_SIGNATURE, ex.getReason());
    }

    @Test
    void validate_withTamperedToken_throwsInvalidSignatureReason()
            throws AuthenticationException {
        AuthResult result = authService.authenticateUser(USER_ID, USER_PASSWORD);
        String tampered = tamperWithPayload(result.getAccessToken());

        TokenValidationException ex = assertThrows(TokenValidationException.class,
                () -> tokenValidator.validate(tampered));

        assertEquals(TokenValidationException.Reason.INVALID_SIGNATURE, ex.getReason());
    }

    // -------------------------------------------------------------------------
    // REQ 3.7 — Valid refresh token issues a new access token
    // -------------------------------------------------------------------------

    @Test
    void refreshToken_withValidRefreshToken_returnsNewAccessToken()
            throws AuthenticationException {
        AuthResult initial = authService.authenticateUser(USER_ID, USER_PASSWORD);

        AuthResult refreshed = authService.refreshToken(initial.getRefreshToken());

        assertNotNull(refreshed.getAccessToken());
        assertNotEquals(initial.getAccessToken(), refreshed.getAccessToken(),
                "new access token must differ from the original");
    }

    @Test
    void refreshToken_withValidRefreshToken_newAccessTokenHasSameIdentityClaims()
            throws AuthenticationException, TokenValidationException {
        AuthResult initial = authService.authenticateUser(USER_ID, USER_PASSWORD);
        AuthResult refreshed = authService.refreshToken(initial.getRefreshToken());

        JWTPayload payload = tokenValidator.validate(refreshed.getAccessToken());

        assertEquals(USER_ID, payload.getSub());
        assertEquals(ORG_ID, payload.getOrgId());
        assertEquals(ACCOUNT_ID, payload.getAccountId());
    }

    // -------------------------------------------------------------------------
    // REQ 3.8 — Expired or revoked refresh token is rejected
    // -------------------------------------------------------------------------

    @Test
    void refreshToken_withExpiredRefreshToken_throwsAuthenticationException() {
        String expiredRefresh = buildExpiredToken(USER_ID, SIGNING_KEY);

        assertThrows(AuthenticationException.class,
                () -> authService.refreshToken(expiredRefresh));
    }

    @Test
    void refreshToken_withRevokedRefreshToken_throwsAuthenticationException()
            throws AuthenticationException, JWTParseException {
        AuthResult initial = authService.authenticateUser(USER_ID, USER_PASSWORD);
        String refreshToken = initial.getRefreshToken();

        JWT decoded = JWTCodec.decode(refreshToken);
        authService.revokeToken(decoded.getPayload().getJti());

        assertThrows(AuthenticationException.class,
                () -> authService.refreshToken(refreshToken));
    }

    // -------------------------------------------------------------------------
    // REQ 3.9 / 3.10 — Token blacklist: revoked tokens are rejected
    // -------------------------------------------------------------------------

    @Test
    void validate_afterTokenRevocation_throwsRevokedReason()
            throws AuthenticationException, TokenValidationException, JWTParseException {
        AuthResult result = authService.authenticateUser(USER_ID, USER_PASSWORD);
        String accessToken = result.getAccessToken();

        JWTPayload payload = tokenValidator.validate(accessToken);
        String jti = payload.getJti();

        authService.revokeToken(jti);

        TokenValidationException ex = assertThrows(TokenValidationException.class,
                () -> tokenValidator.validate(accessToken));

        assertEquals(TokenValidationException.Reason.REVOKED, ex.getReason());
    }

    @Test
    void blacklist_afterRevocation_isQueryableInO1() {
        String jti = UUID.randomUUID().toString();
        long expiry = (System.currentTimeMillis() / 1000L) + 3600L;

        assertFalse(blacklist.isRevoked(jti), "jti must not be revoked before revokeToken");

        blacklist.revoke(jti, expiry);

        assertTrue(blacklist.isRevoked(jti), "jti must be revoked after revokeToken");
    }

    @Test
    void revokeToken_subsequentUseOfSameToken_isRejected()
            throws AuthenticationException, TokenValidationException, JWTParseException {
        AuthResult result = authService.authenticateUser(USER_ID, USER_PASSWORD);
        String accessToken = result.getAccessToken();

        JWTPayload payload = tokenValidator.validate(accessToken);
        authService.revokeToken(payload.getJti());

        assertThrows(TokenValidationException.class,
                () -> tokenValidator.validate(accessToken));
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private String buildExpiredToken(String sub, byte[] key) {
        long now = System.currentTimeMillis() / 1000L;
        JWTPayload payload = new JWTPayload(
                sub, "mycloud", ORG_ID, ACCOUNT_ID,
                Set.of("viewer"),
                now - 3600L,
                now - 1L,
                UUID.randomUUID().toString());
        JWT jwt = new JWT(JWTHeader.hs256(), payload, new byte[0]);
        return JWTCodec.encode(jwt, key);
    }

    private String tamperWithPayload(String token) {
        String[] parts = token.split("\\.");
        String payload = parts[1];
        char last = payload.charAt(payload.length() - 1);
        char replacement = (last == 'A') ? 'B' : 'A';
        String tamperedPayload = payload.substring(0, payload.length() - 1) + replacement;
        return parts[0] + "." + tamperedPayload + "." + parts[2];
    }
}
