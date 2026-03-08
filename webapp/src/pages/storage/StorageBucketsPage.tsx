import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import Box from '@cloudscape-design/components/box';
import Button from '@cloudscape-design/components/button';
import Flashbar from '@cloudscape-design/components/flashbar';
import FormField from '@cloudscape-design/components/form-field';
import Header from '@cloudscape-design/components/header';
import Input from '@cloudscape-design/components/input';
import Link from '@cloudscape-design/components/link';
import Modal from '@cloudscape-design/components/modal';
import SpaceBetween from '@cloudscape-design/components/space-between';
import StatusIndicator, { StatusIndicatorProps } from '@cloudscape-design/components/status-indicator';
import Table from '@cloudscape-design/components/table';
import TextFilter from '@cloudscape-design/components/text-filter';
import {
  BucketStatus,
  BucketSummary,
  createBucket,
  deleteBucket,
  listBuckets,
} from '../../api/storage';
import ErrorAlert from '../../components/ErrorAlert';
import LoadingSpinner from '../../components/LoadingSpinner';

function bucketStatusType(status: BucketStatus): StatusIndicatorProps.Type {
  switch (status) {
    case 'ACTIVE':
      return 'success';
    case 'CREATING':
      return 'in-progress';
    case 'DELETING':
      return 'pending';
    default:
      return 'info';
  }
}

