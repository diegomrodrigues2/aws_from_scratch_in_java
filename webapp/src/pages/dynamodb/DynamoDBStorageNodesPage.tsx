import React, { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import Table from '@cloudscape-design/components/table';
import Header from '@cloudscape-design/components/header';
import Button from '@cloudscape-design/components/button';
import SpaceBetween from '@cloudscape-design/components/space-between';
import Modal from '@cloudscape-design/components/modal';
import Box from '@cloudscape-design/components/box';
import Container from '@cloudscape-design/components/container';
import ColumnLayout from '@cloudscape-design/components/column-layout';
import BreadcrumbGroup from '@cloudscape-design/components/breadcrumb-group';
import KeyValuePairs from '@cloudscape-design/components/key-value-pairs';
import {
  listStorageNodes, getStorageNodeStatus,
  StorageNodeSummary, StorageNodeStatusInfo,
} from '../../api/dynamodb';
import { NodeHealthIndicator } from '../../components/dynamodb/TableStatusIndicator';
import LoadingSpinner from '../../components/LoadingSpinner';
import ErrorAlert from '../../components/ErrorAlert';

function formatBytes(bytes: number): string {
  if (bytes === 0) return '0 B';
  const k = 1024;
  const sizes = ['B', 'KB', 'MB', 'GB', 'TB'];
  const i = Math.floor(Math.log(bytes) / Math.log(k));
  return parseFloat((bytes / Math.pow(k, i)).toFixed(2)) + ' ' + sizes[i];
}

function formatUptime(ms: number): string {
  const s = Math.floor(ms / 1000);
  const m = Math.floor(s / 60);
  const h = Math.floor(m / 60);
  if (h > 0) return `${h}h ${m % 60}m`;
  if (m > 0) return `${m}m ${s % 60}s`;
  return `${s}s`;
}

export default function DynamoDBStorageNodesPage() {
  const navigate = useNavigate();
  const [nodes, setNodes] = useState<StorageNodeSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [selectedNode, setSelectedNode] = useState<StorageNodeSummary | null>(null);
  const [statusModal, setStatusModal] = useState(false);
  const [nodeStatus, setNodeStatus] = useState<StorageNodeStatusInfo | null>(null);
  const [statusLoading, setStatusLoading] = useState(false);
  const [statusError, setStatusError] = useState<string | null>(null);

  const load = useCallback(() => {
    setLoading(true);
    setError(null);
    listStorageNodes()
      .then(res => setNodes(res.Nodes))
      .catch(e => setError(e.message))
      .finally(() => setLoading(false));
  }, []);

  useEffect(() => { load(); }, [load]);

  const handleViewStatus = async (node: StorageNodeSummary) => {
    setSelectedNode(node);
    setStatusModal(true);
    setStatusLoading(true);
    setStatusError(null);
    setNodeStatus(null);
    try {
      const status = await getStorageNodeStatus(node.NodeId);
      setNodeStatus(status);
    } catch (e: any) {
      setStatusError(e.message);
    } finally {
      setStatusLoading(false);
    }
  };

  if (loading) return <LoadingSpinner />;
  if (error) return <ErrorAlert message={error} />;

  return (
    <SpaceBetween size="l">
      <BreadcrumbGroup items={[
        { text: 'DynamoDB', href: '/dynamodb' },
        { text: 'Storage Nodes', href: '#' },
      ]} onFollow={e => { e.preventDefault(); navigate(e.detail.href); }} />

      <Table
        items={nodes}
        trackBy="NodeId"
        header={
          <Header variant="h1" actions={<Button iconName="refresh" onClick={load} />}>
            Storage Nodes ({nodes.length})
          </Header>
        }
        empty={<Box textAlign="center" color="inherit">No storage nodes running. Create a table to launch storage nodes.</Box>}
        columnDefinitions={[
          { id: 'nodeId', header: 'Node ID', cell: n => n.NodeId },
          { id: 'az', header: 'Availability Zone', cell: n => n.AvailabilityZone },
          { id: 'host', header: 'Host', cell: n => n.Host },
          { id: 'port', header: 'Port', cell: n => n.Port },
          { id: 'status', header: 'Status', cell: n => <NodeHealthIndicator health={n.Status} /> },
          {
            id: 'actions', header: 'Actions',
            cell: n => <Button variant="inline-link" onClick={() => handleViewStatus(n)}>View status</Button>,
          },
        ]}
      />

      <Modal
        visible={statusModal}
        onDismiss={() => setStatusModal(false)}
        header={`Storage Node: ${selectedNode?.NodeId ?? ''}`}
        size="large"
        footer={
          <Box float="right">
            <Button onClick={() => setStatusModal(false)}>Close</Button>
          </Box>
        }
      >
        {statusLoading && <LoadingSpinner />}
        {statusError && <ErrorAlert message={statusError} />}
        {nodeStatus && (
          <Container>
            <KeyValuePairs columns={2} items={[
              { label: 'Node ID', value: nodeStatus.NodeId },
              { label: 'Availability Zone', value: nodeStatus.AvailabilityZone },
              { label: 'Health', value: <NodeHealthIndicator health={nodeStatus.Health} /> },
              { label: 'Disk usage', value: formatBytes(nodeStatus.DiskUsageBytes) },
              { label: 'WAL size', value: formatBytes(nodeStatus.WalSizeBytes) },
              { label: 'Last checkpoint LSN', value: String(nodeStatus.LastCheckpointLSN) },
              { label: 'Uptime', value: formatUptime(nodeStatus.UptimeMs) },
            ]} />
          </Container>
        )}
      </Modal>
    </SpaceBetween>
  );
}
