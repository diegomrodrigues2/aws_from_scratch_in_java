package com.mycloud.vpc.intent;

import com.mycloud.core.identity.Principal;
import com.mycloud.lock.LockManager;
import com.mycloud.lock.LockResult;
import com.mycloud.security.iam.PolicyEnforcementPoint;
import com.mycloud.vpc.control.MappingService;
import com.mycloud.vpc.control.RuleCompiler;
import com.mycloud.vpc.control.TopologyEvent;
import com.mycloud.vpc.control.TopologyEvent.EventType;
import com.mycloud.vpc.control.TopologyEventObserver;
import com.mycloud.vpc.repository.AttachmentRepository;
import com.mycloud.vpc.repository.NetworkAclRepository;
import com.mycloud.vpc.repository.RouteDomainRepository;
import com.mycloud.vpc.repository.SecurityGroupRepository;
import com.mycloud.vpc.repository.SubnetRepository;
import com.mycloud.vpc.repository.VirtualNetworkRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Facade for the Intent Plane.
 * Coordinates creation, validation, and deletion of network topology entities.
 *
 * <p>Requirements: 1.1–1.9, 2.1–2.8, 3.1–3.9, 4.1–4.7, 5.1–5.6, 6.1–6.5, 10.5
 */
public class VpcService {

    private static final int VNI_MIN = 1;
    private static final int VNI_MAX = 16_777_215;
    private static final String VNI_LOCK_KEY = "vpc:vni-allocation";
    private static final long VNI_LOCK_DURATION_MS = 5_000L;

    private final VirtualNetworkRepository virtualNetworkRepository;
    private final SubnetRepository subnetRepository;
    private final AttachmentRepository attachmentRepository;
    private final RouteDomainRepository routeDomainRepository;
    private final SecurityGroupRepository securityGroupRepository;
    private final NetworkAclRepository networkAclRepository;
    private final LockManager lockManager;
    private final MappingService mappingService; // nullable
    private RuleCompiler ruleCompiler; // nullable, set via setter
    private PolicyEnforcementPoint pep; // nullable — skips enforcement when null
    private final List<TopologyEventObserver> topologyObservers = new CopyOnWriteArrayList<>();

    /** Convenience constructor — no MappingService wired (existing tests use this). */
    public VpcService(
            VirtualNetworkRepository virtualNetworkRepository,
            SubnetRepository subnetRepository,
            AttachmentRepository attachmentRepository,
            RouteDomainRepository routeDomainRepository,
            SecurityGroupRepository securityGroupRepository,
            NetworkAclRepository networkAclRepository,
            LockManager lockManager) {
        this(virtualNetworkRepository, subnetRepository, attachmentRepository,
                routeDomainRepository, securityGroupRepository, networkAclRepository,
                lockManager, null);
    }

    /** Full constructor — wires MappingService for overlay mapping on Attachment lifecycle. */
    public VpcService(
            VirtualNetworkRepository virtualNetworkRepository,
            SubnetRepository subnetRepository,
            AttachmentRepository attachmentRepository,
            RouteDomainRepository routeDomainRepository,
            SecurityGroupRepository securityGroupRepository,
            NetworkAclRepository networkAclRepository,
            LockManager lockManager,
            MappingService mappingService) {
        this.virtualNetworkRepository = virtualNetworkRepository;
        this.subnetRepository = subnetRepository;
        this.attachmentRepository = attachmentRepository;
        this.routeDomainRepository = routeDomainRepository;
        this.securityGroupRepository = securityGroupRepository;
        this.networkAclRepository = networkAclRepository;
        this.lockManager = lockManager;
        this.mappingService = mappingService;
    }

    public void setRuleCompiler(RuleCompiler ruleCompiler) {
        this.ruleCompiler = ruleCompiler;
    }

    /**
     * Wires the PolicyEnforcementPoint for IAM authorization checks.
     * When null (default), authorization is skipped — useful for internal and test callers.
     */
    public void setPolicyEnforcementPoint(PolicyEnforcementPoint pep) {
        this.pep = pep;
    }

    /** Registers an observer to receive topology change events. */
    public void addTopologyObserver(TopologyEventObserver observer) {
        topologyObservers.add(observer);
    }

    /** Removes a previously registered topology observer. */
    public void removeTopologyObserver(TopologyEventObserver observer) {
        topologyObservers.remove(observer);
    }

    // --- VirtualNetwork ---

