package com.mycloud.dynamodb.api;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class TransactGetResult {

    private final List<GetItemResult> results;

    public TransactGetResult(List<GetItemResult> results) {
        this.results = Collections.unmodifiableList(Objects.requireNonNull(results, "results must not be null"));
    }

    public List<GetItemResult> getResults() { return results; }
}
