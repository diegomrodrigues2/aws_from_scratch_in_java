package com.mycloud.core.identity;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link URNCodec}, {@link URN}, {@link Organization} and {@link Account}.
 *
 * <p>Covers:
 * <ul>
 *   <li>Req 1.7 — parsing valid URN strings into structured objects</li>
 *   <li>Req 1.8 — formatting URN objects into canonical strings</li>
 *   <li>Req 1.10 — descriptive parse errors with position and violation</li>
 *   <li>Req 1.11 — uniqueness of identifiers within the same scope</li>
 * </ul>
 */
class URNCodecTest {

    // -------------------------------------------------------------------------
    // Req 1.7 — Valid URN parsing
    // -------------------------------------------------------------------------

    @Test
    void parseWellFormedUrnPopulatesAllFields() throws URNParseException {
        URN urn = URNCodec.parse("urn:mycloud:my-org:my-account:instance:i-001");

        assertEquals("my-org", urn.getOrgId());
        assertEquals("my-account", urn.getAccountId());
        assertEquals("instance", urn.getResourceType());
        assertEquals("i-001", urn.getResourceId());
    }

    @Test
    void parseUrnWithAlphanumericAndSpecialCharsInSegments() throws URNParseException {
        URN urn = URNCodec.parse("urn:mycloud:org.1_a~:acc-2:type_x:res~id.1");

        assertEquals("org.1_a~", urn.getOrgId());
        assertEquals("acc-2", urn.getAccountId());
        assertEquals("type_x", urn.getResourceType());
        assertEquals("res~id.1", urn.getResourceId());
    }

    @Test
    void parseUrnWithSingleCharacterSegments() throws URNParseException {
        URN urn = URNCodec.parse("urn:mycloud:o:a:t:r");

        assertEquals("o", urn.getOrgId());
        assertEquals("a", urn.getAccountId());
        assertEquals("t", urn.getResourceType());
        assertEquals("r", urn.getResourceId());
    }

    // -------------------------------------------------------------------------
    // Req 1.8 — URN formatting
    // -------------------------------------------------------------------------

    @Test
    void formatProducesCanonicalUrnString() {
        URN urn = new URN("my-org", "my-account", "instance", "i-001");

        String formatted = URNCodec.format(urn);

        assertEquals("urn:mycloud:my-org:my-account:instance:i-001", formatted);
    }

    @Test
    void formatProducesExactlySixColonSeparatedSegments() {
        URN urn = new URN("org1", "acc1", "bucket", "b-42");

        String[] segments = URNCodec.format(urn).split(":", -1);

        assertEquals(6, segments.length);
    }

    @Test
    void formatFirstTwoSegmentsAreUrnAndMycloud() {
        URN urn = new URN("org1", "acc1", "queue", "q-1");

        String[] segments = URNCodec.format(urn).split(":", -1);

        assertEquals("urn", segments[0]);
        assertEquals("mycloud", segments[1]);
    }

    // -------------------------------------------------------------------------
    // Req 1.10 — Invalid URN parsing with descriptive errors
    // -------------------------------------------------------------------------

    @Test
    void parseNullInputThrowsAtPositionZeroWithNullViolation() {
        URNParseException ex = assertThrows(URNParseException.class,
                () -> URNCodec.parse(null));

        assertEquals(0, ex.getPosition());
        assertTrue(ex.getViolation().toLowerCase().contains("null"),
                "violation should mention 'null', got: " + ex.getViolation());
        assertNotNull(ex.getMessage(), "getMessage() must not be null");
    }

    @Test
    void parseTooFewSegmentsThrowsWithExpectedSegmentCountInMessage() {
        URNParseException ex = assertThrows(URNParseException.class,
                () -> URNCodec.parse("urn:mycloud:org:account:type"));

        assertNotNull(ex.getViolation());
        assertNotNull(ex.getMessage(), "getMessage() must not be null");
        assertTrue(ex.getMessage().contains("6"),
                "message should mention expected 6 segments, got: " + ex.getMessage());
        assertTrue(ex.getPosition() >= 0);
    }

    @Test
    void parseTooManySegmentsThrowsException() {
        URNParseException ex = assertThrows(URNParseException.class,
                () -> URNCodec.parse("urn:mycloud:org:account:type:id:extra"));

        assertNotNull(ex.getViolation());
        assertNotNull(ex.getMessage(), "getMessage() must not be null");
        assertTrue(ex.getPosition() >= 0);
    }

    @Test
    void parseWrongSchemeThrowsAtPositionZeroWithSchemeViolation() {
        URNParseException ex = assertThrows(URNParseException.class,
                () -> URNCodec.parse("aws:mycloud:org:account:type:id"));

        assertEquals(0, ex.getPosition());
        assertTrue(ex.getViolation().toLowerCase().contains("scheme"),
                "violation should mention 'scheme', got: " + ex.getViolation());
        assertPositionInMessage(ex);
    }

    @Test
    void parseWrongNamespaceThrowsAtPositionFourWithNamespaceViolation() {
        URNParseException ex = assertThrows(URNParseException.class,
                () -> URNCodec.parse("urn:aws:org:account:type:id"));

        assertEquals(4, ex.getPosition());
        assertTrue(ex.getViolation().toLowerCase().contains("namespace"),
                "violation should mention 'namespace', got: " + ex.getViolation());
        assertPositionInMessage(ex);
    }

