package com.mycloud.service;

import com.mycloud.core.identity.URN;
import com.mycloud.core.resource.CloudResource;

import java.util.Map;

/**
 * Abstract Factory for creating {@link CloudResource} instances by type.
 *
 * <p>Implementations are responsible for constructing the appropriate concrete
 * resource subclass based on the given {@code type} string.
 *
 * <p>Requirements: 14.7
 */
public interface CloudResourceFactory {

    /**
     * Creates a new {@link CloudResource} of the given type.
     *
     * @param type       the resource type identifier (e.g. "compute", "storage")
     * @param urn        the unique resource name
     * @param properties configuration properties for the resource
     * @return a newly created {@link CloudResource}
     */
    CloudResource create(String type, URN urn, Map<String, String> properties);
}
