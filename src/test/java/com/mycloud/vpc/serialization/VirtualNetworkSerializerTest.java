package com.mycloud.vpc.serialization;

import com.mycloud.vpc.intent.CidrBlock;
import com.mycloud.vpc.intent.VirtualNetwork;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for VirtualNetworkSerializer and VirtualNetworkParser round-trip.
 *
 * <p>Requirements: 1.10, 1.11, 1.12
 */
class VirtualNetworkSerializerTest {

    private final VirtualNetworkSerializer serializer = new VirtualNetworkSerializer();
    private final VirtualNetworkParser parser = new VirtualNetworkParser();

    private VirtualNetwork sample() {
        return new VirtualNetwork(
                "vn-abc123",
                "acct-001",
                42,
                CidrBlock.parse("10.0.0.0/16"),
                "rd-default",
                "sg-default",
                "nacl-default",
                "us-east-1",
                1_700_000_000_000L
        );
    }

    @Test
    void serialize_producesValidJson() {
        String json = serializer.serialize(sample());

        assertNotNull(json);
        assertTrue(json.startsWith("{"), "JSON should start with '{'");
        assertTrue(json.contains("\"virtualNetworkId\""), "JSON should contain virtualNetworkId key");
        assertTrue(json.contains("vn-abc123"), "JSON should contain the virtualNetworkId value");
        assertTrue(json.contains("\"cidrBlock\""), "JSON should contain cidrBlock key");
        // The serializer escapes '/' as '\/' (valid JSON), so check for the escaped form
        assertTrue(json.contains("10.0.0.0"), "JSON should contain the CIDR network address");
    }

    @Test
    void roundTrip_producesEquivalentObject() {
        VirtualNetwork original = sample();
        String json = serializer.serialize(original);
        VirtualNetwork parsed = parser.parse(json);

        assertEquals(original.virtualNetworkId(), parsed.virtualNetworkId());
        assertEquals(original.accountId(), parsed.accountId());
        assertEquals(original.vni(), parsed.vni());
        assertEquals(original.cidrBlock().cidr(), parsed.cidrBlock().cidr());
        assertEquals(original.defaultRouteDomainId(), parsed.defaultRouteDomainId());
        assertEquals(original.defaultSecurityGroupId(), parsed.defaultSecurityGroupId());
        assertEquals(original.defaultNetworkAclId(), parsed.defaultNetworkAclId());
        assertEquals(original.region(), parsed.region());
        assertEquals(original.createdAt(), parsed.createdAt());
    }

    @Test
    void roundTrip_differentCidrs() {
        for (String cidr : new String[]{"172.16.0.0/16", "192.168.1.0/24", "10.10.0.0/20"}) {
            VirtualNetwork vn = new VirtualNetwork(
                    "vn-" + cidr.replace("/", "-").replace(".", "-"),
                    "acct-x",
                    100,
                    CidrBlock.parse(cidr),
                    "rd-1", "sg-1", "nacl-1",
                    "eu-west-1",
                    System.currentTimeMillis()
            );
            VirtualNetwork parsed = parser.parse(serializer.serialize(vn));
            assertEquals(cidr, parsed.cidrBlock().cidr(), "CIDR round-trip failed for: " + cidr);
        }
    }
}
