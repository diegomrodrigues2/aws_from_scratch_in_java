import React, { useCallback, useEffect, useState } from 'react';
import { useParams } from 'react-router-dom';
import Tabs from '@cloudscape-design/components/tabs';
import Container from '@cloudscape-design/components/container';
import Header from '@cloudscape-design/components/header';
import ColumnLayout from '@cloudscape-design/components/column-layout';
import Box from '@cloudscape-design/components/box';
import SpaceBetween from '@cloudscape-design/components/space-between';
import { describeVpcs, VpcSummary } from '../../api/vpc';
import LoadingSpinner from '../../components/LoadingSpinner';
import ErrorAlert from '../../components/ErrorAlert';
import SubnetsTab from './tabs/SubnetsTab';
import SecurityGroupsTab from './tabs/SecurityGroupsTab';
import RouteTablesTab from './tabs/RouteTablesTab';
import AttachmentsTab from './tabs/AttachmentsTab';

function ValueWithLabel({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <div>
      <Box variant="awsui-key-label">{label}</Box>
      <div>{children}</div>
    </div>
  );
}

export default function VpcDetailPage() {
  const { vpcId } = useParams<{ vpcId: string }>();
  const [vpc, setVpc] = useState<VpcSummary | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadVpc = useCallback(() => {
    if (!vpcId) return;
    setLoading(true);
    describeVpcs()
      .then((res) => {
        const found = res.Vpcs.find((v) => v.VirtualNetworkId === vpcId);
        setVpc(found || null);
        if (!found) setError('VPC not found');
      })
      .catch((e) => setError(e.message))
      .finally(() => setLoading(false));
  }, [vpcId]);

  useEffect(() => { loadVpc(); }, [loadVpc]);

  if (loading) return <LoadingSpinner />;
  if (error) return <ErrorAlert message={error} />;
  if (!vpc) return <ErrorAlert message="VPC not found" />;

  return (
    <SpaceBetween size="l">
      <Container header={<Header variant="h2">VPC Details</Header>}>
        <ColumnLayout columns={4} variant="text-grid">
          <ValueWithLabel label="VPC ID">{vpc.VirtualNetworkId}</ValueWithLabel>
          <ValueWithLabel label="CIDR Block">{vpc.CidrBlock}</ValueWithLabel>
          <ValueWithLabel label="VNI">{vpc.Vni}</ValueWithLabel>
          <ValueWithLabel label="Region">{vpc.Region}</ValueWithLabel>
          <ValueWithLabel label="Account">{vpc.AccountId}</ValueWithLabel>
          <ValueWithLabel label="Default Security Group">{vpc.DefaultSecurityGroupId}</ValueWithLabel>
          <ValueWithLabel label="Default Route Table">{vpc.DefaultRouteDomainId}</ValueWithLabel>
          <ValueWithLabel label="Created">{new Date(vpc.CreatedAt).toLocaleString()}</ValueWithLabel>
        </ColumnLayout>
      </Container>

      <Tabs
        tabs={[
          { label: 'Subnets', id: 'subnets', content: <SubnetsTab vpcId={vpc.VirtualNetworkId} /> },
          { label: 'Security Groups', id: 'sgs', content: <SecurityGroupsTab vpcId={vpc.VirtualNetworkId} /> },
          { label: 'Route Tables', id: 'routes', content: <RouteTablesTab vpcId={vpc.VirtualNetworkId} /> },
          { label: 'Network Interfaces', id: 'attachments', content: <AttachmentsTab vpcId={vpc.VirtualNetworkId} /> },
        ]}
      />
    </SpaceBetween>
  );
}
