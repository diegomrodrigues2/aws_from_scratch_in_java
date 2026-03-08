package com.mycloud.vpc.repository;

import com.mycloud.vpc.intent.Attachment;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * InMemory implementation of {@link AttachmentRepository} backed by a {@link ConcurrentHashMap}.
 *
 * <p>Requirements: 1.1, 2.1, 3.1, 4.1, 5.1, 6.1</p>
 */
public class InMemoryAttachmentRepository implements AttachmentRepository {

    private final ConcurrentHashMap<String, Attachment> store = new ConcurrentHashMap<>();

    @Override
    public Optional<Attachment> findById(String attachmentId) {
        return Optional.ofNullable(store.get(attachmentId));
    }

    @Override
    public void save(Attachment attachment) {
        store.put(attachment.attachmentId(), attachment);
    }

    @Override
    public void delete(String attachmentId) {
        store.remove(attachmentId);
    }

    @Override
    public List<Attachment> findBySubnetId(String subnetId) {
        return store.values().stream()
                .filter(a -> subnetId.equals(a.subnetId()))
                .collect(Collectors.toList());
    }

    @Override
    public List<Attachment> findByVirtualNetworkId(String virtualNetworkId) {
        return store.values().stream()
                .filter(a -> virtualNetworkId.equals(a.virtualNetworkId()))
                .collect(Collectors.toList());
    }

    @Override
    public List<Attachment> findBySecurityGroupId(String securityGroupId) {
        return store.values().stream()
                .filter(a -> a.securityGroupIds().contains(securityGroupId))
                .collect(Collectors.toList());
    }

    @Override
    public List<Attachment> findByWorkloadId(String workloadId) {
        return store.values().stream()
                .filter(a -> workloadId.equals(a.workloadId()))
                .collect(Collectors.toList());
    }

    @Override
    public boolean existsByIpInSubnet(String subnetId, String ipAddress) {
        return store.values().stream()
                .anyMatch(a -> subnetId.equals(a.subnetId())
                        && ipAddress.equals(a.privateIpAddress()));
    }
}
