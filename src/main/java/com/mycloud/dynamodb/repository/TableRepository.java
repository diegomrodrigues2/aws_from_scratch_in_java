package com.mycloud.dynamodb.repository;

import com.mycloud.dynamodb.model.Table;

import java.util.List;
import java.util.Optional;

/**
 * Repository for Table lifecycle persistence.
 * Requirements: 1.1, 3.1
 */
public interface TableRepository {

    /** Returns the table matching the given account, region and name, or empty if not found. */
    Optional<Table> findByAccountAndName(String accountId, String region, String tableName);

    /** Returns all tables belonging to the given account and region. */
    List<Table> findByAccount(String accountId, String region);

    /** Persists (insert or replace) the given table. */
    void save(Table table);

    /** Removes the table with the given ID. No-op if not found. */
    void delete(String tableId);
}
