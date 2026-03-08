package com.mycloud.core.resource;

import com.mycloud.core.identity.Account;
import com.mycloud.core.identity.Organization;
import com.mycloud.core.identity.URN;
import com.mycloud.core.repository.InMemoryResourceStateRepository;
import com.mycloud.core.repository.ResourceStateRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link ResourceStateMachine}.
 *
 * Validates: Requirements 9.1, 9.2, 9.3, 9.4, 9.5, 9.6, 9.8
 */
class ResourceStateMachineTest {

    // -------------------------------------------------------------------------
    // Test doubles
    // -------------------------------------------------------------------------

    /** Minimal concrete CloudResource for testing. */
    private static class TestResource extends CloudResource {
        TestResource(URN urn, Organization org, Account account) {
            super(urn, org, account);
        }
    }

    /** Captures every transition event for assertion. */
    private static class CapturingObserver implements StateTransitionObserver {
        final List<StateTransitionEvent> received = new ArrayList<>();

        @Override
        public void onTransition(StateTransitionEvent event) {
            received.add(event);
        }
    }

    // -------------------------------------------------------------------------
    // Fixtures
    // -------------------------------------------------------------------------

    private ResourceStateMachine stateMachine;
    private TestResource resource;
    private URN urn;

    @BeforeEach
    void setUp() {
        ResourceStateRepository repository = new InMemoryResourceStateRepository();
        stateMachine = new ResourceStateMachine(repository);

        Organization org = new Organization("org-1", "Test Org");
        Account account = new Account("acc-1", "org-1", "standard");
        urn = new URN("org-1", "acc-1", "instance", "res-1");
        resource = new TestResource(urn, org, account);
    }

    // -------------------------------------------------------------------------
    // Req 9.5 — initial state
    // -------------------------------------------------------------------------

    @Test
    void newResource_startsInProvisioningState() {
        assertEquals(ResourceState.PROVISIONING, resource.getState());
    }

    // -------------------------------------------------------------------------
    // Req 9.1, 9.2 — valid transitions
    // -------------------------------------------------------------------------

    @Test
    void transition_fromProvisioningToActive_succeeds() throws InvalidTransitionException {
        stateMachine.transition(resource, ResourceState.ACTIVE);

        assertEquals(ResourceState.ACTIVE, resource.getState());
    }

    @Test
    void transition_fromProvisioningToFailed_succeeds() throws InvalidTransitionException {
        stateMachine.transition(resource, ResourceState.FAILED);

        assertEquals(ResourceState.FAILED, resource.getState());
    }

    @Test
    void transition_fromActiveToDeleting_succeeds() throws InvalidTransitionException {
        stateMachine.transition(resource, ResourceState.ACTIVE);
        stateMachine.transition(resource, ResourceState.DELETING);

        assertEquals(ResourceState.DELETING, resource.getState());
    }

    @Test
    void transition_fromActiveToFailed_succeeds() throws InvalidTransitionException {
        stateMachine.transition(resource, ResourceState.ACTIVE);
        stateMachine.transition(resource, ResourceState.FAILED);

        assertEquals(ResourceState.FAILED, resource.getState());
    }

    @Test
    void transition_fromDeletingToFailed_succeeds() throws InvalidTransitionException {
        stateMachine.transition(resource, ResourceState.ACTIVE);
        stateMachine.transition(resource, ResourceState.DELETING);
        stateMachine.transition(resource, ResourceState.FAILED);

        assertEquals(ResourceState.FAILED, resource.getState());
    }

    // -------------------------------------------------------------------------
    // Req 9.4 — invalid transitions are rejected
    // -------------------------------------------------------------------------

    @Test
    void transition_fromFailedToActive_throwsInvalidTransitionException() {
        assertThrows(InvalidTransitionException.class, () -> {
            stateMachine.transition(resource, ResourceState.ACTIVE);
            stateMachine.transition(resource, ResourceState.FAILED);
            stateMachine.transition(resource, ResourceState.ACTIVE); // invalid
        });
    }

    @Test
    void transition_fromFailedToDeleting_throwsInvalidTransitionException() throws InvalidTransitionException {
        stateMachine.transition(resource, ResourceState.FAILED);

        assertThrows(InvalidTransitionException.class,
                () -> stateMachine.transition(resource, ResourceState.DELETING));
    }

    @Test
    void transition_fromFailedToProvisioning_throwsInvalidTransitionException() throws InvalidTransitionException {
        stateMachine.transition(resource, ResourceState.FAILED);

        assertThrows(InvalidTransitionException.class,
                () -> stateMachine.transition(resource, ResourceState.PROVISIONING));
    }

    @Test
    void transition_fromDeletingToActive_throwsInvalidTransitionException() throws InvalidTransitionException {
        stateMachine.transition(resource, ResourceState.ACTIVE);
        stateMachine.transition(resource, ResourceState.DELETING);

        assertThrows(InvalidTransitionException.class,
                () -> stateMachine.transition(resource, ResourceState.ACTIVE));
    }

    @Test
    void transition_fromProvisioningToDeleting_throwsInvalidTransitionException() {
        assertThrows(InvalidTransitionException.class,
                () -> stateMachine.transition(resource, ResourceState.DELETING));
    }

    @Test
    void invalidTransitionException_reportsCurrentAndAttemptedStates() {
        InvalidTransitionException ex = assertThrows(InvalidTransitionException.class,
                () -> stateMachine.transition(resource, ResourceState.DELETING));

        assertEquals(ResourceState.PROVISIONING, ex.getCurrentState());
        assertEquals(ResourceState.DELETING, ex.getAttemptedState());
    }

    @Test
    void invalidTransition_doesNotChangeResourceState() {
        assertThrows(InvalidTransitionException.class,
                () -> stateMachine.transition(resource, ResourceState.DELETING));

        assertEquals(ResourceState.PROVISIONING, resource.getState());
    }

