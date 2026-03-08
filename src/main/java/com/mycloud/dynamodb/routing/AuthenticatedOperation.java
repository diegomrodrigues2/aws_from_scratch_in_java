package com.mycloud.dynamodb.routing;

import com.mycloud.core.identity.Principal;
import com.mycloud.dynamodb.api.DynamoDBOperation;

/**
 * Marker interface for {@link DynamoDBOperation} subclasses that carry an
 * authenticated {@link Principal}, set by an upstream authentication filter.
 *
 * Requirements: 2.7
 */
public interface AuthenticatedOperation {

    /** Returns the authenticated principal that issued this operation. */
    Principal getPrincipal();
}