    /**
     * Creates a new VirtualNetwork with the given CIDR block.
     *
     * <p>Validates that the CIDR is RFC 1918 and has a prefix length between /16 and /28.
     * Allocates a unique VNI atomically via LockManager. Auto-creates a default RouteDomain
     * (with LOCAL route), default SecurityGroup, and default NetworkAcl.
     *
     * @param accountId the tenant account identifier
     * @param cidr      the CIDR block (e.g. "10.0.0.0/16"); must be RFC 1918, /16–/28
     * @param region    the region where the network is provisioned
     * @return the created VirtualNetwork
     * @throws IllegalArgumentException if the CIDR is invalid, not RFC 1918, or prefix out of range
     * @throws IllegalStateException    if VNI allocation fails (lock contention or exhaustion)
     */
    public VirtualNetwork createVirtualNetwork(String accountId, String cidr, String region) {
        CidrBlock cidrBlock = CidrBlock.parse(cidr);

        if (!cidrBlock.isRfc1918()) {
            throw new IllegalArgumentException(
                    "CIDR '" + cidr + "' is not within RFC 1918 private ranges "
                    + "(10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16)");
        }
        if (!cidrBlock.hasValidPrefixLength()) {
            throw new IllegalArgumentException(
                    "CIDR '" + cidr + "' has invalid prefix length /" + cidrBlock.prefixLength()
                    + "; must be between /16 and /28");
        }

        String holderId = "vpc-service-" + UUID.randomUUID();
        LockResult lockResult = lockManager.acquire(VNI_LOCK_KEY, holderId, VNI_LOCK_DURATION_MS);
        if (!lockResult.acquired()) {
            throw new IllegalStateException("Failed to acquire VNI allocation lock: " + lockResult.reason());
        }

        int vni;
        try {
            vni = allocateVni();
        } finally {
            lockManager.release(VNI_LOCK_KEY, holderId);
        }

        long now = System.currentTimeMillis();
        String vnId = UUID.randomUUID().toString();
        String rdId = UUID.randomUUID().toString();
        String sgId = UUID.randomUUID().toString();
        String naclId = UUID.randomUUID().toString();

        // Default RouteDomain with LOCAL route for the VN CIDR
        RouteEntry localRoute = new RouteEntry(cidrBlock, new NextHopIntent(NextHopType.LOCAL, null));
        RouteDomain defaultRd = new RouteDomain(rdId, vnId, List.of(localRoute), true, now);

        // Default SecurityGroup — empty rules
        SecurityGroup defaultSg = new SecurityGroup(
                sgId, vnId, "default", "Default security group", List.of(), List.of(), true, now);

        // Default NetworkAcl — ALLOW ALL with catch-all DENY
        CidrBlock allCidr = CidrBlock.parse("0.0.0.0/0");
        NetworkAclRule allowIngress = new NetworkAclRule(
                100, RuleDirection.INGRESS, "-1", 0, 65535, allCidr, RuleAction.ALLOW);
        NetworkAclRule denyIngress = new NetworkAclRule(
                32767, RuleDirection.INGRESS, "-1", 0, 65535, allCidr, RuleAction.DENY);
        NetworkAclRule allowEgress = new NetworkAclRule(
                100, RuleDirection.EGRESS, "-1", 0, 65535, allCidr, RuleAction.ALLOW);
        NetworkAclRule denyEgress = new NetworkAclRule(
                32767, RuleDirection.EGRESS, "-1", 0, 65535, allCidr, RuleAction.DENY);
        NetworkAcl defaultNacl = new NetworkAcl(
                naclId, vnId,
                List.of(allowIngress, denyIngress),
                List.of(allowEgress, denyEgress),
                true, now);

        VirtualNetwork vn = new VirtualNetwork(vnId, accountId, vni, cidrBlock, rdId, sgId, naclId, region, now);

        routeDomainRepository.save(defaultRd);
        securityGroupRepository.save(defaultSg);
        networkAclRepository.save(defaultNacl);
        virtualNetworkRepository.save(vn);

        return vn;
    }

    /**
     * Deletes a VirtualNetwork and its default resources.
     *
     * <p>Rejects deletion if any Subnets, Attachments, or custom RouteDomains still exist
     * within the network. The default RouteDomain, SecurityGroup, and NetworkAcl are removed
     * automatically as part of the deletion.
     *
     * @param virtualNetworkId the identifier of the VirtualNetwork to delete
     * @throws IllegalArgumentException if the VirtualNetwork does not exist
     * @throws IllegalStateException    if dependent resources (Subnets, Attachments, or custom
     *                                  RouteDomains) still exist
     */
    public void deleteVirtualNetwork(String virtualNetworkId) {
        VirtualNetwork vn = virtualNetworkRepository.findById(virtualNetworkId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "VirtualNetwork not found: " + virtualNetworkId));

        // Check for dependent Subnets
        List<Subnet> subnets = subnetRepository.findByVirtualNetworkId(virtualNetworkId);
        if (!subnets.isEmpty()) {
            List<String> subnetIds = subnets.stream().map(Subnet::subnetId).toList();
            throw new IllegalStateException(
                    "Cannot delete VirtualNetwork '" + virtualNetworkId
                    + "': dependent Subnets must be removed first: " + subnetIds);
        }

        // Check for dependent Attachments
        List<Attachment> attachments = attachmentRepository.findByVirtualNetworkId(virtualNetworkId);
        if (!attachments.isEmpty()) {
            List<String> attachmentIds = attachments.stream().map(Attachment::attachmentId).toList();
            throw new IllegalStateException(
                    "Cannot delete VirtualNetwork '" + virtualNetworkId
                    + "': dependent Attachments must be removed first: " + attachmentIds);
        }

