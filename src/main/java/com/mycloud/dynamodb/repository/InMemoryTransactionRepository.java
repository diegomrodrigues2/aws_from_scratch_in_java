package com.mycloud.dynamodb.repository;

import com.mycloud.dynamodb.transaction.TransactionMetadata;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe in-memory implementation of TransactionRepository.
 * Requirements: 15.9
 */
public final class InMemoryTransactionRepository implements TransactionRepository {

    /** transactionId → TransactionMetadata */
    private final ConcurrentHashMap<String, TransactionMetadata> store = new ConcurrentHashMap<>();

    @Override
    public void saveInFlight(TransactionMetadata metadata) {
        store.put(metadata.getTransactionId(), metadata);
    }

    @Override
    public Optional<TransactionMetadata> findById(String transactionId) {
        return Optional.ofNullable(store.get(transactionId));
    }

    @Override
    public void delete(String transactionId) {
        store.remove(transactionId);
    }
}
