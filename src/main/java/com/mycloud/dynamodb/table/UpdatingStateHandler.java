package com.mycloud.dynamodb.table;

import com.mycloud.dynamodb.exception.ValidationException;
import com.mycloud.dynamodb.model.Table;
import com.mycloud.dynamodb.model.TableStatus;

/**
 * Handles the {@link TableStatus#UPDATING} state.
 *
 * <p>On entry, throughput changes are applied (token bucket adjustment) and the
 * table transitions back to ACTIVE. Delete and concurrent Update operations are
 * rejected while the update is in progress.
 *
 * Requirements: 1.4, 1.6, 1.7, 1.8, 16.3
 */
public class UpdatingStateHandler implements TableStateHandler {

    @Override
    public TableStatus getStatus() {
        return TableStatus.UPDATING;
    }

    /**
     * Applies throughput changes and transitions back to ACTIVE.
     *
     * <p>Token bucket adjustment is a no-op placeholder here; the actual
     * capacity change is driven by {@link com.mycloud.dynamodb.admission.GlobalAdmissionControl}.
     */
    @Override
    public Table onEnter(Table table) {
        return TableStateHandlerSupport.withStatus(table, TableStatus.ACTIVE);
    }

    @Override
    public Table onDescribe(Table table) {
        return table;
    }

    @Override
    public Table onDelete(Table table) {
        throw new ValidationException("Cannot delete table in UPDATING state");
    }

    @Override
    public Table onUpdate(Table table) {
        throw new ValidationException("Table is already being updated");
    }
}
