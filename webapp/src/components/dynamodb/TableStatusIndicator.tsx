import React from 'react';
import StatusIndicator, { StatusIndicatorProps } from '@cloudscape-design/components/status-indicator';
import { TableStatus } from '../../api/dynamodb';

const STATUS_TYPE: Record<TableStatus, StatusIndicatorProps.Type> = {
  ACTIVE: 'success',
  CREATING: 'in-progress',
  UPDATING: 'in-progress',
  DELETING: 'error',
};

export function TableStatusIndicator({ status }: { status: TableStatus }) {
  return <StatusIndicator type={STATUS_TYPE[status] ?? 'info'}>{status}</StatusIndicator>;
}

export function NodeHealthIndicator({ health }: { health: string }) {
  const type: StatusIndicatorProps.Type =
    health === 'HEALTHY' ? 'success' :
    health === 'STARTING' ? 'in-progress' :
    health === 'STOPPING' ? 'in-progress' : 'error';
  return <StatusIndicator type={type}>{health}</StatusIndicator>;
}
