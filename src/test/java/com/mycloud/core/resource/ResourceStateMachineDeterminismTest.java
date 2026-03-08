package com.mycloud.core.resource;

import com.mycloud.core.identity.Account;
import com.mycloud.core.identity.Organization;
import com.mycloud.core.identity.URN;
import com.mycloud.core.repository.InMemoryResourceStateRepository;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Property-based test for the StateMachine determinism property.
 *
 * <p><b>Validates: Requirement 9.7</b>
 *
 * <p>Property 5: Determinism — for every valid sequence of state transitions applied to a
 * CloudResource, the final state is deterministic and consistent with the last transition applied.
 *
 * <p>Specifically:
 * <ol>
 *   <li>The final state equals the target of the last transition in the sequence.</li>
 *   <li>Two independent {@link ResourceStateMachine} instances given the same sequence reach
 *       the same final state.</li>
 *   <li>The transition history records all transitions in order.</li>
 * </ol>
 */
class ResourceStateMachineDeterminismTest {

    private static final int SAMPLE_SIZE = 500;
    private static final long SEED = 99L;

    // All valid transition paths starting from PROVISIONING (the mandatory initial state).
    // Each inner list is a sequence of target states to apply in order.
    private static final List<List<ResourceState>> ALL_VALID_PATHS = buildAllValidPaths();

    // -------------------------------------------------------------------------
    // Property test
    // -------------------------------------------------------------------------

    @Test
    void finalStateIsDeterministicForAllValidTransitionSequences() {
        // Verify the property for every enumerated valid path
        for (List<ResourceState> path : ALL_VALID_PATHS) {
            assertDeterminismProperty(path);
        }
    }

    @Test
    void finalStateIsDeterministicForRandomlySelectedValidPaths() {
        // Verify the property for a large random sample of valid paths
        Random random = new Random(SEED);
        for (int i = 0; i < SAMPLE_SIZE; i++) {
            List<ResourceState> path = pickRandomPath(random);
            assertDeterminismProperty(path);
        }
    }

    // -------------------------------------------------------------------------
    // Core property assertion
    // -------------------------------------------------------------------------

    /**
     * Asserts Property 5 for a given transition sequence:
     * <ul>
     *   <li>machine1.finalState == last target in sequence</li>
     *   <li>machine2.finalState == machine1.finalState (two independent machines agree)</li>
     *   <li>history size == sequence length</li>
     * </ul>
     */
    private void assertDeterminismProperty(List<ResourceState> targetSequence) {
        URN urn = buildUrn(targetSequence);
        Organization org = new Organization("org-1", "Test Org");
        Account account = new Account("acc-1", "org-1", "standard");

        TestCloudResource resource1 = new TestCloudResource(urn, org, account);
        TestCloudResource resource2 = new TestCloudResource(urn, org, account);

        ResourceStateMachine machine1 = newMachine();
        ResourceStateMachine machine2 = newMachine();

        applySequence(machine1, resource1, targetSequence);
        applySequence(machine2, resource2, targetSequence);

        ResourceState expectedFinalState = targetSequence.get(targetSequence.size() - 1);

        assertEquals(expectedFinalState, resource1.getState(),
                "machine1 final state must equal last transition target for path: " + targetSequence);

        assertEquals(expectedFinalState, resource2.getState(),
                "machine2 final state must equal last transition target for path: " + targetSequence);

        assertEquals(resource1.getState(), resource2.getState(),
                "Two independent machines must reach the same final state for path: " + targetSequence);

        List<StateTransitionEvent> history1 = machine1.getHistory(urn);
        assertEquals(targetSequence.size(), history1.size(),
                "History must record every transition for path: " + targetSequence);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /** Applies each target state in the sequence to the resource via the machine. */
    private void applySequence(ResourceStateMachine machine,
                                TestCloudResource resource,
                                List<ResourceState> targetSequence) {
        for (ResourceState target : targetSequence) {
            try {
                machine.transition(resource, target);
            } catch (InvalidTransitionException e) {
                fail("Unexpected InvalidTransitionException for a known-valid path "
                        + targetSequence + " at target " + target + ": " + e.getMessage());
            }
        }
    }

    /** Creates a fresh machine backed by its own in-memory repository. */
    private ResourceStateMachine newMachine() {
        return new ResourceStateMachine(new InMemoryResourceStateRepository());
    }

    /**
     * Builds a URN that encodes the path so each path gets a unique resource identity,
     * keeping histories isolated between test iterations.
     */
    private URN buildUrn(List<ResourceState> path) {
        return new URN("org-1", "acc-1", "test-resource", "res-" + path.hashCode());
    }

    /** Picks one of the enumerated valid paths at random. */
    private List<ResourceState> pickRandomPath(Random random) {
        return ALL_VALID_PATHS.get(random.nextInt(ALL_VALID_PATHS.size()));
    }

    // -------------------------------------------------------------------------
    // Valid path enumeration
    // -------------------------------------------------------------------------

    /**
     * Enumerates all valid transition paths starting from PROVISIONING.
     *
     * <p>Valid transitions (Req 9.2):
     * <pre>
     *   PROVISIONING → ACTIVE
     *   PROVISIONING → FAILED
     *   ACTIVE       → DELETING
     *   ACTIVE       → FAILED
     *   DELETING     → FAILED
     * </pre>
     *
     * <p>All resources start at PROVISIONING (Req 9.5), so paths begin from there.
     * Each list represents the sequence of target states to apply in order.
     */
    private static List<List<ResourceState>> buildAllValidPaths() {
        List<List<ResourceState>> paths = new ArrayList<>();

        // Length-1 paths from PROVISIONING
        paths.add(List.of(ResourceState.ACTIVE));
        paths.add(List.of(ResourceState.FAILED));

        // Length-2 paths through ACTIVE
        paths.add(List.of(ResourceState.ACTIVE, ResourceState.DELETING));
        paths.add(List.of(ResourceState.ACTIVE, ResourceState.FAILED));

        // Length-3 path through ACTIVE → DELETING → FAILED
        paths.add(List.of(ResourceState.ACTIVE, ResourceState.DELETING, ResourceState.FAILED));

        return List.copyOf(paths);
    }

    // -------------------------------------------------------------------------
    // Minimal concrete CloudResource for testing
    // -------------------------------------------------------------------------

    /** Minimal concrete subclass of {@link CloudResource} used only in tests. */
    private static final class TestCloudResource extends CloudResource {
        TestCloudResource(URN urn, Organization organization, Account account) {
            super(urn, organization, account);
        }
    }
}
