package com.mycloud.vpc.intent;

/**
 * Specifies the action taken when a SecurityGroup or NetworkAcl rule matches a packet.
 *
 * <ul>
 *   <li>{@link #ALLOW} — permit the packet to pass</li>
 *   <li>{@link #DENY} — drop the packet</li>
 * </ul>
 *
 * Used by {@link SecurityGroupRule} and {@link NetworkAclRule}.
 */
public enum RuleAction {

    /** Permit the matching packet. */
    ALLOW,

    /** Drop the matching packet. */
    DENY
}