        // Check for custom RouteDomains (filter out the default one)
        List<RouteDomain> customRouteDomains = routeDomainRepository
                .findByVirtualNetworkId(virtualNetworkId)
                .stream()
                .filter(rd -> !rd.isDefault())
                .toList();
        if (!customRouteDomains.isEmpty()) {
            List<String> rdIds = customRouteDomains.stream().map(RouteDomain::routeDomainId).toList();
            throw new IllegalStateException(
                    "Cannot delete VirtualNetwork '" + virtualNetworkId
                    + "': custom RouteDomains must be removed first: " + rdIds);
        }

        // All checks passed — delete default resources then the VirtualNetwork itself
        routeDomainRepository.delete(vn.defaultRouteDomainId());
        securityGroupRepository.delete(vn.defaultSecurityGroupId());
        networkAclRepository.delete(vn.defaultNetworkAclId());
        virtualNetworkRepository.delete(virtualNetworkId);
    }

    // --- Subnet ---

    public Subnet createSubnet(String virtualNetworkId, String cidr, String az) {
        VirtualNetwork vn = virtualNetworkRepository.findById(virtualNetworkId)
                .orElseThrow(() -> new IllegalArgumentException("VirtualNetwork not found: " + virtualNetworkId));
        return createSubnet(virtualNetworkId, cidr, az, vn.defaultRouteDomainId(), vn.defaultNetworkAclId());
    }

    public Subnet createSubnet(String virtualNetworkId, String cidr, String az,
                               String routeDomainId, String networkAclId) {
        VirtualNetwork vn = virtualNetworkRepository.findById(virtualNetworkId)
                .orElseThrow(() -> new IllegalArgumentException("VirtualNetwork not found: " + virtualNetworkId));

        CidrBlock subnetCidr = CidrBlock.parse(cidr);

        if (!subnetCidr.isContainedIn(vn.cidrBlock())) {
            throw new IllegalArgumentException(
                    "Subnet CIDR " + cidr + " is not contained within VirtualNetwork CIDR " + vn.cidrBlock().cidr());
        }

        for (Subnet existing : subnetRepository.findByVirtualNetworkId(virtualNetworkId)) {
            if (subnetCidr.overlaps(existing.cidrBlock())) {
                throw new IllegalArgumentException(
                        "Subnet CIDR " + cidr + " overlaps with existing subnet " + existing.subnetId()
                        + " (" + existing.cidrBlock().cidr() + ")");
            }
        }

        routeDomainRepository.findById(routeDomainId)
                .orElseThrow(() -> new IllegalArgumentException("RouteDomain not found: " + routeDomainId));

        networkAclRepository.findById(networkAclId)
                .orElseThrow(() -> new IllegalArgumentException("NetworkAcl not found: " + networkAclId));

        String subnetId = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();
        Subnet subnet = new Subnet(subnetId, virtualNetworkId, subnetCidr, az, routeDomainId, networkAclId, now);
        subnetRepository.save(subnet);
        return subnet;
    }

    public void deleteSubnet(String subnetId) {
        if (subnetRepository.findById(subnetId).isEmpty()) {
            throw new IllegalArgumentException("Subnet not found: " + subnetId);
        }

        List<Attachment> activeAttachments = attachmentRepository.findBySubnetId(subnetId);
        if (!activeAttachments.isEmpty()) {
            String attachmentIds = activeAttachments.stream()
                    .map(Attachment::attachmentId)
                    .collect(java.util.stream.Collectors.joining(", "));
            throw new IllegalStateException(
                    "Cannot delete subnet " + subnetId + ": active attachments exist: " + attachmentIds);
        }

        subnetRepository.delete(subnetId);
    }

    // --- Attachment ---

    public Attachment createAttachment(String subnetId, List<String> securityGroupIds,
                                       boolean isPrimary) {
        Subnet subnet = subnetRepository.findById(subnetId)
                .orElseThrow(() -> new IllegalArgumentException("Subnet not found: " + subnetId));

        VirtualNetwork vn = virtualNetworkRepository.findById(subnet.virtualNetworkId())
                .orElseThrow(() -> new IllegalArgumentException(
                        "VirtualNetwork not found: " + subnet.virtualNetworkId()));

        List<String> resolvedSgIds = (securityGroupIds == null || securityGroupIds.isEmpty())
                ? List.of(vn.defaultSecurityGroupId())
                : securityGroupIds;

        // Allocate IP: skip network (+0), gateway (+1), DNS (+2), reserved (+3), broadcast (last)
        CidrBlock cidr = subnet.cidrBlock();
        int firstUsable = cidr.networkAddress() + 4;
        int broadcast = cidr.broadcastAddress();
        String allocatedIp = null;
        for (int ip = firstUsable; ip < broadcast; ip++) {
            String candidate = CidrBlock.intToIp(ip);
            if (!attachmentRepository.existsByIpInSubnet(subnetId, candidate)) {
                allocatedIp = candidate;
                break;
            }
        }
        if (allocatedIp == null) {
            throw new IllegalStateException("No available IP addresses in subnet: " + subnetId);
        }

        // Generate MAC: 02:XX:XX:XX:XX:XX (locally administered, unicast)
        Random random = new Random();
        byte[] macBytes = new byte[5];
        random.nextBytes(macBytes);
        String macAddress = String.format("02:%02x:%02x:%02x:%02x:%02x",
                macBytes[0] & 0xFF, macBytes[1] & 0xFF, macBytes[2] & 0xFF,
                macBytes[3] & 0xFF, macBytes[4] & 0xFF);

        String attachmentId = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();
        Attachment attachment = new Attachment(
                attachmentId, subnetId, vn.virtualNetworkId(), subnet.availabilityZone(),
                allocatedIp, macAddress, resolvedSgIds, isPrimary, null, now);
        attachmentRepository.save(attachment);

        if (mappingService != null) {
            mappingService.register(vn.vni(), allocatedIp, "local");
        }

        if (ruleCompiler != null) {
            ruleCompiler.compile(attachment);
        }

        emitTopologyEvent(new TopologyEvent(EventType.ATTACHMENT_CREATED, attachmentId, now));

        return attachment;
    }

    public void deleteAttachment(String attachmentId) {
        Attachment att = attachmentRepository.findById(attachmentId)
                .orElseThrow(() -> new IllegalArgumentException("Attachment not found: " + attachmentId));
        attachmentRepository.delete(attachmentId);

        if (mappingService != null) {
            VirtualNetwork vn = virtualNetworkRepository.findById(att.virtualNetworkId()).orElse(null);
            if (vn != null) {
                mappingService.deregister(vn.vni(), att.privateIpAddress());
            }
        }

        emitTopologyEvent(new TopologyEvent(EventType.ATTACHMENT_REMOVED, attachmentId,
                System.currentTimeMillis()));
    }

    public Attachment attachToWorkload(String attachmentId, String workloadId) {
        Attachment attachment = attachmentRepository.findById(attachmentId)
                .orElseThrow(() -> new IllegalArgumentException("Attachment not found: " + attachmentId));

        if (attachment.workloadId() != null && !attachment.workloadId().equals(workloadId)) {
            throw new IllegalStateException(
                    "Attachment is already attached to workload: " + attachment.workloadId());
        }

        Attachment updated = new Attachment(
                attachment.attachmentId(), attachment.subnetId(), attachment.virtualNetworkId(),
                attachment.availabilityZone(), attachment.privateIpAddress(), attachment.macAddress(),
                attachment.securityGroupIds(), attachment.isPrimary(), workloadId, attachment.createdAt());
        attachmentRepository.save(updated);
        return updated;
    }

    public Attachment detachFromWorkload(String attachmentId) {
        Attachment attachment = attachmentRepository.findById(attachmentId)
                .orElseThrow(() -> new IllegalArgumentException("Attachment not found: " + attachmentId));

        Attachment updated = new Attachment(
                attachment.attachmentId(), attachment.subnetId(), attachment.virtualNetworkId(),
                attachment.availabilityZone(), attachment.privateIpAddress(), attachment.macAddress(),
                attachment.securityGroupIds(), attachment.isPrimary(), null, attachment.createdAt());
        attachmentRepository.save(updated);
        return updated;
    }

    // --- RouteDomain ---

    /**
     * Creates a new (non-default) RouteDomain for the given VirtualNetwork.
     *
     * @param virtualNetworkId the owning VirtualNetwork
     * @return the newly created RouteDomain with an empty route list
     * @throws IllegalArgumentException if the VirtualNetwork does not exist
     */
    public RouteDomain createRouteDomain(String virtualNetworkId) {
        virtualNetworkRepository.findById(virtualNetworkId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "VirtualNetwork not found: " + virtualNetworkId));

        String rdId = UUID.randomUUID().toString();
        RouteDomain rd = new RouteDomain(rdId, virtualNetworkId, new ArrayList<>(), false,
                System.currentTimeMillis());
        routeDomainRepository.save(rd);
        return rd;
    }

    /**
     * Adds or replaces a route in the given RouteDomain.
     *
     * <p>If a route with the same {@code destinationCidr} already exists and it is the LOCAL
     * route (type LOCAL and CIDR matches the VirtualNetwork CIDR), the operation is rejected.
     * Otherwise the existing route with the same prefix is replaced, or the new route is appended.
     *
     * @param routeDomainId   the target RouteDomain
     * @param destinationCidr the destination CIDR for the route
     * @param nextHop         the next-hop intent
     * @throws IllegalArgumentException if the RouteDomain does not exist
     * @throws IllegalStateException    if the route being replaced is the immutable LOCAL route
     */
    public void addRoute(String routeDomainId, String destinationCidr, NextHopIntent nextHop) {
        RouteDomain rd = routeDomainRepository.findById(routeDomainId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "RouteDomain not found: " + routeDomainId));

        CidrBlock.parse(destinationCidr); // validate CIDR format early

        VirtualNetwork vn = virtualNetworkRepository.findById(rd.virtualNetworkId())
                .orElseThrow(() -> new IllegalArgumentException(
                        "VirtualNetwork not found: " + rd.virtualNetworkId()));

        // Protect the LOCAL route: reject if the existing route with this CIDR is LOCAL
        rd.routes().stream()
                .filter(r -> r.destinationCidr().cidr().equals(destinationCidr))
                .filter(r -> r.nextHop().type() == NextHopType.LOCAL
                        && r.destinationCidr().cidr().equals(vn.cidrBlock().cidr()))
                .findFirst()
                .ifPresent(r -> {
                    throw new IllegalStateException(
                            "Cannot modify the LOCAL route for VN CIDR: " + destinationCidr);
                });

        List<RouteEntry> updatedRoutes = new ArrayList<>(rd.routes());
        updatedRoutes.removeIf(r -> r.destinationCidr().cidr().equals(destinationCidr));
        updatedRoutes.add(new RouteEntry(CidrBlock.parse(destinationCidr), nextHop));

        RouteDomain updated = new RouteDomain(rd.routeDomainId(), rd.virtualNetworkId(),
                updatedRoutes, rd.isDefault(), rd.createdAt());
        routeDomainRepository.save(updated);

        if (ruleCompiler != null) {
            ruleCompiler.recompileForRouteDomain(routeDomainId);
        }
    }

    /**
     * Removes a route from the given RouteDomain.
     *
     * <p>The immutable LOCAL route (type LOCAL, CIDR == VirtualNetwork CIDR) cannot be removed.
     *
     * @param routeDomainId   the target RouteDomain
     * @param destinationCidr the CIDR of the route to remove
     * @throws IllegalArgumentException if the RouteDomain does not exist or the route is not found
     * @throws IllegalStateException    if the route is the immutable LOCAL route
     */
    public void removeRoute(String routeDomainId, String destinationCidr) {
        RouteDomain rd = routeDomainRepository.findById(routeDomainId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "RouteDomain not found: " + routeDomainId));

        RouteEntry target = rd.routes().stream()
                .filter(r -> r.destinationCidr().cidr().equals(destinationCidr))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "Route not found: " + destinationCidr));

        VirtualNetwork vn = virtualNetworkRepository.findById(rd.virtualNetworkId())
                .orElseThrow(() -> new IllegalArgumentException(
                        "VirtualNetwork not found: " + rd.virtualNetworkId()));

        if (target.nextHop().type() == NextHopType.LOCAL
                && target.destinationCidr().cidr().equals(vn.cidrBlock().cidr())) {
            throw new IllegalStateException(
                    "Cannot remove the LOCAL route for VN CIDR: " + destinationCidr);
        }

        List<RouteEntry> updatedRoutes = new ArrayList<>(rd.routes());
        updatedRoutes.removeIf(r -> r.destinationCidr().cidr().equals(destinationCidr));

        RouteDomain updated = new RouteDomain(rd.routeDomainId(), rd.virtualNetworkId(),
                updatedRoutes, rd.isDefault(), rd.createdAt());
        routeDomainRepository.save(updated);

        if (ruleCompiler != null) {
            ruleCompiler.recompileForRouteDomain(routeDomainId);
        }
    }

    /**
     * Associates a Subnet with a different RouteDomain.
     *
     * <p>Both the Subnet and the RouteDomain must belong to the same VirtualNetwork.
     *
     * @param subnetId      the Subnet to reassociate
     * @param routeDomainId the target RouteDomain
     * @throws IllegalArgumentException if the Subnet or RouteDomain does not exist, or they
     *                                  belong to different VirtualNetworks
     */
    public void associateSubnetToRouteDomain(String subnetId, String routeDomainId) {
        Subnet subnet = subnetRepository.findById(subnetId)
                .orElseThrow(() -> new IllegalArgumentException("Subnet not found: " + subnetId));

        RouteDomain rd = routeDomainRepository.findById(routeDomainId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "RouteDomain not found: " + routeDomainId));

        if (!subnet.virtualNetworkId().equals(rd.virtualNetworkId())) {
            throw new IllegalArgumentException(
                    "RouteDomain '" + routeDomainId + "' does not belong to the same VirtualNetwork"
                    + " as Subnet '" + subnetId + "'");
        }

        Subnet updated = new Subnet(subnet.subnetId(), subnet.virtualNetworkId(), subnet.cidrBlock(),
                subnet.availabilityZone(), routeDomainId, subnet.networkAclId(), subnet.createdAt());
        subnetRepository.save(updated);

        if (ruleCompiler != null) {
            ruleCompiler.recompileForRouteDomain(routeDomainId);
        }

        emitTopologyEvent(new TopologyEvent(EventType.SUBNET_CHANGED, subnetId,
                System.currentTimeMillis()));
    }

    // --- SecurityGroup ---

    /**
     * Creates a new (non-default) SecurityGroup for the given VirtualNetwork.
     *
     * @param virtualNetworkId the owning VirtualNetwork
     * @param name             the group name
     * @param description      a human-readable description
     * @return the newly created SecurityGroup with empty ingress and egress rule lists
     * @throws IllegalArgumentException if the VirtualNetwork does not exist
     */
    public SecurityGroup createSecurityGroup(String virtualNetworkId, String name,
                                              String description) {
        virtualNetworkRepository.findById(virtualNetworkId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "VirtualNetwork not found: " + virtualNetworkId));

        String sgId = UUID.randomUUID().toString();
        SecurityGroup sg = new SecurityGroup(sgId, virtualNetworkId, name, description,
                new ArrayList<>(), new ArrayList<>(), false, System.currentTimeMillis());
        securityGroupRepository.save(sg);
        return sg;
    }

    /**
     * Adds a rule to the ingress or egress list of the given SecurityGroup.
     *
     * <p>Because SecurityGroup is an immutable record, a new instance is created with the
     * updated rule list and saved back to the repository.
     *
     * @param sgId      the target SecurityGroup identifier
     * @param rule      the rule to add
     * @param direction {@link RuleDirection#INGRESS} or {@link RuleDirection#EGRESS}
     * @throws IllegalArgumentException if the SecurityGroup does not exist
     */
    public void addSecurityGroupRule(String sgId, SecurityGroupRule rule,
                                      RuleDirection direction) {
        SecurityGroup sg = securityGroupRepository.findById(sgId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "SecurityGroup not found: " + sgId));

        List<SecurityGroupRule> newIngress = new ArrayList<>(sg.ingressRules());
        List<SecurityGroupRule> newEgress = new ArrayList<>(sg.egressRules());
        if (direction == RuleDirection.INGRESS) {
            newIngress.add(rule);
        } else {
            newEgress.add(rule);
        }
        SecurityGroup updated = new SecurityGroup(sg.securityGroupId(), sg.virtualNetworkId(),
                sg.groupName(), sg.description(), newIngress, newEgress, sg.isDefault(), sg.createdAt());
        securityGroupRepository.save(updated);

        if (ruleCompiler != null) {
            ruleCompiler.recompileForSecurityGroup(sgId);
        }
    }

    // --- NetworkAcl ---

    /**
     * Creates a new (non-default) NetworkAcl with empty ingress and egress rule lists.
     *
     * @param virtualNetworkId the owning VirtualNetwork
     * @return the newly created NetworkAcl
     * @throws IllegalArgumentException if the VirtualNetwork does not exist
     */
    public NetworkAcl createNetworkAcl(String virtualNetworkId) {
        virtualNetworkRepository.findById(virtualNetworkId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "VirtualNetwork not found: " + virtualNetworkId));

        String naclId = UUID.randomUUID().toString();
        NetworkAcl nacl = new NetworkAcl(naclId, virtualNetworkId,
                new ArrayList<>(), new ArrayList<>(), false, System.currentTimeMillis());
        networkAclRepository.save(nacl);
        return nacl;
    }

    /**
     * Adds a rule to the ingress or egress list of the given NetworkAcl.
     *
     * <p>Because NetworkAcl is an immutable record, a new instance is created with the
     * updated rule list and saved back to the repository.
     *
     * @param naclId the target NetworkAcl identifier
     * @param rule   the rule to add; its {@link NetworkAclRule#direction()} determines the list
     * @throws IllegalArgumentException if the NetworkAcl does not exist
     */
    public void addNetworkAclRule(String naclId, NetworkAclRule rule) {
        NetworkAcl nacl = networkAclRepository.findById(naclId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "NetworkAcl not found: " + naclId));

        List<NetworkAclRule> newIngress = new ArrayList<>(nacl.ingressRules());
        List<NetworkAclRule> newEgress = new ArrayList<>(nacl.egressRules());
        if (rule.direction() == RuleDirection.INGRESS) {
            newIngress.add(rule);
        } else {
            newEgress.add(rule);
        }
        NetworkAcl updated = new NetworkAcl(nacl.networkAclId(), nacl.virtualNetworkId(),
                newIngress, newEgress, nacl.isDefault(), nacl.createdAt());
        networkAclRepository.save(updated);

        if (ruleCompiler != null) {
            ruleCompiler.recompileForNetworkAcl(naclId);
        }
    }

    /**
     * Associates a Subnet with a NetworkAcl, replacing its current association.
     *
     * <p>Both the Subnet and the NetworkAcl must belong to the same VirtualNetwork.
     *
     * @param subnetId     the Subnet to update
     * @param networkAclId the NetworkAcl to associate
     * @throws IllegalArgumentException if the Subnet or NetworkAcl does not exist,
     *                                  or if they belong to different VirtualNetworks
     */
    public void associateSubnetToNetworkAcl(String subnetId, String networkAclId) {
        Subnet subnet = subnetRepository.findById(subnetId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Subnet not found: " + subnetId));

        NetworkAcl nacl = networkAclRepository.findById(networkAclId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "NetworkAcl not found: " + networkAclId));

        if (!subnet.virtualNetworkId().equals(nacl.virtualNetworkId())) {
            throw new IllegalArgumentException(
                    "Subnet and NetworkAcl belong to different VirtualNetworks: "
                            + subnet.virtualNetworkId() + " vs " + nacl.virtualNetworkId());
        }

        Subnet updated = new Subnet(subnet.subnetId(), subnet.virtualNetworkId(), subnet.cidrBlock(),
                subnet.availabilityZone(), subnet.routeDomainId(), networkAclId, subnet.createdAt());
        subnetRepository.save(updated);

        emitTopologyEvent(new TopologyEvent(EventType.SUBNET_CHANGED, subnetId,
                System.currentTimeMillis()));
    }

    // --- Authorized overloads (PEP/PDP enforcement) ---

    /**
     * Creates a VirtualNetwork after enforcing IAM authorization for the caller.
     *
     * @param principal the authenticated caller
     * @param accountId the tenant account identifier
     * @param cidr      the CIDR block
     * @param region    the region
     * @return the created VirtualNetwork
     * @throws SecurityException if the caller is not authorized
     */
    public VirtualNetwork createVirtualNetwork(Principal principal, String accountId,
                                               String cidr, String region) {
        VpcAuthorizationHelper.authorizeCreate(pep, principal, accountId, "vpc:CreateVirtualNetwork");
        return createVirtualNetwork(accountId, cidr, region);
    }

    /**
     * Deletes a VirtualNetwork after enforcing IAM authorization for the caller.
     *
     * @param principal        the authenticated caller
     * @param virtualNetworkId the VirtualNetwork to delete
     * @throws SecurityException if the caller is not authorized
     */
    public void deleteVirtualNetwork(Principal principal, String virtualNetworkId) {
        VirtualNetwork vn = virtualNetworkRepository.findById(virtualNetworkId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "VirtualNetwork not found: " + virtualNetworkId));
        VpcAuthorizationHelper.authorizeResource(pep, principal, vn.accountId(),
                "vpc:DeleteVirtualNetwork", "vpc:virtual-network", virtualNetworkId);
        deleteVirtualNetwork(virtualNetworkId);
    }

    /**
     * Creates a Subnet after enforcing IAM authorization for the caller.
     *
     * @param principal        the authenticated caller
     * @param virtualNetworkId the owning VirtualNetwork
     * @param cidr             the Subnet CIDR
     * @param az               the Availability Zone
     * @return the created Subnet
     * @throws SecurityException if the caller is not authorized
     */
    public Subnet createSubnet(Principal principal, String virtualNetworkId,
                               String cidr, String az) {
        VirtualNetwork vn = virtualNetworkRepository.findById(virtualNetworkId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "VirtualNetwork not found: " + virtualNetworkId));
        VpcAuthorizationHelper.authorizeResource(pep, principal, vn.accountId(),
                "vpc:CreateSubnet", "vpc:virtual-network", virtualNetworkId);
        return createSubnet(virtualNetworkId, cidr, az);
    }

    /**
     * Deletes a Subnet after enforcing IAM authorization for the caller.
     *
     * @param principal the authenticated caller
     * @param subnetId  the Subnet to delete
     * @throws SecurityException if the caller is not authorized
     */
    public void deleteSubnet(Principal principal, String subnetId) {
        Subnet subnet = subnetRepository.findById(subnetId)
                .orElseThrow(() -> new IllegalArgumentException("Subnet not found: " + subnetId));
        VirtualNetwork vn = virtualNetworkRepository.findById(subnet.virtualNetworkId())
                .orElseThrow(() -> new IllegalArgumentException(
                        "VirtualNetwork not found: " + subnet.virtualNetworkId()));
        VpcAuthorizationHelper.authorizeResource(pep, principal, vn.accountId(),
                "vpc:DeleteSubnet", "vpc:subnet", subnetId);
        deleteSubnet(subnetId);
    }

    /**
     * Creates an Attachment after enforcing IAM authorization for the caller.
     *
     * @param principal        the authenticated caller
     * @param subnetId         the target Subnet
     * @param securityGroupIds the Security Groups to associate
     * @param isPrimary        whether this is a primary attachment
     * @return the created Attachment
     * @throws SecurityException if the caller is not authorized
     */
    public Attachment createAttachment(Principal principal, String subnetId,
                                       List<String> securityGroupIds, boolean isPrimary) {
        Subnet subnet = subnetRepository.findById(subnetId)
                .orElseThrow(() -> new IllegalArgumentException("Subnet not found: " + subnetId));
        VirtualNetwork vn = virtualNetworkRepository.findById(subnet.virtualNetworkId())
                .orElseThrow(() -> new IllegalArgumentException(
                        "VirtualNetwork not found: " + subnet.virtualNetworkId()));
        VpcAuthorizationHelper.authorizeResource(pep, principal, vn.accountId(),
                "vpc:CreateAttachment", "vpc:subnet", subnetId);
        return createAttachment(subnetId, securityGroupIds, isPrimary);
    }

    /**
     * Deletes an Attachment after enforcing IAM authorization for the caller.
     *
     * @param principal    the authenticated caller
     * @param attachmentId the Attachment to delete
     * @throws SecurityException if the caller is not authorized
     */
    public void deleteAttachment(Principal principal, String attachmentId) {
        Attachment att = attachmentRepository.findById(attachmentId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Attachment not found: " + attachmentId));
        VirtualNetwork vn = virtualNetworkRepository.findById(att.virtualNetworkId())
                .orElseThrow(() -> new IllegalArgumentException(
                        "VirtualNetwork not found: " + att.virtualNetworkId()));
        VpcAuthorizationHelper.authorizeResource(pep, principal, vn.accountId(),
                "vpc:DeleteAttachment", "vpc:attachment", attachmentId);
        deleteAttachment(attachmentId);
    }

    /**
     * Attaches an Attachment to a workload after enforcing IAM authorization.
     *
     * @param principal    the authenticated caller
     * @param attachmentId the Attachment to attach
     * @param workloadId   the target workload
     * @return the updated Attachment
     * @throws SecurityException if the caller is not authorized
     */
    public Attachment attachToWorkload(Principal principal, String attachmentId, String workloadId) {
        Attachment att = attachmentRepository.findById(attachmentId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Attachment not found: " + attachmentId));
        VirtualNetwork vn = virtualNetworkRepository.findById(att.virtualNetworkId())
                .orElseThrow(() -> new IllegalArgumentException(
                        "VirtualNetwork not found: " + att.virtualNetworkId()));
        VpcAuthorizationHelper.authorizeResource(pep, principal, vn.accountId(),
                "vpc:AttachToWorkload", "vpc:attachment", attachmentId);
        return attachToWorkload(attachmentId, workloadId);
    }

    /**
     * Detaches an Attachment from its workload after enforcing IAM authorization.
     *
     * @param principal    the authenticated caller
     * @param attachmentId the Attachment to detach
     * @return the updated Attachment
     * @throws SecurityException if the caller is not authorized
     */
    public Attachment detachFromWorkload(Principal principal, String attachmentId) {
        Attachment att = attachmentRepository.findById(attachmentId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Attachment not found: " + attachmentId));
        VirtualNetwork vn = virtualNetworkRepository.findById(att.virtualNetworkId())
                .orElseThrow(() -> new IllegalArgumentException(
                        "VirtualNetwork not found: " + att.virtualNetworkId()));
        VpcAuthorizationHelper.authorizeResource(pep, principal, vn.accountId(),
                "vpc:DetachFromWorkload", "vpc:attachment", attachmentId);
        return detachFromWorkload(attachmentId);
    }

    /**
     * Creates a RouteDomain after enforcing IAM authorization for the caller.
     *
     * @param principal        the authenticated caller
     * @param virtualNetworkId the owning VirtualNetwork
     * @return the created RouteDomain
     * @throws SecurityException if the caller is not authorized
     */
    public RouteDomain createRouteDomain(Principal principal, String virtualNetworkId) {
        VirtualNetwork vn = virtualNetworkRepository.findById(virtualNetworkId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "VirtualNetwork not found: " + virtualNetworkId));
        VpcAuthorizationHelper.authorizeResource(pep, principal, vn.accountId(),
                "vpc:CreateRouteDomain", "vpc:virtual-network", virtualNetworkId);
        return createRouteDomain(virtualNetworkId);
    }

    /**
     * Creates a SecurityGroup after enforcing IAM authorization for the caller.
     *
     * @param principal        the authenticated caller
     * @param virtualNetworkId the owning VirtualNetwork
     * @param name             the group name
     * @param description      a human-readable description
     * @return the created SecurityGroup
     * @throws SecurityException if the caller is not authorized
     */
    public SecurityGroup createSecurityGroup(Principal principal, String virtualNetworkId,
                                              String name, String description) {
        VirtualNetwork vn = virtualNetworkRepository.findById(virtualNetworkId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "VirtualNetwork not found: " + virtualNetworkId));
        VpcAuthorizationHelper.authorizeResource(pep, principal, vn.accountId(),
                "vpc:CreateSecurityGroup", "vpc:virtual-network", virtualNetworkId);
        return createSecurityGroup(virtualNetworkId, name, description);
    }

    /**
     * Creates a NetworkAcl after enforcing IAM authorization for the caller.
     *
     * @param principal        the authenticated caller
     * @param virtualNetworkId the owning VirtualNetwork
     * @return the created NetworkAcl
     * @throws SecurityException if the caller is not authorized
     */
    public NetworkAcl createNetworkAcl(Principal principal, String virtualNetworkId) {
        VirtualNetwork vn = virtualNetworkRepository.findById(virtualNetworkId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "VirtualNetwork not found: " + virtualNetworkId));
        VpcAuthorizationHelper.authorizeResource(pep, principal, vn.accountId(),
                "vpc:CreateNetworkAcl", "vpc:virtual-network", virtualNetworkId);
        return createNetworkAcl(virtualNetworkId);
    }

    // --- Private helpers ---

    /** Notifies all registered topology observers with the given event. */
    private void emitTopologyEvent(TopologyEvent event) {
        for (TopologyEventObserver observer : topologyObservers) {
            observer.onTopologyEvent(event);
        }
    }

    /**
     * Finds the next available VNI in the range [1, 16777215].
     * Must be called while holding the VNI allocation lock.
     */
    private int allocateVni() {
        for (int vni = VNI_MIN; vni <= VNI_MAX; vni++) {
            if (!virtualNetworkRepository.existsByVni(vni)) {
                return vni;
            }
        }
        throw new IllegalStateException("VNI space exhausted: all " + VNI_MAX + " VNIs are in use");
    }
}
