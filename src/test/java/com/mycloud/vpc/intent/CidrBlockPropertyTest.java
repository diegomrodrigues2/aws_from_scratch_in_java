package com.mycloud.vpc.intent;

import net.jqwik.api.*;

/**
 * Property-based tests for {@link CidrBlock} using jqwik.
 *
 * <p>Validates: Requirements 1.2, 1.3, 2.1, 2.2
 */
class CidrBlockPropertyTest {

    // -------------------------------------------------------------------------
    // Property 1: CidrBlock parse round-trip
    // For any valid CIDR string, CidrBlock.parse(cidr).cidr() equals the original.
    // Validates: Requirements 1.2, 1.3
    // -------------------------------------------------------------------------

    /**
     * **Validates: Requirements 1.2, 1.3**
     *
     * <p>For any valid CIDR string generated from RFC 1918 address space with host bits
     * zeroed out, parsing and reading back the {@code cidr()} field must reproduce the
     * original string exactly.
     */
    @Property
    void parseRoundTrip(@ForAll("validCidrs") String cidr) {
        CidrBlock block = CidrBlock.parse(cidr);
        Assertions.assertThat(block.cidr()).isEqualTo(cidr);
    }

    // -------------------------------------------------------------------------
    // Property 2: Containment transitivity
    // If A ⊂ B and B ⊂ C then A ⊂ C
    // Validates: Requirements 2.1, 2.2
    // -------------------------------------------------------------------------

    /**
     * **Validates: Requirements 2.1, 2.2**
     *
     * <p>Containment must be transitive: if block A is contained in B and B is contained
     * in C, then A must also be contained in C.
     */
    @Property
    void containmentTransitivity(@ForAll("nestedCidrTriples") CidrBlock[] triple) {
        CidrBlock a = triple[0]; // most specific  (e.g. /24)
        CidrBlock b = triple[1]; // intermediate   (e.g. /16)
        CidrBlock c = triple[2]; // least specific (e.g. /8)

        Assume.that(a.isContainedIn(b));
        Assume.that(b.isContainedIn(c));

        Assertions.assertThat(a.isContainedIn(c))
                .as("A ⊂ B and B ⊂ C implies A ⊂ C  (A=%s, B=%s, C=%s)", a.cidr(), b.cidr(), c.cidr())
                .isTrue();
    }

    // -------------------------------------------------------------------------
    // Property 3: Overlap symmetry
    // A.overlaps(B) iff B.overlaps(A)
    // Validates: Requirements 2.2
    // -------------------------------------------------------------------------

    /**
     * **Validates: Requirements 2.2**
     *
     * <p>Overlap must be symmetric: if A overlaps B then B must overlap A, and vice versa.
     */
    @Property
    void overlapSymmetry(
            @ForAll("validCidrs") String cidrA,
            @ForAll("validCidrs") String cidrB) {
        CidrBlock a = CidrBlock.parse(cidrA);
        CidrBlock b = CidrBlock.parse(cidrB);

        Assertions.assertThat(a.overlaps(b))
                .as("overlaps must be symmetric: a.overlaps(b) == b.overlaps(a)  (a=%s, b=%s)",
                        cidrA, cidrB)
                .isEqualTo(b.overlaps(a));
    }

    // -------------------------------------------------------------------------
    // Property 4: RFC 1918 ranges
    // Only addresses in 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16 pass isRfc1918()
    // Validates: Requirements 1.2, 1.3
    // -------------------------------------------------------------------------

    /**
     * **Validates: Requirements 1.2, 1.3**
     *
     * <p>Any CIDR whose network address falls inside one of the three RFC 1918 ranges
     * must return {@code true} from {@link CidrBlock#isRfc1918()}.
     */
    @Property
    void rfc1918AddressesAreRecognised(@ForAll("rfc1918Cidrs") String cidr) {
        CidrBlock block = CidrBlock.parse(cidr);
        Assertions.assertThat(block.isRfc1918())
                .as("Expected isRfc1918()=true for %s", cidr)
                .isTrue();
    }

    /**
     * **Validates: Requirements 1.2, 1.3**
     *
     * <p>Any CIDR whose network address is outside all three RFC 1918 ranges must return
     * {@code false} from {@link CidrBlock#isRfc1918()}.
     */
    @Property
    void nonRfc1918AddressesAreRejected(@ForAll("nonRfc1918Cidrs") String cidr) {
        CidrBlock block = CidrBlock.parse(cidr);
        Assertions.assertThat(block.isRfc1918())
                .as("Expected isRfc1918()=false for %s", cidr)
                .isFalse();
    }

    // =========================================================================
    // Arbitraries / Providers
    // =========================================================================

    /**
     * Generates valid CIDR strings from RFC 1918 address space with prefix lengths
     * between 8 and 30 and host bits zeroed out.
     */
    @Provide
    Arbitrary<String> validCidrs() {
        return rfc1918NetworkInt()
                .flatMap(networkInt ->
                        Arbitraries.integers().between(8, 30).map(prefix -> {
                            int mask = CidrBlock.prefixLengthToMask(prefix);
                            int maskedNetwork = networkInt & mask;
                            return CidrBlock.intToIp(maskedNetwork) + "/" + prefix;
                        }));
    }

