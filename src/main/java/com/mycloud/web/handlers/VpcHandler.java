package com.mycloud.web.handlers;

import com.mycloud.vpc.intent.*;
import com.mycloud.vpc.repository.*;
import com.mycloud.web.HandlerTemplate;
import com.mycloud.web.NotFoundException;
import com.mycloud.web.ValidationException;
import com.mycloud.web.WebException;
import com.mycloud.web.json.JsonParser;
import com.sun.net.httpserver.HttpExchange;

import java.util.*;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * Handler HTTP para operações VPC em /api/vpc/*.
 *
 * Rotas suportadas:
 *   GET  /api/vpc/vpcs                          → listar VPCs
 *   POST /api/vpc/vpcs                          → criar VPC
 *   DELETE /api/vpc/vpcs?id=...                  → deletar VPC
 *   GET  /api/vpc/subnets?vpcId=...              → listar subnets
 *   POST /api/vpc/subnets                        → criar subnet
 *   DELETE /api/vpc/subnets?id=...               → deletar subnet
 *   GET  /api/vpc/security-groups?vpcId=...      → listar security groups
 *   POST /api/vpc/security-groups                → criar security group
 *   POST /api/vpc/security-groups/rules          → adicionar regra
 *   GET  /api/vpc/attachments?subnetId=...       → listar attachments
 *   POST /api/vpc/attachments                    → criar attachment
 *   DELETE /api/vpc/attachments?id=...           → deletar attachment
 *   GET  /api/vpc/route-tables?vpcId=...         → listar route domains
 *   POST /api/vpc/route-tables/routes            → adicionar rota
 *   DELETE /api/vpc/route-tables/routes          → remover rota
 */
public final class VpcHandler extends HandlerTemplate {

    private static final Logger LOGGER = Logger.getLogger(VpcHandler.class.getName());

    private final VpcService vpcService;
    private final VirtualNetworkRepository vnRepo;
    private final SubnetRepository subnetRepo;
    private final SecurityGroupRepository sgRepo;
    private final AttachmentRepository attRepo;
    private final RouteDomainRepository rdRepo;
    private final JsonParser jsonParser;

    public VpcHandler(VpcService vpcService,
                      VirtualNetworkRepository vnRepo,
                      SubnetRepository subnetRepo,
                      SecurityGroupRepository sgRepo,
                      AttachmentRepository attRepo,
                      RouteDomainRepository rdRepo) {
        this.vpcService = vpcService;
        this.vnRepo = vnRepo;
        this.subnetRepo = subnetRepo;
        this.sgRepo = sgRepo;
        this.attRepo = attRepo;
        this.rdRepo = rdRepo;
        this.jsonParser = new JsonParser();
    }

    @Override
    protected Set<String> supportedMethods() {
        return Set.of("GET", "POST", "DELETE");
    }

    @Override
    protected void validate(Map<String, String> params) throws ValidationException {
        // validation done per-route in execute
    }

    @Override
    protected Object execute(Map<String, String> params, HttpExchange exchange) throws Exception {
        String method = exchange.getRequestMethod().toUpperCase();
        String resource = params.getOrDefault("path[2]", "");
        String sub = params.getOrDefault("path[3]", "");

        try {
            return switch (resource) {
                case "vpcs" -> handleVpcs(method, params, exchange);
                case "subnets" -> handleSubnets(method, params, exchange);
                case "security-groups" -> handleSecurityGroups(method, sub, params, exchange);
                case "attachments" -> handleAttachments(method, params, exchange);
                case "route-tables" -> handleRouteTables(method, sub, params, exchange);
                default -> throw new WebException("InvalidResource", "Unknown resource: " + resource);
            };
        } catch (IllegalArgumentException e) {
            throw new ValidationException(e.getMessage());
        } catch (IllegalStateException e) {
            throw new WebException("InvalidState", e.getMessage());
        }
    }

