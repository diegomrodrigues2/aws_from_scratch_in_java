package com.mycloud.dynamodb.table;

import com.mycloud.dynamodb.model.Table;
import com.mycloud.dynamodb.model.TableStatus;

/**
 * Utility for creating a copy of a {@link Table} with a different status.
 * Keeps state-handler implementations free of boilerplate copy constructors.
 */
final class TableStateHandlerSupport {

    private TableStateHandlerSupport() {}

    /** Returns a new {@link Table} identical to {@code table} except for the given {@code status}. */
    static Table withStatus(Table table, TableStatus status) {
        return new Table(
                table.getTableId(),
                table.getAccountId(),
                table.getRegion(),
                table.getTableName(),
                table.getKeySchema(),
                table.getThroughput(),
                status,
                table.getLocalSecondaryIndexes(),
                table.getGlobalSecondaryIndexes(),
                table.getStreamSpec(),
                table.getCreatedAt());
    }
}
