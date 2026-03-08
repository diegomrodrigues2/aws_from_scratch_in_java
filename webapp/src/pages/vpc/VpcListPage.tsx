import React, { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import Table from '@cloudscape-design/components/table';
import Header from '@cloudscape-design/components/header';
import Button from '@cloudscape-design/components/button';
import SpaceBetween from '@cloudscape-design/components/space-between';
import Modal from '@cloudscape-design/components/modal';
import Box from '@cloudscape-design/components/box';
import FormField from '@cloudscape-design/components/form-field';
import Input from '@cloudscape-design/components/input';
import Link from '@cloudscape-design/components/link';
import TextFilter from '@cloudscape-design/components/text-filter';
import { describeVpcs, createVpc, deleteVpc, VpcSummary } from '../../api/vpc';
import LoadingSpinner from '../../components/LoadingSpinner';
import ErrorAlert from '../../components/ErrorAlert';

export default function VpcListPage() {
  const navigate = useNavigate();
  const [vpcs, setVpcs] = useState<VpcSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [selectedItems, setSelectedItems] = useState<VpcSummary[]>([]);
  const [filterText, setFilterText] = useState('');
  const [actionLoading, setActionLoading] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);

  // Create modal
  const [createModal, setCreateModal] = useState(false);
  const [newCidr, setNewCidr] = useState('10.1.0.0/16');
  const [newRegion, setNewRegion] = useState('us-east-1');

  // Delete modal
  const [deleteModal, setDeleteModal] = useState(false);

  const loadVpcs = useCallback(() => {
    setLoading(true);
    setError(null);
    describeVpcs()
      .then((res) => setVpcs(res.Vpcs))
      .catch((e) => setError(e.message))
      .finally(() => setLoading(false));
  }, []);

  useEffect(() => { loadVpcs(); }, [loadVpcs]);

  const filteredVpcs = filterText
    ? vpcs.filter(
        (v) =>
          v.VirtualNetworkId.toLowerCase().includes(filterText.toLowerCase()) ||
          v.CidrBlock.toLowerCase().includes(filterText.toLowerCase()) ||
          v.Region.toLowerCase().includes(filterText.toLowerCase())
      )
    : vpcs;

  const handleCreate = async () => {
    setCreateModal(false);
    setActionLoading(true);
    setActionError(null);
    try {
      await createVpc(newCidr, newRegion);
      setNewCidr('10.1.0.0/16');
      loadVpcs();
    } catch (e: any) {
      setActionError(e.message);
    } finally {
      setActionLoading(false);
    }
  };

  const handleDelete = async () => {
    setDeleteModal(false);
    setActionLoading(true);
    setActionError(null);
    try {
      for (const vpc of selectedItems) {
        await deleteVpc(vpc.VirtualNetworkId);
      }
      setSelectedItems([]);
      loadVpcs();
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
        trackBy="VirtualNetworkId"
        items={filteredVpcs}
        loading={actionLoading}
        header={
          <Header
            variant="h1"
            actions={
              <SpaceBetween direction="horizontal" size="xs">
                <Button disabled={selectedItems.length === 0} onClick={() => setDeleteModal(true)}>
                  Delete
                </Button>
                <Button iconName="refresh" onClick={loadVpcs} />
                <Button variant="primary" onClick={() => setCreateModal(true)}>
                  Create VPC
                </Button>
              </SpaceBetween>
            }
          >
            VPCs
          </Header>
        }
        filter={
          <TextFilter
            filteringText={filterText}
            filteringPlaceholder="Filter by ID, CIDR, or region"
            onChange={({ detail }) => setFilterText(detail.filteringText)}
          />
        }
        columnDefinitions={[
          {
            id: 'vpcId',
            header: 'VPC ID',
            cell: (v) => (
              <Link onFollow={() => navigate(`/vpc/${v.VirtualNetworkId}`)}>
                {v.VirtualNetworkId}
              </Link>
            ),
          },
          { id: 'cidr', header: 'CIDR Block', cell: (v) => v.CidrBlock },
          { id: 'vni', header: 'VNI', cell: (v) => v.Vni },
          { id: 'region', header: 'Region', cell: (v) => v.Region },
          { id: 'defaultSg', header: 'Default SG', cell: (v) => v.DefaultSecurityGroupId },
          { id: 'defaultRt', header: 'Default Route Table', cell: (v) => v.DefaultRouteDomainId },
          { id: 'createdAt', header: 'Created At', cell: (v) => new Date(v.CreatedAt).toLocaleString() },
        ]}
      />

      {/* Create VPC Modal */}
      <Modal
        visible={createModal}
        onDismiss={() => setCreateModal(false)}
        header="Create VPC"
        footer={
          <Box float="right">
            <SpaceBetween direction="horizontal" size="xs">
              <Button variant="link" onClick={() => setCreateModal(false)}>Cancel</Button>
              <Button variant="primary" onClick={handleCreate}>Create</Button>
            </SpaceBetween>
          </Box>
        }
      >
        <SpaceBetween size="m">
          <FormField label="CIDR Block" description="RFC 1918 range, /16 to /28">
            <Input value={newCidr} onChange={({ detail }) => setNewCidr(detail.value)} placeholder="10.1.0.0/16" />
          </FormField>
          <FormField label="Region">
            <Input value={newRegion} onChange={({ detail }) => setNewRegion(detail.value)} placeholder="us-east-1" />
          </FormField>
        </SpaceBetween>
      </Modal>

      {/* Delete VPC Modal */}
      <Modal
        visible={deleteModal}
        onDismiss={() => setDeleteModal(false)}
        header="Delete VPC"
        footer={
          <Box float="right">
            <SpaceBetween direction="horizontal" size="xs">
              <Button variant="link" onClick={() => setDeleteModal(false)}>Cancel</Button>
              <Button variant="primary" onClick={handleDelete}>Delete</Button>
            </SpaceBetween>
          </Box>
        }
      >
        <SpaceBetween size="m">
          <Box>The following VPCs will be deleted:</Box>
          <ul>
            {selectedItems.map((v) => (
              <li key={v.VirtualNetworkId}>{v.VirtualNetworkId} ({v.CidrBlock})</li>
            ))}
          </ul>
        </SpaceBetween>
      </Modal>
    </>
  );
}
