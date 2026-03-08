import React, { useCallback, useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import Tabs from '@cloudscape-design/components/tabs';
import Container from '@cloudscape-design/components/container';
import Header from '@cloudscape-design/components/header';
import ColumnLayout from '@cloudscape-design/components/column-layout';
import Box from '@cloudscape-design/components/box';
import SpaceBetween from '@cloudscape-design/components/space-between';
import Button from '@cloudscape-design/components/button';
import Table from '@cloudscape-design/components/table';
import BreadcrumbGroup from '@cloudscape-design/components/breadcrumb-group';
import Modal from '@cloudscape-design/components/modal';
import FormField from '@cloudscape-design/components/form-field';
import Input from '@cloudscape-design/components/input';
import Select from '@cloudscape-design/components/select';
import KeyValuePairs from '@cloudscape-design/components/key-value-pairs';
import {
  describeTable, queryItems, putItem, deleteItem,
  TableDescription, ItemRecord, PutItemInput,
} from '../../api/dynamodb';
import { TableStatusIndicator } from '../../components/dynamodb/TableStatusIndicator';
import LoadingSpinner from '../../components/LoadingSpinner';
import ErrorAlert from '../../components/ErrorAlert';

export default function DynamoDBTableDetailPage() {
  const { tableName } = useParams<{ tableName: string }>();
  const navigate = useNavigate();
  const [desc, setDesc] = useState<TableDescription | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  // Items tab state
  const [items, setItems] = useState<ItemRecord[]>([]);
  const [itemsLoading, setItemsLoading] = useState(false);
  const [itemsError, setItemsError] = useState<string | null>(null);
  const [queryPk, setQueryPk] = useState('');
  const [queryIndex, setQueryIndex] = useState<string | null>(null);

  // Put item modal
  const [putModal, setPutModal] = useState(false);
  const [putPk, setPutPk] = useState('');
  const [putSk, setPutSk] = useState('');
  const [putAttrs, setPutAttrs] = useState('');
  const [putError, setPutError] = useState<string | null>(null);

  // Delete item modal
  const [deleteModal, setDeleteModal] = useState<{ visible: boolean; pk: string; sk: string }>({
    visible: false, pk: '', sk: '',
  });

  const loadTable = useCallback(() => {
    if (!tableName) return;
    setLoading(true);
    setError(null);
    describeTable(tableName)
      .then(setDesc)
      .catch(e => setError(e.message))
      .finally(() => setLoading(false));
  }, [tableName]);

  useEffect(() => { loadTable(); }, [loadTable]);

  const handleQuery = async () => {
    if (!queryPk || !tableName) return;
    setItemsLoading(true);
    setItemsError(null);
    try {
      const res = await queryItems({
        TableName: tableName,
        PartitionKey: queryPk,
        IndexName: queryIndex ?? undefined,
      });
      setItems(res.Items);
    } catch (e: any) {
      setItemsError(e.message);
    } finally {
      setItemsLoading(false);
    }
  };

  const handlePutItem = async () => {
    if (!tableName || !putPk) return;
    setPutError(null);
    try {
      let parsedAttrs: Record<string, { Type: string; Value: string }> = {};
      if (putAttrs.trim()) {
        const raw = JSON.parse(putAttrs);
        for (const [k, v] of Object.entries(raw)) {
          if (typeof v === 'object' && v !== null && 'Type' in v && 'Value' in v) {
            parsedAttrs[k] = v as { Type: string; Value: string };
          } else {
            parsedAttrs[k] = { Type: 'STRING', Value: String(v) };
          }
        }
      }
      const input: PutItemInput = {
        TableName: tableName,
        PartitionKey: putPk,
        Item: parsedAttrs,
      };
      if (putSk) input.SortKey = putSk;
      await putItem(input);
      setPutModal(false);
      setPutPk(''); setPutSk(''); setPutAttrs('');
      if (queryPk) handleQuery();
    } catch (e: any) {
      setPutError(e.message);
    }
  };

  const handleDeleteItem = async () => {
    if (!tableName) return;
    try {
      await deleteItem(tableName, deleteModal.pk, deleteModal.sk || undefined);
      setDeleteModal({ visible: false, pk: '', sk: '' });
      if (queryPk) handleQuery();
    } catch (e: any) {
      setItemsError(e.message);
    }
  };

  if (loading) return <LoadingSpinner />;
  if (error || !desc) return <ErrorAlert message={error || 'Table not found'} />;

  const allIndexOptions = [
    { label: 'Base table', value: '' },
    ...desc.LocalSecondaryIndexes.map(i => ({ label: `LSI: ${i.IndexName}`, value: i.IndexName })),
    ...desc.GlobalSecondaryIndexes.map(i => ({ label: `GSI: ${i.IndexName}`, value: i.IndexName })),
  ];

  // Derive column names from queried items
  const allKeys = new Set<string>();
  items.forEach(item => Object.keys(item).forEach(k => allKeys.add(k)));
  const columnKeys = Array.from(allKeys);

  return (
    <SpaceBetween size="l">
      <BreadcrumbGroup items={[
        { text: 'DynamoDB', href: '/dynamodb' },
        { text: 'Tables', href: '/dynamodb' },
        { text: tableName!, href: '#' },
      ]} onFollow={e => { e.preventDefault(); navigate(e.detail.href); }} />

      <Header variant="h1" actions={
        <Button iconName="refresh" onClick={loadTable} />
      }>
        {desc.TableName}
      </Header>

      <Tabs tabs={[
        {
          id: 'overview', label: 'Overview',
          content: (
            <SpaceBetween size="l">
              <Container header={<Header variant="h2">General information</Header>}>
                <ColumnLayout columns={3} variant="text-grid">
                  <div><Box variant="awsui-key-label">Table name</Box><div>{desc.TableName}</div></div>
                  <div><Box variant="awsui-key-label">Status</Box><TableStatusIndicator status={desc.Status} /></div>
                  <div><Box variant="awsui-key-label">Table ID</Box><div>{desc.TableId}</div></div>
                  <div><Box variant="awsui-key-label">Partition count</Box><div>{desc.PartitionCount}</div></div>
                  <div><Box variant="awsui-key-label">Created</Box><div>{new Date(desc.CreatedAt).toLocaleString()}</div></div>
                </ColumnLayout>
              </Container>

              <Container header={<Header variant="h2">Key schema</Header>}>
                <KeyValuePairs items={[
                  { label: 'Partition key', value: `${desc.PartitionKey.AttributeName} (${desc.PartitionKey.AttributeType})` },
                  { label: 'Sort key', value: desc.SortKey ? `${desc.SortKey.AttributeName} (${desc.SortKey.AttributeType})` : 'None' },
                ]} />
              </Container>

              <Container header={<Header variant="h2">Capacity</Header>}>
                <ColumnLayout columns={2} variant="text-grid">
                  <div><Box variant="awsui-key-label">Read capacity units</Box><div>{desc.ReadCapacityUnits}</div></div>
                  <div><Box variant="awsui-key-label">Write capacity units</Box><div>{desc.WriteCapacityUnits}</div></div>
                </ColumnLayout>
              </Container>

              {desc.StreamSpecification && (
                <Container header={<Header variant="h2">Stream</Header>}>
                  <KeyValuePairs items={[
                    { label: 'Enabled', value: desc.StreamSpecification.StreamEnabled ? 'Yes' : 'No' },
                    { label: 'View type', value: desc.StreamSpecification.StreamViewType ?? '-' },
                  ]} />
                </Container>
              )}
            </SpaceBetween>
          ),
        },
        {
          id: 'items', label: 'Explore items',
          content: (
            <SpaceBetween size="m">
              {itemsError && <ErrorAlert message={itemsError} />}
              <Container header={<Header variant="h2">Query</Header>}>
                <SpaceBetween size="m" direction="horizontal">
                  <FormField label="Partition key value">
                    <Input value={queryPk} onChange={({ detail }) => setQueryPk(detail.value)} placeholder="Enter partition key" />
                  </FormField>
                  <FormField label="Index">
                    <Select
                      selectedOption={allIndexOptions.find(o => o.value === (queryIndex ?? '')) ?? allIndexOptions[0]}
                      onChange={({ detail }) => setQueryIndex(detail.selectedOption.value || null)}
                      options={allIndexOptions}
                    />
                  </FormField>
                  <FormField label="&nbsp;">
                    <Button onClick={handleQuery} loading={itemsLoading}>Run</Button>
                  </FormField>
                </SpaceBetween>
              </Container>

              <Table
                header={
                  <Header actions={
                    <SpaceBetween direction="horizontal" size="xs">
                      <Button onClick={() => setPutModal(true)}>Create item</Button>
                    </SpaceBetween>
                  }>
                    Items ({items.length})
                  </Header>
                }
                items={items}
                loading={itemsLoading}
                empty={<Box textAlign="center" color="inherit">No items. Run a query to explore data.</Box>}
                columnDefinitions={columnKeys.length > 0 ? columnKeys.map(k => ({
                  id: k, header: k,
                  cell: (item: ItemRecord) => {
                    const av = item[k];
                    return av ? `${av.Value} (${av.Type})` : '-';
                  },
                })) : [{ id: 'empty', header: 'Attributes', cell: () => '-' }]}
                footer={
                  items.length > 0 ? (
                    <Box textAlign="center">
                      <Button variant="link" onClick={() => {
                        const first = items[0];
                        if (first) {
                          const pkAttr = desc.PartitionKey.AttributeName;
                          const skAttr = desc.SortKey?.AttributeName;
                          const pk = first[pkAttr]?.Value ?? '';
                          const sk = skAttr ? first[skAttr]?.Value ?? '' : '';
                          setDeleteModal({ visible: true, pk, sk });
                        }
                      }}>Delete selected item</Button>
                    </Box>
                  ) : undefined
                }
              />
            </SpaceBetween>
          ),
        },
        {
          id: 'indexes', label: 'Indexes',
          content: (
            <SpaceBetween size="l">
              <Container header={<Header variant="h2">Local Secondary Indexes ({desc.LocalSecondaryIndexes.length})</Header>}>
                {desc.LocalSecondaryIndexes.length === 0 ? (
                  <Box textAlign="center" color="inherit">No local secondary indexes</Box>
                ) : (
                  <Table
                    items={desc.LocalSecondaryIndexes}
                    columnDefinitions={[
                      { id: 'name', header: 'Index name', cell: i => i.IndexName },
                      { id: 'sk', header: 'Sort key', cell: i => `${i.SortKey.AttributeName} (${i.SortKey.AttributeType})` },
                      { id: 'proj', header: 'Projection', cell: i => i.ProjectionType },
                      { id: 'attrs', header: 'Non-key attributes', cell: i => i.NonKeyAttributes.join(', ') || '-' },
                    ]}
                  />
                )}
              </Container>

              <Container header={<Header variant="h2">Global Secondary Indexes ({desc.GlobalSecondaryIndexes.length})</Header>}>
                {desc.GlobalSecondaryIndexes.length === 0 ? (
                  <Box textAlign="center" color="inherit">No global secondary indexes</Box>
                ) : (
                  <Table
                    items={desc.GlobalSecondaryIndexes}
                    columnDefinitions={[
                      { id: 'name', header: 'Index name', cell: i => i.IndexName },
                      { id: 'pk', header: 'Partition key', cell: i => `${i.PartitionKey.AttributeName} (${i.PartitionKey.AttributeType})` },
                      { id: 'sk', header: 'Sort key', cell: i => i.SortKey ? `${i.SortKey.AttributeName} (${i.SortKey.AttributeType})` : '-' },
                      { id: 'proj', header: 'Projection', cell: i => i.ProjectionType },
                      { id: 'rcu', header: 'RCU', cell: i => i.ReadCapacityUnits },
                      { id: 'wcu', header: 'WCU', cell: i => i.WriteCapacityUnits },
                    ]}
                  />
                )}
              </Container>
            </SpaceBetween>
          ),
        },
      ]} />

      {/* Put Item Modal */}
      <Modal
        visible={putModal}
        onDismiss={() => { setPutModal(false); setPutError(null); }}
        header="Create item"
        footer={
          <Box float="right">
            <SpaceBetween direction="horizontal" size="xs">
              <Button variant="link" onClick={() => setPutModal(false)}>Cancel</Button>
              <Button variant="primary" onClick={handlePutItem}>Create</Button>
            </SpaceBetween>
          </Box>
        }
      >
        <SpaceBetween size="m">
          {putError && <ErrorAlert message={putError} />}
          <FormField label={`Partition key (${desc.PartitionKey.AttributeName})`}>
            <Input value={putPk} onChange={({ detail }) => setPutPk(detail.value)} />
          </FormField>
          {desc.SortKey && (
            <FormField label={`Sort key (${desc.SortKey.AttributeName})`}>
              <Input value={putSk} onChange={({ detail }) => setPutSk(detail.value)} />
            </FormField>
          )}
          <FormField label="Attributes (JSON)" description='e.g. {"name": "Alice", "age": {"Type": "NUMBER", "Value": "30"}}'>
            <Input value={putAttrs} onChange={({ detail }) => setPutAttrs(detail.value)} placeholder='{"attr": "value"}' />
          </FormField>
        </SpaceBetween>
      </Modal>

      {/* Delete Item Modal */}
      <Modal
        visible={deleteModal.visible}
        onDismiss={() => setDeleteModal({ visible: false, pk: '', sk: '' })}
        header="Delete item"
        footer={
          <Box float="right">
            <SpaceBetween direction="horizontal" size="xs">
              <Button variant="link" onClick={() => setDeleteModal({ visible: false, pk: '', sk: '' })}>Cancel</Button>
              <Button variant="primary" onClick={handleDeleteItem}>Delete</Button>
            </SpaceBetween>
          </Box>
        }
      >
        <Box>Delete item with key: <strong>{deleteModal.pk}</strong>{deleteModal.sk ? ` / ${deleteModal.sk}` : ''}?</Box>
      </Modal>
    </SpaceBetween>
  );
}
