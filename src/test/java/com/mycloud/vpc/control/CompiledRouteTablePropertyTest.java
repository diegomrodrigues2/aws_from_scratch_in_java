package com.mycloud.vpc.control;

import com.mycloud.vpc.intent.CidrBlock;
import com.mycloud.vpc.intent.NextHopIntent;
import com.mycloud.vpc.intent.NextHopType;
import com.mycloud.vpc.intent.RouteEntry;
import net.jqwik.api.*;

import java.util.List;
import java.util.Optional;

/**
 * Property-based tests for {@link CompiledRouteTable#longestPrefixMatch(int)} using jqwik.
 *
 * <p>Validates: Requirements 4.2, 4.11
 */
class CompiledRouteTablePropertyTest {

    // -------------------------------------------------------------------------
    // Property 5: LPM determinism
    // For any set of routes and any destination IP, calling longestPrefixMatch
    // twice with the same inputs always returns the same result.
    // Validates: Requirements 4.2, 4.11
    // -------------------------------------------------------------------------

    /**
     * **Validates: Requirements 4.2, 4.11**
     *
     * <p>For any set of RouteEntries and any destination IP that falls within at least
     * one of those routes, calling {@code longestPrefixMatch} twice must return the
     * same result — the selection is deterministic.
     */
    @Property
    void lpmIsDeterministic(@ForAll("routeTableWithMatchingIp") Object[] args) {
        @SuppressWarnings("unchecked")
        List<RouteEntry> routes = (List<RouteEntry>) args[0];
        int destinationIp = (int) args[1];

        CompiledRouteTable table = CompiledRouteTable.from(routes);

        Optional<RouteEntry> first  = table.longestPrefixMatch(destinationIp);
        Optional<RouteEntry> second = table.longestPrefixMatch(destinationIp);

        Assertions.assertThat(first).isEqualTo(second);
    }

    // -------------------------------------------------------------------------
    // Property 6: LPM specificity
    // If route A has a longer prefix than route B and both match the destination,
    // A is selected over B.
    // Validates: Requirements 4.2, 4.11
    // -------------------------------------------------------------------------

    /**
     * **Validates: Requirements 4.2, 4.11**
     *
     * <p>Given two nested CIDRs (a /24 inside a /16) and a destination IP that falls
     * inside both, {@code longestPrefixMatch} must select the more specific (/24) route.
     */
    @Property
    void lpmPrefersMoreSpecificRoute(@ForAll("nestedRouteScenario") Object[] args) {
        RouteEntry specificRoute = (RouteEntry) args[0]; // /24
        RouteEntry broadRoute    = (RouteEntry) args[1]; // /16
        int destinationIp        = (int) args[2];

        // Verify the test precondition: both routes match the destination
        Assume.that(specificRoute.destinationCidr().containsIp(destinationIp));
        Assume.that(broadRoute.destinationCidr().containsIp(destinationIp));

        CompiledRouteTable table = CompiledRouteTable.from(List.of(broadRoute, specificRoute));

        Optional<RouteEntry> selected = table.longestPrefixMatch(destinationIp);

        Assertions.assertThat(selected.isPresent()).isTrue();
        Assertions.assertThat(selected.get()).isEqualTo(specificRoute);
    }

    // =========================================================================
    // Arbitraries / Providers
    // =========================================================================

    /**
     * Generates a pair of [List<RouteEntry>, destinationIp] where the destination IP
     * falls within at least one of the generated routes.
     *
     * <p>Routes use RFC 1918 addresses with prefix lengths 16–28.
     * The destination IP is picked from within one of the generated CIDRs.
     */
    @Provide
    Arbitrary<Object[]> routeTableWithMatchingIp() {
        return Arbitraries.integers().between(1, 5).flatMap(count ->
            buildRouteList(count).flatMap(routes -> {
                // Pick a random route from the list and derive a host IP within it
                int routeIndex = Arbitraries.integers().between(0, routes.size() - 1).sample();
                RouteEntry chosen = routes.get(routeIndex);
                CidrBlock cidr = chosen.destinationCidr();

                // Pick a host offset within the CIDR (avoid network address = offset 0)
                int maxOffset = cidr.totalAddresses() - 1;
                int offset = maxOffset > 0
                        ? Arbitraries.integers().between(0, maxOffset).sample()
                        : 0;
                int destinationIp = cidr.networkAddress() + offset;

                return Arbitraries.just(new Object[]{routes, destinationIp});
            })
        );
    }

