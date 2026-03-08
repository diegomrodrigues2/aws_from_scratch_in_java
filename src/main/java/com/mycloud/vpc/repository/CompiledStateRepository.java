package com.mycloud.vpc.repository;

import com.mycloud.vpc.control.CompiledAttachmentState;

import java.util.List;
import java.util.Optional;

/**
 * Repository interface for {@link CompiledAttachmentState} persistence.
 * Stores the derived state produced by the Control Plane for Data Plane consumption.
 *
 * <p>Requirements: 1.1, 1.8</p>
 */
public interface CompiledStateRepository {

    /**
     * Finds the compiled state for the given Attachment.
     *
     * @param attachmentId the unique identifier of the Attachment
     * @return an Optional containing the CompiledAttachmentState if found, empty otherwise
     */
    Optional<CompiledAttachmentState> findByAttachmentId(String attachmentId);

    /**
     * Persists a CompiledAttachmentState, creating or replacing the existing entry.
     *
     * @param state the CompiledAttachmentState to save
     */
    void save(CompiledAttachmentState state);

    /**
     * Removes the compiled state for the given Attachment.
     *
     * @param attachmentId the unique identifier of the Attachment whose state should be deleted
     */
    void delete(String attachmentId);

    /**
     * Returns all stored CompiledAttachmentState entries.
     * Useful for bulk recompilation and diagnostics.
     *
     * @return list of all compiled states, empty list if none
     */
    List<CompiledAttachmentState> findAll();
}
