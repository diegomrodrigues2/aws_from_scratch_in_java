package com.mycloud.vpc.serialization;

import com.mycloud.vpc.data.FlowAction;
import com.mycloud.vpc.data.FlowLogRecord;
import com.mycloud.vpc.data.PacketContext;
import com.mycloud.vpc.intent.*;
import net.jqwik.api.*;

import java.util.ArrayList;
import java.util.List;

/**
 * Property-based tests for JSON round-trip serialization of all VPC entities using jqwik.
 *
 * <p>For each entity: generate a valid instance, serialize to JSON, parse back, and verify
 * field-by-field equality with the original.
 *
 * <p><b>Validates: Requirements 1.12, 2.11, 3.12, 4.10, 5.10, 6.9, 9.12, 11.7</b>
 */
class SerializationRoundTripPropertyTest {

    // =========================================================================
    // Serializers / Parsers
    // =========================================================================

    private final VirtualNetworkSerializer vnSerializer = new VirtualNetworkSerializer();
    private final VirtualNetworkParser vnParser = new VirtualNetworkParser();

    private final SubnetSerializer subnetSerializer = new SubnetSerializer();
    private final SubnetParser subnetParser = new SubnetParser();

    private final AttachmentSerializer attachmentSerializer = new AttachmentSerializer();
    private final AttachmentParser attachmentParser = new AttachmentParser();

    private final RouteDomainSerializer routeDomainSerializer = new RouteDomainSerializer();
    private final RouteDomainParser routeDomainParser = new RouteDomainParser();

    private final SecurityGroupSerializer sgSerializer = new SecurityGroupSerializer();
    private final SecurityGroupParser sgParser = new SecurityGroupParser();

    private final NetworkAclSerializer naclSerializer = new NetworkAclSerializer();
    private final NetworkAclParser naclParser = new NetworkAclParser();

    private final PacketContextSerializer packetContextSerializer = new PacketContextSerializer();
    private final PacketContextParser packetContextParser = new PacketContextParser();

    private final FlowLogRecordSerializer flowLogSerializer = new FlowLogRecordSerializer();
    private final FlowLogRecordParser flowLogParser = new FlowLogRecordParser();

    // =========================================================================
    // Property 9: VirtualNetwork round-trip
    // Validates: Requirement 1.12
    // =========================================================================

    /**
     * <b>Validates: Requirements 1.12</b>
     *
     * <p>For any generated VirtualNetwork, serializing to JSON and parsing back must
     * produce an object with identical field values.
     */
    @Property
    void virtualNetworkRoundTrip(@ForAll("virtualNetworks") VirtualNetwork original) {
        String json = vnSerializer.serialize(original);
        VirtualNetwork parsed = vnParser.parse(json);

        Assertions.assertThat(parsed.virtualNetworkId()).isEqualTo(original.virtualNetworkId());
        Assertions.assertThat(parsed.accountId()).isEqualTo(original.accountId());
        Assertions.assertThat(parsed.vni()).isEqualTo(original.vni());
        Assertions.assertThat(parsed.cidrBlock().cidr()).isEqualTo(original.cidrBlock().cidr());
        Assertions.assertThat(parsed.defaultRouteDomainId()).isEqualTo(original.defaultRouteDomainId());
        Assertions.assertThat(parsed.defaultSecurityGroupId()).isEqualTo(original.defaultSecurityGroupId());
        Assertions.assertThat(parsed.defaultNetworkAclId()).isEqualTo(original.defaultNetworkAclId());
        Assertions.assertThat(parsed.region()).isEqualTo(original.region());
        Assertions.assertThat(parsed.createdAt()).isEqualTo(original.createdAt());
    }

    // =========================================================================
    // Property 10: Subnet round-trip
    // Validates: Requirement 2.11
    // =========================================================================

    /**
     * <b>Validates: Requirements 2.11</b>
     *
     * <p>For any generated Subnet, serializing to JSON and parsing back must produce
     * an object with identical field values.
     */
    @Property
    void subnetRoundTrip(@ForAll("subnets") Subnet original) {
        String json = subnetSerializer.serialize(original);
        Subnet parsed = subnetParser.parse(json);

        Assertions.assertThat(parsed.subnetId()).isEqualTo(original.subnetId());
        Assertions.assertThat(parsed.virtualNetworkId()).isEqualTo(original.virtualNetworkId());
        Assertions.assertThat(parsed.cidrBlock().cidr()).isEqualTo(original.cidrBlock().cidr());
        Assertions.assertThat(parsed.availabilityZone()).isEqualTo(original.availabilityZone());
        Assertions.assertThat(parsed.routeDomainId()).isEqualTo(original.routeDomainId());
        Assertions.assertThat(parsed.networkAclId()).isEqualTo(original.networkAclId());
        Assertions.assertThat(parsed.createdAt()).isEqualTo(original.createdAt());
    }

