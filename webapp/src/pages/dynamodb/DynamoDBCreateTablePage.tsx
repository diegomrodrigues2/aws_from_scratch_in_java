import React, { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import Form from '@cloudscape-design/components/form';
import FormField from '@cloudscape-design/components/form-field';
import Input from '@cloudscape-design/components/input';
import Select from '@cloudscape-design/components/select';
import Toggle from '@cloudscape-design/components/toggle';
import Button from '@cloudscape-design/components/button';
import SpaceBetween from '@cloudscape-design/components/space-between';
import Container from '@cloudscape-design/components/container';
import Header from '@cloudscape-design/components/header';
import BreadcrumbGroup from '@cloudscape-design/components/breadcrumb-group';
import Flashbar from '@cloudscape-design/components/flashbar';
import { createTable, CreateTableInput } from '../../api/dynamodb';
import ErrorAlert from '../../components/ErrorAlert';

const TYPE_OPTIONS = [
  { label: 'String', value: 'STRING' },
  { label: 'Number', value: 'NUMBER' },
  { label: 'Binary', value: 'BINARY' },
];

export default function DynamoDBCreateTablePage() {
  const navigate = useNavigate();
  const [tableName, setTableName] = useState('');
  const [pkName, setPkName] = useState('');
  const [pkType, setPkType] = useState(TYPE_OPTIONS[0]);
  const [hasSortKey, setHasSortKey] = useState(false);
  const [skName, setSkName] = useState('');
  const [skType, setSkType] = useState(TYPE_OPTIONS[0]);
  const [rcu, setRcu] = useState('5');
  const [wcu, setWcu] = useState('5');
  const [streamEnabled, setStreamEnabled] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [flash, setFlash] = useState<any[]>([]);

  const handleSubmit = async () => {
    if (!tableName || !pkName) {
      setError('Table name and partition key are required');
      return;
    }
    setSubmitting(true);
    setError(null);
    try {
      const input: CreateTableInput = {
        TableName: tableName,
        PartitionKeyName: pkName,
        PartitionKeyType: pkType.value!,
        ReadCapacityUnits: parseInt(rcu) || 5,
        WriteCapacityUnits: parseInt(wcu) || 5,
      };
      if (hasSortKey && skName) {
        input.SortKeyName = skName;
        input.SortKeyType = skType.value!;
      }
      if (streamEnabled) {
        input.StreamEnabled = true;
        input.StreamViewType = 'NEW_AND_OLD_IMAGES';
      }
      await createTable(input);
      setFlash([{ type: 'success', content: `Table "${tableName}" created`, dismissible: true, onDismiss: () => setFlash([]) }]);
      setTimeout(() => navigate('/dynamodb'), 1000);
    } catch (e: any) {
      setError(e.message);
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <SpaceBetween size="l">
      <BreadcrumbGroup items={[
        { text: 'DynamoDB', href: '/dynamodb' },
        { text: 'Create table', href: '#' },
      ]} onFollow={e => { e.preventDefault(); navigate(e.detail.href); }} />
      {flash.length > 0 && <Flashbar items={flash} />}
      {error && <ErrorAlert message={error} />}
      <Form
        actions={
          <SpaceBetween direction="horizontal" size="xs">
            <Button variant="link" onClick={() => navigate('/dynamodb')}>Cancel</Button>
            <Button variant="primary" loading={submitting} onClick={handleSubmit}>Create table</Button>
          </SpaceBetween>
        }
        header={<Header variant="h1">Create DynamoDB table</Header>}
      >
        <SpaceBetween size="l">
          <Container header={<Header variant="h2">Table details</Header>}>
            <SpaceBetween size="m">
              <FormField label="Table name">
                <Input value={tableName} onChange={({ detail }) => setTableName(detail.value)} placeholder="my-table" />
              </FormField>
            </SpaceBetween>
          </Container>

          <Container header={<Header variant="h2">Primary key</Header>}>
            <SpaceBetween size="m">
              <FormField label="Partition key name">
                <Input value={pkName} onChange={({ detail }) => setPkName(detail.value)} placeholder="pk" />
              </FormField>
              <FormField label="Partition key type">
                <Select selectedOption={pkType} onChange={({ detail }) => setPkType(detail.selectedOption as any)} options={TYPE_OPTIONS} />
              </FormField>
              <Toggle checked={hasSortKey} onChange={({ detail }) => setHasSortKey(detail.checked)}>
                Add sort key
              </Toggle>
              {hasSortKey && (
                <>
                  <FormField label="Sort key name">
                    <Input value={skName} onChange={({ detail }) => setSkName(detail.value)} placeholder="sk" />
                  </FormField>
                  <FormField label="Sort key type">
                    <Select selectedOption={skType} onChange={({ detail }) => setSkType(detail.selectedOption as any)} options={TYPE_OPTIONS} />
                  </FormField>
                </>
              )}
            </SpaceBetween>
          </Container>

          <Container header={<Header variant="h2">Read/write capacity</Header>}>
            <SpaceBetween size="m" direction="horizontal">
              <FormField label="Read capacity units (RCU)">
                <Input type="number" value={rcu} onChange={({ detail }) => setRcu(detail.value)} />
              </FormField>
              <FormField label="Write capacity units (WCU)">
                <Input type="number" value={wcu} onChange={({ detail }) => setWcu(detail.value)} />
              </FormField>
            </SpaceBetween>
          </Container>

          <Container header={<Header variant="h2">Settings</Header>}>
            <Toggle checked={streamEnabled} onChange={({ detail }) => setStreamEnabled(detail.checked)}>
              Enable DynamoDB Streams
            </Toggle>
          </Container>
        </SpaceBetween>
      </Form>
    </SpaceBetween>
  );
}
