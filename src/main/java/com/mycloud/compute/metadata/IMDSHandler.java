package com.mycloud.compute.metadata;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * IMDSv2 handler — simulates the link-local HTTP endpoint (169.254.169.254) in-process.
 *
 * <p>No actual HTTP server is started; this class processes requests programmatically,
 * making it easy to test and embed inside a HostAgent.
 *
 * <p>Token lifecycle:
 * <ol>
 *   <li>Caller issues a token via {@link #issueToken} (simulates PUT /latest/api/token).</li>
 *   <li>Caller presents the token on every metadata request.</li>
 *   <li>Tokens are scoped to a single instance and expire after their TTL.</li>
 *   <li>All tokens for an instance are revoked when the instance is terminated.</li>
 * </ol>
 *
 * Requirements: 8.1, 8.2, 8.3, 8.4, 8.5, 8.6, 8.7, 8.8
 */
public class IMDSHandler {

    /** Default maximum token TTL: 6 hours in seconds. */
    public static final long DEFAULT_MAX_TOKEN_TTL_SECONDS = 21_600L;

    /** Minimum allowed TTL: 1 second. */
    private static final long MIN_TOKEN_TTL_SECONDS = 1L;

    private final MetadataService metadataService;
    private final long maxTokenTtlSeconds;
    private final ConcurrentHashMap<String, IMDSToken> tokens = new ConcurrentHashMap<>();

    public IMDSHandler(MetadataService metadataService, long maxTokenTtlSeconds) {
        this.metadataService = metadataService;
        this.maxTokenTtlSeconds = maxTokenTtlSeconds;
    }

    // ── Token management ─────────────────────────────────────────────────────

    /**
     * Issues an IMDSv2 session token for the given instance.
     * Simulates {@code PUT /latest/api/token} with
     * {@code X-aws-ec2-metadata-token-ttl-seconds} header.
     *
     * <p>The requested TTL is clamped to [{@value #MIN_TOKEN_TTL_SECONDS}, maxTokenTtlSeconds].
     *
     * @param instanceId the instance requesting the token
     * @param ttlSeconds requested TTL
     * @return the issued IMDSToken
     * Requirements: 8.3, 8.4
     */
    public IMDSToken issueToken(String instanceId, long ttlSeconds) {
        long clampedTtl = clampTtl(ttlSeconds);
        long now = System.currentTimeMillis();
        long expiresAt = now + clampedTtl * 1_000L;

        IMDSToken token = new IMDSToken(
                UUID.randomUUID().toString(),
                instanceId,
                now,
                clampedTtl,
                expiresAt
        );
        tokens.put(token.tokenValue(), token);
        return token;
    }

    /**
     * Retrieves the full {@link MetadataProfile} for the given instance.
     * Simulates {@code GET /latest/meta-data/} with
     * {@code X-aws-ec2-metadata-token} header.
     *
     * @param instanceId the instance whose metadata is requested
     * @param tokenValue the IMDSv2 token presented by the caller
     * @return the MetadataProfile
     * @throws IMDSException HTTP 401 if token is missing, unknown, expired, or belongs to a different instance
     * @throws IMDSException HTTP 404 if no metadata profile is found for the instance
     * Requirements: 8.5, 8.6, 8.7
     */
    public MetadataProfile getMetadata(String instanceId, String tokenValue) {
        validateToken(instanceId, tokenValue);

        MetadataProfile profile = metadataService.getProfile(instanceId);
        if (profile == null) {
            throw new IMDSException(404, "No metadata found for instance: " + instanceId);
        }
        return profile;
    }

    /**
     * Retrieves a specific metadata field by path.
     * Simulates {@code GET /latest/meta-data/{path}}.
     *
     * <p>Supported paths:
     * <ul>
     *   <li>{@code instance-id}</li>
     *   <li>{@code instance-type}</li>
     *   <li>{@code placement/availability-zone}</li>
     *   <li>{@code placement/region}</li>
     *   <li>{@code local-ipv4}</li>
     *   <li>{@code public-ipv4}</li>
     *   <li>{@code mac}</li>
     *   <li>{@code security-groups}</li>
     *   <li>{@code iam/security-credentials/}</li>
     * </ul>
     *
     * @param instanceId the instance
     * @param tokenValue the IMDSv2 token
     * @param path       the metadata path
     * @return the string value for the requested path
     * @throws IMDSException HTTP 401 for token issues
     * @throws IMDSException HTTP 404 if path is unknown
     * Requirements: 8.2
     */
    public String getMetadataField(String instanceId, String tokenValue, String path) {
        MetadataProfile profile = getMetadata(instanceId, tokenValue);
        return resolveField(profile, path);
    }

    /**
     * Invalidates all tokens for the given instance.
     * Should be called when the instance is terminated.
     *
     * @param instanceId the instance whose tokens should be revoked
     */
    public void revokeTokens(String instanceId) {
        tokens.values().removeIf(t -> instanceId.equals(t.instanceId()));
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private long clampTtl(long requested) {
        return Math.max(MIN_TOKEN_TTL_SECONDS, Math.min(requested, maxTokenTtlSeconds));
    }

    private void validateToken(String instanceId, String tokenValue) {
        if (tokenValue == null || tokenValue.isBlank()) {
            throw new IMDSException(401, "Token is required (IMDSv2)");
        }

        IMDSToken token = tokens.get(tokenValue);
        if (token == null) {
            throw new IMDSException(401, "Token not found: " + tokenValue);
        }

        if (token.isExpired()) {
            throw new IMDSException(401, "Token has expired");
        }

        if (!token.instanceId().equals(instanceId)) {
            throw new IMDSException(401, "Token does not belong to instance: " + instanceId);
        }
    }

    private String resolveField(MetadataProfile profile, String path) {
        return switch (path) {
            case "instance-id"                  -> profile.instanceId();
            case "instance-type"                -> profile.instanceType();
            case "placement/availability-zone"  -> profile.availabilityZone();
            case "placement/region"             -> profile.region();
            case "local-ipv4"                   -> profile.privateIpAddress();
            case "public-ipv4"                  -> nullToEmpty(profile.publicIpAddress());
            case "mac"                          -> profile.macAddress();
            case "security-groups"              -> joinSecurityGroups(profile);
            case "iam/security-credentials/"    -> nullToEmpty(profile.iamRole());
            default -> throw new IMDSException(404, "Not found: " + path);
        };
    }

    private String nullToEmpty(String value) {
        return value != null ? value : "";
    }

    private String joinSecurityGroups(MetadataProfile profile) {
        if (profile.securityGroups() == null || profile.securityGroups().isEmpty()) {
            return "";
        }
        return String.join("\n", profile.securityGroups());
    }
}
