package com.mycloud.vpc.data;

import com.mycloud.vpc.control.CompiledAttachmentState;
import com.mycloud.vpc.control.CompiledRouteTable;
import com.mycloud.vpc.intent.CidrBlock;
import com.mycloud.vpc.intent.NetworkAclRule;
import com.mycloud.vpc.intent.NetworkContext;
import com.mycloud.vpc.intent.RuleAction;
import com.mycloud.vpc.intent.RuleDirection;
import com.mycloud.vpc.repository.InMemoryCompiledStateRepository;
import net.jqwik.api.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Property-based test for NACL rule evaluation ordering using jqwik.
 *
 * <p><b>Validates: Requirements 6.2, 6.3</b>
 *
 * <p>Property 7: NACL rule ordering — for any set of NACL rules, evaluation always
 * selects the rule with the lowest ruleNumber that matches.
 */
class NetworkAclOrderingPropertyTest {

    // -------------------------------------------------------------------------
    // Property 7: NACL rule ordering
    // For any set of NACL rules (all matching the same packet), the rule with the
    // lowest ruleNumber determines the outcome.
    // Validates: Requirements 6.2, 6.3
    // -------------------------------------------------------------------------

    /**
     * <b>Validates: Requirements 6.2, 6.3</b>
     *
     * <p>For any generated list of 2–5 NACL rules (each with a distinct ruleNumber,
     * all matching the test packet), the {@link NetworkAclHandler} must produce an
     * outcome that matches the action of the rule with the lowest ruleNumber.
     */
    @Property
    void naclEvaluationRespectsRuleNumberOrdering(@ForAll("naclRuleSets") List<NetworkAclRule> rules) {
        // Identify the expected outcome: action of the rule with the lowest ruleNumber
        NetworkAclRule lowestRule = rules.stream()
                .min(Comparator.comparingInt(NetworkAclRule::ruleNumber))
                .orElseThrow();
        FlowAction expectedAction = lowestRule.action() == RuleAction.ALLOW
                ? FlowAction.ACCEPT
                : FlowAction.REJECT;

        // Set up the compiled state repository with the generated rules
        InMemoryCompiledStateRepository repo = new InMemoryCompiledStateRepository();
        CompiledAttachmentState state = new CompiledAttachmentState(
                "att-1",
                new NetworkContext(100, "att-1"),
                CompiledRouteTable.from(List.of()),
                List.of(),
                rules,
                1L,
                System.currentTimeMillis()
        );
        repo.save(state);

        // Build the handler (no next handler — NACL is the only stage under test)
        NetworkAclHandler handler = new NetworkAclHandler(repo);

        // Build a PacketContext that matches all rules:
        // protocol=tcp, destinationPort=80, sourceIp=10.0.1.5 (within 0.0.0.0/0)
        PacketContext ctx = new PacketContext(
                "10.0.1.5",   // sourceIp
                "10.0.2.5",   // destinationIp
                "tcp",        // protocol  (rules use "-1" = all)
                12345,        // sourcePort
                80            // destinationPort (within 0–65535)
        );
        ctx.setSourceAttachmentId("att-1");
        ctx.setNetworkContext(new NetworkContext(100, "att-1"));

        handler.handle(ctx);

        Assertions.assertThat(ctx.getAction())
                .as("Expected action %s (from lowest ruleNumber=%d, action=%s) but got %s",
                        expectedAction, lowestRule.ruleNumber(), lowestRule.action(), ctx.getAction())
                .isEqualTo(expectedAction);
    }

    // =========================================================================
    // Arbitraries / Providers
    // =========================================================================

    /**
     * Generates a list of 2–5 NACL rules with distinct ruleNumbers (100, 200, 300, …),
     * each matching any packet (protocol="-1", portRange=0–65535, cidr="0.0.0.0/0").
     * Each rule is randomly assigned ALLOW or DENY.
     */
    @Provide
    Arbitrary<List<NetworkAclRule>> naclRuleSets() {
        // Generate a count between 2 and 5
        return Arbitraries.integers().between(2, 5).flatMap(count -> {
            // Generate a list of 'count' booleans: true = ALLOW, false = DENY
            return Arbitraries.of(RuleAction.ALLOW, RuleAction.DENY)
                    .list().ofSize(count)
                    .map(actions -> buildRules(actions));
        });
    }

    /**
     * Builds NACL rules from a list of actions.
     * Rule numbers are assigned as 100, 200, 300, … (multiples of 100).
     * All rules match any packet: protocol="-1", portRange=0–65535, cidr="0.0.0.0/0".
     */
    private List<NetworkAclRule> buildRules(List<RuleAction> actions) {
        CidrBlock matchAll = CidrBlock.parse("0.0.0.0/0");
        List<NetworkAclRule> rules = new ArrayList<>();
        for (int i = 0; i < actions.size(); i++) {
            rules.add(new NetworkAclRule(
                    (i + 1) * 100,       // ruleNumber: 100, 200, 300, …
                    RuleDirection.INGRESS,
                    "-1",                // all protocols
                    0,                   // portRangeStart
                    65535,               // portRangeEnd
                    matchAll,
                    actions.get(i)
            ));
        }
        return rules;
    }

    // =========================================================================
    // Minimal assertion helper (mirrors project style)
    // =========================================================================

    private static final class Assertions {
        static <T> AssertionBuilder<T> assertThat(T actual) {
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