    // =========================================================================
    // VPCs
    // =========================================================================

    private Object handleVpcs(String method, Map<String, String> params, HttpExchange exchange) throws Exception {
        return switch (method) {
            case "GET" -> listVpcs(params);
            case "POST" -> createVpc(exchange);
            case "DELETE" -> deleteVpc(params);
            default -> throw new WebException("MethodNotAllowed", "Method not allowed for vpcs");
        };
    }

    private Object listVpcs(Map<String, String> params) {
        String accountId = params.getOrDefault("accountId", "acct-dev");
        List<VirtualNetwork> vpcs = vnRepo.findByAccountId(accountId);
        List<Map<String, Object>> list = vpcs.stream().map(this::vpcToMap).collect(Collectors.toList());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Vpcs", list);
        return result;
    }

    private Object createVpc(HttpExchange exchange) throws Exception {
        String body = readRequestBody(exchange);
        @SuppressWarnings("unchecked")
        Map<String, Object> bodyMap = (Map<String, Object>) jsonParser.parse(body);
        requireField(bodyMap, "CidrBlock");
        String cidr = (String) bodyMap.get("CidrBlock");
        String accountId = (String) bodyMap.getOrDefault("AccountId", "acct-dev");
        String region = (String) bodyMap.getOrDefault("Region", "us-east-1");
        VirtualNetwork vn = vpcService.createVirtualNetwork(accountId, cidr, region);
        return vpcToMap(vn);
    }

    private Object deleteVpc(Map<String, String> params) {
        String id = params.get("id");
        if (id == null || id.isBlank()) throw new ValidationException("Missing required parameter: id");
        vpcService.deleteVirtualNetwork(id);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Deleted", true);
        result.put("VirtualNetworkId", id);
        return result;
    }

