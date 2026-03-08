package com.mycloud.compute.metering;

/** Type of resource usage being measured for billing. */
public enum UsageType {
    INSTANCE_RUNNING,
    VOLUME_ATTACHED,
    PUBLIC_IP_ALLOCATED
}