    // =========================================================================
    // Property 11: Attachment round-trip
    // Validates: Requirement 3.12
    // =========================================================================

    /**
     * <b>Validates: Requirements 3.12</b>
     *
     * <p>For any generated Attachment, serializing to JSON and parsing back must produce
     * an object with identical field values.
     */
    @Property
    void attachmentRoundTrip(@ForAll("attachments") Attachment original) {
        String json = attachmentSerializer.serialize(original);
        Attachment parsed = attachmentParser.parse(json);

        Assertions.assertThat(parsed.attachmentId()).isEqualTo(original.attachmentId());
        Assertions.assertThat(parsed.subnetId()).isEqualTo(original.subnetId());
        Assertions.assertThat(parsed.virtualNetworkId()).isEqualTo(original.virtualNetworkId());
        Assertions.assertThat(parsed.availabilityZone()).isEqualTo(original.availabilityZone());
        Assertions.assertThat(parsed.privateIpAddress()).isEqualTo(original.privateIpAddress());
        Assertions.assertThat(parsed.macAddress()).isEqualTo(original.macAddress());
        Assertions.assertThat(parsed.securityGroupIds()).isEqualTo(original.securityGroupIds());
        Assertions.assertThat(parsed.isPrimary()).isEqualTo(original.isPrimary());
        Assertions.assertThat(parsed.workloadId()).isEqualTo(original.workloadId());
        Assertions.assertThat(parsed.createdAt()).isEqualTo(original.createdAt());
    }

    // =========================================================================
    // Property 12: RouteDomain round-trip
    // Validates: Requirement 4.10
    // =========================================================================

    /**
     * <b>Validates: Requirements 4.10</b>
     *
     * <p>For any generated RouteDomain (including nested RouteEntries), serializing to
     * JSON and parsing back must produce an object with identical field values.
     */
    @Property
    void routeDomainRoundTrip(@ForAll("routeDomains") RouteDomain original) {
        String json = routeDomainSerializer.serialize(original);
        RouteDomain parsed = routeDomainParser.parse(json);

        Assertions.assertThat(parsed.routeDomainId()).isEqualTo(original.routeDomainId());
        Assertions.assertThat(parsed.virtualNetworkId()).isEqualTo(original.virtualNetworkId());
        Assertions.assertThat(parsed.isDefault()).isEqualTo(original.isDefault());
        Assertions.assertThat(parsed.createdAt()).isEqualTo(original.createdAt());
        Assertions.assertThat(parsed.routes().size()).isEqualTo(original.routes().size());

        for (int i = 0; i < original.routes().size(); i++) {
            RouteEntry origRoute = original.routes().get(i);
            RouteEntry parsedRoute = parsed.routes().get(i);
            Assertions.assertThat(parsedRoute.destinationCidr().cidr())
                    .isEqualTo(origRoute.destinationCidr().cidr());
            Assertions.assertThat(parsedRoute.nextHop().type())
                    .isEqualTo(origRoute.nextHop().type());
            Assertions.assertThat(parsedRoute.nextHop().targetId())
                    .isEqualTo(origRoute.nextHop().targetId());
        }
    }

    // =========================================================================
    // Property 13: SecurityGroup round-trip
    // Validates: Requirement 5.10
    // =========================================================================

    /**
     * <b>Validates: Requirements 5.10</b>
     *
     * <p>For any generated SecurityGroup (including nested ingress/egress rules),
     * serializing to JSON and parsing back must produce an object with identical field values.
     */
    @Property
    void securityGroupRoundTrip(@ForAll("securityGroups") SecurityGroup original) {
        String json = sgSerializer.serialize(original);
        SecurityGroup parsed = sgParser.parse(json);

        Assertions.assertThat(parsed.securityGroupId()).isEqualTo(original.securityGroupId());
        Assertions.assertThat(parsed.virtualNetworkId()).isEqualTo(original.virtualNetworkId());
        Assertions.assertThat(parsed.groupName()).isEqualTo(original.groupName());
        Assertions.assertThat(parsed.description()).isEqualTo(original.description());
        Assertions.assertThat(parsed.isDefault()).isEqualTo(original.isDefault());
        Assertions.assertThat(parsed.createdAt()).isEqualTo(original.createdAt());
        assertSgRulesEqual(parsed.ingressRules(), original.ingressRules());
        assertSgRulesEqual(parsed.egressRules(), original.egressRules());
    }

