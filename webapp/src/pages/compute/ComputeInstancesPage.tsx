import React, { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import Table from '@cloudscape-design/components/table';
import Header from '@cloudscape-design/components/header';
import Button from '@cloudscape-design/components/button';
import TextFilter from '@cloudscape-design/components/text-filter';
import SpaceBetween from '@cloudscape-design/components/space-between';
import Modal from '@cloudscape-design/components/modal';
import Box from '@cloudscape-design/components/box';
import FormField from '@cloudscape-design/components/form-field';
import Input from '@cloudscape-design/components/input';
import Link from '@cloudscape-design/components/link';
import {
  describeInstances,
  getEnabledActions,
  isTerminateConfirmEnabled,
  startInstances,
  stopInstances,
  rebootInstances,
  terminateInstances,
  InstanceSummary,
} from '../../api/compute';
import { InstanceStateIndicator } from '../../components/compute/InstanceStateIndicator';
import LoadingSpinner from '../../components/LoadingSpinner';
import ErrorAlert from '../../components/ErrorAlert';

export default function ComputeInstancesPage() {
  const navigate = useNavigate();

  const [instances, setInstances] = useState<InstanceSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [selectedItems, setSelectedItems] = useState<InstanceSummary[]>([]);
  const [filterText, setFilterText] = useState('');
  const [actionLoading, setActionLoading] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);

  // Stop modal state
  const [stopModal, setStopModal] = useState(false);

  // Terminate modal state
  const [terminateModal, setTerminateModal] = useState<{ visible: boolean; confirmText: string }>({
    visible: false,
    confirmText: '',
  });

  const loadInstances = useCallback(() => {
    setLoading(true);
    setError(null);
    describeInstances()
      .then((res) => setInstances(res.Instances))
      .catch((e) => setError(e.message))
      .finally(() => setLoading(false));
  }, []);

  useEffect(() => {
    loadInstances();
  }, [loadInstances]);

  const filteredInstances = filterText
    ? instances.filter(
        (i) =>
          i.State.toLowerCase().includes(filterText.toLowerCase()) ||
          i.InstanceId.toLowerCase().includes(filterText.toLowerCase()) ||
          i.InstanceTypeId.toLowerCase().includes(filterText.toLowerCase())
      )
    : instances;

  const enabledActions = getEnabledActions(selectedItems.map((i) => i.State));
  const selectedIds = selectedItems.map((i) => i.InstanceId);

  const handleStart = async () => {
    setActionLoading(true);
    setActionError(null);
    try {
      await startInstances(selectedIds);
      setSelectedItems([]);
      loadInstances();
    } catch (e: any) {
      setActionError(e.message);
    } finally {
      setActionLoading(false);
    }
  };

  const handleReboot = async () => {
    setActionLoading(true);
    setActionError(null);
    try {
      await rebootInstances(selectedIds);
      setSelectedItems([]);
      loadInstances();
    } catch (e: any) {
      setActionError(e.message);
    } finally {
      setActionLoading(false);
    }
  };

  const handleStopConfirm = async () => {
    setStopModal(false);
    setActionLoading(true);
    setActionError(null);
    try {
      await stopInstances(selectedIds);
      setSelectedItems([]);
      loadInstances();
    } catch (e: any) {
      setActionError(e.message);
    } finally {
      setActionLoading(false);
    }
  };

  const handleTerminateConfirm = async () => {
    setTerminateModal({ visible: false, confirmText: '' });
    setActionLoading(true);
    setActionError(null);
    try {
      await terminateInstances(selectedIds);
      setSelectedItems([]);
      loadInstances();
    } catch (e: any) {
      setActionError(e.message);
    } finally {
      setActionLoading(false);
    }
  };

  if (loading) return <LoadingSpinner />;
  if (error) return <ErrorAlert message={error} />;

  return (
    <>
      {actionError && <ErrorAlert message={actionError} />}

      <Table
        selectionType="multi"
        selectedItems={selectedItems}
        onSelectionChange={({ detail }) => setSelectedItems(detail.selectedItems)}
        trackBy="InstanceId"
        items={filteredInstances}
        loading={actionLoading}
        header={
          <Header
            variant="h1"
            actions={
              <SpaceBetween direction="horizontal" size="xs">
                <Button
                  disabled={!enabledActions.stop}
                  onClick={() => setStopModal(true)}
                >
                  Stop
                </Button>
                <Button
                  disabled={!enabledActions.start}
                  onClick={handleStart}
                >
                  Start
                </Button>
                <Button
                  disabled={!enabledActions.reboot}
                  onClick={handleReboot}
                >
                  Reboot
                </Button>
                <Button
                  disabled={!enabledActions.terminate}
                  onClick={() => setTerminateModal({ visible: true, confirmText: '' })}
                >
                  Terminate
                </Button>
                <Button iconName="refresh" onClick={loadInstances} />
                <Button variant="primary" onClick={() => navigate('/compute/launch')}>
                  Launch Instance
                </Button>
              </SpaceBetween>
            }
          >
            Instances
          </Header>
        }
        filter={
          <TextFilter
            filteringText={filterText}
            filteringPlaceholder="Filter by state, ID, or type"
            onChange={({ detail }) => setFilterText(detail.filteringText)}
          />
        }
        columnDefinitions={[
          {
            id: 'instanceId',
            header: 'Instance ID',
            cell: (i) => (
              <Link onFollow={() => navigate(`/compute/instances/${i.InstanceId}`)}>
                {i.InstanceId}
              </Link>
            ),
          },
          {
            id: 'state',
            header: 'State',
            cell: (i) => <InstanceStateIndicator state={i.State} />,
          },
          {
            id: 'instanceType',
            header: 'Instance Type',
            cell: (i) => i.InstanceTypeId,
          },
          {
            id: 'vcpus',
            header: 'vCPUs',
            cell: (i) => i.VCPUs,
          },
          {
            id: 'memory',
            header: 'Memory (MB)',
            cell: (i) => i.MemoryMB,
          },
          {
            id: 'privateIp',
            header: 'Private IP',
            cell: (i) => i.PrivateIpAddress || '-',
          },
          {
            id: 'publicIp',
            header: 'Public IP',
            cell: (i) => i.PublicIpAddress || '-',
          },
          {
            id: 'az',
            header: 'Availability Zone',
            cell: (i) => i.AvailabilityZone,
          },
          {
            id: 'createdAt',
            header: 'Created At',
            cell: (i) => new Date(i.CreatedAt).toLocaleString(),
          },
        ]}
      />

      {/* Stop confirmation modal */}
      <Modal
        visible={stopModal}
        onDismiss={() => setStopModal(false)}
        header="Stop Instances"
        footer={
          <Box float="right">
            <SpaceBetween direction="horizontal" size="xs">
              <Button variant="link" onClick={() => setStopModal(false)}>
                Cancel
              </Button>
              <Button variant="primary" onClick={handleStopConfirm}>
                Stop
              </Button>
            </SpaceBetween>
          </Box>
        }
      >
        <SpaceBetween size="m">
          <Box>The following instances will be stopped:</Box>
          <ul>
            {selectedItems.map((i) => (
              <li key={i.InstanceId}>{i.InstanceId}</li>
            ))}
          </ul>
        </SpaceBetween>
      </Modal>

      {/* Terminate confirmation modal */}
      <Modal
        visible={terminateModal.visible}
        onDismiss={() => setTerminateModal({ visible: false, confirmText: '' })}
        header="Terminate Instances"
        footer={
          <Box float="right">
            <SpaceBetween direction="horizontal" size="xs">
              <Button
                variant="link"
                onClick={() => setTerminateModal({ visible: false, confirmText: '' })}
              >
                Cancel
              </Button>
              <Button
                variant="primary"
                disabled={!isTerminateConfirmEnabled(terminateModal.confirmText)}
                onClick={handleTerminateConfirm}
              >
                Terminate
              </Button>
            </SpaceBetween>
          </Box>
        }
      >
        <SpaceBetween size="m">
          <Box>
            This action is irreversible. Type <strong>terminate</strong> to confirm.
          </Box>
          <FormField label="Confirmation">
            <Input
              value={terminateModal.confirmText}
              onChange={({ detail }) =>
                setTerminateModal((prev) => ({ ...prev, confirmText: detail.value }))
              }
              placeholder="terminate"
            />
          </FormField>
        </SpaceBetween>
      </Modal>
    </>
  );
}
