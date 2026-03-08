package com.mycloud.security.auth;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Property-based test for the JWT round-trip property.
 *
 * <p><b>Validates: Requirement 3.13</b>
 *
 * <p>Property 3: Round-trip JWT — for all valid JWTs,
 * {@code JWTCodec.decode(JWTCodec.encode(jwt, secret))} produces an object equivalent to the original.
 */
class JWTRoundTripPropertyTest {

    private static final int SAMPLE_SIZE = 500;
    private static final long SEED = 13L;

    // Safe characters for JWT string fields (no JSON special chars, no Base64URL special chars)
    private static final String SAFE_CHARS =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._";

    @Test
    void roundTripHoldsForAllValidJwts() {
        Random random = new Random(SEED);

        for (int i = 0; i < SAMPLE_SIZE; i++) {
            byte[] secret = randomSecret(random);
            JWT original = generateValidJwt(random);
            assertRoundTrip(original, secret);
        }
    }

    // --- round-trip assertion ---

    private void assertRoundTrip(JWT original, byte[] secret) {
        String encoded = JWTCodec.encode(original, secret);
        JWT decoded;
        try {
            decoded = JWTCodec.decode(encoded);
        } catch (JWTParseException e) {
            fail("JWTCodec.decode threw an exception for an encoded JWT: "
                    + encoded + " — " + e.getMessage());
            return; // unreachable, but keeps the compiler happy
        }
        assertJwtsEquivalent(original, decoded);
    }

    private void assertJwtsEquivalent(JWT expected, JWT actual) {
        assertHeadersEquivalent(expected.getHeader(), actual.getHeader());
        assertPayloadsEquivalent(expected.getPayload(), actual.getPayload());
    }

    private void assertHeadersEquivalent(JWTHeader expected, JWTHeader actual) {
        assertEquals(expected.getAlg(), actual.getAlg(), "header.alg must match");
        assertEquals(expected.getTyp(), actual.getTyp(), "header.typ must match");
    }

    private void assertPayloadsEquivalent(JWTPayload expected, JWTPayload actual) {
        assertEquals(expected.getSub(), actual.getSub(), "payload.sub must match");
        assertEquals(expected.getIss(), actual.getIss(), "payload.iss must match");
        assertEquals(expected.getOrgId(), actual.getOrgId(), "payload.orgId must match");
        assertEquals(expected.getAccountId(), actual.getAccountId(), "payload.accountId must match");
        assertEquals(expected.getRoles(), actual.getRoles(), "payload.roles must match");
        assertEquals(expected.getIat(), actual.getIat(), "payload.iat must match");
        assertEquals(expected.getExp(), actual.getExp(), "payload.exp must match");
        assertEquals(expected.getJti(), actual.getJti(), "payload.jti must match");
    }

    // --- generators ---

    private JWT generateValidJwt(Random random) {
        JWTHeader header = JWTHeader.hs256();
        JWTPayload payload = generatePayload(random);
        // Signature bytes are recomputed by encode; use empty placeholder here
        return new JWT(header, payload, new byte[32]);
    }

    private JWTPayload generatePayload(Random random) {
        String sub = randomString(random, 1, 20);
        String iss = randomString(random, 1, 16);
        String orgId = randomString(random, 1, 16);
        String accountId = randomString(random, 1, 16);
        Set<String> roles = generateRoles(random);
        long iat = Math.abs(random.nextLong()) % 1_700_000_000L;
        long exp = iat + 900L + (Math.abs(random.nextLong()) % 86_400L);
        String jti = randomString(random, 8, 32);
        return new JWTPayload(sub, iss, orgId, accountId, roles, iat, exp, jti);
    }

    private Set<String> generateRoles(Random random) {
        int count = random.nextInt(4); // 0–3 roles
        Set<String> roles = new HashSet<>();
        while (roles.size() < count) {
            roles.add(randomString(random, 1, 16));
        }
        return roles;
    }

    /** Generates a random HMAC secret of 16–64 bytes. */
    private byte[] randomSecret(Random random) {
        int length = 16 + random.nextInt(49);
        byte[] secret = new byte[length];
        random.nextBytes(secret);
        return secret;
    }

    /** Generates a random string of safe characters with length in [minLen, maxLen]. */
    private String randomString(Random random, int minLen, int maxLen) {
        int length = minLen + random.nextInt(maxLen - minLen + 1);
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(SAFE_CHARS.charAt(random.nextInt(SAFE_CHARS.length())));
        }
        return sb.toString();
    }
}
