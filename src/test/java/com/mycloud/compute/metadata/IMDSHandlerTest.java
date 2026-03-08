package com.mycloud.compute.metadata;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link IMDSHandler}.
 * Uses real instances — no mocking frameworks.
 * Requirements: 8.3, 8.4, 8.5, 8.6
 */
class IMDSHandlerTest {

    private static final String INSTANCE_ID = "i-123";
    private static final long MAX_TTL = 3600L;

    private MetadataService metadataService;
    private IMDSHandler handler;
    private MetadataProfile sampleProfile;

    @BeforeEach
    void setUp() {
        metadataService = new MetadataService();
        handler = new IMDSHandler(metadataService, MAX_TTL);

        sampleProfile = new MetadataProfile(
                INSTANCE_ID,
                "t2.micro",
                "us-east-1a",
                "us-east-1",
                "10.0.0.5",
                "54.1.2.3",
                "02:ab:cd:ef:01:23",
                List.of("sg-001", "sg-002"),
                null,
                null,
                System.currentTimeMillis()
        );
        metadataService.updateProfile(INSTANCE_ID, sampleProfile);
    }

    // ── Token issuance ────────────────────────────────────────────────────────

    @Test
    void issueToken_returnsValidToken() {
        IMDSToken token = handler.issueToken(INSTANCE_ID, 300L);

        assertNotNull(token);
        assertFalse(token.tokenValue().isBlank());
        assertEquals(INSTANCE_ID, token.instanceId());
        assertEquals(300L, token.ttlSeconds());
        assertTrue(token.expiresAt() > System.currentTimeMillis());
    }

    @Test
    void issueToken_clampsTtlToMax() {
        IMDSToken token = handler.issueToken(INSTANCE_ID, 99_999L);

        assertEquals(MAX_TTL, token.ttlSeconds());
    }

    @Test
    void issueToken_clampsTtlToMin() {
        IMDSToken token = handler.issueToken(INSTANCE_ID, 0L);

        assertEquals(1L, token.ttlSeconds());
    }

    // ── getMetadata ───────────────────────────────────────────────────────────

    @Test
    void getMetadata_withValidToken_returnsProfile() {
        IMDSToken token = handler.issueToken(INSTANCE_ID, 300L);

        MetadataProfile result = handler.getMetadata(INSTANCE_ID, token.tokenValue());

        assertNotNull(result);
        assertEquals(INSTANCE_ID, result.instanceId());
    }

    @Test
    void getMetadata_withNullToken_throws401() {
        IMDSException ex = assertThrows(IMDSException.class,
                () -> handler.getMetadata(INSTANCE_ID, null));

        assertEquals(401, ex.getHttpStatus());
    }

    @Test
    void getMetadata_withBlankToken_throws401() {
        IMDSException ex = assertThrows(IMDSException.class,
                () -> handler.getMetadata(INSTANCE_ID, ""));

        assertEquals(401, ex.getHttpStatus());
    }

    @Test
    void getMetadata_withUnknownToken_throws401() {
        IMDSException ex = assertThrows(IMDSException.class,
                () -> handler.getMetadata(INSTANCE_ID, "nonexistent-token"));

        assertEquals(401, ex.getHttpStatus());
    }

    @Test
    void getMetadata_withExpiredToken_throws401() throws InterruptedException {
        IMDSToken token = handler.issueToken(INSTANCE_ID, 1L);

        Thread.sleep(1_100L);

        IMDSException ex = assertThrows(IMDSException.class,
                () -> handler.getMetadata(INSTANCE_ID, token.tokenValue()));

        assertEquals(401, ex.getHttpStatus());
    }

    @Test
    void getMetadata_withTokenFromDifferentInstance_throws401() {
        IMDSToken token = handler.issueToken(INSTANCE_ID, 300L);

        IMDSException ex = assertThrows(IMDSException.class,
                () -> handler.getMetadata("i-456", token.tokenValue()));

        assertEquals(401, ex.getHttpStatus());
    }

    // ── getMetadataField ──────────────────────────────────────────────────────

    @Test
    void getMetadataField_instanceId_returnsCorrectValue() {
        IMDSToken token = handler.issueToken(INSTANCE_ID, 300L);

        String value = handler.getMetadataField(INSTANCE_ID, token.tokenValue(), "instance-id");

        assertEquals(INSTANCE_ID, value);
    }

    @Test
    void getMetadataField_localIpv4_returnsPrivateIp() {
        IMDSToken token = handler.issueToken(INSTANCE_ID, 300L);

        String value = handler.getMetadataField(INSTANCE_ID, token.tokenValue(), "local-ipv4");

        assertEquals("10.0.0.5", value);
    }

    @Test
    void getMetadataField_unknownPath_throws404() {
        IMDSToken token = handler.issueToken(INSTANCE_ID, 300L);

        IMDSException ex = assertThrows(IMDSException.class,
                () -> handler.getMetadataField(INSTANCE_ID, token.tokenValue(), "unknown/path"));

        assertEquals(404, ex.getHttpStatus());
    }

    // ── revokeTokens ──────────────────────────────────────────────────────────

    @Test
    void revokeTokens_invalidatesExistingTokens() {
        IMDSToken token = handler.issueToken(INSTANCE_ID, 300L);

        handler.revokeTokens(INSTANCE_ID);

        IMDSException ex = assertThrows(IMDSException.class,
                () -> handler.getMetadata(INSTANCE_ID, token.tokenValue()));

        assertEquals(401, ex.getHttpStatus());
    }

    // ── hot-reload ────────────────────────────────────────────────────────────

    @Test
    void updateProfile_hotReload_servesNewProfile() {
        IMDSToken token = handler.issueToken(INSTANCE_ID, 300L);

        MetadataProfile updatedProfile = new MetadataProfile(
                INSTANCE_ID,
                "m5.large",
                "us-east-1b",
                "us-east-1",
                "10.0.1.99",
                null,
                "02:ff:ff:ff:ff:ff",
                List.of("sg-999"),
                null,
                null,
                System.currentTimeMillis()
        );
        metadataService.updateProfile(INSTANCE_ID, updatedProfile);

        MetadataProfile result = handler.getMetadata(INSTANCE_ID, token.tokenValue());

        assertEquals("m5.large", result.instanceType());
        assertEquals("10.0.1.99", result.privateIpAddress());
    }
}
