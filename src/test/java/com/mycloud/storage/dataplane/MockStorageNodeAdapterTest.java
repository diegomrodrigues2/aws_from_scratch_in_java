package com.mycloud.storage.dataplane;

import com.mycloud.storage.exception.BadDigestException;
import com.mycloud.storage.model.enums.ChecksumAlgorithm;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MockStorageNodeAdapterTest {

    @Test
    void writesReadsRangesAndRepairsCorruption() {
        MockStorageNodeAdapter adapter = new MockStorageNodeAdapter();
        byte[] payload = "hello-storage".getBytes(StandardCharsets.UTF_8);

        WritePayloadResult result = adapter.writePayload("manifest-1", payload, ChecksumAlgorithm.SHA256, null);

        assertEquals(payload.length, result.sizeBytes());
        assertArrayEquals("ell".getBytes(StandardCharsets.UTF_8), adapter.readPayloadRange("manifest-1", 1, 3));

        adapter.corruptPayload("manifest-1");
        assertFalse(adapter.verifyIntegrity("manifest-1"));

        assertArrayEquals(payload, adapter.readPayload("manifest-1"));
        assertTrue(adapter.verifyIntegrity("manifest-1"));
    }

    @Test
    void validatesExpectedChecksumAndFailureModes() {
        MockStorageNodeAdapter adapter = new MockStorageNodeAdapter();

        assertThrows(BadDigestException.class, () -> adapter.writePayload(
                "manifest-2",
                "payload".getBytes(StandardCharsets.UTF_8),
                ChecksumAlgorithm.SHA256,
                "wrong"
        ));

        adapter.setFailureMode(FailureMode.TIMEOUT);
        assertThrows(RuntimeException.class, () -> adapter.writePayload(
                "manifest-3",
                "payload".getBytes(StandardCharsets.UTF_8),
                ChecksumAlgorithm.SHA256,
                null
        ));

        adapter.setFailureMode(FailureMode.NONE);
        adapter.writePayload("manifest-4", "payload".getBytes(StandardCharsets.UTF_8), ChecksumAlgorithm.SHA256, null);
        adapter.setFailureMode(FailureMode.DISK_FULL);
        assertThrows(RuntimeException.class, () -> adapter.readPayload("manifest-4"));
    }
}
