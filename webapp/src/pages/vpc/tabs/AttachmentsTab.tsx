import React, { useCallback, useEffect, useState } from 'react';
import Table from '@cloudscape-design/components/table';
import Header from '@cloudscape-design/components/header';
import Button from '@cloudscape-design/components/button';
import SpaceBetween from '@cloudscape-design/components/space-between';
import Modal from '@cloudscape-design/components/modal';
import Box from '@cloudscape-design/components/box';
import FormField from '@cloudscape-design/components/form-field';
import Input from '@cloudscape-design/components/input';
import Select from '@cloudscape-design/components/select';
import StatusIndicator from '@cloudscape-design/components/status-indicator';
import {
  describeAttachments, describeSubnets, createAttachment,
  AttachmentSummary, SubnetSummary,
} from '../../../api/vpc';
import LoadingSpinner from '../../../components/LoadingSpinner';
import ErrorAlert from '../../../components/ErrorAlert';

interface AttachmentsTabProps { vpcId: string; }

export default function AttachmentsTab({ vpcId }: AttachmentsTabProps) {
  const [attachments, setAttachments] = useState<AttachmentSummary[]>([]);
  const [subnets, setSubnets] = useState<SubnetSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [actionLoading, setActionLoading] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);

  const [createModal, setCreateModal] = useState(false);
  const [selectedSubnet, setSelectedSubnet] = useState<string>('');
  const [workloadId, setWorkloadId] = useState('');

  const load = useCallback(() => {
    setLoading(true);
    setError(null);
    Promise.all([
      describeAttachments({ vpcId }),
      describeSubnets(vpcId),
    ])
      .then(([attRes, subRes]) => {
        setAttachments(attRes.Attachments);
        setSubnets(subRes.Subnets);
      })
      .catch((e) => setError(e.message))
      .finally(() => setLoading(false));
  }, [vpcId]);

  useEffect(() => { load(); }, [load]);

  const handleCreate = async () => {
    setCreateModal(false);
    setActionLoading(true);
    setActionError(null);
    try {
      await createAttachment(selectedSubnet, undefined, workloadId || undefined);
      setSelectedSubnet('');
      setWorkloadId('');
      load();
    } catch (e: any) { setActionError(e.message); }
    finally { setActionLoading(false); }
  };

  if (loading) return <LoadingSpinner />;
  if (error) return <ErrorAlert message={error} />;

  return (
    <>
      {actionError && <ErrorAlert message={actionError} />}
      <Table
        items={attachments}
        trackBy="AttachmentId"
        loading={actionLoading}
        header={
          <Header
            variant="h2"
            actions={
              <SpaceBetween direction="horizontal" size="xs">
                <Button iconName="refresh" onClick={load} />
                <Button variant="primary" onClick={() => setCreateModal(true)}>Create Network Interface</Button>
              </SpaceBetween>
            }
          >
            Network Interfaces (ENIs)
          </Header>
        }
        columnDefinitions={[
          { id: 'attId', header: 'Interface ID', cell: (a) => a.AttachmentId },
          { id: 'subnet', header: 'Subnet', cell: (a) => a.SubnetId },
          { id: 'ip', header: 'Private IP', cell: (a) => a.PrivateIpAddress },
          { id: 'mac', header: 'MAC Address', cell: (a) => a.MacAddress },
          { id: 'az', header: 'AZ', cell: (a) => a.AvailabilityZone },
          {
            id: 'workload', header: 'Attached To', cell: (a) =>
              a.WorkloadId
                ? <StatusIndicator type="success">{a.WorkloadId}</StatusIndicator>
                : <StatusIndicator type="stopped">Detached</StatusIndicator>,
          },
          { id: 'sgs', header: 'Security Groups', cell: (a) => a.SecurityGroupIds.join(', ') },
          { id: 'primary', header: 'Primary', cell: (a) => a.IsPrimary ? 'Yes' : 'No' },
          { id: 'createdAt', header: 'Created At', cell: (a) => new Date(a.CreatedAt).toLocaleString() },
        ]}
      />

      <Modal visible={createModal} onDismiss={() => setCreateModal(false)} header="Create Network Interface"
        footer={<Box float="right"><SpaceBetween direction="horizontal" size="xs">
          <Button variant="link" onClick={() => setCreateModal(false)}>Cancel</Button>
          <Button variant="primary" onClick={handleCreate} disabled={!selectedSubnet}>Create</Button>
        </SpaceBetween></Box>}
      >
        <SpaceBetween size="m">
          <FormField label="Subnet">
            <Select
              selectedOption={selectedSubnet ? { label: selectedSubnet, value: selectedSubnet } : null}
              onChange={({ detail }) => setSelectedSubnet(detail.selectedOption.value!)}
              options={subnets.map((s) => ({ label: `${s.SubnetId} (${s.CidrBlock})`, value: s.SubnetId }))}
              placeholder="Select a subnet"
            />
          </FormField>
          <FormField label="Workload ID (optional)" description="Instance ID to attach to">
            <Input value={workloadId} onChange={({ detail }) => setWorkloadId(detail.value)} placeholder="i-xxx" />
          </FormField>
        </SpaceBetween>
      </Modal>
    </>
  );
}
