package com.mycloud.storage.autoadmin;

import java.util.Optional;

public interface SplitStrategy {
    Optional<String> chooseSplitPoint(PartitionMetrics metrics, KeyDistribution keyDistribution);
}
