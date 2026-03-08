package com.mycloud.vpc.intent;

/**
 * Indicates the traffic direction a rule applies to.
 *
 * <ul>
 *   <li>{@link #INGRESS} — inbound traffic entering an Attachment or Subnet</li>
 *   <li>{@link #EGRESS} — outbound traffic leaving an Attachment or Subnet</li>
 * </ul>
 *
 * Used by both {@link SecurityGroupRule} and {@link NetworkAclRule}.
 */
public enum RuleDirection {

    /** Inbound traffic direction. */
    INGRESS,

    /** Outbound traffic direction. */
    EGRESS
}
