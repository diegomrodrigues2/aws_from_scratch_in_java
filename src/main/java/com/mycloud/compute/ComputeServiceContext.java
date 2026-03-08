package com.mycloud.compute;

import com.mycloud.compute.agent.HostAgent;
import com.mycloud.compute.api.ComputeAPI;
import com.mycloud.compute.health.HealthMonitor;
import com.mycloud.compute.lifecycle.InstanceStateMachine;
import com.mycloud.compute.metering.MeteringService;
import com.mycloud.compute.orchestration.Orchestrator;
import com.mycloud.compute.repository.InstanceRepository;

import java.util.List;

/**
 * Holds all wired compute service components created by {@link ComputeServiceFactory}.
 */
public record ComputeServiceContext(
        Orchestrator orchestrator,
        InstanceStateMachine stateMachine,
        MeteringService meteringService,
        HealthMonitor healthMonitor,
        ComputeAPI computeAPI,
        List<HostAgent> hostAgents,
        InstanceRepository instanceRepository
) {}
