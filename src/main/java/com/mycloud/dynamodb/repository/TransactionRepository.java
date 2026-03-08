package com.mycloud.dynamodb.repository;

import com.mycloud.dynamodb.transaction.TransactionMetadata;

import java.util.Optional;

/**
 * Repository for in-flight transaction metadata, used for coordinator recovery.
 * Requirements: 15.9
 */
public interface TransactionRepository {

    /** Persists metadata for an in-flight transaction. */
    void saveInFlight(TransactionMetadata metadata);

    /** Returns the transaction metadata with the given ID, or empty if not found. */
    Optional<TransactionMetadata> findById(String transactionId);

    /** Removes the transaction record with the given ID. No-op if not found. */
    void delete(String transactionId);
}
