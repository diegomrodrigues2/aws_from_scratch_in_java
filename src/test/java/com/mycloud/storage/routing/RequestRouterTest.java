package com.mycloud.storage.routing;

import com.mycloud.gateway.core.FilterChain;
import com.mycloud.gateway.core.GatewayRequest;
import com.mycloud.gateway.core.GatewayResponse;
import com.mycloud.gateway.core.GatewayFilter;
import com.mycloud.storage.StorageServiceContext;
import com.mycloud.storage.StorageTestSupport;
import com.mycloud.storage.api.command.AbstractPartitionBoundCommand;
import com.mycloud.storage.api.filter.StorageAdmissionFilter;
import com.mycloud.storage.model.BucketDirectoryEntry;
import com.mycloud.storage.metadata.PartitionInfo;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RequestRouterTest {

    @Test
    void bindsPartitionContextAndRefreshesWhenLeaderChanges() {
        StorageServiceContext context = StorageTestSupport.createContext();
        BucketDirectoryEntry bucket = StorageTestSupport.createBucket(context, "router-bucket");
        PartitionInfo partition = context.metadataService().findPartitionByShardId(bucket.bucketId() + "-shard-0").orElseThrow();
        ProbeCommand command = new ProbeCommand("router-bucket", "docs/file.txt");

        String initialLeader = context.requestRouter().route(command).value();
        context.metadataService().updateLeader(partition.bucketId(), partition.shardId(), partition.replicas().get(1).replicaId());

        String newLeader = context.requestRouter().route(new ProbeCommand("router-bucket", "docs/file.txt")).value();

        assertEquals(partition.replicas().get(0).storageNodeId(), initialLeader);
        assertEquals(partition.replicas().get(1).storageNodeId(), newLeader);
    }

    @Test
    void throttlesRequestsWithStorageAdmissionFilter() throws Exception {
        StorageAdmissionFilter filter = new StorageAdmissionFilter();
        GatewayResponse lastResponse = null;

        for (int index = 0; index < 3_501; index++) {
            GatewayRequest request = new GatewayRequest("PUT", "/storage/prefix/object-" + index, Map.of(), new byte[0]);
            lastResponse = new GatewayResponse();
            FilterChain terminalChain = new FilterChain(List.of(new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest request, GatewayResponse response, FilterChain chain) {
                    response.setStatusCode(200);
                    response.setBody("ok".getBytes(StandardCharsets.UTF_8));
                }

                @Override
                public int getOrder() {
                    return 40;
                }
            }));
            filter.doFilter(request, lastResponse, terminalChain);
        }

        assertEquals(503, lastResponse.getStatusCode());
        assertEquals("SlowDown", new String(lastResponse.getBody(), StandardCharsets.UTF_8));
    }

    private static final class ProbeCommand extends AbstractPartitionBoundCommand<String> {
        private final String bucketName;
        private final String objectKey;

        private ProbeCommand(String bucketName, String objectKey) {
            this.bucketName = bucketName;
            this.objectKey = objectKey;
        }

        @Override
        public String operationName() {
            return "Probe";
        }

        @Override
        public String bucketName() {
            return bucketName;
        }

        @Override
        public String objectKey() {
            return objectKey;
        }

        @Override
        public String execute() {
            return requirePartitionContext().leaderNodeId();
        }
    }
}
