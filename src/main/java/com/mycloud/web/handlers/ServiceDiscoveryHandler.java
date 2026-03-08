package com.mycloud.web.handlers;

import com.mycloud.discovery.ServiceInstance;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.service.DataPlane;
import com.mycloud.web.HandlerTemplate;
import com.mycloud.web.ServiceNotFoundException;
import com.mycloud.web.ValidationException;
import com.sun.net.httpserver.HttpExchange;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * HTTP handler for Service Discovery endpoints.
 *
 * <ul>
 *   <li>GET /api/services → all instances grouped by serviceId</li>
 *   <li>GET /api/services/{serviceId} → instances of a specific service</li>
 *   <li>GET /api/services/{serviceId}/instances/{instanceId} → specific instance</li>
 * </ul>
 *
 * <p>Validates: Requirements 4.1, 4.2, 4.3, 4.4, 4.5
 */
public final class ServiceDiscoveryHandler extends HandlerTemplate {

    private final DataPlane dataPlane;

    public ServiceDiscoveryHandler(DataPlane dataPlane) {
        this.dataPlane = dataPlane;
    }

    @Override
    protected Set<String> supportedMethods() {
        return Set.of("GET");
    }

    @Override
    protected void validate(Map<String, String> params) throws ValidationException {
        // No additional validation needed — path parsing handles routing
    }

    @Override
    protected Object execute(Map<String, String> params, HttpExchange exchange) throws Exception {
        // path[0]="api", path[1]="services", path[2]=serviceId (optional),
        // path[3]="instances", path[4]=instanceId (optional)
        String serviceId  = params.get("path[2]");
        String segment3   = params.get("path[3]");
        String instanceId = params.get("path[4]");

        ServiceRegistry registry = dataPlane.getServiceRegistry();

        if (serviceId == null) {
            return listAllServices(registry);
        }

        if (instanceId != null && "instances".equals(segment3)) {
            return getSingleInstance(registry, serviceId, instanceId);
        }

        return listServiceInstances(registry, serviceId);
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private Map<String, Object> listAllServices(ServiceRegistry registry) {
        List<ServiceInstance> all = registry.findAll();
        Map<String, List<Map<String, Object>>> grouped = new LinkedHashMap<>();
        for (ServiceInstance inst : all) {
            grouped.computeIfAbsent(inst.serviceId(), k -> new ArrayList<>())
                   .add(toMap(inst));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Services", grouped);
        return result;
    }

    private Map<String, Object> listServiceInstances(ServiceRegistry registry, String serviceId)
            throws ServiceNotFoundException {
        List<ServiceInstance> instances = registry.getAllInstances(serviceId);
        if (instances.isEmpty()) {
            throw new ServiceNotFoundException(serviceId);
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (ServiceInstance inst : instances) {
            list.add(toMap(inst));
        }
        Map<String, List<Map<String, Object>>> grouped = new LinkedHashMap<>();
        grouped.put(serviceId, list);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Services", grouped);
        return result;
    }

    private Map<String, Object> getSingleInstance(ServiceRegistry registry,
                                                   String serviceId,
                                                   String instanceId) throws ServiceNotFoundException {
        List<ServiceInstance> instances = registry.getAllInstances(serviceId);
        if (instances.isEmpty()) {
            throw new ServiceNotFoundException(serviceId);
        }
        ServiceInstance found = instances.stream()
                .filter(i -> i.instanceId().equals(instanceId))
                .findFirst()
                .orElseThrow(() -> new ServiceNotFoundException(instanceId));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Instance", toMap(found));
        return result;
    }

    private static Map<String, Object> toMap(ServiceInstance inst) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("ServiceId",    inst.serviceId());
        map.put("InstanceId",   inst.instanceId());
        map.put("Host",         inst.host());
        map.put("Port",         inst.port());
        map.put("Version",      inst.version());
        map.put("HealthStatus", inst.status().name());
        map.put("Metadata",     inst.metadata());
        return map;
    }
}
