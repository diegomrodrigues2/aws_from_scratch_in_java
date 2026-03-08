package com.mycloud.vpc.repository;

import com.mycloud.vpc.control.CompiledAttachmentState;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * InMemory implementation of {@link CompiledStateRepository} backed by a {@link ConcurrentHashMap}.
 *
 * <p>Requirements: 1.1, 2.1, 3.1, 4.1, 5.1, 6.1</p>
 */
public class InMemoryCompiledStateRepository implements CompiledStateRepository {

    private final ConcurrentHashMap<String, CompiledAttachmentState> store = new ConcurrentHashMap<>();

    @Override
    public Optional<CompiledAttachmentState> findByAttachmentId(String attachmentId) {
        return Optional.ofNullable(store.get(attachmentId));
    }

    @Override
    public void save(CompiledAttachmentState state) {
        store.put(state.attachmentId(), state);
    }

    @Override
    public void delete(String attachmentId) {
        store.remove(attachmentId);
    }

    @Override
    public List<CompiledAttachmentState> findAll() {
        return new ArrayList<>(store.values());
    }
}