    /**
     * Generates triples [A, B, C] where A ⊂ B ⊂ C (nested CIDRs).
     * C has prefix /8, B has prefix /16, A has prefix /24 — all within 10.0.0.0/8.
     */
    @Provide
    Arbitrary<CidrBlock[]> nestedCidrTriples() {
        // Pick a second octet (0–255) and third octet (0–255) to build nested blocks
        return Arbitraries.integers().between(0, 255).flatMap(secondOctet ->
                Arbitraries.integers().between(0, 255).map(thirdOctet -> {
                    // C = 10.0.0.0/8
                    CidrBlock c = CidrBlock.parse("10.0.0.0/8");
                    // B = 10.<secondOctet>.0.0/16
                    CidrBlock b = CidrBlock.parse("10." + secondOctet + ".0.0/16");
                    // A = 10.<secondOctet>.<thirdOctet>.0/24
                    CidrBlock a = CidrBlock.parse("10." + secondOctet + "." + thirdOctet + ".0/24");
                    return new CidrBlock[]{a, b, c};
                }));
    }

    /**
     * Generates valid CIDR strings that fall within RFC 1918 ranges.
     */
    @Provide
    Arbitrary<String> rfc1918Cidrs() {
        Arbitrary<String> range10 = Arbitraries.integers().between(8, 30).map(prefix -> {
            // 10.x.y.z/prefix — pick random second/third octets, mask host bits
            int raw = (10 << 24)
                    | (Arbitraries.integers().between(0, 255).sample() << 16)
                    | (Arbitraries.integers().between(0, 255).sample() << 8);
            int mask = CidrBlock.prefixLengthToMask(prefix);
            return CidrBlock.intToIp(raw & mask) + "/" + prefix;
        });

        Arbitrary<String> range172 = Arbitraries.integers().between(12, 30).map(prefix -> {
            // 172.16–31.x.y/prefix
            int secondOctet = 16 + (Arbitraries.integers().between(0, 15).sample());
            int raw = (172 << 24) | (secondOctet << 16)
                    | (Arbitraries.integers().between(0, 255).sample() << 8);
            int mask = CidrBlock.prefixLengthToMask(prefix);
            return CidrBlock.intToIp(raw & mask) + "/" + prefix;
        });

        Arbitrary<String> range192 = Arbitraries.integers().between(16, 30).map(prefix -> {
            // 192.168.x.y/prefix
            int raw = (192 << 24) | (168 << 16)
                    | (Arbitraries.integers().between(0, 255).sample() << 8);
            int mask = CidrBlock.prefixLengthToMask(prefix);
            return CidrBlock.intToIp(raw & mask) + "/" + prefix;
        });

        return Arbitraries.oneOf(range10, range172, range192);
    }

    /**
     * Generates valid CIDR strings that are outside all RFC 1918 ranges.
     * Uses public address space: 1.0.0.0 – 9.255.255.255 and 11.0.0.0 – 172.15.255.255
     * and 172.32.0.0 – 192.167.255.255 and 192.169.0.0 – 223.255.255.255.
     */
    @Provide
    Arbitrary<String> nonRfc1918Cidrs() {
        // Use a simple public range: first octet in {1..9, 11..172 (excl 172.16-31), 192.169+}
        // Simplest: use 8.8.x.0/24 style (Google DNS range — clearly public)
        return Arbitraries.integers().between(0, 255).flatMap(thirdOctet ->
                Arbitraries.integers().between(16, 30).map(prefix -> {
                    // 8.8.<thirdOctet>.0/prefix — public address space
                    int raw = (8 << 24) | (8 << 16) | (thirdOctet << 8);
                    int mask = CidrBlock.prefixLengthToMask(prefix);
                    return CidrBlock.intToIp(raw & mask) + "/" + prefix;
                }));
    }

    /**
     * Generates a random RFC 1918 network address (as int) from any of the three ranges.
     */
    private Arbitrary<Integer> rfc1918NetworkInt() {
        Arbitrary<Integer> range10 = Arbitraries.integers().between(0, 255)
                .flatMap(b -> Arbitraries.integers().between(0, 255)
                        .map(c -> (10 << 24) | (b << 16) | (c << 8)));

        Arbitrary<Integer> range172 = Arbitraries.integers().between(16, 31)
                .flatMap(b -> Arbitraries.integers().between(0, 255)
                        .map(c -> (172 << 24) | (b << 16) | (c << 8)));

        Arbitrary<Integer> range192 = Arbitraries.integers().between(0, 255)
                .map(c -> (192 << 24) | (168 << 16) | (c << 8));

        return Arbitraries.oneOf(range10, range172, range192);
    }

    // =========================================================================
    // Minimal assertion helper (avoids AssertJ dependency assumption)
    // =========================================================================

    /** Thin assertion wrapper so the test file has no external assertion library dependency. */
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

            @SuppressWarnings("unchecked")
            void isFalse() {
                isEqualTo((T) Boolean.FALSE);
            }
        }
    }
}
