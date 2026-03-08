package com.mycloud.compute.lifecycle;

import com.mycloud.compute.instance.*;
import com.mycloud.compute.metadata.MetadataProfile;
import com.mycloud.compute.network.ENI;
import com.mycloud.compute.repository.InMemoryLifecycleEventRepository;
import com.mycloud.compute.storage.BlockDeviceMapping;
import com.mycloud.compute.storage.Volume;
import com.mycloud.compute.storage.VolumeState;
import net.jqwik.api.*;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Property-based test for InstanceStateMachine determinism.
 *
 * <p><b>Validates: Requirement 2.10</b>
 *
 * <p>Property 8: For any valid sequence of transitions applied to an instance,
 * the final state is deterministic and consistent with the last transition applied.
 * Applying the same sequence twice always yields the same final state, and that
 * final state equals the target of the last transition in the sequence.
 */
class StateMachineDeterminismPropertyTest {

    /** Valid outgoing transitions for each state (mirrors InstanceStateMachine). */
    private static final Map<InstanceState, Set<InstanceState>> VALID_TRANSITIONS;

    static {
        Map<InstanceState, Set<InstanceState>> map = new EnumMap<>(InstanceState.class);
        map.put(InstanceState.PENDING,       Set.of(InstanceState.RUNNING, InstanceState.SHUTTING_DOWN));
        map.put(InstanceState.RUNNING,       Set.of(InstanceState.STOPPING, InstanceState.SHUTTING_DOWN));
        map.put(InstanceState.STOPPING,      Set.of(InstanceState.STOPPED));
        map.put(InstanceState.STOPPED,       Set.of(InstanceState.PENDING, InstanceState.SHUTTING_DOWN));
        map.put(InstanceState.SHUTTING_DOWN, Set.of(InstanceState.TERMINATED));
        map.put(InstanceState.TERMINATED,    Set.of());
        VALID_TRANSITIONS = Map.copyOf(map);
    }

    // -------------------------------------------------------------------------
    // Arbitrary: generate a non-empty valid transition sequence from PENDING
    // -------------------------------------------------------------------------

    /**
     * Generates a non-empty list of InstanceState values representing a valid
     * path through the state graph starting from PENDING.
     * Each element is the *target* state of the corresponding transition.
     */
    @Provide
    Arbitrary<List<InstanceState>> validPaths() {
        return Arbitraries.integers().between(1, 8).flatMap(maxSteps ->
            buildPath(InstanceState.PENDING, maxSteps)
        ).filter(path -> !path.isEmpty());
    }

    private Arbitrary<List<InstanceState>> buildPath(InstanceState from, int stepsLeft) {
        Set<InstanceState> nexts = VALID_TRANSITIONS.get(from);
        if (stepsLeft == 0 || nexts.isEmpty()) {
            return Arbitraries.just(new ArrayList<>());
        }
        List<InstanceState> nextList = new ArrayList<>(nexts);
        return Arbitraries.of(nextList).flatMap(next -> {
            List<InstanceState> prefix = new ArrayList<>();
            prefix.add(next);
            if (next == InstanceState.TERMINATED || stepsLeft == 1) {
                return Arbitraries.just(prefix);
            }
            return buildPath(next, stepsLeft - 1).map(rest -> {
                List<InstanceState> combined = new ArrayList<>(prefix);
                combined.addAll(rest);
                return combined;
            });
        });
    }

    // -------------------------------------------------------------------------
    // Property 8: determinism — same sequence → same final state
    // -------------------------------------------------------------------------

    /**
     * Applying the same valid transition sequence twice on two fresh instances
     * (both starting at PENDING) must yield the same final state.
     *
     * <p><b>Validates: Requirement 2.10</b>
     */
    @Property(tries = 300)
    void sameSequenceAlwaysProducesSameFinalState(@ForAll("validPaths") List<InstanceState> sequence) {
        InstanceState finalState1 = applySequence(sequence);
        InstanceState finalState2 = applySequence(sequence);

        assertEquals(finalState1, finalState2,
            "Same sequence produced different final states: " + sequence);
    }

    /**
     * The final state after applying a valid sequence equals the last target
     * state in that sequence.
     *
     * <p><b>Validates: Requirement 2.10</b>
     */
    @Property(tries = 300)
    void finalStateEqualsLastTransitionTarget(@ForAll("validPaths") List<InstanceState> sequence) {
        assertFalse(sequence.isEmpty(), "Sequence must not be empty");

        InstanceState finalState = applySequence(sequence);
        InstanceState expectedFinalState = sequence.get(sequence.size() - 1);

        assertEquals(expectedFinalState, finalState,
            "Final state does not match last transition target. Sequence: " + sequence);
    }

    // -------------------------------------------------------------------------
    // Helper
    // -------------------------------------------------------------------------

    private static InstanceAggregate buildInstance(String az) {
        InstanceType type = new InstanceType("t3.micro", 2, 1024, "x86_64", "general");
        ENI eni = new ENI("eni-1", "i-1", "subnet-1", "vpc-1", az,
                "10.0.0.1", null, "02:00:00:00:00:01", List.of(), true, System.currentTimeMillis());
        Volume vol = new Volume("vol-1", "acc-1", az, 8, "gp2", null, "/dev/sda1",
                VolumeState.AVAILABLE, null, System.currentTimeMillis());
        BlockDeviceMapping bdm = new BlockDeviceMapping("/dev/sda1", "vol-1", null, 8, "gp2", true);
        MetadataProfile mp = new MetadataProfile("i-1", "t3.micro", az, "us-east-1",
                "10.0.0.1", null, "02:00:00:00:00:01", List.of(), null, null, 1);
        return new InstanceAggregateBuilder()
                .instanceId(InstanceId.generate())
                .accountId("account-test")
                .region("us-east-1")
                .availabilityZone(az)
                .compute(new ComputeComponent(type, 2, 1024, "mock"))
                .network(new NetworkComponent(List.of(eni)))
                .storage(new StorageComponent(List.of(bdm), List.of(vol)))
                .context(new ContextComponent(mp, true))
                .build();
    }

    /**
     * Creates a fresh state machine and instance starting at PENDING,
     * applies all transitions in the sequence, and returns the final state.
     */
    private InstanceState applySequence(List<InstanceState> sequence) {
        InstanceStateMachine sm = new InstanceStateMachine(new InMemoryLifecycleEventRepository());
        InstanceAggregate instance = buildInstance("us-east-1a");

        for (InstanceState target : sequence) {
            sm.transition(instance, target, "property-test");
        }

        return instance.getState();
    }
}
