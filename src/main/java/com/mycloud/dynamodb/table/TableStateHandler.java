package com.mycloud.dynamodb.table;

import com.mycloud.dynamodb.model.Table;
import com.mycloud.dynamodb.model.TableStatus;

/**
 * State handler for a specific Table lifecycle state (State pattern, GoF).
 *
 * <p>Each concrete handler encapsulates the behaviour allowed in one state and
 * drives transitions to the next state when an operation is requested.
 *
 * Requirements: 1.4, 1.6, 1.7, 1.8, 16.3
 */
public interface TableStateHandler {

    /** Returns the {@link TableStatus} this handler represents. */
    TableStatus getStatus();

    /**
     * Called once when the table enters this state.
     * Implementations may provision resources or apply side-effects.
     *
     * @param table the table entering this state
     * @return the (possibly updated) table after entry actions
     */
    Table onEnter(Table table);

    /**
     * Handles a DescribeTable request.
     * Most states simply return the table as-is.
     *
     * @param table the current table
     * @return the table to return to the caller
     */
    Table onDescribe(Table table);

    /**
     * Handles a DeleteTable request.
     * Transitions to DELETING when allowed; throws otherwise.
     *
     * @param table the current table
     * @return the table with updated status
     * @throws com.mycloud.dynamodb.exception.ValidationException if deletion is not allowed in this state
     */
    Table onDelete(Table table);

    /**
     * Handles an UpdateTable request.
     * Transitions to UPDATING when allowed; throws otherwise.
     *
     * @param table the current table
     * @return the table with updated status
     * @throws com.mycloud.dynamodb.exception.ValidationException if update is not allowed in this state
     */
    Table onUpdate(Table table);
}