    // =========================================================================
    // Property 14: NetworkAcl round-trip
    // Validates: Requirement 6.9
    // =========================================================================

    /**
     * <b>Validates: Requirements 6.9</b>
     *
     * <p>For any generated NetworkAcl (including nested ingress/egress rules),
     * serializing to JSON and parsing back must produce an object with identical field values.
     */
    @Property
    void networkAclRoundTrip(@ForAll("networkAcls") NetworkAcl original) {
        String json = naclSerializer.serialize(original);
        NetworkAcl parsed = naclParser.parse(json);

        Assertions.assertThat(parsed.networkAclId()).isEqualTo(original.networkAclId());
        Assertions.assertThat(parsed.virtualNetworkId()).isEqualTo(original.virtualNetworkId());
        Assertions.assertThat(parsed.isDefault()).isEqualTo(original.isDefault());
        Assertions.assertThat(parsed.createdAt()).isEqualTo(original.createdAt());
        assertNaclRulesEqual(parsed.ingressRules(), original.ingressRules());
        assertNaclRulesEqual(parsed.egressRules(), original.egressRules());
    }

    // =========================================================================
    // Property 15: PacketContext round-trip
    // Validates: Requirement 9.12
    // =========================================================================

    /**
     * <b>Validates: Requirements 9.12</b>
     *
     * <p>For any generated PacketContext, serializing to JSON and parsing back must
     * produce an object with identical observable field values.
     */
    @Property
    void packetContextRoundTrip(@ForAll("packetContexts") PacketContext original) {
        String json = packetContextSerializer.serialize(original);
        PacketContext parsed = packetContextParser.parse(json);

        Assertions.assertThat(parsed.getSourceIp()).isEqualTo(original.getSourceIp());
        Assertions.assertThat(parsed.getDestinationIp()).isEqualTo(original.getDestinationIp());
        Assertions.assertThat(parsed.getProtocol()).isEqualTo(original.getProtocol());
        Assertions.assertThat(parsed.getSourcePort()).isEqualTo(original.getSourcePort());
        Assertions.assertThat(parsed.getDestinationPort()).isEqualTo(original.getDestinationPort());
        Assertions.assertThat(parsed.getSourceAttachmentId()).isEqualTo(original.getSourceAttachmentId());
        Assertions.assertThat(parsed.getAction()).isEqualTo(original.getAction());
        Assertions.assertThat(parsed.getRejectionReason()).isEqualTo(original.getRejectionReason());
    }

    // =========================================================================
    // Property 16: FlowLogRecord round-trip
    // Validates: Requirement 11.7
    // =========================================================================

    /**
     * <b>Validates: Requirements 11.7</b>
     *
     * <p>For any generated FlowLogRecord, serializing to JSON and parsing back must
     * produce an object with identical field values.
     */
    @Property
    void flowLogRecordRoundTrip(@ForAll("flowLogRecords") FlowLogRecord original) {
        String json = flowLogSerializer.serialize(original);
        FlowLogRecord parsed = flowLogParser.parse(json);

        Assertions.assertThat(parsed.networkContext().vni()).isEqualTo(original.networkContext().vni());
        Assertions.assertThat(parsed.networkContext().attachmentId())
                .isEqualTo(original.networkContext().attachmentId());
        Assertions.assertThat(parsed.sourceIp()).isEqualTo(original.sourceIp());
        Assertions.assertThat(parsed.destinationIp()).isEqualTo(original.destinationIp());
        Assertions.assertThat(parsed.protocol()).isEqualTo(original.protocol());
        Assertions.assertThat(parsed.sourcePort()).isEqualTo(original.sourcePort());
        Assertions.assertThat(parsed.destinationPort()).isEqualTo(original.destinationPort());
        Assertions.assertThat(parsed.action()).isEqualTo(original.action());
        Assertions.assertThat(parsed.packetCount()).isEqualTo(original.packetCount());
        Assertions.assertThat(parsed.byteCount()).isEqualTo(original.byteCount());
        Assertions.assertThat(parsed.timestamp()).isEqualTo(original.timestamp());
    }

