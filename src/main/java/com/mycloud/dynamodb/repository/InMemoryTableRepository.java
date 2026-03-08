package com.mycloud.dynamodb.repository;

import com.mycloud.dynamodb.model.Table;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Thread-safe in-memory implementation of TableRepository.
 * Requirements: 1.1, 3.1
 */
public final class InMemoryTableRepository implements TableRepository {

    /** tableId → Table */
    private final ConcurrentHashMap<String, Table> store = new ConcurrentHashMap<>();

    @Override
    public Optional<Table> findByAccountAndName(String accountId, String region, String tableName) {
        return store.values().stream()
                .filter(t -> t.getAccountId().equals(accountId)
                        && t.getRegion().equals(region)
                        && t.getTableName().equals(tableName))
                .findFirst();
    }

    @Override
    public List<Table> findByAccount(String accountId, String region) {
        return store.values().stream()
                .filter(t -> t.getAccountId().equals(accountId) && t.getRegion().equals(region))
                .collect(Collectors.toList());
    }

    @Override
    public void save(Table table) {
        store.put(table.getTableId(), table);
    }

    @Override
    public void delete(String tableId) {
        store.remove(tableId);
    }
}
