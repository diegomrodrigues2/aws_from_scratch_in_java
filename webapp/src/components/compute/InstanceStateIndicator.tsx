import React from 'react';
import { StatusIndicator, StatusIndicatorProps } from '@cloudscape-design/components';
import { InstanceState } from '../../api/compute';

const STATE_TYPE: Record<InstanceState, StatusIndicatorProps.Type> = {
  RUNNING: 'success',
  PENDING: 'in-progress',
  STOPPING: 'in-progress',
  STOPPED: 'stopped',
  SHUTTING_DOWN: 'error',
  TERMINATED: 'error',
};

const STATE_LABEL: Record<InstanceState, string> = {
  RUNNING: 'Running',
  PENDING: 'Pending',
  STOPPING: 'Stopping',
  STOPPED: 'Stopped',
  SHUTTING_DOWN: 'Shutting Down',
  TERMINATED: 'Terminated',
};

interface InstanceStateIndicatorProps {
  state: InstanceState;
}

export const InstanceStateIndicator: React.FC<InstanceStateIndicatorProps> = ({ state }) => {
  return (
    <StatusIndicator type={STATE_TYPE[state]}>
      {STATE_LABEL[state]}
    </StatusIndicator>
  );
};
