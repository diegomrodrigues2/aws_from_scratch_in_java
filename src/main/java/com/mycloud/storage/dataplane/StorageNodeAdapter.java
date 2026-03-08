package com.mycloud.storage.dataplane;

import com.mycloud.storage.model.enums.ChecksumAlgorithm;

public interface StorageNodeAdapter {
    WritePayloadResult writePayload(String manifestId, byte[] payload, ChecksumAlgorithm algorithm, String expectedChecksum);

    byte[] readPayload(String manifestId);

    byte[] readPayloadRange(String manifestId, long offset, long length);

    void deletePayload(String manifestId);

    PayloadStatus getPayloadStatus(String manifestId);

    boolean verifyIntegrity(String manifestId);
}