    // -------------------------------------------------------------------------
    // Req 9.3 — event emission on successful transition
    // -------------------------------------------------------------------------

    @Test
    void transition_emitsEventWithCorrectResourceUrn() throws InvalidTransitionException {
        CapturingObserver observer = new CapturingObserver();
        stateMachine.addObserver(observer);

        stateMachine.transition(resource, ResourceState.ACTIVE);

        assertEquals(1, observer.received.size());
        assertEquals(urn, observer.received.get(0).resourceUrn());
    }

    @Test
    void transition_emitsEventWithCorrectPreviousState() throws InvalidTransitionException {
        CapturingObserver observer = new CapturingObserver();
        stateMachine.addObserver(observer);

        stateMachine.transition(resource, ResourceState.ACTIVE);

        assertEquals(ResourceState.PROVISIONING, observer.received.get(0).previousState());
    }

    @Test
    void transition_emitsEventWithCorrectNewState() throws InvalidTransitionException {
        CapturingObserver observer = new CapturingObserver();
        stateMachine.addObserver(observer);

        stateMachine.transition(resource, ResourceState.ACTIVE);

        assertEquals(ResourceState.ACTIVE, observer.received.get(0).newState());
    }

    @Test
    void transition_emitsEventWithNonZeroTimestamp() throws InvalidTransitionException {
        CapturingObserver observer = new CapturingObserver();
        stateMachine.addObserver(observer);

        stateMachine.transition(resource, ResourceState.ACTIVE);

        assertTrue(observer.received.get(0).timestamp() > 0);
    }

    @Test
    void invalidTransition_doesNotEmitEvent() {
        CapturingObserver observer = new CapturingObserver();
        stateMachine.addObserver(observer);

        assertThrows(InvalidTransitionException.class,
                () -> stateMachine.transition(resource, ResourceState.DELETING));

        assertTrue(observer.received.isEmpty());
    }

    // -------------------------------------------------------------------------
    // Req 9.6 — ordered transition history
    // -------------------------------------------------------------------------

    @Test
    void getHistory_returnsEmptyList_whenNoTransitionsOccurred() {
        List<StateTransitionEvent> history = stateMachine.getHistory(urn);

        assertTrue(history.isEmpty());
    }

    @Test
    void getHistory_returnsSingleEntry_afterOneTransition() throws InvalidTransitionException {
        stateMachine.transition(resource, ResourceState.ACTIVE);

        List<StateTransitionEvent> history = stateMachine.getHistory(urn);

        assertEquals(1, history.size());
    }

    @Test
    void getHistory_returnsEventsInChronologicalOrder() throws InvalidTransitionException {
        stateMachine.transition(resource, ResourceState.ACTIVE);
        stateMachine.transition(resource, ResourceState.DELETING);
        stateMachine.transition(resource, ResourceState.FAILED);

        List<StateTransitionEvent> history = stateMachine.getHistory(urn);

        assertEquals(3, history.size());
        assertEquals(ResourceState.PROVISIONING, history.get(0).previousState());
        assertEquals(ResourceState.ACTIVE,       history.get(0).newState());
        assertEquals(ResourceState.ACTIVE,        history.get(1).previousState());
        assertEquals(ResourceState.DELETING,      history.get(1).newState());
        assertEquals(ResourceState.DELETING,      history.get(2).previousState());
        assertEquals(ResourceState.FAILED,        history.get(2).newState());
    }

    @Test
    void getHistory_isIsolatedPerResource() throws InvalidTransitionException {
        Organization org = new Organization("org-1", "Test Org");
        Account account = new Account("acc-1", "org-1", "standard");
        URN otherUrn = new URN("org-1", "acc-1", "instance", "res-2");
        TestResource otherResource = new TestResource(otherUrn, org, account);

        stateMachine.transition(resource, ResourceState.ACTIVE);
        stateMachine.transition(otherResource, ResourceState.FAILED);

        assertEquals(1, stateMachine.getHistory(urn).size());
        assertEquals(1, stateMachine.getHistory(otherUrn).size());
        assertEquals(ResourceState.ACTIVE,  stateMachine.getHistory(urn).get(0).newState());
        assertEquals(ResourceState.FAILED, stateMachine.getHistory(otherUrn).get(0).newState());
    }

    // -------------------------------------------------------------------------
    // Req 9.8 — observer notification
    // -------------------------------------------------------------------------

    @Test
    void multipleObservers_areAllNotifiedOnTransition() throws InvalidTransitionException {
        CapturingObserver first = new CapturingObserver();
        CapturingObserver second = new CapturingObserver();
        stateMachine.addObserver(first);
        stateMachine.addObserver(second);

        stateMachine.transition(resource, ResourceState.ACTIVE);

        assertEquals(1, first.received.size());
        assertEquals(1, second.received.size());
    }

    @Test
    void observer_receivesEventsForEverySuccessfulTransition() throws InvalidTransitionException {
        CapturingObserver observer = new CapturingObserver();
        stateMachine.addObserver(observer);

        stateMachine.transition(resource, ResourceState.ACTIVE);
        stateMachine.transition(resource, ResourceState.DELETING);

        assertEquals(2, observer.received.size());
    }

    @Test
    void observer_addedAfterTransition_doesNotReceivePastEvents() throws InvalidTransitionException {
        stateMachine.transition(resource, ResourceState.ACTIVE);

        CapturingObserver lateObserver = new CapturingObserver();
        stateMachine.addObserver(lateObserver);

        stateMachine.transition(resource, ResourceState.DELETING);

        assertEquals(1, lateObserver.received.size());
        assertEquals(ResourceState.DELETING, lateObserver.received.get(0).newState());
    }
}
