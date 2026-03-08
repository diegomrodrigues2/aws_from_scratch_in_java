package com.mycloud.core.identity;

import java.util.Set;

/**
 * Represents any entity that can be authenticated and authorized in the system.
 * Implemented by {@link User} and {@link ServicePrincipal}.
 */
public interface Principal {

    /** Unique identifier of this principal within its account. */
    String getId();

    /** Identifier of the account this principal belongs to. */
    String getAccountId();

    /** Identifier of the organization this principal belongs to. */
    String getOrgId();

    /** Set of role names assigned to this principal. */
    Set<String> getRoles();
}