    // =========================================================================
    // Arbitraries / Providers
    // =========================================================================

    /** Generates VirtualNetwork instances varying vni (1–1000), cidr, and region. */
    @Provide
    Arbitrary<VirtualNetwork> virtualNetworks() {
        Arbitrary<Integer> vnis = Arbitraries.integers().between(1, 1000);
        Arbitrary<String> cidrs = rfc1918Cidrs16to24();
        Arbitrary<String> regions = Arbitraries.of("us-east-1", "eu-west-1");

        return Combinators.combine(vnis, cidrs, regions).as((vni, cidr, region) ->
                new VirtualNetwork(
                        "vn-fixed",
                        "acct-001",
                        vni,
                        CidrBlock.parse(cidr),
                        "rd-default",
                        "sg-default",
                        "nacl-default",
                        region,
                        1_700_000_000_000L
                ));
    }

    /** Generates Subnet instances varying cidr and availabilityZone. */
    @Provide
    Arbitrary<Subnet> subnets() {
        Arbitrary<String> cidrs = subnetCidrs();
        Arbitrary<String> azs = Arbitraries.of("us-east-1a", "us-east-1b", "eu-west-1a");

        return Combinators.combine(cidrs, azs).as((cidr, az) ->
                new Subnet(
                        "subnet-fixed",
                        "vn-fixed",
                        CidrBlock.parse(cidr),
                        az,
                        "rd-fixed",
                        "nacl-fixed",
                        1_700_000_000_000L
                ));
    }

    /** Generates Attachment instances varying isPrimary and securityGroupIds list size (1–3). */
    @Provide
    Arbitrary<Attachment> attachments() {
        Arbitrary<Boolean> isPrimary = Arbitraries.of(true, false);
        Arbitrary<List<String>> sgIds = Arbitraries.integers().between(1, 3).map(count -> {
            List<String> ids = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                ids.add("sg-" + (i + 1));
            }
            return ids;
        });

