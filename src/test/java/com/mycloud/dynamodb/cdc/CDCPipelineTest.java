package com.mycloud.dynamodb.cdc;

import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.OperationType;
import com.mycloud.dynamodb.model.WALEntry;
import com.mycloud.dynamodb.pipeline.CDCConsumer;
import com.mycloud.dynamodb.pipeline.PartitionContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for CDCPipeline.
 * Validates: Requirements 12.4
 */
class CDCPipelineTest {

    private CDCPipeline pipeline;
    private WALEntry sampleEntry;
    private PartitionContext sampleContext;

    @BeforeEach
    void setUp() {
        pipeline = new CDCPipeline();

        Map<String, AttributeValue> item = Collections.singletonMap(
                "name", new AttributeValue(AttributeType.STRING, "Alice"));

        sampleEntry = new WALEntry(
                1L, "partition-1", OperationType.PUT_ITEM,
                "pk-1", null, item, System.currentTimeMillis(), "checksum-1");

        sampleContext = new PartitionContext(
                "partition-1", "rg-1", "leader-1", Collections.emptyList());
    }

    @Test
    void registerConsumer_notifiedOnWriteCommitted() {
        List<WALEntry> received = new ArrayList<>();
        CDCConsumer consumer = (entry, ctx) -> received.add(entry);

        pipeline.registerConsumer(consumer);
        pipeline.onWriteCommitted(sampleEntry, sampleContext);

        assertEquals(1, received.size());
        assertSame(sampleEntry, received.get(0));
    }

    @Test
    void multipleConsumers_allNotified() {
        List<String> callOrder = new ArrayList<>();
        CDCConsumer first = (entry, ctx) -> callOrder.add("first");
        CDCConsumer second = (entry, ctx) -> callOrder.add("second");

        pipeline.registerConsumer(first);
        pipeline.registerConsumer(second);
        pipeline.onWriteCommitted(sampleEntry, sampleContext);

        assertEquals(List.of("first", "second"), callOrder);
    }

    @Test
    void consumerFailure_doesNotBlockOtherConsumers() {
        List<String> callOrder = new ArrayList<>();
        CDCConsumer failing = (entry, ctx) -> { throw new RuntimeException("boom"); };
        CDCConsumer second = (entry, ctx) -> callOrder.add("second");

        pipeline.registerConsumer(failing);
        pipeline.registerConsumer(second);

        // Should not throw even though first consumer fails
        assertDoesNotThrow(() -> pipeline.onWriteCommitted(sampleEntry, sampleContext));
        assertEquals(List.of("second"), callOrder);
    }

    @Test
    void noConsumers_doesNotThrow() {
        assertDoesNotThrow(() -> pipeline.onWriteCommitted(sampleEntry, sampleContext));
    }
}
