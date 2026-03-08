package com.mycloud.dynamodb.model;

public enum ReplicaStatus {
    HEALTHY,
    UNHEALTHY,
    BOOTSTRAPPING,
    DECOMMISSIONING
}
