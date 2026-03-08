package com.mycloud.dynamodb.routing;

import com.mycloud.core.identity.Principal;

import java.util.Set;

/**
 * Fallback principal used for internal or unauthenticated calls.
 * The PEP will deny access unless a policy explicitly grants it.
 *
 * Requirements: 2.7
 */
final class AnonymousPrincipal implements Principal {

    static final AnonymousPrincipal INSTANCE = new AnonymousPrincipal();

    private AnonymousPrincipal() {}

    @Override public String getId()        { return "anonymous"; }
    @Override public String getAccountId() { return "unknown"; }
    @Override public String getOrgId()     { return "unknown"; }
    @Override public Set<String> getRoles() { return Set.of(); }
}
