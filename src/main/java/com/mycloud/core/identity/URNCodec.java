package com.mycloud.core.identity;

/**
 * Parses and formats URNs in the canonical format:
 * urn:mycloud:<org-id>:<account-id>:<resource-type>:<resource-id>
 */
public final class URNCodec {

    private static final String SCHEME = "urn";
    private static final String NAMESPACE = "mycloud";
    private static final int EXPECTED_SEGMENTS = 6;

    private URNCodec() {}

    /**
     * Parses a URN string into a structured {@link URN} object.
     *
     * @param urnString the URN string to parse
     * @return the parsed URN
     * @throws URNParseException if the string does not conform to the expected format,
     *                           with position and nature of the violation
     */
    public static URN parse(String urnString) throws URNParseException {
        if (urnString == null) {
            throw new URNParseException("URN string must not be null", 0, "null input");
        }

        String[] segments = urnString.split(":", -1);

        if (segments.length != EXPECTED_SEGMENTS) {
            int position = computePositionForSegmentCount(urnString, segments.length);
            throw new URNParseException(
                    String.format(
                            "Invalid URN: expected %d colon-separated segments but found %d in \"%s\"",
                            EXPECTED_SEGMENTS, segments.length, urnString),
                    position,
                    String.format("expected %d segments, got %d", EXPECTED_SEGMENTS, segments.length));
        }

        validateSegment(segments[0], SCHEME, 0, urnString, "scheme must be \"urn\"");
        validateSegment(segments[1], NAMESPACE, segments[0].length() + 1, urnString,
                "namespace must be \"mycloud\"");

        int orgIdPosition = segments[0].length() + 1 + segments[1].length() + 1;
        validateNonEmpty(segments[2], orgIdPosition, "org-id must not be empty");

        int accountIdPosition = orgIdPosition + segments[2].length() + 1;
        validateNonEmpty(segments[3], accountIdPosition, "account-id must not be empty");

        int resourceTypePosition = accountIdPosition + segments[3].length() + 1;
        validateNonEmpty(segments[4], resourceTypePosition, "resource-type must not be empty");

        int resourceIdPosition = resourceTypePosition + segments[4].length() + 1;
        validateNonEmpty(segments[5], resourceIdPosition, "resource-id must not be empty");

        return new URN(segments[2], segments[3], segments[4], segments[5]);
    }

    /**
     * Formats a {@link URN} into its canonical string representation.
     *
     * @param urn the URN to format
     * @return the canonical URN string
     */
    public static String format(URN urn) {
        return SCHEME + ":" + NAMESPACE + ":"
                + urn.getOrgId() + ":"
                + urn.getAccountId() + ":"
                + urn.getResourceType() + ":"
                + urn.getResourceId();
    }

    private static void validateSegment(String actual, String expected, int position,
                                        String urnString, String violation)
            throws URNParseException {
        if (!expected.equals(actual)) {
            throw new URNParseException(
                    String.format("Invalid URN at position %d: %s (got \"%s\") in \"%s\"",
                            position, violation, actual, urnString),
                    position,
                    violation);
        }
    }

    private static void validateNonEmpty(String segment, int position, String violation)
            throws URNParseException {
        if (segment.isEmpty()) {
            throw new URNParseException(
                    String.format("Invalid URN at position %d: %s", position, violation),
                    position,
                    violation);
        }
    }

    private static int computePositionForSegmentCount(String urnString, int actualSegments) {
        if (actualSegments > EXPECTED_SEGMENTS) {
            // Point to the extra colon
            int colonCount = 0;
            for (int i = 0; i < urnString.length(); i++) {
                if (urnString.charAt(i) == ':') {
                    colonCount++;
                    if (colonCount == EXPECTED_SEGMENTS) {
                        return i;
                    }
                }
            }
        }
        return urnString.length();
    }
}
