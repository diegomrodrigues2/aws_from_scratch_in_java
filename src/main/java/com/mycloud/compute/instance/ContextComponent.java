package com.mycloud.compute.instance;

import com.mycloud.compute.metadata.MetadataProfile;

/**
 * Encapsulates the instance metadata context:
 * the MetadataProfile served by IMDS and whether IMDSv2 is required.
 */
public final class ContextComponent {

    private final MetadataProfile metadataProfile;
    private final boolean imdsV2Required;

    public ContextComponent(MetadataProfile metadataProfile, boolean imdsV2Required) {
        if (metadataProfile == null)
            throw new IllegalArgumentException("metadataProfile must not be null");
        this.metadataProfile = metadataProfile;
        this.imdsV2Required = imdsV2Required;
    }

    public MetadataProfile getMetadataProfile() { return metadataProfile; }
    public boolean isImdsV2Required() { return imdsV2Required; }

    @Override
    public String toString() {
        return "ContextComponent{instanceId=" + metadataProfile.instanceId()
                + ", imdsV2Required=" + imdsV2Required + "}";
    }
}
