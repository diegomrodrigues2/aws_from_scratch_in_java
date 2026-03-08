package com.mycloud.dynamodb.api;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class TransactGetRequest {

    private final List<GetItemRequest> gets;

    public TransactGetRequest(List<GetItemRequest> gets) {
        this.gets = Collections.unmodifiableList(Objects.requireNonNull(gets, "gets must not be null"));
    }

    public List<GetItemRequest> getGets() { return gets; }
}
