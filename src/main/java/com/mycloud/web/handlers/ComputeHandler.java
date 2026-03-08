package com.mycloud.web.handlers;

import com.mycloud.compute.admission.LaunchRequest;
import com.mycloud.compute.agent.ObservedInstanceState;
import com.mycloud.compute.api.ComputeAPI;
import com.mycloud.compute.api.InstanceStatus;
import com.mycloud.compute.instance.InstanceSummary;
import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.storage.BlockDeviceMapping;
import com.mycloud.core.identity.Principal;
import com.mycloud.core.identity.ServicePrincipal;
import com.mycloud.web.HandlerTemplate;
import com.mycloud.web.ValidationException;
import com.mycloud.web.WebException;
import com.mycloud.web.json.JsonParser;
import com.sun.net.httpserver.HttpExchange;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * Handler HTTP para todas as operações de compute em /api/compute/*.
 * Faz roteamento interno por segmentos de path e método HTTP.
 *
 * Rotas suportadas:
 *   GET  /api/compute/instances            → describeInstances
 *   GET  /api/compute/instances/status     → describeInstanceStatus
 *   POST /api/compute/instances/run        → runInstances
 *   POST /api/compute/instances/stop       → stopInstances
 *   POST /api/compute/instances/start      → startInstances
 *   POST /api/compute/instances/reboot     → rebootInstances
 *   POST /api/compute/instances/terminate  → terminateInstances
 *
 * Requisitos: 1.1, 2.1, 3.1, 4.1, 5.1, 6.1, 7.1, 12.4, 13.1–13.5
 */
public final class ComputeHandler extends HandlerTemplate {

    private static final Logger LOGGER = Logger.getLogger(ComputeHandler.class.getName());

    private static final Principal ADMIN_PRINCIPAL = new ServicePrincipal(
        "web-console", "system", "system", "web-console", "", Set.of("admin")
    );

    @FunctionalInterface
    private interface LifecycleOperation {
        List<String> execute(List<String> instanceIds, Principal principal);
    }

    private final ComputeAPI computeAPI;
    private final JsonParser jsonParser;

    public ComputeHandler(ComputeAPI computeAPI) {
        this.computeAPI = computeAPI;
        this.jsonParser = new JsonParser();
    }

    @Override
    protected Set<String> supportedMethods() {
        return Set.of("GET", "POST");
    }

    @Override
    protected void validate(Map<String, String> params) throws ValidationException {
        String path2 = params.getOrDefault("path[2]", "");
        if (!path2.equals("instances")) {
            throw new ValidationException("Rota não reconhecida: " + path2);
        }
    }

    @Override
    protected Object execute(Map<String, String> params, HttpExchange exchange) throws Exception {
        String method = exchange.getRequestMethod().toUpperCase();
        String sub = params.getOrDefault("path[3]", "");

        return switch (method + ":" + sub) {
            case "GET:"           -> handleDescribeInstances(params);
            case "GET:status"     -> handleDescribeInstanceStatus(params);
            case "POST:run"       -> handleRunInstances(exchange);
            case "POST:stop"      -> handleLifecycleOperation(exchange, "StopInstances",
                                        (ids, p) -> computeAPI.stopInstances(ids, p));
            case "POST:start"     -> handleLifecycleOperation(exchange, "StartInstances",
                                        (ids, p) -> computeAPI.startInstances(ids, p));
            case "POST:reboot"    -> handleLifecycleOperation(exchange, "RebootInstances",
                                        (ids, p) -> computeAPI.rebootInstances(ids, p));
            case "POST:terminate" -> handleLifecycleOperation(exchange, "TerminateInstances",
                                        (ids, p) -> computeAPI.terminateInstances(ids, p));
            default -> throw new WebException("InvalidAction", "Ação não reconhecida: " + sub);
        };
    }

    // =========================================================================
    // GET /api/compute/instances — DescribeInstances
    // =========================================================================

