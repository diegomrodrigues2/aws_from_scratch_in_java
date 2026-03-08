import React, { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import Table from '@cloudscape-design/components/table';
import Header from '@cloudscape-design/components/header';
import Button from '@cloudscape-design/components/button';
import SpaceBetween from '@cloudscape-design/components/space-between';
import Modal from '@cloudscape-design/components/modal';
import Box from '@cloudscape-design/components/box';
import Input from '@cloudscape-design/components/input';
import FormField from '@cloudscape-design/components/form-field';
import TextFilter from '@cloudscape-design/components/text-filter';
import Link from '@cloudscape-design/components/link';
import { listTables, deleteTable, TableSummary } from '../../api/dynamodb';
import { TableStatusIndicator } from '../../components/dynamodb/TableStatusIndicator';
import LoadingSpinner from '../../components/LoadingSpinner';
import ErrorAlert from '../../components/ErrorAlert';

export default function DynamoDBTablesPage() {
  const navigate = useNavigate();
  const [tables, setTables] = useState<TableSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [selectedItems, setSelectedItems] = useState<TableSummary[]>([]);
  const [filterText, setFilterText] = useState('');
  const [actionLoading, setActionLoading] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);
  const [deleteModal, setDeleteModal] = useState<{ visible: boolean; confirmText: string }>({
    visible: false, confirmText: '',
  });

  const load = useCallback(() => {
    setLoading(true);
    setError(null);
    listTables()
      .then(res => setTables(res.Tables))
      .catch(e => setError(e.message))
      .finally(() => setLoading(false));
  }, []);

  useEffect(() => { load(); }, [load]);

  const filtered = filterText
    ? tables.filter(t =>
        t.TableName.toLowerCase().includes(filterText.toLowerCase()) ||
        t.Status.toLowerCase().includes(filterText.toLowerCase()))
    : tables;

  const handleDelete = async () => {
    setDeleteModal({ visible: false, confirmText: '' });
    setActionLoading(true);
    setActionError(null);
    try {
      for (const t of selectedItems) {
        await deleteTable(t.TableName);
      }
      setSelectedItems([]);
      load();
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
        trackBy="TableName"
        items={filtered}
        loading={actionLoading}
        header={
          <Header
            variant="h1"
            actions={
              <SpaceBetween direction="horizontal" size="xs">
                <Button
                  disabled={selectedItems.length === 0 || selectedItems.some(t => t.Status !== 'ACTIVE')}
                  onClick={() => setDeleteModal({ visible: true, confirmText: '' })}
                >
                  Delete
                </Button>
                <Button iconName="refresh" onClick={load} />
                <Button variant="primary" onClick={() => navigate('/dynamodb/create-table')}>
                  Create table
                </Button>
                <Button onClick={() => navigate('/dynamodb/storage-nodes')}>
                  Storage nodes
                </Button>
              </SpaceBetween>
            }
          >
            Tables
          </Header>
        }
        filter={
          <TextFilter
            filteringText={filterText}
            filteringPlaceholder="Filter by name or status"
            onChange={({ detail }) => setFilterText(detail.filteringText)}
          />
        }
        columnDefinitions={[
          {
            id: 'name', header: 'Table name', sortingField: 'TableName',
            cell: t => <Link onFollow={() => navigate(`/dynamodb/tables/${t.TableName}`)}>{t.TableName}</Link>,
          },
          { id: 'status', header: 'Status', cell: t => <TableStatusIndicator status={t.Status} /> },
          { id: 'pk', header: 'Partition key', cell: t => `${t.PartitionKey.AttributeName} (${t.PartitionKey.AttributeType})` },
          { id: 'sk', header: 'Sort key', cell: t => t.SortKey ? `${t.SortKey.AttributeName} (${t.SortKey.AttributeType})` : '-' },
          { id: 'rcu', header: 'RCU', cell: t => t.ReadCapacityUnits },
          { id: 'wcu', header: 'WCU', cell: t => t.WriteCapacityUnits },
          { id: 'lsi', header: 'LSIs', cell: t => t.LSICount },
          { id: 'gsi', header: 'GSIs', cell: t => t.GSICount },
          { id: 'created', header: 'Created', cell: t => new Date(t.CreatedAt).toLocaleString() },
        ]}
      />

      <Modal
        visible={deleteModal.visible}
        onDismiss={() => setDeleteModal({ visible: false, confirmText: '' })}
        header="Delete table"
        footer={
          <Box float="right">
            <SpaceBetween direction="horizontal" size="xs">
              <Button variant="link" onClick={() => setDeleteModal({ visible: false, confirmText: '' })}>Cancel</Button>
              <Button variant="primary" disabled={deleteModal.confirmText !== 'delete'} onClick={handleDelete}>Delete</Button>
            </SpaceBetween>
          </Box>
        }
      >
        <SpaceBetween size="m">
          <Box>This will permanently delete the following tables:</Box>
          <ul>{selectedItems.map(t => <li key={t.TableName}>{t.TableName}</li>)}</ul>
          <FormField label="Type 'delete' to confirm">
            <Input
              value={deleteModal.confirmText}
              onChange={({ detail }) => setDeleteModal(prev => ({ ...prev, confirmText: detail.value }))}
              placeholder="delete"
            />
          </FormField>
        </SpaceBetween>
      </Modal>
    </>
  );
}
