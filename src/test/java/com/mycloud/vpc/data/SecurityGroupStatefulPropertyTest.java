package com.mycloud.vpc.data;

import com.mycloud.vpc.intent.CidrBlock;
import com.mycloud.vpc.intent.NetworkContext;
import com.mycloud.vpc.intent.RuleAction;
import com.mycloud.vpc.intent.SecurityGroupRule;
import net.jqwik.api.*;

import java.util.List;
import java.util.UUID;

/**
 * Property-based test for SecurityGroup stateful (conntrack) behavior using jqwik.
 *
 * <p><b>Validates: Requirements 5.2, 5.3, 5.4</b>
 *
 * <p>Property 8: Conntrack symmetry — if a flow (A→B) is allowed and tracked,
 * the reverse flow (B→A) is permitted by conntrack regardless of explicit rules.
 */
class SecurityGroupStatefulPropertyTest {

    /**
     * <b>Validates: Requirements 5.2, 5.3, 5.4</b>
     *
     * <p>For any generated forward flow (srcIp, dstIp, protocol, srcPort, dstPort, vni):
     * <ol>
     *   <li>Evaluate the forward flow with a catch-all ALLOW rule → must be ACCEPT and create a ConntrackEntry.</li>
     *   <li>Evaluate the reverse flow (src/dst swapped) with an EMPTY rules list → must be ACCEPT via conntrack.</li>
     * </ol>
     */
    @Property
    void conntrackSymmetryAllowsReverseFlow(@ForAll("flows") FlowParams flow) {
        ConntrackTable conntrack = new ConntrackTable();
        DefaultSGEvaluator evaluator = new DefaultSGEvaluator();

        NetworkContext networkContext = new NetworkContext(flow.vni(), "att-src");

        // --- Step 1: evaluate the forward flow with a catch-all ALLOW rule ---
        PacketContext forwardCtx = new PacketContext(
                flow.srcIp(),
                flow.dstIp(),
                flow.protocol(),
                flow.srcPort(),
                flow.dstPort()
        );
        forwardCtx.setNetworkContext(networkContext);

        SecurityGroupRule allowAll = new SecurityGroupRule(
                UUID.randomUUID().toString(),
                "-1",                          // all protocols
                0,                             // portRangeStart
                65535,                         // portRangeEnd
                CidrBlock.parse("0.0.0.0/0"),  // any source
                RuleAction.ALLOW
        );

        FlowAction forwardResult = evaluator.evaluate(forwardCtx, List.of(allowAll), conntrack);

        if (forwardResult != FlowAction.ACCEPT) {
            throw new AssertionError(
                    "Forward flow should be ACCEPT with catch-all ALLOW rule, but got: " + forwardResult);
        }

        // --- Step 2: evaluate the REVERSE flow with an EMPTY rules list ---
        PacketContext reverseCtx = new PacketContext(
                flow.dstIp(),   // src and dst swapped
                flow.srcIp(),
                flow.protocol(),
                flow.dstPort(), // ports swapped
                flow.srcPort()
        );
        reverseCtx.setNetworkContext(networkContext);

        FlowAction reverseResult = evaluator.evaluate(reverseCtx, List.of(), conntrack);

        if (reverseResult != FlowAction.ACCEPT) {
            throw new AssertionError(String.format(
                    "Reverse flow (B→A) should be ACCEPT via conntrack (no explicit rules), "
                    + "but got %s. Forward flow was: %s:%d → %s:%d proto=%s vni=%d",
                    reverseResult,
                    flow.srcIp(), flow.srcPort(),
                    flow.dstIp(), flow.dstPort(),
                    flow.protocol(), flow.vni()));
        }
    }

    // =========================================================================
    // Flow parameter record
    // =========================================================================

    record FlowParams(String srcIp, String dstIp, String protocol,
                      int srcPort, int dstPort, int vni) {}

    // =========================================================================
    // Arbitraries / Providers
    // =========================================================================

    /**
     * Generates valid flow parameters:
     * <ul>
     *   <li>srcIp: "10.0.1.X" where X ∈ [5, 254]</li>
     *   <li>dstIp: "10.0.2.Y" where Y ∈ [5, 254]</li>
     *   <li>protocol: "tcp"</li>
     *   <li>srcPort: [1024, 65535]</li>
     *   <li>dstPort: 80 or 443</li>
     *   <li>vni: [100, 999]</li>
     * </ul>
     */
    @Provide
    Arbitrary<FlowParams> flows() {
        Arbitrary<String> srcIp = Arbitraries.integers().between(5, 254)
                .map(x -> "10.0.1." + x);

        Arbitrary<String> dstIp = Arbitraries.integers().between(5, 254)
                .map(y -> "10.0.2." + y);

        Arbitrary<Integer> srcPort = Arbitraries.integers().between(1024, 65535);

        Arbitrary<Integer> dstPort = Arbitraries.of(80, 443);

        Arbitrary<Integer> vni = Arbitraries.integers().between(100, 999);

        return Combinators.combine(srcIp, dstIp, srcPort, dstPort, vni)
                .as((src, dst, sp, dp, v) -> new FlowParams(src, dst, "tcp", sp, dp, v));
    }
}
