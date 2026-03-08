package com.mycloud.compute.lifecycle;

import com.mycloud.compute.instance.*;
import com.mycloud.compute.metadata.MetadataProfile;
import com.mycloud.compute.network.ENI;
import com.mycloud.compute.repository.InMemoryLifecycleEventRepository;
import com.mycloud.compute.storage.BlockDeviceMapping;
import com.mycloud.compute.storage.Image;
import com.mycloud.compute.storage.Volume;
import com.mycloud.compute.storage.VolumeState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link InstanceStateMachine}.
 * Requirements: 2.2, 2.4, 2.5, 2.9, 2.10
 */
class InstanceStateMachineTest {

    private InstanceStateMachine stateMachine;
    private InMemoryLifecycleEventRepository repository;

    @BeforeEach
    void setUp() {
        repository = new InMemoryLifecycleEventRepository();
        stateMachine = new InstanceStateMachine(repository);
    }

    // -------------------------------------------------------------------------
    // Helper — builds a minimal valid InstanceAggregate then forces the state
    // -------------------------------------------------------------------------

    private InstanceAggregate newInstance(InstanceState initialState) {
        String az = "us-east-1a";
        InstanceType type = new InstanceType("t3.micro", 2, 1024, "x86_64", "general");
        ENI eni = new ENI("eni-1", "i-1", "subnet-1", "vpc-1", az,
                "10.0.0.1", null, "02:00:00:00:00:01", List.of(), true, System.currentTimeMillis());
        Volume vol = new Volume("vol-1", "acc-1", az, 8, "gp2", null, "/dev/sda1",
                VolumeState.AVAILABLE, null, System.currentTimeMillis());
        BlockDeviceMapping bdm = new BlockDeviceMapping("/dev/sda1", "vol-1", null, 8, "gp2", true);
        MetadataProfile mp = new MetadataProfile("i-1", "t3.micro", az, "us-east-1",
                "10.0.0.1", null, "02:00:00:00:00:01", List.of("sg-1"), null, null, 1);
        Image image = new Image("ami-1", "test", "test image", "x86_64", 8, "owner-1", System.currentTimeMillis());

        InstanceAggregate instance = new InstanceAggregateBuilder()
                .instanceId(InstanceId.generate())
                .accountId("account-1")
                .region("us-east-1")
                .availabilityZone(az)
                .compute(new ComputeComponent(type, 2, 1024, "mock"))
                .network(new NetworkComponent(List.of(eni)))
                .storage(new StorageComponent(List.of(bdm), List.of(vol)))
                .context(new ContextComponent(mp, true))
                .instanceType(type)
                .image(image)
                .tags(Map.of())
                .build();

        // Force the desired initial state (bypassing state machine for test setup)
        instance.setState(initialState);
        return instance;
    }

    // -------------------------------------------------------------------------
    // Valid transitions — Requirement 2.2
    // -------------------------------------------------------------------------

    @Test
    void pendingToRunning_isAllowed() {
        InstanceAggregate instance = newInstance(InstanceState.PENDING);
        stateMachine.transition(instance, InstanceState.RUNNING, "boot complete");
        assertEquals(InstanceState.RUNNING, instance.getState());
    }

    @Test
    void pendingToShuttingDown_isAllowed() {
        InstanceAggregate instance = newInstance(InstanceState.PENDING);
        stateMachine.transition(instance, InstanceState.SHUTTING_DOWN, "early termination");
        assertEquals(InstanceState.SHUTTING_DOWN, instance.getState());
    }

    @Test
    void runningToStopping_isAllowed() {
        InstanceAggregate instance = newInstance(InstanceState.RUNNING);
        stateMachine.transition(instance, InstanceState.STOPPING, "stop requested");
        assertEquals(InstanceState.STOPPING, instance.getState());
    }

    @Test
    void runningToShuttingDown_isAllowed() {
        InstanceAggregate instance = newInstance(InstanceState.RUNNING);
        stateMachine.transition(instance, InstanceState.SHUTTING_DOWN, "terminate requested");
        assertEquals(InstanceState.SHUTTING_DOWN, instance.getState());
    }

    @Test
    void stoppingToStopped_isAllowed() {
        InstanceAggregate instance = newInstance(InstanceState.STOPPING);
        stateMachine.transition(instance, InstanceState.STOPPED, "stop complete");
        assertEquals(InstanceState.STOPPED, instance.getState());
    }

    @Test
    void stoppedToPending_isAllowed() {
        InstanceAggregate instance = newInstance(InstanceState.STOPPED);
        stateMachine.transition(instance, InstanceState.PENDING, "restart");
        assertEquals(InstanceState.PENDING, instance.getState());
    }

