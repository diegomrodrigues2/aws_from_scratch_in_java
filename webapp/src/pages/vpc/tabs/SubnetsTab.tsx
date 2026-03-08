import React, { useCallback, useEffect, useState } from 'react';
import Table from '@cloudscape-design/components/table';
import Header from '@cloudscape-design/components/header';
import Button from '@cloudscape-design/components/button';
import SpaceBetween from '@cloudscape-design/components/space-between';
import Modal from '@cloudscape-design/components/modal';
import Box from '@cloudscape-design/components/box';
import FormField from '@cloudscape-design/components/form-field';
import Input from '@cloudscape-design/components/input';
import {
  describeSubnets, createSubnet, deleteSubnet, SubnetSummary,
} from '../../../api/vpc';
import LoadingSpinner from '../../../components/LoadingSpinner';
import ErrorAlert from '../../../components/ErrorAlert';

interface SubnetsTabProps { vpcId: string; }

export default function SubnetsTab({ vpcId }: SubnetsTabProps) {
  const [subnets, setSubnets] = useState<SubnetSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [selectedItems, setSelectedItems] = useState<SubnetSummary[]>([]);
  const [actionLoading, setActionLoading] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);

  const [createModal, setCreateModal] = useState(false);
  const [newCidr, setNewCidr] = useState('');
  const [newAz, setNewAz] = useState('us-east-1a');
  const [deleteModal, setDeleteModal] = useState(false);

  const load = useCallback(() => {
    setLoading(true);
    setError(null);
    describeSubnets(vpcId)
      .then((res) => setSubnets(res.Subnets))
      .catch((e) => setError(e.message))
      .finally(() => setLoading(false));
  }, [vpcId]);

  useEffect(() => { load(); }, [load]);

  const handleCreate = async () => {
    setCreateModal(false);
    setActionLoading(true);
    setActionError(null);
    try {
      await createSubnet(vpcId, newCidr, newAz);
      setNewCidr('');
      load();
    } catch (e: any) { setActionError(e.message); }
    finally { setActionLoading(false); }
  };

  const handleDelete = async () => {
    setDeleteModal(false);
    setActionLoading(true);
    setActionError(null);
    try {
      for (const s of selectedItems) await deleteSubnet(s.SubnetId);
      setSelectedItems([]);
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
        selectionType="multi"
        selectedItems={selectedItems}
        onSelectionChange={({ detail }) => setSelectedItems(detail.selectedItems)}
        trackBy="SubnetId"
        items={subnets}
        loading={actionLoading}
        header={
          <Header
            variant="h2"
            actions={
              <SpaceBetween direction="horizontal" size="xs">
                <Button disabled={selectedItems.length === 0} onClick={() => setDeleteModal(true)}>Delete</Button>
                <Button iconName="refresh" onClick={load} />
                <Button variant="primary" onClick={() => setCreateModal(true)}>Create Subnet</Button>
              </SpaceBetween>
            }
          >
            Subnets
          </Header>
        }
        columnDefinitions={[
          { id: 'subnetId', header: 'Subnet ID', cell: (s) => s.SubnetId },
          { id: 'cidr', header: 'CIDR Block', cell: (s) => s.CidrBlock },
          { id: 'az', header: 'Availability Zone', cell: (s) => s.AvailabilityZone },
          { id: 'routeDomain', header: 'Route Table', cell: (s) => s.RouteDomainId },
          { id: 'nacl', header: 'Network ACL', cell: (s) => s.NetworkAclId },
          { id: 'createdAt', header: 'Created At', cell: (s) => new Date(s.CreatedAt).toLocaleString() },
        ]}
      />

      <Modal visible={createModal} onDismiss={() => setCreateModal(false)} header="Create Subnet"
        footer={<Box float="right"><SpaceBetween direction="horizontal" size="xs">
          <Button variant="link" onClick={() => setCreateModal(false)}>Cancel</Button>
          <Button variant="primary" onClick={handleCreate} disabled={!newCidr}>Create</Button>
        </SpaceBetween></Box>}
      >
        <SpaceBetween size="m">
          <FormField label="CIDR Block" description="Must be within the VPC CIDR range">
            <Input value={newCidr} onChange={({ detail }) => setNewCidr(detail.value)} placeholder="10.0.2.0/24" />
          </FormField>
          <FormField label="Availability Zone">
            <Input value={newAz} onChange={({ detail }) => setNewAz(detail.value)} placeholder="us-east-1a" />
          </FormField>
        </SpaceBetween>
      </Modal>

      <Modal visible={deleteModal} onDismiss={() => setDeleteModal(false)} header="Delete Subnets"
        footer={<Box float="right"><SpaceBetween direction="horizontal" size="xs">
          <Button variant="link" onClick={() => setDeleteModal(false)}>Cancel</Button>
          <Button variant="primary" onClick={handleDelete}>Delete</Button>
        </SpaceBetween></Box>}
      >
        <Box>The following subnets will be deleted:</Box>
        <ul>{selectedItems.map((s) => <li key={s.SubnetId}>{s.SubnetId} ({s.CidrBlock})</li>)}</ul>
      </Modal>
    </>
  );
}