        return Combinators.combine(isPrimary, sgIds).as((primary, ids) ->
                new Attachment(
                        "att-fixed",
                        "subnet-fixed",
                        "vn-fixed",
                        "us-east-1a",
                        "10.0.1.10",
                        "02:00:00:00:00:01",
                        ids,
                        primary,
                        null,
                        1_700_000_000_000L
                ));
    }

    /** Generates RouteDomain instances varying routes list (0–3 routes). */
    @Provide
    Arbitrary<RouteDomain> routeDomains() {
        Arbitrary<List<RouteEntry>> routes = Arbitraries.integers().between(0, 3).map(count -> {
            List<RouteEntry> list = new ArrayList<>();
            // Always include LOCAL route
            list.add(new RouteEntry(
                    CidrBlock.parse("10.0.0.0/16"),
                    new NextHopIntent(NextHopType.LOCAL, null)
            ));
            // Add extra routes with distinct CIDRs
            String[] extraCidrs = {"0.0.0.0/0", "172.16.0.0/16"};
            NextHopType[] extraTypes = {NextHopType.GATEWAY, NextHopType.BLACKHOLE};
            for (int i = 0; i < count && i < extraCidrs.length; i++) {
                list.add(new RouteEntry(
                        CidrBlock.parse(extraCidrs[i]),
                        new NextHopIntent(extraTypes[i], i == 0 ? "igw-1" : null)
                ));
            }
            return list;
        });

        Arbitrary<Boolean> isDefault = Arbitraries.of(true, false);

        return Combinators.combine(routes, isDefault).as((routeList, def) ->
                new RouteDomain(
                        "rd-fixed",
                        "vn-fixed",
                        routeList,
                        def,
                        1_700_000_000_000L
                ));
    }

    /** Generates SecurityGroup instances varying ingressRules/egressRules (0–3 rules each). */
    @Provide
    Arbitrary<SecurityGroup> securityGroups() {
        Arbitrary<List<SecurityGroupRule>> ingressRules = sgRuleList();
        Arbitrary<List<SecurityGroupRule>> egressRules = sgRuleList();

        return Combinators.combine(ingressRules, egressRules).as((ingress, egress) ->
                new SecurityGroup(
                        "sg-fixed",
                        "vn-fixed",
                        "default",
                        "Default security group",
                        ingress,
                        egress,
                        false,
                        1_700_000_000_000L
                ));
    }

    /** Generates NetworkAcl instances varying ingressRules/egressRules (0–3 rules each). */
    @Provide
    Arbitrary<NetworkAcl> networkAcls() {
        Arbitrary<List<NetworkAclRule>> ingressRules = naclRuleList(RuleDirection.INGRESS);
        Arbitrary<List<NetworkAclRule>> egressRules = naclRuleList(RuleDirection.EGRESS);

        return Combinators.combine(ingressRules, egressRules).as((ingress, egress) ->
                new NetworkAcl(
                        "nacl-fixed",
                        "vn-fixed",
                        ingress,
                        egress,
                        false,
                        1_700_000_000_000L
                ));
    }

    /** Generates PacketContext instances varying sourcePort, destinationPort, and action. */
    @Provide
    Arbitrary<PacketContext> packetContexts() {
        Arbitrary<Integer> ports = Arbitraries.integers().between(1, 65535);
        Arbitrary<FlowAction> actions = Arbitraries.of(FlowAction.ACCEPT, FlowAction.REJECT);

        return Combinators.combine(ports, ports, actions).as((srcPort, dstPort, action) -> {
            PacketContext ctx = new PacketContext(
                    "10.0.1.5",
                    "10.0.2.5",
                    "tcp",
                    srcPort,
                    dstPort
            );
            ctx.setSourceAttachmentId("att-fixed");
            ctx.setAction(action);
            if (action == FlowAction.REJECT) {
                ctx.setRejectionReason("policy-deny");
            }
            return ctx;
        });
    }

    /** Generates FlowLogRecord instances varying action, packetCount, and byteCount. */
    @Provide
    Arbitrary<FlowLogRecord> flowLogRecords() {
        Arbitrary<FlowAction> actions = Arbitraries.of(FlowAction.ACCEPT, FlowAction.REJECT);
        Arbitrary<Long> packetCounts = Arbitraries.longs().between(1L, 10_000L);
        Arbitrary<Long> byteCounts = Arbitraries.longs().between(64L, 1_500_000L);

        return Combinators.combine(actions, packetCounts, byteCounts).as((action, packets, bytes) ->
                new FlowLogRecord(
                        new NetworkContext(100, "att-fixed"),
                        "10.0.1.5",
                        "10.0.2.5",
                        "tcp",
                        12345,
                        80,
                        action,
                        packets,
                        bytes,
                        1_700_000_000_000L
                ));
    }

    // =========================================================================
    // Helper Arbitraries
    // =========================================================================

    /** RFC 1918 CIDRs with prefix /16 to /24 for VirtualNetwork-level blocks. */
    private Arbitrary<String> rfc1918Cidrs16to24() {
        return Arbitraries.integers().between(0, 255).flatMap(secondOctet ->
                Arbitraries.integers().between(16, 24).map(prefix -> {
                    int mask = prefixToMask(prefix);
                    int raw = (10 << 24) | (secondOctet << 16);
                    return intToIp(raw & mask) + "/" + prefix;
                }));
    }

    /** Subnet-level CIDRs (/24 to /28) within 10.0.x.0. */
    private Arbitrary<String> subnetCidrs() {
        return Arbitraries.integers().between(0, 255).flatMap(thirdOctet ->
                Arbitraries.integers().between(24, 28).map(prefix -> {
                    int mask = prefixToMask(prefix);
                    int raw = (10 << 24) | (thirdOctet << 8);
                    return intToIp(raw & mask) + "/" + prefix;
                }));
    }

    /** Generates a list of 0–3 SecurityGroupRules. */
    private Arbitrary<List<SecurityGroupRule>> sgRuleList() {
        return Arbitraries.integers().between(0, 3).map(count -> {
            List<SecurityGroupRule> rules = new ArrayList<>();
            RuleAction[] actions = {RuleAction.ALLOW, RuleAction.DENY};
            for (int i = 0; i < count; i++) {
                rules.add(new SecurityGroupRule(
                        "rule-" + (i + 1),
                        "tcp",
                        80,
                        80,
                        CidrBlock.parse("0.0.0.0/0"),
                        actions[i % 2]
                ));
            }
            return rules;
        });
    }

    /** Generates a list of 0–3 NetworkAclRules for the given direction. */
    private Arbitrary<List<NetworkAclRule>> naclRuleList(RuleDirection direction) {
        return Arbitraries.integers().between(0, 3).map(count -> {
            List<NetworkAclRule> rules = new ArrayList<>();
            RuleAction[] actions = {RuleAction.ALLOW, RuleAction.DENY};
            for (int i = 0; i < count; i++) {
                rules.add(new NetworkAclRule(
                        (i + 1) * 100,
                        direction,
                        "-1",
                        0,
                        65535,
                        CidrBlock.parse("0.0.0.0/0"),
                        actions[i % 2]
                ));
            }
            return rules;
        });
    }

    // =========================================================================
    // IP / CIDR utilities (mirrors CidrBlock internals to avoid coupling)
    // =========================================================================

    private static int prefixToMask(int prefix) {
        return prefix == 0 ? 0 : (0xFFFFFFFF << (32 - prefix));
    }

    private static String intToIp(int ip) {
        return ((ip >> 24) & 0xFF) + "."
                + ((ip >> 16) & 0xFF) + "."
                + ((ip >> 8) & 0xFF) + "."
                + (ip & 0xFF);
    }

    // =========================================================================
    // Helper: field-by-field rule list assertions
    // =========================================================================

    private void assertSgRulesEqual(List<SecurityGroupRule> actual, List<SecurityGroupRule> expected) {
        Assertions.assertThat(actual.size()).isEqualTo(expected.size());
        for (int i = 0; i < expected.size(); i++) {
            SecurityGroupRule exp = expected.get(i);
            SecurityGroupRule act = actual.get(i);
            Assertions.assertThat(act.ruleId()).isEqualTo(exp.ruleId());
            Assertions.assertThat(act.protocol()).isEqualTo(exp.protocol());
            Assertions.assertThat(act.portRangeStart()).isEqualTo(exp.portRangeStart());
            Assertions.assertThat(act.portRangeEnd()).isEqualTo(exp.portRangeEnd());
            Assertions.assertThat(act.cidrBlock().cidr()).isEqualTo(exp.cidrBlock().cidr());
            Assertions.assertThat(act.action()).isEqualTo(exp.action());
        }
    }

    private void assertNaclRulesEqual(List<NetworkAclRule> actual, List<NetworkAclRule> expected) {
        Assertions.assertThat(actual.size()).isEqualTo(expected.size());
        for (int i = 0; i < expected.size(); i++) {
            NetworkAclRule exp = expected.get(i);
            NetworkAclRule act = actual.get(i);
            Assertions.assertThat(act.ruleNumber()).isEqualTo(exp.ruleNumber());
            Assertions.assertThat(act.direction()).isEqualTo(exp.direction());
            Assertions.assertThat(act.protocol()).isEqualTo(exp.protocol());
            Assertions.assertThat(act.portRangeStart()).isEqualTo(exp.portRangeStart());
            Assertions.assertThat(act.portRangeEnd()).isEqualTo(exp.portRangeEnd());
            Assertions.assertThat(act.cidrBlock().cidr()).isEqualTo(exp.cidrBlock().cidr());
            Assertions.assertThat(act.action()).isEqualTo(exp.action());
        }
    }

    // =========================================================================
    // Minimal assertion helper (mirrors project style)
    // =========================================================================

    private static final class Assertions {
        static <T> AssertionBuilder<T> assertThat(T actual) {
            return new AssertionBuilder<>(actual);
        }

        static AssertionBuilder<Integer> assertThat(int actual) {
            return new AssertionBuilder<>(actual);
        }

        static AssertionBuilder<Long> assertThat(long actual) {
            return new AssertionBuilder<>(actual);
        }

        static AssertionBuilder<Boolean> assertThat(boolean actual) {
            return new AssertionBuilder<>(actual);
        }

        static final class AssertionBuilder<T> {
            private final T actual;
            private String description = "";

            AssertionBuilder(T actual) { this.actual = actual; }

            AssertionBuilder<T> as(String fmt, Object... args) {
                this.description = String.format(fmt, args);
                return this;
            }

            void isEqualTo(T expected) {
                if (!java.util.Objects.equals(actual, expected)) {
                    throw new AssertionError(
                            (description.isEmpty() ? "" : description + " — ")
                            + "expected <" + expected + "> but was <" + actual + ">");
                }
            }
        }
    }
}
