package com.mycloud.compute.api;

import com.mycloud.compute.instance.InstanceAggregate;
import com.mycloud.compute.instance.InstanceId;
import com.mycloud.compute.instance.InstanceSummary;
import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.repository.InstanceRepository;
import com.mycloud.core.identity.Principal;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Command (GoF) that encapsulates the DescribeInstances operation.
 *
 * <p>Returns instance summaries filtered by any combination of:
 * <ul>
 *   <li>Instance IDs (O(1) lookup per ID via repository hash map)</li>
 *   <li>Tags (key-value pairs that must all be present)</li>
 *   <li>States</li>
 *   <li>VPC ID</li>
 * </ul>
 *
 * <p>When no filters are provided, returns all instances for the caller's account.
 *
 * <p>Requirements: 11.7, NF-1.1, NF-1.2, NF-1.3
 */
public final class DescribeInstancesCommand implements ComputeCommand<List<InstanceSummary>> {

    private final List<String> instanceIds;
    private final Map<String, String> tagFilters;
    private final Set<InstanceState> stateFilters;
    private final String vpcId;
    private final InstanceRepository instanceRepository;
    private final CommandContext context;

    public DescribeInstancesCommand(List<String> instanceIds,
                                    Map<String, String> tagFilters,
                                    Set<InstanceState> stateFilters,
                                    String vpcId,
                                    InstanceRepository instanceRepository,
                                    Principal principal) {
        this.instanceIds = instanceIds != null ? List.copyOf(instanceIds) : List.of();
        this.tagFilters = tagFilters != null ? Map.copyOf(tagFilters) : Map.of();
        this.stateFilters = stateFilters != null ? Set.copyOf(stateFilters) : Set.of();
        this.vpcId = vpcId;
        this.instanceRepository = Objects.requireNonNull(instanceRepository, "instanceRepository must not be null");
        this.context = CommandContext.of(
                Objects.requireNonNull(principal, "principal must not be null"),
                Map.of(
                        "instanceIds", this.instanceIds,
                        "tagFilters", this.tagFilters,
                        "stateFilters", this.stateFilters
                ));
    }

    @Override
    public String actionName() { return "DescribeInstances"; }

    /**
     * Returns filtered instance summaries.
     * Uses O(1) lookup when instanceIds are specified; otherwise scans with efficient filters.
     *
     * @return list of matching instance summaries
     */
    @Override
    public List<InstanceSummary> execute() {
        List<InstanceAggregate> candidates = resolveCandidates();

        return candidates.stream()
                .filter(this::matchesAllFilters)
                .map(InstanceAggregate::toSummary)
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public CommandContext getContext() { return context; }

    private List<InstanceAggregate> resolveCandidates() {
        if (!instanceIds.isEmpty()) {
            List<InstanceAggregate> found = new ArrayList<>();
            for (String id : instanceIds) {
                instanceRepository.findById(InstanceId.of(id)).ifPresent(found::add);
            }
            return found;
        }
        if (vpcId != null) {
            return instanceRepository.findByVpcId(vpcId);
        }
        if (stateFilters.size() == 1) {
            return instanceRepository.findByState(stateFilters.iterator().next());
        }
        if (!tagFilters.isEmpty()) {
            return instanceRepository.findByTags(tagFilters);
        }
        return instanceRepository.findByTags(Map.of());
    }

    private boolean matchesAllFilters(InstanceAggregate instance) {
        if (!stateFilters.isEmpty() && !stateFilters.contains(instance.getState())) {
            return false;
        }
        if (vpcId != null && !vpcId.equals(instance.getVpcId())) {
            return false;
        }
        if (!tagFilters.isEmpty()
                && !instance.getTags().entrySet().containsAll(tagFilters.entrySet())) {
            return false;
        }
        return true;
    }
}
