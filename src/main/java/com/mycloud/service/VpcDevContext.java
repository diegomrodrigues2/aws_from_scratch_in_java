package com.mycloud.service;

import com.mycloud.compute.agent.HostAgent;
import com.mycloud.compute.agent.InMemoryVxlanTransport;
import com.mycloud.compute.vmm.VMMProvider;
import com.mycloud.gateway.filters.VpcEnforcementFilter;
import com.mycloud.vpc.control.MappingService;
import com.mycloud.vpc.data.FlowLogger;
import com.mycloud.vpc.data.PacketPipeline;
import com.mycloud.vpc.intent.VpcService;
import com.mycloud.vpc.repository.AttachmentRepository;
import com.mycloud.vpc.repository.RouteDomainRepository;
import com.mycloud.vpc.repository.SecurityGroupRepository;
import com.mycloud.vpc.repository.SubnetRepository;
import com.mycloud.vpc.repository.VirtualNetworkRepository;

/**
 * Contexto criado pelo {@link VpcDevSeedService} com todos os componentes VPC
 * instanciados para o ambiente de desenvolvimento.
 */
public record VpcDevContext(
        VMMProvider            vmmProvider,
        HostAgent              hostAgent,
        InMemoryVxlanTransport vxlanTransport,
        PacketPipeline         pipeline,
        FlowLogger             flowLogger,
        VpcEnforcementFilter   enforcementFilter,
        AttachmentRepository   attachmentRepository,
        VirtualNetworkRepository virtualNetworkRepository,
        SubnetRepository       subnetRepository,
        SecurityGroupRepository securityGroupRepository,
        RouteDomainRepository  routeDomainRepository,
        MappingService         mappingService,
        VpcService             vpcService,
        String                 ipApp,
        String                 ipDb,
        int                    vni
) {}
