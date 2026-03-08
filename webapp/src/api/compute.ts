import { apiGet, apiPost } from './client';

// Types and Interfaces

export type InstanceState =
  | 'PENDING'
  | 'RUNNING'
  | 'STOPPING'
  | 'STOPPED'
  | 'SHUTTING_DOWN'
  | 'TERMINATED';

export const ALL_STATES: InstanceState[] = [
  'PENDING',
  'RUNNING',
  'STOPPING',
  'STOPPED',
  'SHUTTING_DOWN',
  'TERMINATED',
];

export interface InstanceSummary {
  InstanceId: string;
  AccountId: string;
  Region: string;
  AvailabilityZone: string;
  State: InstanceState;
  InstanceTypeId: string;
  VCPUs: number;
  MemoryMB: number;
  PrivateIpAddress: string;
  PublicIpAddress: string;
  Tags: Record<string, string>;
  CreatedAt: number; // epoch millis
}

export interface InstanceStatus {
  InstanceId: string;
  State: InstanceState;
  Health: string;
  AppliedVersion: number;
  Error: string | null;
  ErrorIsTransient: boolean;
  LastReportedAt: number; // epoch millis
}

export interface DescribeInstancesResponse {
  RequestId: string;
  Instances: InstanceSummary[];
}

export interface DescribeInstanceStatusResponse {
  RequestId: string;
  Statuses: InstanceStatus[];
}

export interface BlockDeviceMappingRequest {
  DeviceName: string;
  SizeGB: number;
  VolumeType: string;
  DeleteOnTermination: boolean;
}

export interface RunInstancesRequest {
  InstanceTypeId: string;
  ImageId: string;
  SubnetId: string;
  MinCount: number;
  MaxCount: number;
  SecurityGroupIds?: string[];
  UserData?: string;
  PlacementGroupId?: string;
  AvailabilityZone?: string;
  Tags?: Record<string, string>;
  BlockDeviceMappings?: BlockDeviceMappingRequest[];
}

export interface RunInstancesResponse {
  RequestId: string;
  InstanceIds: string[];
}

export interface InstanceActionResponse {
  RequestId: string;
  InstanceIds: string[];
}

// API Functions

export async function describeInstances(
  instanceIds?: string[],
  state?: InstanceState[],
  tags?: Record<string, string>
): Promise<DescribeInstancesResponse> {
  const params = new URLSearchParams();
  if (instanceIds && instanceIds.length > 0) {
    params.append('instanceIds', instanceIds.join(','));
  }
  if (state && state.length > 0) {
    params.append('state', state.join(','));
  }
  if (tags) {
    Object.entries(tags).forEach(([key, value]) => {
      params.append(`tag:${key}`, value);
    });
  }
  const query = params.toString();
  const path = query ? `/api/compute/instances?${query}` : '/api/compute/instances';
  return apiGet<DescribeInstancesResponse>(path);
}

export async function describeInstanceStatus(
  instanceIds?: string[]
): Promise<DescribeInstanceStatusResponse> {
  const params = new URLSearchParams();
  if (instanceIds && instanceIds.length > 0) {
    params.append('instanceIds', instanceIds.join(','));
  }
  const query = params.toString();
  const path = query ? `/api/compute/instances/status?${query}` : '/api/compute/instances/status';
  return apiGet<DescribeInstanceStatusResponse>(path);
}

export async function runInstances(
  request: RunInstancesRequest
): Promise<RunInstancesResponse> {
  return apiPost<RunInstancesResponse>('/api/compute/instances/run', request);
}

export async function stopInstances(
  instanceIds: string[]
): Promise<InstanceActionResponse> {
  return apiPost<InstanceActionResponse>('/api/compute/instances/stop', {
    InstanceIds: instanceIds,
  });
}

export async function startInstances(
  instanceIds: string[]
): Promise<InstanceActionResponse> {
  return apiPost<InstanceActionResponse>('/api/compute/instances/start', {
    InstanceIds: instanceIds,
  });
}

export async function rebootInstances(
  instanceIds: string[]
): Promise<InstanceActionResponse> {
  return apiPost<InstanceActionResponse>('/api/compute/instances/reboot', {
    InstanceIds: instanceIds,
  });
}

export async function terminateInstances(
  instanceIds: string[]
): Promise<InstanceActionResponse> {
  return apiPost<InstanceActionResponse>('/api/compute/instances/terminate', {
    InstanceIds: instanceIds,
  });
}

// Pure Functions

export interface EnabledActions {
  stop: boolean;
  start: boolean;
  reboot: boolean;
  terminate: boolean;
}

export function getEnabledActions(selectedStates: InstanceState[]): EnabledActions {
  if (selectedStates.length === 0) {
    return { stop: false, start: false, reboot: false, terminate: false };
  }

  const allTerminated = selectedStates.every((s) => s === 'TERMINATED');
  if (allTerminated) {
    return { stop: false, start: false, reboot: false, terminate: false };
  }

  const allRunning = selectedStates.every((s) => s === 'RUNNING');
  const allStopped = selectedStates.every((s) => s === 'STOPPED');
  const allTransient = selectedStates.every(
    (s) => s === 'PENDING' || s === 'STOPPING' || s === 'SHUTTING_DOWN'
  );

  return {
    stop: allRunning,
    start: allStopped,
    reboot: allRunning,
    terminate: !allTerminated,
  };
}

export function isTerminateConfirmEnabled(text: string): boolean {
  return text === 'terminate';
}
