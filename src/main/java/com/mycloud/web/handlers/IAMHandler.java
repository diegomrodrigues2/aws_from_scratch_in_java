package com.mycloud.web.handlers;

import com.mycloud.core.identity.URN;
import com.mycloud.core.identity.URNCodec;
import com.mycloud.core.identity.URNParseException;
import com.mycloud.core.identity.User;
import com.mycloud.core.policy.Policy;
import com.mycloud.core.policy.PolicyStatement;
import com.mycloud.core.repository.PolicyRepository;
import com.mycloud.security.iam.AuthorizationDecision;
import com.mycloud.security.iam.AuthorizationRequest;
import com.mycloud.web.HandlerTemplate;
import com.mycloud.web.PolicyNotFoundException;
import com.mycloud.web.PrincipalNotFoundException;
import com.mycloud.web.ValidationException;
import com.mycloud.service.DataPlane;
import com.mycloud.web.json.JsonParser;
import com.sun.net.httpserver.HttpExchange;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * HTTP handler for IAM endpoints.
 *
 * <ul>
 *   <li>GET /api/iam/policies/{policyId} → policy details</li>
 *   <li>GET /api/iam/principals/{principalId}/policies → policies for a principal</li>
 *   <li>POST /api/iam/evaluate → evaluate authorization decision</li>
 * </ul>
 *
 * <p>Validates: Requirements 6.1, 6.2, 6.3, 6.4
 */
public final class IAMHandler extends HandlerTemplate {

    private final DataPlane dataPlane;
    private final PolicyRepository policyRepository;
    private final JsonParser jsonParser = new JsonParser();

    public IAMHandler(DataPlane dataPlane, PolicyRepository policyRepository) {
        this.dataPlane = dataPlane;
        this.policyRepository = policyRepository;
    }

    @Override
    protected Set<String> supportedMethods() {
        return Set.of("GET", "POST");
    }

    @Override
    protected void validate(Map<String, String> params) throws ValidationException {
        // Routing validation handled in execute
    }

    @Override
    protected Object execute(Map<String, String> params, HttpExchange exchange) throws Exception {
        // path[0]="api", path[1]="iam", path[2]=segment, path[3]=id or "policies"
        String segment2 = params.get("path[2]"); // "policies", "principals", or "evaluate"
        String segment3 = params.get("path[3]"); // policyId, principalId, or null
        String segment4 = params.get("path[4]"); // "policies" (for principals endpoint)

        String method = exchange.getRequestMethod().toUpperCase();

        if ("evaluate".equals(segment2) && "POST".equals(method)) {
            return evaluateAuthorization(exchange);
        }

        if ("policies".equals(segment2) && segment3 != null) {
            return getPolicy(segment3);
        }

        if ("principals".equals(segment2) && segment3 != null && "policies".equals(segment4)) {
            return getPrincipalPolicies(segment3);
        }

        throw new ValidationException("Unknown IAM endpoint");
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private Map<String, Object> getPolicy(String policyId) throws PolicyNotFoundException {
        Optional<Policy> found = policyRepository.findById(policyId);
        if (found.isEmpty()) {
            throw new PolicyNotFoundException(policyId);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Policy", toMap(found.get()));
        return result;
    }

    private Map<String, Object> getPrincipalPolicies(String principalId)
            throws PrincipalNotFoundException {
        Set<Policy> policies = policyRepository.findByPrincipalId(principalId);
        if (policies.isEmpty()) {
            throw new PrincipalNotFoundException(principalId);
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (Policy p : policies) {
            list.add(toMap(p));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Policies", list);
        return result;
    }

    private Map<String, Object> evaluateAuthorization(HttpExchange exchange)
            throws Exception {
        String body = readRequestBody(exchange);
        Map<String, Object> bodyMap = jsonParser.parseObject(body);

        String principalId = (String) bodyMap.get("PrincipalId");
        String action = (String) bodyMap.get("Action");
        String resourceUrn = (String) bodyMap.get("ResourceUrn");

        if (principalId == null || action == null || resourceUrn == null) {
            throw new ValidationException("Body must contain PrincipalId, Action, and ResourceUrn");
        }

        URN resource;
        try {
            resource = URNCodec.parse(resourceUrn);
        } catch (URNParseException e) {
            throw new ValidationException("Invalid ResourceUrn: " + e.getMessage());
        }

        User principal = new User(principalId, "default-account", "default-org",
                Set.of(), Map.of());
        AuthorizationRequest request = new AuthorizationRequest(principal, action, resource, Map.of());
        AuthorizationDecision decision = dataPlane.getPdp().evaluate(request);

        Map<String, Object> authResult = new LinkedHashMap<>();
        authResult.put("Decision", decision.effect().name());
        authResult.put("Reason", decision.reason());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("AuthorizationResult", authResult);
        return result;
    }

    private static Map<String, Object> toMap(Policy policy) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("PolicyId", policy.getId());
        map.put("Name", policy.getName());
        List<Map<String, Object>> statements = new ArrayList<>();
        for (PolicyStatement stmt : policy.getStatements()) {
            statements.add(statementToMap(stmt));
        }
        map.put("Statements", statements);
        return map;
    }

    private static Map<String, Object> statementToMap(PolicyStatement stmt) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("Effect", stmt.getEffect().name());
        map.put("Actions", new ArrayList<>(stmt.getActions()));
        map.put("Resources", new ArrayList<>(stmt.getResources()));
        map.put("Condition", stmt.getCondition());
        return map;
    }
}
