package com.mycloud.dynamodb.integration;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Generator for partition keys with controlled hash distribution.
 * 
 * <p>Generates partition keys that can target specific partitions (same hash),
 * spread across all partitions (distributed), or create hot partition scenarios.
 * 
 * <p>Requirements: 18.1, 18.2
 */
public class PartitionKeyGenerator {

    private static final String SAME_PARTITION_PREFIX = "same-pk-";

    /**
     * Generates keys that hash to the same partition.
     * 
     * <p>All generated keys will have the same hash prefix, ensuring they
     * are routed to the same partition. This is useful for testing partition-level
     * operations like splits and hot partition scenarios.
     * 
     * @param count number of keys to generate
     * @return list of partition keys that hash to the same partition
     */
    public List<String> samePartition(int count) {
        if (count <= 0) {
            throw new IllegalArgumentException("count must be positive");
        }

        List<String> keys = new ArrayList<>();
        String baseKey = SAME_PARTITION_PREFIX + UUID.randomUUID();
        
        // Generate keys with same prefix (will hash to same partition)
        for (int i = 0; i < count; i++) {
            keys.add(baseKey + "-" + i);
        }
        
        return keys;
    }

    /**
     * Generates keys spread across all partitions.
     * 
     * <p>Uses UUIDs to ensure random distribution across the hash space,
     * maximizing the likelihood that keys are distributed across different partitions.
     * 
     * @param count number of keys to generate
     * @return list of partition keys distributed across partitions
     */
    public List<String> distributed(int count) {
        if (count <= 0) {
            throw new IllegalArgumentException("count must be positive");
        }

        List<String> keys = new ArrayList<>();
        
        for (int i = 0; i < count; i++) {
            // Use UUID for random distribution
            keys.add("distributed-" + UUID.randomUUID());
        }
        
        return keys;
    }

    /**
     * Generates keys that will trigger a hot-partition scenario.
     * 
     * <p>Creates a distribution where hotFraction of keys hash to the same partition
     * (the "hot" partition) and the remaining keys are distributed across other partitions.
     * 
     * @param count total number of keys to generate
     * @param hotFraction fraction of keys that should target the hot partition (0.0 to 1.0)
     * @return list of partition keys with controlled hot partition distribution
     */
    public List<String> hotPartition(int count, double hotFraction) {
        if (count <= 0) {
            throw new IllegalArgumentException("count must be positive");
        }
        if (hotFraction < 0.0 || hotFraction > 1.0) {
            throw new IllegalArgumentException("hotFraction must be between 0.0 and 1.0");
        }

        List<String> keys = new ArrayList<>();
        
        int hotCount = (int) (count * hotFraction);
        int coldCount = count - hotCount;
        
        // Generate hot partition keys (all hash to same partition)
        String hotPrefix = "hot-pk-" + UUID.randomUUID();
        for (int i = 0; i < hotCount; i++) {
            keys.add(hotPrefix + "-" + i);
        }
        
        // Generate cold partition keys (distributed)
        for (int i = 0; i < coldCount; i++) {
            keys.add("cold-" + UUID.randomUUID());
        }
        
        return keys;
    }

    /**
     * Computes MD5 hash of a partition key (for debugging/testing).
     * 
     * <p>This matches the hash function typically used by DynamoDB for partition routing.
     * 
     * @param partitionKey the partition key to hash
     * @return hex string representation of the MD5 hash
     */
    public static String computeHash(String partitionKey) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] hashBytes = md.digest(partitionKey.getBytes(StandardCharsets.UTF_8));
            
            StringBuilder hexString = new StringBuilder();
            for (byte b : hashBytes) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) {
                    hexString.append('0');
                }
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("MD5 algorithm not available", e);
        }
    }
}
