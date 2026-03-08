package com.mycloud.dynamodb.table;

import com.mycloud.dynamodb.model.Table;
import com.mycloud.dynamodb.model.TableStatus;

/**
 * Handles the {@link TableStatus#ACTIVE} state.
 *
 * <p>In the ACTIVE state the table is fully operational. DescribeTable, DeleteTable
 * and UpdateTable are all permitted; the latter two trigger state transitions.
 *
 * Requirements: 1.4, 1.6, 1.7, 1.8, 16.3
 */
public class ActiveStateHandler implements TableStateHandler {

    @Override
    public TableStatus getStatus() {
        return TableStatus.ACTIVE;
    }

    /** No provisioning needed when entering ACTIVE — returns the table unchanged. */
    @Override
    public Table onEnter(Table table) {
        return table;
    }

    @Override
    public Table onDescribe(Table table) {
        return table;
    }

    /** Transitions the table to {@link TableStatus#DELETING}. */
    @Override
    public Table onDelete(Table table) {
        return TableStateHandlerSupport.withStatus(table, TableStatus.DELETING);
    }

    /** Transitions the table to {@link TableStatus#UPDATING}. */
    @Override
    public Table onUpdate(Table table) {
        return TableStateHandlerSupport.withStatus(table, TableStatus.UPDATING);
    }
}