    @Test
    void stoppedToShuttingDown_isAllowed() {
        InstanceAggregate instance = newInstance(InstanceState.STOPPED);
        stateMachine.transition(instance, InstanceState.SHUTTING_DOWN, "terminate from stopped");
        assertEquals(InstanceState.SHUTTING_DOWN, instance.getState());
    }

    @Test
    void shuttingDownToTerminated_isAllowed() {
        InstanceAggregate instance = newInstance(InstanceState.SHUTTING_DOWN);
        stateMachine.transition(instance, InstanceState.TERMINATED, "shutdown complete");
        assertEquals(InstanceState.TERMINATED, instance.getState());
    }

    // -------------------------------------------------------------------------
    // Invalid transitions — Requirement 2.5
    // -------------------------------------------------------------------------

    @Test
    void pendingToStopped_throwsInvalidTransition() {
        InstanceAggregate instance = newInstance(InstanceState.PENDING);
        assertThrows(InvalidInstanceTransitionException.class,
                () -> stateMachine.transition(instance, InstanceState.STOPPED, "invalid"));
    }

    @Test
    void pendingToTerminated_throwsInvalidTransition() {
        InstanceAggregate instance = newInstance(InstanceState.PENDING);
        assertThrows(InvalidInstanceTransitionException.class,
                () -> stateMachine.transition(instance, InstanceState.TERMINATED, "invalid"));
    }

    @Test
    void runningToPending_throwsInvalidTransition() {
        InstanceAggregate instance = newInstance(InstanceState.RUNNING);
        assertThrows(InvalidInstanceTransitionException.class,
                () -> stateMachine.transition(instance, InstanceState.PENDING, "invalid"));
    }

    @Test
    void stoppingToRunning_throwsInvalidTransition() {
        InstanceAggregate instance = newInstance(InstanceState.STOPPING);
        assertThrows(InvalidInstanceTransitionException.class,
                () -> stateMachine.transition(instance, InstanceState.RUNNING, "invalid"));
    }

    // -------------------------------------------------------------------------
    // Terminated state is immutable — Requirement 2.9
    // -------------------------------------------------------------------------

    @Test
    void terminatedToRunning_throwsInvalidTransition() {
        InstanceAggregate instance = newInstance(InstanceState.TERMINATED);
        assertThrows(InvalidInstanceTransitionException.class,
                () -> stateMachine.transition(instance, InstanceState.RUNNING, "invalid"));
    }

    @Test
    void terminatedToPending_throwsInvalidTransition() {
        InstanceAggregate instance = newInstance(InstanceState.TERMINATED);
        assertThrows(InvalidInstanceTransitionException.class,
                () -> stateMachine.transition(instance, InstanceState.PENDING, "invalid"));
    }

    @Test
    void terminatedToStopped_throwsInvalidTransition() {
        InstanceAggregate instance = newInstance(InstanceState.TERMINATED);
        assertThrows(InvalidInstanceTransitionException.class,
                () -> stateMachine.transition(instance, InstanceState.STOPPED, "invalid"));
    }

    @Test
    void terminatedToShuttingDown_throwsInvalidTransition() {
        InstanceAggregate instance = newInstance(InstanceState.TERMINATED);
        assertThrows(InvalidInstanceTransitionException.class,
                () -> stateMachine.transition(instance, InstanceState.SHUTTING_DOWN, "invalid"));
    }

    // -------------------------------------------------------------------------
    // LifecycleEvent fields — Requirement 2.4
    // -------------------------------------------------------------------------

    @Test
    void transition_emitsEventWithNonNullEventId() {
        InstanceAggregate instance = newInstance(InstanceState.PENDING);
        stateMachine.transition(instance, InstanceState.RUNNING, "boot");
        LifecycleEvent event = repository.findByInstanceId(instance.getInstanceId().getValue()).get(0);
        assertNotNull(event.eventId());
    }

    @Test
    void transition_emitsEventWithCorrectInstanceId() {
        InstanceAggregate instance = newInstance(InstanceState.PENDING);
        stateMachine.transition(instance, InstanceState.RUNNING, "boot");
        LifecycleEvent event = repository.findByInstanceId(instance.getInstanceId().getValue()).get(0);
        assertEquals(instance.getInstanceId().getValue(), event.instanceId());
    }

    @Test
    void transition_emitsEventWithCorrectPreviousState() {
        InstanceAggregate instance = newInstance(InstanceState.PENDING);
        stateMachine.transition(instance, InstanceState.RUNNING, "boot");
        LifecycleEvent event = repository.findByInstanceId(instance.getInstanceId().getValue()).get(0);
        assertEquals(InstanceState.PENDING, event.previousState());
    }