    private Object handleDescribeInstances(Map<String, String> params) {
        List<String> instanceIds = parseStringList(params.getOrDefault("instanceIds", ""));
        Set<InstanceState> stateFilters = parseStateList(params.getOrDefault("state", ""));
        Map<String, String> tagFilters = parseTagFilters(params);

        List<InstanceSummary> summaries = computeAPI.describeInstances(
            instanceIds, tagFilters, stateFilters, null, ADMIN_PRINCIPAL
        );

        List<Map<String, Object>> instances = summaries.stream()
            .map(this::summaryToMap)
            .collect(Collectors.toList());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Instances", instances);
        return result;
    }

    private Map<String, Object> summaryToMap(InstanceSummary s) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("InstanceId", s.instanceId());
        map.put("AccountId", s.accountId());
        map.put("Region", s.region());
        map.put("AvailabilityZone", s.availabilityZone());
        map.put("State", s.state().name());
        map.put("InstanceTypeId", s.instanceTypeId());
        map.put("VCPUs", s.vCPUs());
        map.put("MemoryMB", s.memoryMB());
        map.put("PrivateIpAddress", s.privateIpAddress());
        map.put("PublicIpAddress", s.publicIpAddress());
        map.put("Tags", s.tags());
        map.put("CreatedAt", s.createdAt());
        return map;
    }

    // =========================================================================
    // GET /api/compute/instances/status — DescribeInstanceStatus
    // =========================================================================

    private Object handleDescribeInstanceStatus(Map<String, String> params) {
        List<String> instanceIds = parseStringList(params.getOrDefault("instanceIds", ""));

        List<InstanceStatus> statuses = computeAPI.describeInstanceStatus(
            instanceIds, Map.<String, ObservedInstanceState>of(), ADMIN_PRINCIPAL
        );

        List<Map<String, Object>> statusList = statuses.stream()
            .map(this::statusToMap)
            .collect(Collectors.toList());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Statuses", statusList);
        return result;
    }

    private Map<String, Object> statusToMap(InstanceStatus s) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("InstanceId", s.instanceId());
        map.put("State", s.state().name());
        map.put("Health", s.health());
        map.put("AppliedVersion", s.appliedVersion());
        map.put("Error", s.error());
        map.put("ErrorIsTransient", s.errorIsTransient());
        map.put("LastReportedAt", s.lastReportedAt());
        return map;
    }

    // =========================================================================
    // POST /api/compute/instances/run — RunInstances
    // =========================================================================

    private Object handleRunInstances(HttpExchange exchange) throws Exception {
        try {
            String body = readRequestBody(exchange);
            if (body == null || body.trim().isEmpty()) {
                throw new ValidationException("Body não pode estar vazio");
            }

            @SuppressWarnings("unchecked")
            Map<String, Object> bodyMap = (Map<String, Object>) jsonParser.parse(body);
            LaunchRequest launchRequest = buildLaunchRequest(bodyMap);

            List<String> instanceIds = computeAPI.runInstances(launchRequest, ADMIN_PRINCIPAL);
            LOGGER.info("RunInstances: requestId=" + launchRequest.requestId() + ", instanceIds=" + instanceIds);

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("InstanceIds", instanceIds);
            return result;

        } catch (IllegalStateException e) {
            throw new WebException("InvalidStateTransition", e.getMessage());
        } catch (IllegalArgumentException e) {
            throw new ValidationException(e.getMessage());
        }
    }

    private LaunchRequest buildLaunchRequest(Map<String, Object> body) {
        requireField(body, "InstanceTypeId");
        requireField(body, "ImageId");
        requireField(body, "SubnetId");
        requireField(body, "MinCount");
        requireField(body, "MaxCount");

        int minCount = ((Number) body.get("MinCount")).intValue();
        int maxCount = ((Number) body.get("MaxCount")).intValue();

        if (minCount < 1) {
            throw new ValidationException("MinCount deve ser >= 1");
        }
        if (maxCount < minCount) {
            throw new ValidationException("MaxCount deve ser >= MinCount");
        }

        return new LaunchRequest(
            UUID.randomUUID().toString(),
            "system",
            "us-east-1",
            UUID.randomUUID().toString(),
            (String) body.get("InstanceTypeId"),
            (String) body.get("ImageId"),
            (String) body.get("SubnetId"),
            parseStringList(body, "SecurityGroupIds"),
            parseBlockDeviceMappings(body),
            (String) body.getOrDefault("UserData", null),
            minCount,
            maxCount,
            (String) body.getOrDefault("PlacementGroupId", null),
            (String) body.getOrDefault("AvailabilityZone", null),
            parseTagMap(body),
            System.currentTimeMillis(),
            computePayloadHash(body)
        );
    }

    // =========================================================================
    // POST lifecycle operations — stop, start, reboot, terminate
    // =========================================================================

    private Object handleLifecycleOperation(HttpExchange exchange, String operationName,
                                             LifecycleOperation operation) throws Exception {
        try {
            String body = readRequestBody(exchange);
            @SuppressWarnings("unchecked")
            Map<String, Object> bodyMap = (Map<String, Object>) jsonParser.parse(body);
            List<String> instanceIds = parseStringList(bodyMap, "InstanceIds");

            if (instanceIds.isEmpty()) {
                throw new ValidationException("InstanceIds não pode estar vazio");
            }

            List<String> result = operation.execute(instanceIds, ADMIN_PRINCIPAL);
            LOGGER.info(operationName + ": instanceIds=" + result);

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("InstanceIds", result);
            return response;

        } catch (IllegalStateException e) {
            throw new WebException("InvalidStateTransition", e.getMessage());
        } catch (IllegalArgumentException e) {
            throw new ValidationException(e.getMessage());
        }
    }

    // =========================================================================
    // Helper methods
    // =========================================================================

    private void requireField(Map<String, Object> map, String fieldName) {
        if (!map.containsKey(fieldName) || map.get(fieldName) == null) {
            throw new ValidationException("Campo obrigatório ausente: " + fieldName);
        }
    }

    private List<String> parseStringList(String csv) {
        if (csv == null || csv.trim().isEmpty()) {
            return new ArrayList<>();
        }
        return Arrays.stream(csv.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .collect(Collectors.toList());
    }

    private List<String> parseStringList(Map<String, Object> map, String key) {
        Object value = map.get(key);
        if (value instanceof List<?> list) {
            return list.stream().map(Object::toString).collect(Collectors.toList());
        }
        return new ArrayList<>();
    }

    private Set<InstanceState> parseStateList(String csv) {
        if (csv == null || csv.trim().isEmpty()) {
            return Set.of();
        }
        return Arrays.stream(csv.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .map(InstanceState::valueOf)
            .collect(Collectors.toSet());
    }

    private Map<String, String> parseTagFilters(Map<String, String> params) {
        Map<String, String> tags = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (entry.getKey().startsWith("tag:")) {
                tags.put(entry.getKey().substring(4), entry.getValue());
            }
        }
        return tags;
    }

    private List<BlockDeviceMapping> parseBlockDeviceMappings(Map<String, Object> body) {
        Object bdmObj = body.get("BlockDeviceMappings");
        if (!(bdmObj instanceof List<?> bdmList)) {
            return new ArrayList<>();
        }

        List<BlockDeviceMapping> result = new ArrayList<>();
        for (Object item : bdmList) {
            if (item instanceof Map<?, ?> bdmMap) {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) bdmMap;
                result.add(new BlockDeviceMapping(
                    (String) m.get("DeviceName"),
                    null,
                    null,
                    ((Number) m.getOrDefault("SizeGB", 0L)).longValue(),
                    (String) m.getOrDefault("VolumeType", "gp2"),
                    (boolean) m.getOrDefault("DeleteOnTermination", false)
                ));
            }
        }
        return result;
    }

    private Map<String, String> parseTagMap(Map<String, Object> body) {
        Object tagsObj = body.get("Tags");
        if (!(tagsObj instanceof Map<?, ?> tagsMap)) {
            return new LinkedHashMap<>();
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : tagsMap.entrySet()) {
            result.put(entry.getKey().toString(), entry.getValue().toString());
        }
        return result;
    }

    private String computePayloadHash(Map<String, Object> body) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                .digest(body.toString().getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            return UUID.randomUUID().toString();
        }
    }
}
