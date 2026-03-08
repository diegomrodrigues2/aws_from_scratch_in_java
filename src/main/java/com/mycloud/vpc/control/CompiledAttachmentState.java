package com.mycloud.vpc.control;

import com.mycloud.vpc.intent.NetworkAclRule;
import com.mycloud.vpc.intent.NetworkContext;
import com.mycloud.vpc.intent.SecurityGroupRule;
import java.util.List;

/**
 * Immutable, versioned derived state for a single Attachment.
 * Produced by the RuleCompiler (Control Plane) for consumption by the Data Plane.
 * Bridge between Control Plane and Data Plane.
 *
 * <p>Requirements: 8.5, 8.6
 */
public record CompiledAttachmentState(
    String attachmentId,
    NetworkContext networkContext,
    CompiledRouteTable routeTable,
    List<SecurityGroupRule> expandedSgRules,
    List<NetworkAclRule> orderedNaclRules,
    long version,
    long compiledAt
) {}