    @Test
    void transition_emitsEventWithCorrectNewState() {
        InstanceAggregate instance = newInstance(InstanceState.PENDING);
        stateMachine.transition(instance, InstanceState.RUNNING, "boot");
        LifecycleEvent event = repository.findByInstanceId(instance.getInstanceId().getValue()).get(0);
        assertEquals(InstanceState.RUNNING, event.newState());
    }

    @Test
    void transition_emitsEventWithPositiveTimestamp() {
        InstanceAggregate instance = newInstance(InstanceState.PENDING);
        stateMachine.transition(instance, InstanceState.RUNNING, "boot");
        LifecycleEvent event = repository.findByInstanceId(instance.getInstanceId().getValue()).get(0);
        assertTrue(event.timestamp() > 0);
    }

    @Test
    void transition_emitsEventWithNonNullReason() {
        InstanceAggregate instance = newInstance(InstanceState.PENDING);
        stateMachine.transition(instance, InstanceState.RUNNING, "boot");
        LifecycleEvent event = repository.findByInstanceId(instance.getInstanceId().getValue()).get(0);
        assertNotNull(event.reason());
    }

    // -------------------------------------------------------------------------
    // Observer notification — Requirement 2.8
    // -------------------------------------------------------------------------

    @Test
    void registeredObserver_isNotifiedOnSuccessfulTransition() {
        List<LifecycleEvent> received = new ArrayList<>();
        stateMachine.addObserver(received::add);

        InstanceAggregate instance = newInstance(InstanceState.PENDING);
        stateMachine.transition(instance, InstanceState.RUNNING, "boot");

        assertEquals(1, received.size());
        assertEquals(InstanceState.RUNNING, received.get(0).newState());
    }

    @Test
    void multipleObservers_allNotifiedOnTransition() {
        List<LifecycleEvent> first = new ArrayList<>();
        List<LifecycleEvent> second = new ArrayList<>();
        stateMachine.addObserver(first::add);
        stateMachine.addObserver(second::add);

        InstanceAggregate instance = newInstance(InstanceState.PENDING);
        stateMachine.transition(instance, InstanceState.RUNNING, "boot");

        assertEquals(1, first.size());
        assertEquals(1, second.size());
    }

    @Test
    void removedObserver_isNotNotifiedAfterRemoval() {
        List<LifecycleEvent> received = new ArrayList<>();
        LifecycleObserver observer = received::add;
        stateMachine.addObserver(observer);
        stateMachine.removeObserver(observer);

        InstanceAggregate instance = newInstance(InstanceState.PENDING);
        stateMachine.transition(instance, InstanceState.RUNNING, "boot");

        assertTrue(received.isEmpty());
    }

    @Test
    void observer_notNotifiedOnInvalidTransition() {
        List<LifecycleEvent> received = new ArrayList<>();
        stateMachine.addObserver(received::add);

        InstanceAggregate instance = newInstance(InstanceState.PENDING);
        assertThrows(InvalidInstanceTransitionException.class,
                () -> stateMachine.transition(instance, InstanceState.STOPPED, "invalid"));

        assertTrue(received.isEmpty());
    }

    // -------------------------------------------------------------------------
    // History ordering — Requirement 2.7 / 2.10
    // -------------------------------------------------------------------------

    @Test
    void getHistory_returnsEventsInOrder() {
        InstanceAggregate instance = newInstance(InstanceState.PENDING);
        String id = instance.getInstanceId().getValue();

        stateMachine.transition(instance, InstanceState.RUNNING, "boot");
        stateMachine.transition(instance, InstanceState.STOPPING, "stop");
        stateMachine.transition(instance, InstanceState.STOPPED, "stopped");

        List<LifecycleEvent> history = stateMachine.getHistory(id);

        assertEquals(3, history.size());
        assertEquals(InstanceState.RUNNING,  history.get(0).newState());
        assertEquals(InstanceState.STOPPING, history.get(1).newState());
        assertEquals(InstanceState.STOPPED,  history.get(2).newState());
    }

    @Test
    void getHistory_returnsEmptyListForUnknownInstance() {
        List<LifecycleEvent> history = stateMachine.getHistory("i-unknown");
        assertTrue(history.isEmpty());
    }

    @Test
    void getHistory_timestampsAreNonDecreasing() {
        InstanceAggregate instance = newInstance(InstanceState.PENDING);
        String id = instance.getInstanceId().getValue();

        stateMachine.transition(instance, InstanceState.RUNNING, "boot");
        stateMachine.transition(instance, InstanceState.SHUTTING_DOWN, "terminate");
        stateMachine.transition(instance, InstanceState.TERMINATED, "done");

        List<LifecycleEvent> history = stateMachine.getHistory(id);
        for (int i = 1; i < history.size(); i++) {
            assertTrue(history.get(i).timestamp() >= history.get(i - 1).timestamp());
        }
    }
}
