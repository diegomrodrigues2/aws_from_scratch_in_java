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
  describeSecurityGroups, createSecurityGroup, addSecurityGroupRule,
  SecurityGroupSummary, SecurityGroupRule,
} from '../../../api/vpc';
import LoadingSpinner from '../../../components/LoadingSpinner';
import ErrorAlert from '../../../components/ErrorAlert';

interface SecurityGroupsTabProps { vpcId: string; }

export default function SecurityGroupsTab({ vpcId }: SecurityGroupsTabProps) {
  const [sgs, setSgs] = useState<SecurityGroupSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [actionLoading, setActionLoading] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);

  // Create SG modal
  const [createModal, setCreateModal] = useState(false);
  const [newName, setNewName] = useState('');
  const [newDesc, setNewDesc] = useState('');

  // Add rule modal
  const [ruleModal, setRuleModal] = useState<{ visible: boolean; sgId: string }>({ visible: false, sgId: '' });
  const [ruleDirection, setRuleDirection] = useState<'INGRESS' | 'EGRESS'>('INGRESS');
  const [ruleProtocol, setRuleProtocol] = useState('tcp');
  const [rulePortStart, setRulePortStart] = useState('80');
  const [rulePortEnd, setRulePortEnd] = useState('80');
  const [ruleCidr, setRuleCidr] = useState('0.0.0.0/0');

  const load = useCallback(() => {
    setLoading(true);
    setError(null);
    describeSecurityGroups(vpcId)
      .then((res) => setSgs(res.SecurityGroups))
      .catch((e) => setError(e.message))
      .finally(() => setLoading(false));
  }, [vpcId]);

  useEffect(() => { load(); }, [load]);

  const handleCreate = async () => {
    setCreateModal(false);
    setActionLoading(true);
    setActionError(null);
    try {
      await createSecurityGroup(vpcId, newName, newDesc);
      setNewName('');
      setNewDesc('');
      load();
    } catch (e: any) { setActionError(e.message); }
    finally { setActionLoading(false); }
  };

  const handleAddRule = async () => {
    setRuleModal({ visible: false, sgId: '' });
    setActionLoading(true);
    setActionError(null);
    try {
      await addSecurityGroupRule(
        ruleModal.sgId, ruleDirection, ruleProtocol,
        parseInt(rulePortStart), parseInt(rulePortEnd), ruleCidr
      );
      load();
    } catch (e: any) { setActionError(e.message); }
    finally { setActionLoading(false); }
  };

  const renderRules = (rules: SecurityGroupRule[], direction: string) => (
    <Table
      items={rules}
      trackBy="RuleId"
      columnDefinitions={[
        { id: 'protocol', header: 'Protocol', cell: (r) => r.Protocol === '-1' ? 'All' : r.Protocol.toUpperCase() },
        { id: 'ports', header: 'Port Range', cell: (r) => r.PortRangeStart === r.PortRangeEnd ? `${r.PortRangeStart}` : `${r.PortRangeStart}-${r.PortRangeEnd}` },
        { id: 'cidr', header: 'Source/Destination', cell: (r) => r.CidrBlock },
        { id: 'action', header: 'Action', cell: (r) => <Badge color={r.Action === 'ALLOW' ? 'green' : 'red'}>{r.Action}</Badge> },
      ]}
      empty={<Box textAlign="center" color="inherit">No {direction.toLowerCase()} rules</Box>}
    />
  );

  if (loading) return <LoadingSpinner />;
  if (error) return <ErrorAlert message={error} />;

  return (
    <>
      {actionError && <ErrorAlert message={actionError} />}
      <SpaceBetween size="l">
        <Header
          variant="h2"
          actions={
            <SpaceBetween direction="horizontal" size="xs">
              <Button iconName="refresh" onClick={load} />
              <Button variant="primary" onClick={() => setCreateModal(true)}>Create Security Group</Button>
            </SpaceBetween>
          }
        >
          Security Groups
        </Header>

        {sgs.map((sg) => (
          <ExpandableSection
            key={sg.SecurityGroupId}
            headerText={`${sg.GroupName} (${sg.SecurityGroupId})${sg.IsDefault ? ' — Default' : ''}`}
            headerDescription={sg.Description}
            defaultExpanded={sgs.length <= 3}
          >
            <SpaceBetween size="m">
              <Box>
                <Button onClick={() => {
                  setRuleModal({ visible: true, sgId: sg.SecurityGroupId });
                  setRuleDirection('INGRESS');
                }}>
                  Add Rule
                </Button>
              </Box>
              <ExpandableSection headerText={`Inbound Rules (${sg.IngressRules.length})`} defaultExpanded>
                {renderRules(sg.IngressRules, 'Inbound')}
              </ExpandableSection>
              <ExpandableSection headerText={`Outbound Rules (${sg.EgressRules.length})`} defaultExpanded>
                {renderRules(sg.EgressRules, 'Outbound')}
              </ExpandableSection>
            </SpaceBetween>
          </ExpandableSection>
        ))}
      </SpaceBetween>

      {/* Create SG Modal */}
      <Modal visible={createModal} onDismiss={() => setCreateModal(false)} header="Create Security Group"
        footer={<Box float="right"><SpaceBetween direction="horizontal" size="xs">
          <Button variant="link" onClick={() => setCreateModal(false)}>Cancel</Button>
          <Button variant="primary" onClick={handleCreate} disabled={!newName}>Create</Button>
        </SpaceBetween></Box>}
      >
        <SpaceBetween size="m">
          <FormField label="Group Name">
            <Input value={newName} onChange={({ detail }) => setNewName(detail.value)} placeholder="my-security-group" />
          </FormField>
          <FormField label="Description">
            <Input value={newDesc} onChange={({ detail }) => setNewDesc(detail.value)} placeholder="Allow HTTP traffic" />
          </FormField>
        </SpaceBetween>
      </Modal>

      {/* Add Rule Modal */}
      <Modal visible={ruleModal.visible} onDismiss={() => setRuleModal({ visible: false, sgId: '' })} header="Add Security Group Rule"
        footer={<Box float="right"><SpaceBetween direction="horizontal" size="xs">
          <Button variant="link" onClick={() => setRuleModal({ visible: false, sgId: '' })}>Cancel</Button>
          <Button variant="primary" onClick={handleAddRule}>Add Rule</Button>
        </SpaceBetween></Box>}
      >
        <SpaceBetween size="m">
          <FormField label="Direction">
            <Select
              selectedOption={{ label: ruleDirection, value: ruleDirection }}
              onChange={({ detail }) => setRuleDirection(detail.selectedOption.value as 'INGRESS' | 'EGRESS')}
              options={[
                { label: 'Inbound (Ingress)', value: 'INGRESS' },
                { label: 'Outbound (Egress)', value: 'EGRESS' },
              ]}
            />
          </FormField>
          <FormField label="Protocol">
            <Select
              selectedOption={{ label: ruleProtocol.toUpperCase(), value: ruleProtocol }}
              onChange={({ detail }) => setRuleProtocol(detail.selectedOption.value!)}
              options={[
                { label: 'TCP', value: 'tcp' },
                { label: 'UDP', value: 'udp' },
                { label: 'ICMP', value: 'icmp' },
                { label: 'All Traffic', value: '-1' },
              ]}
            />
          </FormField>
          <FormField label="Port Range Start">
            <Input value={rulePortStart} onChange={({ detail }) => setRulePortStart(detail.value)} type="number" />
          </FormField>
          <FormField label="Port Range End">
            <Input value={rulePortEnd} onChange={({ detail }) => setRulePortEnd(detail.value)} type="number" />
          </FormField>
          <FormField label="CIDR Block">
            <Input value={ruleCidr} onChange={({ detail }) => setRuleCidr(detail.value)} placeholder="0.0.0.0/0" />
          </FormField>
        </SpaceBetween>
      </Modal>
    </>
  );
}
