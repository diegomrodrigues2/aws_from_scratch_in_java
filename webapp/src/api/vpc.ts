import { apiGet, apiPost, apiDelete } from './client';

// ── Types ────────────────────────────────────────────────────────────────────

export interface VpcSummary {
  VirtualNetworkId: string;
  AccountId: string;
  Vni: number;
  CidrBlock: string;
  DefaultRouteDomainId: string;
  DefaultSecurityGroupId: string;
  DefaultNetworkAclId: string;
  Region: string;
  CreatedAt: number;
}

export interface SubnetSummary {
  SubnetId: string;
  VirtualNetworkId: string;
  CidrBlock: string;
  AvailabilityZone: string;
  RouteDomainId: string;
  NetworkAclId: string;
  CreatedAt: number;
}

export interface SecurityGroupRule {
  RuleId: string;
  Protocol: string;
  PortRangeStart: number;
  PortRangeEnd: number;
  CidrBlock: string;
  Action: string;
}

export interface SecurityGroupSummary {
  SecurityGroupId: string;
  VirtualNetworkId: string;
  GroupName: string;
  Description: string;
  IsDefault: boolean;
  IngressRules: SecurityGroupRule[];
  EgressRules: SecurityGroupRule[];
  CreatedAt: number;
}

export interface AttachmentSummary {
  AttachmentId: string;
  SubnetId: string;
  VirtualNetworkId: string;
  AvailabilityZone: string;
  PrivateIpAddress: string;
  MacAddress: string;
  SecurityGroupIds: string[];
  IsPrimary: boolean;
  WorkloadId: string | null;
  CreatedAt: number;
}

export interface RouteEntry {
  DestinationCidr: string;
  NextHopType: string;
  TargetId: string | null;
}

export interface RouteTableSummary {
  RouteDomainId: string;
  VirtualNetworkId: string;
  IsDefault: boolean;
  Routes: RouteEntry[];
  CreatedAt: number;
}

// ── API Functions ────────────────────────────────────────────────────────────

export async function describeVpcs(accountId?: string): Promise<{ Vpcs: VpcSummary[] }> {
  const params = new URLSearchParams();
  if (accountId) params.append('accountId', accountId);
  const query = params.toString();
  return apiGet(query ? `/api/vpc/vpcs?${query}` : '/api/vpc/vpcs');
}

export async function createVpc(cidrBlock: string, region?: string): Promise<VpcSummary> {
  return apiPost('/api/vpc/vpcs', { CidrBlock: cidrBlock, Region: region || 'us-east-1' });
}

export async function deleteVpc(id: string): Promise<{ Deleted: boolean }> {
  return apiDelete(`/api/vpc/vpcs?id=${encodeURIComponent(id)}`);
}

export async function describeSubnets(vpcId: string): Promise<{ Subnets: SubnetSummary[] }> {
  return apiGet(`/api/vpc/subnets?vpcId=${encodeURIComponent(vpcId)}`);
}

export async function createSubnet(
  vpcId: string, cidrBlock: string, az: string
): Promise<SubnetSummary> {
  return apiPost('/api/vpc/subnets', {
    VirtualNetworkId: vpcId, CidrBlock: cidrBlock, AvailabilityZone: az,
  });
}

export async function deleteSubnet(id: string): Promise<{ Deleted: boolean }> {
  return apiDelete(`/api/vpc/subnets?id=${encodeURIComponent(id)}`);
}

export async function describeSecurityGroups(
  vpcId: string
): Promise<{ SecurityGroups: SecurityGroupSummary[] }> {
  return apiGet(`/api/vpc/security-groups?vpcId=${encodeURIComponent(vpcId)}`);
}

export async function createSecurityGroup(
  vpcId: string, groupName: string, description: string
): Promise<SecurityGroupSummary> {
  return apiPost('/api/vpc/security-groups', {
    VirtualNetworkId: vpcId, GroupName: groupName, Description: description,
  });
}

export async function addSecurityGroupRule(
  sgId: string, direction: 'INGRESS' | 'EGRESS',
  protocol: string, portStart: number, portEnd: number, cidr: string
): Promise<SecurityGroupSummary> {
  return apiPost('/api/vpc/security-groups/rules', {
    SecurityGroupId: sgId, Direction: direction,
    Protocol: protocol, PortRangeStart: portStart, PortRangeEnd: portEnd, CidrBlock: cidr,
  });
}

export async function describeAttachments(
  params: { subnetId?: string; vpcId?: string }
): Promise<{ Attachments: AttachmentSummary[] }> {
  const qs = new URLSearchParams();
  if (params.subnetId) qs.append('subnetId', params.subnetId);
  if (params.vpcId) qs.append('vpcId', params.vpcId);
  return apiGet(`/api/vpc/attachments?${qs.toString()}`);
}

export async function createAttachment(
  subnetId: string, sgIds?: string[], workloadId?: string
): Promise<AttachmentSummary> {
  return apiPost('/api/vpc/attachments', {
    SubnetId: subnetId,
    SecurityGroupIds: sgIds,
    WorkloadId: workloadId,
    IsPrimary: true,
  });
}

export async function describeRouteTables(
  vpcId: string
): Promise<{ RouteTables: RouteTableSummary[] }> {
  return apiGet(`/api/vpc/route-tables?vpcId=${encodeURIComponent(vpcId)}`);
}

export async function addRoute(
  routeDomainId: string, destCidr: string, nextHopType: string, targetId?: string
): Promise<RouteTableSummary> {
  return apiPost('/api/vpc/route-tables/routes', {
    RouteDomainId: routeDomainId, DestinationCidr: destCidr,
    NextHopType: nextHopType, TargetId: targetId,
  });
}
