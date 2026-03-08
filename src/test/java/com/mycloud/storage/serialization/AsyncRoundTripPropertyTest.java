package com.mycloud.storage.serialization;

import com.mycloud.storage.model.ChangeLogEntry;
import com.mycloud.storage.model.LifecycleRule;
import com.mycloud.storage.model.ReplicationRule;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class AsyncRoundTripPropertyTest {

    private final ChangeLogEntrySerializer changeLogSerializer = new ChangeLogEntrySerializer();
    private final ChangeLogEntryParser changeLogParser = new ChangeLogEntryParser();
    private final LifecycleRuleSerializer lifecycleSerializer = new LifecycleRuleSerializer();
    private final LifecycleRuleParser lifecycleParser = new LifecycleRuleParser();
    private final ReplicationRuleSerializer replicationSerializer = new ReplicationRuleSerializer();
    private final ReplicationRuleParser replicationParser = new ReplicationRuleParser();

    @Property(tries = 100)
    void changeLogEntryRoundTrip(@ForAll("changeLogEntry") ChangeLogEntry original) {
        assertEqual(original, changeLogParser.parse(changeLogSerializer.serialize(original)), "ChangeLogEntry");
    }

    @Property(tries = 100)
    void lifecycleRuleRoundTrip(@ForAll("lifecycleRule") LifecycleRule original) {
        assertEqual(original, lifecycleParser.parse(lifecycleSerializer.serialize(original)), "LifecycleRule");
    }

    @Property(tries = 100)
    void replicationRuleRoundTrip(@ForAll("replicationRule") ReplicationRule original) {
        assertEqual(original, replicationParser.parse(replicationSerializer.serialize(original)), "ReplicationRule");
    }

    @Provide Arbitrary<ChangeLogEntry> changeLogEntry() { return StorageArbitraries.changeLogEntry(); }
    @Provide Arbitrary<LifecycleRule> lifecycleRule() { return StorageArbitraries.lifecycleRule(); }
    @Provide Arbitrary<ReplicationRule> replicationRule() { return StorageArbitraries.replicationRule(); }

    private void assertEqual(Object expected, Object actual, String label) {
        if (!expected.equals(actual)) {
            throw new AssertionError(label + " round-trip failed%nexpected=%s%nactual=%s".formatted(expected, actual));
        }
    }
}
