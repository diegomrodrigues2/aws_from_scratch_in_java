package com.mycloud.dynamodb.model;

public enum PartitionStatus {
    ACTIVE,
    SPLITTING,
    MIGRATING,
    UNAVAILABLE
}
