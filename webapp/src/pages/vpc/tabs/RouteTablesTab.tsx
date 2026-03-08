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
import ExpandableSection from '@cloudscape-design/components/expandable-section';
import Badge from '@cloudscape-design/components/badge';
import {
  describeRouteTables, addRoute, RouteTableSummary, RouteEntry,
} from '../../../api/vpc';
import LoadingSpinner from '../../../components/LoadingSpinner';
import ErrorAlert from '../../../components/ErrorAlert';

interface RouteTablesTabProps { vpcId: string; }

export default function RouteTablesTab({ vpcId }: RouteTablesTabProps) {
  const [tables, setTables] = useState<RouteTableSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [actionLoading, setActionLoading] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);

  // Add route modal
  const [routeModal, setRouteModal] = useState<{ visible: boolean; rdId: string }>({ visible: false, rdId: '' });
  const [destCidr, setDestCidr] = useState('');
  const [nextHopType, setNextHopType] = useState('GATEWAY');
  const [targetId, setTargetId] = useState('');

  const load = useCallback(() => {
    setLoading(true);
    setError(null);
    describeRouteTables(vpcId)
      .then((res) => setTables(res.RouteTables))
      .catch((e) => setError(e.message))
      .finally(() => setLoading(false));
  }, [vpcId]);

  useEffect(() => { load(); }, [load]);

  const handleAddRoute = async () => {
    setRouteModal({ visible: false, rdId: '' });
    setActionLoading(true);
    setActionError(null);
    try {
      await addRoute(routeModal.rdId, destCidr, nextHopType, targetId || undefined);
      setDestCidr('');
      setTargetId('');
      load();
    } catch (e: any) { setActionError(e.message); }
    finally { setActionLoading(false); }
  };

  const hopTypeBadgeColor = (type: string): 'blue' | 'green' | 'grey' | 'red' => {
    switch (type) {
      case 'LOCAL': return 'blue';
      case 'GATEWAY': return 'green';
      case 'PEERING': return 'grey';
      case 'BLACKHOLE': return 'red';
      default: return 'grey';
    }
  };

  const renderRoutes = (routes: RouteEntry[]) => (
    <Table
      items={routes}
      trackBy="DestinationCidr"
      columnDefinitions={[
        { id: 'dest', header: 'Destination', cell: (r) => r.DestinationCidr },
        { id: 'type', header: 'Target Type', cell: (r) => <Badge color={hopTypeBadgeColor(r.NextHopType)}>{r.NextHopType}</Badge> },
        { id: 'target', header: 'Target', cell: (r) => r.TargetId || 'local' },
      ]}
      empty={<Box textAlign="center" color="inherit">No routes</Box>}
    />
  );

  if (loading) return <LoadingSpinner />;
  if (error) return <ErrorAlert message={error} />;

  return (
    <>
      {actionError && <ErrorAlert message={actionError} />}
      <SpaceBetween size="l">
        <Header variant="h2" actions={<Button iconName="refresh" onClick={load} />}>
          Route Tables
        </Header>

        {tables.map((rt) => (
          <ExpandableSection
            key={rt.RouteDomainId}
            headerText={`${rt.RouteDomainId}${rt.IsDefault ? ' — Main Route Table' : ''}`}
            defaultExpanded={tables.length <= 3}
          >
            <SpaceBetween size="m">
              <Box>
                <Button onClick={() => setRouteModal({ visible: true, rdId: rt.RouteDomainId })}>
                  Add Route
                </Button>
              </Box>
              {renderRoutes(rt.Routes)}
            </SpaceBetween>
          </ExpandableSection>
        ))}
      </SpaceBetween>

      <Modal visible={routeModal.visible} onDismiss={() => setRouteModal({ visible: false, rdId: '' })} header="Add Route"
        footer={<Box float="right"><SpaceBetween direction="horizontal" size="xs">
          <Button variant="link" onClick={() => setRouteModal({ visible: false, rdId: '' })}>Cancel</Button>
          <Button variant="primary" onClick={handleAddRoute} disabled={!destCidr}>Add Route</Button>
        </SpaceBetween></Box>}
      >
        <SpaceBetween size="m">
          <FormField label="Destination CIDR">
            <Input value={destCidr} onChange={({ detail }) => setDestCidr(detail.value)} placeholder="0.0.0.0/0" />
          </FormField>
          <FormField label="Target Type">
            <Select
              selectedOption={{ label: nextHopType, value: nextHopType }}
              onChange={({ detail }) => setNextHopType(detail.selectedOption.value!)}
              options={[
                { label: 'GATEWAY', value: 'GATEWAY' },
                { label: 'PEERING', value: 'PEERING' },
                { label: 'BLACKHOLE', value: 'BLACKHOLE' },
              ]}
            />
          </FormField>
          <FormField label="Target ID" description="Gateway or peering connection ID">
            <Input value={targetId} onChange={({ detail }) => setTargetId(detail.value)} placeholder="igw-xxx" />
          </FormField>
        </SpaceBetween>
      </Modal>
    </>
  );
}