    private Map<String, Object> vpcToMap(VirtualNetwork vn) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("VirtualNetworkId", vn.virtualNetworkId());
        map.put("AccountId", vn.accountId());
        map.put("Vni", vn.vni());
        map.put("CidrBlock", vn.cidrBlock().cidr());
        map.put("DefaultRouteDomainId", vn.defaultRouteDomainId());
        map.put("DefaultSecurityGroupId", vn.defaultSecurityGroupId());
        map.put("DefaultNetworkAclId", vn.defaultNetworkAclId());
        map.put("Region", vn.region());
        map.put("CreatedAt", vn.createdAt());
        return map;
    }

    // =========================================================================
    // Subnets
    // =========================================================================

    private Object handleSubnets(String method, Map<String, String> params, HttpExchange exchange) throws Exception {
        return switch (method) {
            case "GET" -> listSubnets(params);
            case "POST" -> createSubnet(exchange);
            case "DELETE" -> deleteSubnet(params);
            default -> throw new WebException("MethodNotAllowed", "Method not allowed for subnets");
        };
    }

    private Object listSubnets(Map<String, String> params) {
        String vpcId = params.get("vpcId");
        if (vpcId == null || vpcId.isBlank()) throw new ValidationException("Missing required parameter: vpcId");
        List<Subnet> subnets = subnetRepo.findByVirtualNetworkId(vpcId);
        List<Map<String, Object>> list = subnets.stream().map(this::subnetToMap).collect(Collectors.toList());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Subnets", list);
        return result;
    }

    private Object createSubnet(HttpExchange exchange) throws Exception {
        String body = readRequestBody(exchange);
        @SuppressWarnings("unchecked")
        Map<String, Object> bodyMap = (Map<String, Object>) jsonParser.parse(body);
        requireField(bodyMap, "VirtualNetworkId");
        requireField(bodyMap, "CidrBlock");
        requireField(bodyMap, "AvailabilityZone");
        Subnet subnet = vpcService.createSubnet(
                (String) bodyMap.get("VirtualNetworkId"),
                (String) bodyMap.get("CidrBlock"),
                (String) bodyMap.get("AvailabilityZone"));
        return subnetToMap(subnet);
    }

    private Object deleteSubnet(Map<String, String> params) {
        String id = params.get("id");
        if (id == null || id.isBlank()) throw new ValidationException("Missing required parameter: id");
        vpcService.deleteSubnet(id);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Deleted", true);
        result.put("SubnetId", id);
        return result;
    }

    private Map<String, Object> subnetToMap(Subnet s) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("SubnetId", s.subnetId());
        map.put("VirtualNetworkId", s.virtualNetworkId());
        map.put("CidrBlock", s.cidrBlock().cidr());
        map.put("AvailabilityZone", s.availabilityZone());
        map.put("RouteDomainId", s.routeDomainId());
        map.put("NetworkAclId", s.networkAclId());
        map.put("CreatedAt", s.createdAt());
        return map;
    }

    // =========================================================================
    // Security Groups
    // =========================================================================

    private Object handleSecurityGroups(String method, String sub, Map<String, String> params,
                                         HttpExchange exchange) throws Exception {
        if ("rules".equals(sub) && "POST".equals(method)) {
            return addSecurityGroupRule(exchange);
        }
        return switch (method) {
            case "GET" -> listSecurityGroups(params);
            case "POST" -> createSecurityGroup(exchange);
            default -> throw new WebException("MethodNotAllowed", "Method not allowed for security-groups");
        };
    }

    private Object listSecurityGroups(Map<String, String> params) {
        String vpcId = params.get("vpcId");
        if (vpcId == null || vpcId.isBlank()) throw new ValidationException("Missing required parameter: vpcId");
        List<SecurityGroup> sgs = sgRepo.findByVirtualNetworkId(vpcId);
        List<Map<String, Object>> list = sgs.stream().map(this::sgToMap).collect(Collectors.toList());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("SecurityGroups", list);
        return result;
    }

    private Object createSecurityGroup(HttpExchange exchange) throws Exception {
        String body = readRequestBody(exchange);
        @SuppressWarnings("unchecked")
        Map<String, Object> bodyMap = (Map<String, Object>) jsonParser.parse(body);
        requireField(bodyMap, "VirtualNetworkId");
        requireField(bodyMap, "GroupName");
        String description = (String) bodyMap.getOrDefault("Description", "");
        SecurityGroup sg = vpcService.createSecurityGroup(
                (String) bodyMap.get("VirtualNetworkId"),
                (String) bodyMap.get("GroupName"),
                description);
        return sgToMap(sg);
    }

    private Object addSecurityGroupRule(HttpExchange exchange) throws Exception {
        String body = readRequestBody(exchange);
        @SuppressWarnings("unchecked")
        Map<String, Object> bodyMap = (Map<String, Object>) jsonParser.parse(body);
        requireField(bodyMap, "SecurityGroupId");
        requireField(bodyMap, "Direction");
        requireField(bodyMap, "Protocol");
        requireField(bodyMap, "PortRangeStart");
        requireField(bodyMap, "PortRangeEnd");
        requireField(bodyMap, "CidrBlock");

        String sgId = (String) bodyMap.get("SecurityGroupId");
        RuleDirection direction = RuleDirection.valueOf(((String) bodyMap.get("Direction")).toUpperCase());
        SecurityGroupRule rule = new SecurityGroupRule(
                UUID.randomUUID().toString(),
                (String) bodyMap.get("Protocol"),
                ((Number) bodyMap.get("PortRangeStart")).intValue(),
                ((Number) bodyMap.get("PortRangeEnd")).intValue(),
                CidrBlock.parse((String) bodyMap.get("CidrBlock")),
                RuleAction.ALLOW);
        vpcService.addSecurityGroupRule(sgId, rule, direction);

        // Return updated SG
        SecurityGroup updated = sgRepo.findById(sgId)
                .orElseThrow(() -> new NotFoundException("SecurityGroupNotFound", "SecurityGroup not found: " + sgId));
        return sgToMap(updated);
    }

    private Map<String, Object> sgToMap(SecurityGroup sg) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("SecurityGroupId", sg.securityGroupId());
        map.put("VirtualNetworkId", sg.virtualNetworkId());
        map.put("GroupName", sg.groupName());
        map.put("Description", sg.description());
        map.put("IsDefault", sg.isDefault());
        map.put("IngressRules", sg.ingressRules().stream().map(this::ruleToMap).collect(Collectors.toList()));
        map.put("EgressRules", sg.egressRules().stream().map(this::ruleToMap).collect(Collectors.toList()));
        map.put("CreatedAt", sg.createdAt());
        return map;
    }

    private Map<String, Object> ruleToMap(SecurityGroupRule r) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("RuleId", r.ruleId());
        map.put("Protocol", r.protocol());
        map.put("PortRangeStart", r.portRangeStart());
        map.put("PortRangeEnd", r.portRangeEnd());
        map.put("CidrBlock", r.cidrBlock().cidr());
        map.put("Action", r.action().name());
        return map;
    }

    // =========================================================================
    // Attachments
    // =========================================================================

    private Object handleAttachments(String method, Map<String, String> params,
                                      HttpExchange exchange) throws Exception {
        return switch (method) {
            case "GET" -> listAttachments(params);
            case "POST" -> createAttachment(exchange);
            case "DELETE" -> deleteAttachment(params);
            default -> throw new WebException("MethodNotAllowed", "Method not allowed for attachments");
        };
    }

    private Object listAttachments(Map<String, String> params) {
        String subnetId = params.get("subnetId");
        String vpcId = params.get("vpcId");
        List<Attachment> attachments;
        if (subnetId != null && !subnetId.isBlank()) {
            attachments = attRepo.findBySubnetId(subnetId);
        } else if (vpcId != null && !vpcId.isBlank()) {
            attachments = attRepo.findByVirtualNetworkId(vpcId);
        } else {
            throw new ValidationException("Missing required parameter: subnetId or vpcId");
        }
        List<Map<String, Object>> list = attachments.stream().map(this::attToMap).collect(Collectors.toList());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Attachments", list);
        return result;
    }

    private Object createAttachment(HttpExchange exchange) throws Exception {
        String body = readRequestBody(exchange);
        @SuppressWarnings("unchecked")
        Map<String, Object> bodyMap = (Map<String, Object>) jsonParser.parse(body);
        requireField(bodyMap, "SubnetId");
        List<String> sgIds = parseStringList(bodyMap, "SecurityGroupIds");
        boolean isPrimary = (boolean) bodyMap.getOrDefault("IsPrimary", true);
        Attachment att = vpcService.createAttachment(
                (String) bodyMap.get("SubnetId"), sgIds.isEmpty() ? null : sgIds, isPrimary);
        String workloadId = (String) bodyMap.getOrDefault("WorkloadId", null);
        if (workloadId != null && !workloadId.isBlank()) {
            att = vpcService.attachToWorkload(att.attachmentId(), workloadId);
        }
        return attToMap(att);
    }

    private Object deleteAttachment(Map<String, String> params) {
        String id = params.get("id");
        if (id == null || id.isBlank()) throw new ValidationException("Missing required parameter: id");
        vpcService.deleteAttachment(id);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Deleted", true);
        result.put("AttachmentId", id);
        return result;
    }

    private Map<String, Object> attToMap(Attachment a) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("AttachmentId", a.attachmentId());
        map.put("SubnetId", a.subnetId());
        map.put("VirtualNetworkId", a.virtualNetworkId());
        map.put("AvailabilityZone", a.availabilityZone());
        map.put("PrivateIpAddress", a.privateIpAddress());
        map.put("MacAddress", a.macAddress());
        map.put("SecurityGroupIds", a.securityGroupIds());
        map.put("IsPrimary", a.isPrimary());
        map.put("WorkloadId", a.workloadId());
        map.put("CreatedAt", a.createdAt());
        return map;
    }

    // =========================================================================
    // Route Tables
    // =========================================================================

    private Object handleRouteTables(String method, String sub, Map<String, String> params,
                                      HttpExchange exchange) throws Exception {
        if ("routes".equals(sub)) {
            return switch (method) {
                case "POST" -> addRoute(exchange);
                case "DELETE" -> removeRoute(exchange);
                default -> throw new WebException("MethodNotAllowed", "Method not allowed");
            };
        }
        if ("GET".equals(method)) return listRouteTables(params);
        throw new WebException("MethodNotAllowed", "Method not allowed for route-tables");
    }

    private Object listRouteTables(Map<String, String> params) {
        String vpcId = params.get("vpcId");
        if (vpcId == null || vpcId.isBlank()) throw new ValidationException("Missing required parameter: vpcId");
        List<RouteDomain> rds = rdRepo.findByVirtualNetworkId(vpcId);
        List<Map<String, Object>> list = rds.stream().map(this::rdToMap).collect(Collectors.toList());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("RouteTables", list);
        return result;
    }

    private Object addRoute(HttpExchange exchange) throws Exception {
        String body = readRequestBody(exchange);
        @SuppressWarnings("unchecked")
        Map<String, Object> bodyMap = (Map<String, Object>) jsonParser.parse(body);
        requireField(bodyMap, "RouteDomainId");
        requireField(bodyMap, "DestinationCidr");
        requireField(bodyMap, "NextHopType");
        String rdId = (String) bodyMap.get("RouteDomainId");
        String destCidr = (String) bodyMap.get("DestinationCidr");
        NextHopType nhType = NextHopType.valueOf(((String) bodyMap.get("NextHopType")).toUpperCase());
        String targetId = (String) bodyMap.getOrDefault("TargetId", null);
        vpcService.addRoute(rdId, destCidr, new NextHopIntent(nhType, targetId));
        RouteDomain updated = rdRepo.findById(rdId)
                .orElseThrow(() -> new NotFoundException("RouteDomainNotFound", "RouteDomain not found: " + rdId));
        return rdToMap(updated);
    }

    private Object removeRoute(HttpExchange exchange) throws Exception {
        String body = readRequestBody(exchange);
        @SuppressWarnings("unchecked")
        Map<String, Object> bodyMap = (Map<String, Object>) jsonParser.parse(body);
        requireField(bodyMap, "RouteDomainId");
        requireField(bodyMap, "DestinationCidr");
        vpcService.removeRoute(
                (String) bodyMap.get("RouteDomainId"),
                (String) bodyMap.get("DestinationCidr"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Deleted", true);
        return result;
    }

    private Map<String, Object> rdToMap(RouteDomain rd) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("RouteDomainId", rd.routeDomainId());
        map.put("VirtualNetworkId", rd.virtualNetworkId());
        map.put("IsDefault", rd.isDefault());
        map.put("Routes", rd.routes().stream().map(this::routeEntryToMap).collect(Collectors.toList()));
        map.put("CreatedAt", rd.createdAt());
        return map;
    }

    private Map<String, Object> routeEntryToMap(RouteEntry re) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("DestinationCidr", re.destinationCidr().cidr());
        map.put("NextHopType", re.nextHop().type().name());
        map.put("TargetId", re.nextHop().targetId());
        return map;
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private void requireField(Map<String, Object> map, String fieldName) {
        if (!map.containsKey(fieldName) || map.get(fieldName) == null) {
            throw new ValidationException("Missing required field: " + fieldName);
        }
    }

    private List<String> parseStringList(Map<String, Object> map, String key) {
        Object value = map.get(key);
        if (value instanceof List<?> list) {
            return list.stream().map(Object::toString).collect(Collectors.toList());
        }
        return new ArrayList<>();
    }
}
