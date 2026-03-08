package com.mycloud.vpc.control;

import com.mycloud.vpc.intent.Attachment;
import com.mycloud.vpc.intent.NetworkAcl;
import com.mycloud.vpc.intent.NetworkAclRule;
import com.mycloud.vpc.intent.NetworkContext;
import com.mycloud.vpc.intent.RouteDomain;
import com.mycloud.vpc.intent.SecurityGroup;
import com.mycloud.vpc.intent.SecurityGroupRule;
import com.mycloud.vpc.intent.Subnet;
import com.mycloud.vpc.intent.VirtualNetwork;
import com.mycloud.vpc.repository.AttachmentRepository;
import com.mycloud.vpc.repository.CompiledStateRepository;
import com.mycloud.vpc.repository.NetworkAclRepository;
import com.mycloud.vpc.repository.RouteDomainRepository;
import com.mycloud.vpc.repository.SecurityGroupRepository;
import com.mycloud.vpc.repository.SubnetRepository;
import com.mycloud.vpc.repository.VirtualNetworkRepository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * Compiles declarative intent state into derived state for the Data Plane.
 * Uses Visitor pattern to traverse entities and produce {@link CompiledAttachmentState}.
 * Supports incremental recompilation scoped to changed entities.
 *
 * <p>Not thread-safe for concurrent {@link #compile} calls — context fields are instance-level.
 *
 * <p>Requirements: 8.1, 8.2, 8.3, 8.4, 8.5, 8.6, 8.7
 */
public class RuleCompiler implements IntentVisitor {

    private final VirtualNetworkRepository vnRepo;
    private final SubnetRepository subnetRepo;
    private final AttachmentRepository attachmentRepo;
    private final RouteDomainRepository routeDomainRepo;
    private final SecurityGroupRepository sgRepo;
    private final NetworkAclRepository naclRepo;
    private final CompiledStateRepository compiledStateRepo;
    private final AtomicLong versionCounter = new AtomicLong(0);

    // Compilation context — reset at the start of each compile() call
    private VirtualNetwork currentVn;
    private Subnet currentSubnet;
    private RouteDomain currentRouteDomain;
    private final List<SecurityGroupRule> accumulatedSgRules = new ArrayList<>();
    private final List<NetworkAclRule> accumulatedNaclRules = new ArrayList<>();

    public RuleCompiler(
            VirtualNetworkRepository vnRepo,
            SubnetRepository subnetRepo,
            AttachmentRepository attachmentRepo,
            RouteDomainRepository routeDomainRepo,
            SecurityGroupRepository sgRepo,
            NetworkAclRepository naclRepo,
            CompiledStateRepository compiledStateRepo) {
        this.vnRepo = vnRepo;
        this.subnetRepo = subnetRepo;
        this.attachmentRepo = attachmentRepo;
        this.routeDomainRepo = routeDomainRepo;
        this.sgRepo = sgRepo;
        this.naclRepo = naclRepo;
        this.compiledStateRepo = compiledStateRepo;
    }

    /**
     * Compiles state for a single Attachment.
     * Traverses: VirtualNetwork → Subnet → RouteDomain → SecurityGroups → NetworkAcl
     *
     * <p>Validates invariants:
     * <ul>
     *   <li>Subnet has exactly one RouteDomain</li>
     *   <li>Attachment has at least one SecurityGroup</li>
     *   <li>Subnet has exactly one NetworkAcl</li>
     * </ul>
     */
    public CompiledAttachmentState compile(Attachment attachment) {
        // Reset context for this compilation pass
        currentVn = null;
        currentSubnet = null;
        currentRouteDomain = null;
        accumulatedSgRules.clear();
        accumulatedNaclRules.clear();

        // Resolve all required entities, failing fast with descriptive errors
        Subnet subnet = subnetRepo.findById(attachment.subnetId())
            .orElseThrow(() -> new IllegalStateException(
                "Subnet not found: " + attachment.subnetId()));

        VirtualNetwork vn = vnRepo.findById(subnet.virtualNetworkId())
            .orElseThrow(() -> new IllegalStateException(
                "VirtualNetwork not found: " + subnet.virtualNetworkId()));

        RouteDomain rd = routeDomainRepo.findById(subnet.routeDomainId())
            .orElseThrow(() -> new IllegalStateException(
                "RouteDomain not found: " + subnet.routeDomainId()));

        NetworkAcl nacl = naclRepo.findById(subnet.networkAclId())
            .orElseThrow(() -> new IllegalStateException(
                "NetworkAcl not found: " + subnet.networkAclId()));

        // Validate: attachment must have at least one SecurityGroup
        if (attachment.securityGroupIds().isEmpty()) {
            throw new IllegalStateException(
                "Attachment must have at least one SecurityGroup: " + attachment.attachmentId());
        }

        // Traverse entity tree via Visitor pattern
        vn.accept(this);
        subnet.accept(this);
        rd.accept(this);

        for (String sgId : attachment.securityGroupIds()) {
            SecurityGroup sg = sgRepo.findById(sgId)
                .orElseThrow(() -> new IllegalStateException(
                    "SecurityGroup not found: " + sgId));
            sg.accept(this);
        }

        nacl.accept(this);
        attachment.accept(this);

        // Build immutable, versioned CompiledAttachmentState
        NetworkContext networkContext = new NetworkContext(vn.vni(), attachment.attachmentId());
        CompiledRouteTable routeTable = CompiledRouteTable.from(rd.routes());
        List<SecurityGroupRule> sgRules = List.copyOf(accumulatedSgRules);
        List<NetworkAclRule> naclRules = accumulatedNaclRules.stream()
            .sorted(Comparator.comparingInt(NetworkAclRule::ruleNumber))
            .collect(Collectors.toUnmodifiableList());

        long version = versionCounter.incrementAndGet();
        long now = System.currentTimeMillis();
        CompiledAttachmentState state = new CompiledAttachmentState(
            attachment.attachmentId(), networkContext, routeTable, sgRules, naclRules, version, now);

        compiledStateRepo.save(state);
        return state;
    }

    /**
     * Recompiles all Attachments in Subnets associated with the given RouteDomain.
     * Scoped to the delta of change — only affected Attachments are recompiled.
     */
    public List<CompiledAttachmentState> recompileForRouteDomain(String routeDomainId) {
        return subnetRepo.findByRouteDomainId(routeDomainId).stream()
            .flatMap(subnet -> attachmentRepo.findBySubnetId(subnet.subnetId()).stream())
            .map(this::compile)
            .collect(Collectors.toList());
    }

    /**
     * Recompiles all Attachments that reference the given SecurityGroup.
     * Scoped to the delta of change — only affected Attachments are recompiled.
     */
    public List<CompiledAttachmentState> recompileForSecurityGroup(String sgId) {
        return attachmentRepo.findBySecurityGroupId(sgId).stream()
            .map(this::compile)
            .collect(Collectors.toList());
    }

    /**
     * Recompiles all Attachments in Subnets associated with the given NetworkAcl.
     * Scoped to the delta of change — only affected Attachments are recompiled.
     */
    public List<CompiledAttachmentState> recompileForNetworkAcl(String naclId) {
        return subnetRepo.findByNetworkAclId(naclId).stream()
            .flatMap(subnet -> attachmentRepo.findBySubnetId(subnet.subnetId()).stream())
            .map(this::compile)
            .collect(Collectors.toList());
    }

    // --- Visitor methods ---

    @Override
    public void visit(VirtualNetwork vn) {
        this.currentVn = vn;
    }

    @Override
    public void visit(Subnet subnet) {
        this.currentSubnet = subnet;
    }

    @Override
    public void visit(RouteDomain rd) {
        this.currentRouteDomain = rd;
    }

    @Override
    public void visit(SecurityGroup sg) {
        accumulatedSgRules.addAll(sg.ingressRules());
        accumulatedSgRules.addAll(sg.egressRules());
    }

    @Override
    public void visit(NetworkAcl nacl) {
        accumulatedNaclRules.addAll(nacl.ingressRules());
        accumulatedNaclRules.addAll(nacl.egressRules());
    }

    @Override
    public void visit(Attachment attachment) {
        // Context already captured via VN, Subnet, RouteDomain, SG, and NACL visits
    }
}
