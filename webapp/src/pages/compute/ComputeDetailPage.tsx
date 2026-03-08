import React, { useCallback, useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import BreadcrumbGroup from '@cloudscape-design/components/breadcrumb-group';
import Button from '@cloudscape-design/components/button';
import ColumnLayout from '@cloudscape-design/components/column-layout';
import Container from '@cloudscape-design/components/container';
import FormField from '@cloudscape-design/components/form-field';
import Header from '@cloudscape-design/components/header';
import Input from '@cloudscape-design/components/input';
import Modal from '@cloudscape-design/components/modal';
import Box from '@cloudscape-design/components/box';
import SpaceBetween from '@cloudscape-design/components/space-between';
import Table from '@cloudscape-design/components/table';
import {
  describeInstances,
  describeInstanceStatus,
  getEnabledActions,
  isTerminateConfirmEnabled,
  startInstances,
  stopInstances,
  rebootInstances,
  terminateInstances,
  InstanceSummary,
  InstanceStatus,
} from '../../api/compute';
import { InstanceStateIndicator } from '../../components/compute/InstanceStateIndicator';
import LoadingSpinner from '../../components/LoadingSpinner';
import ErrorAlert from '../../components/ErrorAlert';

function formatTimestamp(epochMillis: number): string {
  return new Date(epochMillis).toLocaleString();
}

export default function ComputeDetailPage() {
  const { instanceId } = useParams<{ instanceId: string }>();
  const navigate = useNavigate();

  const [instance, setInstance] = useState<InstanceSummary | null>(null);
  const [status, setStatus] = useState<InstanceStatus | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [actionLoading, setActionLoading] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);

  // Stop modal state
  const [stopModal, setStopModal] = useState(false);

  // Terminate modal state
  const [terminateModal, setTerminateModal] = useState<{ visible: boolean; confirmText: string }>({
    visible: false,
    confirmText: '',
  });

  const loadData = useCallback(() => {
    if (!instanceId) return;
    setLoading(true);
    setError(null);
    Promise.all([
      describeInstances([instanceId]),
      describeInstanceStatus([instanceId]),
    ])
      .then(([instancesRes, statusRes]) => {
        setInstance(instancesRes.Instances[0] ?? null);
        setStatus(statusRes.Statuses[0] ?? null);
      })
      .catch((e) => setError(e.message))
      .finally(() => setLoading(false));
  }, [instanceId]);

  useEffect(() => {
    loadData();
  }, [loadData]);

  const enabledActions = instance
    ? getEnabledActions([instance.State])
    : { stop: false, start: false, reboot: false, terminate: false };

  const handleStart = async () => {
    if (!instanceId) return;
    setActionLoading(true);
    setActionError(null);
    try {
      await startInstances([instanceId]);
      loadData();
    } catch (e: any) {
      setActionError(e.message);
    } finally {
      setActionLoading(false);
    }
  };

  const handleReboot = async () => {
    if (!instanceId) return;
    setActionLoading(true);
    setActionError(null);
    try {
      await rebootInstances([instanceId]);
      loadData();
    } catch (e: any) {
      setActionError(e.message);
    } finally {
      setActionLoading(false);
    }
  };

  const handleStopConfirm = async () => {
    if (!instanceId) return;
    setStopModal(false);
    setActionLoading(true);
    setActionError(null);
    try {
      await stopInstances([instanceId]);
      loadData();
    } catch (e: any) {
      setActionError(e.message);
    } finally {
      setActionLoading(false);
    }
  };

  const handleTerminateConfirm = async () => {
    if (!instanceId) return;
    setTerminateModal({ visible: false, confirmText: '' });
    setActionLoading(true);
    setActionError(null);
    try {
      await terminateInstances([instanceId]);
      loadData();
    } catch (e: any) {
      setActionError(e.message);
    } finally {
      setActionLoading(false);
    }
  };

  if (loading) return <LoadingSpinner />;
  if (error) return <ErrorAlert message={error} />;
  if (!instance) return <ErrorAlert message={`Instance ${instanceId} not found`} />;

  const tagItems = Object.entries(instance.Tags).map(([key, value]) => ({ key, value }));

  return (
    <SpaceBetween size="l">
      <BreadcrumbGroup
        items={[
          { text: 'Compute', href: '/compute' },
          { text: 'Instances', href: '/compute' },
          { text: instanceId ?? '', href: '#' },
        ]}
        onFollow={(e) => {
          e.preventDefault();
          if (e.detail.href !== '#') navigate(e.detail.href);
        }}
      />

      {actionError && <ErrorAlert message={actionError} />}

      {/* Summary section */}
      <Container
        header={
          <Header
            variant="h2"
            actions={
              <SpaceBetween direction="horizontal" size="xs">
                <Button
                  disabled={!enabledActions.stop || actionLoading}
                  onClick={() => setStopModal(true)}
                >
                  Stop
                </Button>
                <Button
                  disabled={!enabledActions.start || actionLoading}
                  loading={actionLoading && enabledActions.start}
                  onClick={handleStart}
                >
                  Start
                </Button>
                <Button
                  disabled={!enabledActions.reboot || actionLoading}
                  loading={actionLoading && enabledActions.reboot}
                  onClick={handleReboot}
                >
                  Reboot
                </Button>
                <Button
                  disabled={!enabledActions.terminate || actionLoading}
                  onClick={() => setTerminateModal({ visible: true, confirmText: '' })}
                >
                  Terminate
                </Button>
              </SpaceBetween>
            }
          >
            Resumo
          </Header>
        }
      >
        <ColumnLayout columns={3} variant="text-grid">
          <div>
            <Box variant="awsui-key-label">Instance ID</Box>
            <Box>{instance.InstanceId}</Box>
          </div>
          <div>
            <Box variant="awsui-key-label">State</Box>
            <InstanceStateIndicator state={instance.State} />
          </div>
          <div>
            <Box variant="awsui-key-label">Instance Type</Box>
            <Box>{instance.InstanceTypeId}</Box>
          </div>
          <div>
            <Box variant="awsui-key-label">Account ID</Box>
            <Box>{instance.AccountId}</Box>
          </div>
          <div>
            <Box variant="awsui-key-label">Region</Box>
            <Box>{instance.Region}</Box>
          </div>
          <div>
            <Box variant="awsui-key-label">Availability Zone</Box>
            <Box>{instance.AvailabilityZone}</Box>
          </div>
          <div>
            <Box variant="awsui-key-label">Created At</Box>
            <Box>{formatTimestamp(instance.CreatedAt)}</Box>
          </div>
        </ColumnLayout>
      </Container>

      {/* Network section */}
      <Container header={<Header variant="h2">Rede</Header>}>
        <ColumnLayout columns={2} variant="text-grid">
          <div>
            <Box variant="awsui-key-label">Private IP Address</Box>
            <Box>{instance.PrivateIpAddress || '-'}</Box>
          </div>
          <div>
            <Box variant="awsui-key-label">Public IP Address</Box>
            <Box>{instance.PublicIpAddress || '-'}</Box>
          </div>
        </ColumnLayout>
      </Container>

      {/* Health section */}
      <Container header={<Header variant="h2">Saúde</Header>}>
        {status ? (
          <ColumnLayout columns={3} variant="text-grid">
            <div>
              <Box variant="awsui-key-label">Health</Box>
              <Box>{status.Health}</Box>
            </div>
            <div>
              <Box variant="awsui-key-label">Applied Version</Box>
              <Box>{status.AppliedVersion}</Box>
            </div>
            <div>
              <Box variant="awsui-key-label">Error Is Transient</Box>
              <Box>{status.ErrorIsTransient ? 'Yes' : 'No'}</Box>
            </div>
            {status.Error && (
              <div>
                <Box variant="awsui-key-label">Error</Box>
                <Box color="text-status-error">{status.Error}</Box>
              </div>
            )}
            <div>
              <Box variant="awsui-key-label">Last Reported At</Box>
              <Box>{formatTimestamp(status.LastReportedAt)}</Box>
            </div>
          </ColumnLayout>
        ) : (
          <Box color="text-body-secondary">No health status available</Box>
        )}
      </Container>

      {/* Tags section */}
      <Container header={<Header variant="h2">Tags</Header>}>
        <Table
          items={tagItems}
          columnDefinitions={[
            { id: 'key', header: 'Key', cell: (item) => item.key },
            { id: 'value', header: 'Value', cell: (item) => item.value },
          ]}
          empty={<Box color="text-body-secondary">No tags</Box>}
        />
      </Container>

      {/* Stop confirmation modal */}
      <Modal
        visible={stopModal}
        onDismiss={() => setStopModal(false)}
        header="Stop Instance"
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
          <Box>The following instance will be stopped:</Box>
          <ul>
            <li>{instanceId}</li>
          </ul>
        </SpaceBetween>
      </Modal>

      {/* Terminate confirmation modal */}
      <Modal
        visible={terminateModal.visible}
        onDismiss={() => setTerminateModal({ visible: false, confirmText: '' })}
        header="Terminate Instance"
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
    </SpaceBetween>
  );
}
