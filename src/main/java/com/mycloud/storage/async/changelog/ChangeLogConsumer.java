package com.mycloud.storage.async.changelog;

import com.mycloud.storage.model.ChangeLogEntry;

import java.util.List;

public interface ChangeLogConsumer {
    String getConsumerId();

    void onEntries(List<ChangeLogEntry> entries);
}
