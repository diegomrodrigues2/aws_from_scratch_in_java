package com.mycloud.storage.repository.inmemory;

import com.mycloud.storage.model.ObjectHead;
import com.mycloud.storage.repository.ObjectHeadRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryObjectHeadRepository implements ObjectHeadRepository {

    private final ConcurrentHashMap<String, TreeMap<String, ObjectHead>> byBucket = new ConcurrentHashMap<>();

    @Override
    public Optional<ObjectHead> findByBucketAndKey(String bucketId, String objectKey) {
        TreeMap<String, ObjectHead> heads = byBucket.get(bucketId);
        return heads == null ? Optional.empty() : Optional.ofNullable(heads.get(objectKey));
    }

    @Override
    public List<ObjectHead> rangeScan(String bucketId, String startKey, String endKey, int limit) {
        TreeMap<String, ObjectHead> heads = byBucket.get(bucketId);
        if (heads == null) {
            return List.of();
        }
        synchronized (heads) {
            String start = startKey == null ? "" : startKey;
            String end = endKey == null ? Character.toString(Character.MAX_VALUE) : endKey;
            List<ObjectHead> result = new ArrayList<>();
            for (Map.Entry<String, ObjectHead> entry : heads.subMap(start, true, end, true).entrySet()) {
                result.add(entry.getValue());
                if (limit > 0 && result.size() >= limit) {
                    break;
                }
            }
            return result;
        }
    }

    @Override
    public List<ObjectHead> rangeScanWithPrefix(String bucketId, String prefix, String afterKey, int limit) {
        TreeMap<String, ObjectHead> heads = byBucket.get(bucketId);
        if (heads == null) {
            return List.of();
        }
        String effectivePrefix = prefix == null ? "" : prefix;
        String start = afterKey == null || afterKey.isEmpty() ? effectivePrefix : afterKey;
        List<ObjectHead> result = new ArrayList<>();
        synchronized (heads) {
            for (Map.Entry<String, ObjectHead> entry : heads.tailMap(start, true).entrySet()) {
                if (!entry.getKey().startsWith(effectivePrefix)) {
                    break;
                }
                if (afterKey != null && !afterKey.isEmpty() && entry.getKey().compareTo(afterKey) <= 0) {
                    continue;
                }
                result.add(entry.getValue());
                if (limit > 0 && result.size() >= limit) {
                    break;
                }
            }
        }
        return result;
    }

    @Override
    public void save(ObjectHead head) {
        byBucket.computeIfAbsent(head.bucketId(), ignored -> new TreeMap<>())
                .put(head.objectKey(), head);
    }

    @Override
    public void delete(String bucketId, String objectKey) {
        TreeMap<String, ObjectHead> heads = byBucket.get(bucketId);
        if (heads == null) {
            return;
        }
        synchronized (heads) {
            heads.remove(objectKey);
            if (heads.isEmpty()) {
                byBucket.remove(bucketId);
            }
        }
    }

    @Override
    public long countByBucket(String bucketId) {
        TreeMap<String, ObjectHead> heads = byBucket.get(bucketId);
        return heads == null ? 0 : heads.size();
    }
}