    /**
     * Generates a scenario with two nested routes and a destination IP that falls in both.
     * The specific route is a /24 inside the broad /16 route.
     */
    @Provide
    Arbitrary<Object[]> nestedRouteScenario() {
        // Pick second octet (0–255) for the /16 base, and third octet for the /24
        return Arbitraries.integers().between(0, 255).flatMap(secondOctet ->
            Arbitraries.integers().between(0, 255).flatMap(thirdOctet ->
                Arbitraries.integers().between(1, 253).map(hostOffset -> {
                    // Broad route: 10.<secondOctet>.0.0/16
                    // mask for /16 = 0xFFFF0000 — host bits of second half zeroed
                    int broadNetwork = (10 << 24) | (secondOctet << 16);
                    String broadCidr = CidrBlock.intToIp(broadNetwork) + "/16";
                    CidrBlock broadBlock = CidrBlock.parse(broadCidr);

                    // Specific route: 10.<secondOctet>.<thirdOctet>.0/24
                    int specificNetwork = (10 << 24) | (secondOctet << 16) | (thirdOctet << 8);
                    String specificCidr = CidrBlock.intToIp(specificNetwork) + "/24";
                    CidrBlock specificBlock = CidrBlock.parse(specificCidr);

                    RouteEntry broadRoute    = new RouteEntry(broadBlock,    new NextHopIntent(NextHopType.LOCAL,     null));
                    RouteEntry specificRoute = new RouteEntry(specificBlock, new NextHopIntent(NextHopType.BLACKHOLE, null));

                    // Destination IP: a host inside the /24 (offset 1–253 to stay within subnet)
                    int destinationIp = specificBlock.networkAddress() + hostOffset;

                    return new Object[]{specificRoute, broadRoute, destinationIp};
                })
            )
        );
    }

    /**
     * Builds a list of {@code count} RouteEntries using RFC 1918 addresses
     * with prefix lengths between 16 and 28.
     */
    private Arbitrary<List<RouteEntry>> buildRouteList(int count) {
        return buildRouteEntry().list().ofSize(count);
    }

    /**
     * Generates a single RouteEntry with a valid RFC 1918 CIDR (/16–/28)
     * and a LOCAL next-hop.
     */
    private Arbitrary<RouteEntry> buildRouteEntry() {
        return Arbitraries.integers().between(16, 28).flatMap(prefix ->
            rfc1918NetworkInt(prefix).map(networkInt -> {
                int mask = maskForPrefix(prefix);
                String cidrStr = CidrBlock.intToIp(networkInt & mask) + "/" + prefix;
                CidrBlock cidr = CidrBlock.parse(cidrStr);
                return new RouteEntry(cidr, new NextHopIntent(NextHopType.LOCAL, null));
            })
        );
    }

    /**
     * Generates a random RFC 1918 network address (as int) suitable for the given prefix.
     * Uses 10.x.y.0/prefix space for simplicity.
     */
    private Arbitrary<Integer> rfc1918NetworkInt(int prefix) {
        return Arbitraries.integers().between(0, 255).flatMap(secondOctet ->
            Arbitraries.integers().between(0, 255).map(thirdOctet -> {
                int raw = (10 << 24) | (secondOctet << 16) | (thirdOctet << 8);
                int mask = maskForPrefix(prefix);
                return raw & mask;
            })
        );
    }

    /** Computes a 32-bit subnet mask for the given prefix length (0–32). */
    private static int maskForPrefix(int prefix) {
        if (prefix == 0)  return 0;
        if (prefix == 32) return 0xFFFFFFFF;
        return 0xFFFFFFFF << (32 - prefix);
    }

    // =========================================================================
    // Minimal assertion helper (mirrors CidrBlockPropertyTest style)
    // =========================================================================

    private static final class Assertions {
        static <T> AssertionBuilder<T> assertThat(T actual) {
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

            @SuppressWarnings("unchecked")
            void isTrue() {
                isEqualTo((T) Boolean.TRUE);
            }
        }
    }
}