export default function StorageBucketsPage() {
  const navigate = useNavigate();
  const [buckets, setBuckets] = useState<BucketSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [selectedItems, setSelectedItems] = useState<BucketSummary[]>([]);
  const [filterText, setFilterText] = useState('');
  const [actionLoading, setActionLoading] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);
  const [flashItems, setFlashItems] = useState<any[]>([]);
  const [createModalVisible, setCreateModalVisible] = useState(false);
  const [newBucketName, setNewBucketName] = useState('');
  const [deleteModal, setDeleteModal] = useState({ visible: false, confirmText: '' });

  const showSuccess = (content: string) => {
    setFlashItems([{
      type: 'success',
      content,
      dismissible: true,
      onDismiss: () => setFlashItems([]),
    }]);
  };

  const loadBuckets = useCallback(() => {
    setLoading(true);
    setError(null);
    listBuckets()
      .then((response) => {
        setBuckets(response.Buckets);
      })
      .catch((e: Error) => setError(e.message))
      .finally(() => setLoading(false));
  }, []);

  useEffect(() => {
    loadBuckets();
  }, [loadBuckets]);

  const filteredBuckets = useMemo(() => {
    if (!filterText) {
      return buckets;
    }
    const query = filterText.toLowerCase();
    return buckets.filter((bucket) =>
      bucket.BucketName.toLowerCase().includes(query) ||
      bucket.BucketId.toLowerCase().includes(query) ||
      bucket.HomeRegion.toLowerCase().includes(query) ||
      bucket.Status.toLowerCase().includes(query) ||
      bucket.VersioningState.toLowerCase().includes(query)
    );
  }, [buckets, filterText]);

  const handleCreateBucket = async () => {
    const bucketName = newBucketName.trim();
    if (!bucketName) {
      setActionError('Bucket name is required');
      return;
    }

    setActionLoading(true);
    setActionError(null);
    try {
      const created = await createBucket({ BucketName: bucketName });
      setCreateModalVisible(false);
      setNewBucketName('');
      showSuccess(`Bucket "${created.BucketName}" created`);
      await loadBuckets();
    } catch (e: any) {
      setActionError(e.message);
    } finally {
      setActionLoading(false);
    }
  };

  const handleDeleteBuckets = async () => {
    setDeleteModal({ visible: false, confirmText: '' });
    setActionLoading(true);
    setActionError(null);
    try {
      for (const bucket of selectedItems) {
        await deleteBucket(bucket.BucketName);
      }
      const deletedCount = selectedItems.length;
      setSelectedItems([]);
      showSuccess(deletedCount === 1 ? 'Bucket deleted' : `${deletedCount} buckets deleted`);
      await loadBuckets();
    } catch (e: any) {
      setActionError(e.message);
    } finally {
      setActionLoading(false);
    }
  };

  if (loading) {
    return <LoadingSpinner />;
  }

  if (error) {
    return <ErrorAlert message={error} />;
  }

  return (
    <>
      {flashItems.length > 0 && <Flashbar items={flashItems} />}
      {actionError && <ErrorAlert message={actionError} />}
      <Table
        trackBy="BucketName"
        items={filteredBuckets}
        loading={actionLoading}
        selectionType="multi"
        selectedItems={selectedItems}
        onSelectionChange={({ detail }) => setSelectedItems(detail.selectedItems)}
        empty={<Box textAlign="center" color="inherit">No buckets found.</Box>}
        header={
          <Header
            variant="h1"
            counter={`(${filteredBuckets.length})`}
            actions={
              <SpaceBetween direction="horizontal" size="xs">
                <Button
                  disabled={selectedItems.length !== 1}
                  onClick={() => navigate(`/storage/buckets/${selectedItems[0].BucketName}`)}
                >
                  Open bucket
                </Button>
                <Button
                  disabled={selectedItems.length === 0}
                  onClick={() => setDeleteModal({ visible: true, confirmText: '' })}
                >
                  Delete
                </Button>
                <Button iconName="refresh" onClick={loadBuckets} />
                <Button variant="primary" onClick={() => setCreateModalVisible(true)}>
                  Create bucket
                </Button>
              </SpaceBetween>
            }
          >
            Storage buckets
          </Header>
        }
        filter={
          <TextFilter
            filteringText={filterText}
            filteringPlaceholder="Filter by name, ID, region, status, or versioning"
            onChange={({ detail }) => setFilterText(detail.filteringText)}
          />
        }
        columnDefinitions={[
          {
            id: 'name',
            header: 'Bucket name',
            cell: (bucket) => (
              <Link
                href={`/storage/buckets/${bucket.BucketName}`}
                onFollow={(event) => {
                  event.preventDefault();
                  navigate(`/storage/buckets/${bucket.BucketName}`);
                }}
              >
                {bucket.BucketName}
              </Link>
            ),
          },
          { id: 'id', header: 'Bucket ID', cell: (bucket) => bucket.BucketId },
          { id: 'region', header: 'Region', cell: (bucket) => bucket.HomeRegion },
          { id: 'tenant', header: 'Tenant', cell: (bucket) => bucket.OwnerTenantId },
          {
            id: 'versioning',
            header: 'Versioning',
            cell: (bucket) => bucket.VersioningState,
          },
          {
            id: 'status',
            header: 'Status',
            cell: (bucket) => (
              <StatusIndicator type={bucketStatusType(bucket.Status)}>
                {bucket.Status}
              </StatusIndicator>
            ),
          },
          {
            id: 'created',
            header: 'Created',
            cell: (bucket) => new Date(bucket.CreatedAt).toLocaleString(),
          },
        ]}
      />

      <Modal
        visible={createModalVisible}
        onDismiss={() => {
          setCreateModalVisible(false);
          setNewBucketName('');
        }}
        header="Create bucket"
        footer={
          <Box float="right">
            <SpaceBetween direction="horizontal" size="xs">
              <Button
                variant="link"
                onClick={() => {
                  setCreateModalVisible(false);
                  setNewBucketName('');
                }}
              >
                Cancel
              </Button>
              <Button variant="primary" loading={actionLoading} onClick={handleCreateBucket}>
                Create
              </Button>
            </SpaceBetween>
          </Box>
        }
      >
        <SpaceBetween size="m">
          <Box>
            Buckets are created in tenant <strong>tenant-a</strong> and region <strong>sa-east-1</strong>.
          </Box>
          <FormField label="Bucket name">
            <Input
              value={newBucketName}
              onChange={({ detail }) => setNewBucketName(detail.value)}
              placeholder="my-bucket"
            />
          </FormField>
        </SpaceBetween>
      </Modal>

      <Modal
        visible={deleteModal.visible}
        onDismiss={() => setDeleteModal({ visible: false, confirmText: '' })}
        header="Delete bucket"
        footer={
          <Box float="right">
            <SpaceBetween direction="horizontal" size="xs">
              <Button
                variant="link"
                onClick={() => setDeleteModal({ visible: false, confirmText: '' })}
              >
                Cancel
              </Button>
              <Button
                variant="primary"
                disabled={deleteModal.confirmText !== 'delete'}
                loading={actionLoading}
                onClick={handleDeleteBuckets}
              >
                Delete
              </Button>
            </SpaceBetween>
          </Box>
        }
      >
        <SpaceBetween size="m">
          <Box>This permanently deletes the following buckets:</Box>
          <ul>
            {selectedItems.map((bucket) => (
              <li key={bucket.BucketName}>{bucket.BucketName}</li>
            ))}
          </ul>
          <FormField label="Type 'delete' to confirm">
            <Input
              value={deleteModal.confirmText}
              onChange={({ detail }) => setDeleteModal({ visible: true, confirmText: detail.value })}
              placeholder="delete"
            />
          </FormField>
        </SpaceBetween>
      </Modal>
    </>
  );
}