    @Test
    void parseEmptyOrgIdThrowsWithOrgIdViolation() {
        URNParseException ex = assertThrows(URNParseException.class,
                () -> URNCodec.parse("urn:mycloud::account:type:id"));

        assertNotNull(ex.getViolation());
        assertTrue(ex.getViolation().toLowerCase().contains("org-id"),
                "violation should mention 'org-id', got: " + ex.getViolation());
        assertTrue(ex.getPosition() >= 0);
        assertPositionInMessage(ex);
    }

    @Test
    void parseEmptyAccountIdThrowsWithAccountIdViolation() {
        URNParseException ex = assertThrows(URNParseException.class,
                () -> URNCodec.parse("urn:mycloud:org::type:id"));

        assertNotNull(ex.getViolation());
        assertTrue(ex.getViolation().toLowerCase().contains("account-id"),
                "violation should mention 'account-id', got: " + ex.getViolation());
        assertTrue(ex.getPosition() >= 0);
        assertPositionInMessage(ex);
    }

    @Test
    void parseEmptyResourceTypeThrowsWithResourceTypeViolation() {
        URNParseException ex = assertThrows(URNParseException.class,
                () -> URNCodec.parse("urn:mycloud:org:account::id"));

        assertNotNull(ex.getViolation());
        assertTrue(ex.getViolation().toLowerCase().contains("resource-type"),
                "violation should mention 'resource-type', got: " + ex.getViolation());
        assertTrue(ex.getPosition() >= 0);
        assertPositionInMessage(ex);
    }

    @Test
    void parseEmptyResourceIdThrowsWithResourceIdViolation() {
        URNParseException ex = assertThrows(URNParseException.class,
                () -> URNCodec.parse("urn:mycloud:org:account:type:"));

        assertNotNull(ex.getViolation());
        assertTrue(ex.getViolation().toLowerCase().contains("resource-id"),
                "violation should mention 'resource-id', got: " + ex.getViolation());
        assertTrue(ex.getPosition() >= 0);
        assertPositionInMessage(ex);
    }

    // -------------------------------------------------------------------------
    // Req 1.11 — Uniqueness within scope
    // -------------------------------------------------------------------------

    @Test
    void urnsWithSameFieldsAreEqual() {
        URN a = new URN("org1", "acc1", "instance", "i-1");
        URN b = new URN("org1", "acc1", "instance", "i-1");

        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
    }

    @Test
    void urnsWithDifferentOrgIdAreNotEqual() {
        URN a = new URN("org1", "acc1", "instance", "i-1");
        URN b = new URN("org2", "acc1", "instance", "i-1");

        assertNotEquals(a, b);
    }

    @Test
    void urnsWithDifferentAccountIdAreNotEqual() {
        URN a = new URN("org1", "acc1", "instance", "i-1");
        URN b = new URN("org1", "acc2", "instance", "i-1");

        assertNotEquals(a, b);
    }

    @Test
    void urnsWithDifferentResourceTypeAreNotEqual() {
        URN a = new URN("org1", "acc1", "instance", "i-1");
        URN b = new URN("org1", "acc1", "bucket", "i-1");

        assertNotEquals(a, b);
    }

    @Test
    void urnsWithDifferentResourceIdAreNotEqual() {
        URN a = new URN("org1", "acc1", "instance", "i-1");
        URN b = new URN("org1", "acc1", "instance", "i-2");

        assertNotEquals(a, b);
    }

    @Test
    void organizationAddAccountWithSameIdKeepsOnlyOneEntry() {
        Organization org = new Organization("org1", "My Org");
        Account first = new Account("acc1", "org1", "free");
        Account second = new Account("acc1", "org1", "premium");

        org.addAccount(first);
        org.addAccount(second);

        assertEquals(1, org.getAccounts().size(),
                "duplicate account id should overwrite, keeping size at 1");
        assertSame(second, org.getAccounts().get("acc1"),
                "second account should overwrite the first");
    }

    @Test
    void accountAddPrincipalWithSameIdKeepsOnlyOneEntry() {
        Account account = new Account("acc1", "org1", "standard");
        Principal first = new ServicePrincipal("sp1", "acc1", "org1", "cid1", "hash1", Set.of());
        Principal second = new ServicePrincipal("sp1", "acc1", "org1", "cid2", "hash2", Set.of());

        account.addPrincipal(first);
        account.addPrincipal(second);

        assertEquals(1, account.getPrincipals().size(),
                "duplicate principal id should overwrite, keeping size at 1");
        assertSame(second, account.getPrincipals().get("sp1"),
                "second principal should overwrite the first");
    }

    @Test
    void differentOrganizationsCanHaveAccountsWithSameIdWithoutConflict() {
        Organization orgA = new Organization("orgA", "Org A");
        Organization orgB = new Organization("orgB", "Org B");
        Account accountInA = new Account("shared-acc", "orgA", "free");
        Account accountInB = new Account("shared-acc", "orgB", "free");

        orgA.addAccount(accountInA);
        orgB.addAccount(accountInB);

        assertEquals(1, orgA.getAccounts().size());
        assertEquals(1, orgB.getAccounts().size());
        assertSame(accountInA, orgA.getAccounts().get("shared-acc"));
        assertSame(accountInB, orgB.getAccounts().get("shared-acc"));
    }

    // -------------------------------------------------------------------------
    // Helper
    // -------------------------------------------------------------------------

    /** Asserts that the exception message contains the position as a number. */
    private void assertPositionInMessage(URNParseException ex) {
        String message = ex.getMessage();
        assertNotNull(message, "getMessage() must not be null");
        assertTrue(message.contains(String.valueOf(ex.getPosition())),
                "message should contain position " + ex.getPosition() + ", got: " + message);
    }
}
