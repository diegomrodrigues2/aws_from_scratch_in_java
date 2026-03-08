import React, { useEffect, useState } from 'react';
import Container from '@cloudscape-design/components/container';
import Header from '@cloudscape-design/components/header';
import Table from '@cloudscape-design/components/table';
import FormField from '@cloudscape-design/components/form-field';
import Input from '@cloudscape-design/components/input';
import Button from '@cloudscape-design/components/button';
import Box from '@cloudscape-design/components/box';
import { apiGet, apiPost } from '../api/client';
import LoadingSpinner from '../components/LoadingSpinner';
import ErrorAlert from '../components/ErrorAlert';

export default function RateLimitPage() {
  const [tiers, setTiers] = useState<any[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [accountId, setAccountId] = useState('');
  const [serviceName, setServiceName] = useState('');
  const [userId, setUserId] = useState('');
  const [checkResult, setCheckResult] = useState<any>(null);

  useEffect(() => {
    apiGet<any>('/api/ratelimit/tiers').then(d => {
      const rows = Object.entries(d.Tiers || {}).map(([name, cfg]: any) => ({ name, ...cfg }));
      setTiers(rows);
    }).catch(e => setError(e.message)).finally(() => setLoading(false));
  }, []);

  const check = () => {
    apiPost<any>('/api/ratelimit/check', { AccountId: accountId, ServiceName: serviceName, UserId: userId, Tier: 'free', OrgId: 'default-org' })
      .then(d => setCheckResult(d.RateLimitResult))
      .catch(e => setError(e.message));
  };

  if (loading) return <LoadingSpinner />;
  if (error) return <ErrorAlert message={error} />;

  return (
    <Container header={<Header variant="h1">Rate Limiting</Header>}>
      <Table header={<Header variant="h2">Tiers</Header>} items={tiers}
        columnDefinitions={[
          { id: 'name', header: 'Tier', cell: (i: any) => i.name },
          { id: 'global', header: 'Global', cell: (i: any) => i.GlobalLimit },
          { id: 'account', header: 'Account', cell: (i: any) => i.AccountLimit },
          { id: 'user', header: 'User', cell: (i: any) => i.UserLimit },
          { id: 'service', header: 'Service', cell: (i: any) => i.ServiceLimit },
        ]}
      />
      <Header variant="h2">Check Rate Limit</Header>
      <FormField label="Account ID"><Input value={accountId} onChange={e => setAccountId(e.detail.value)} /></FormField>
      <FormField label="Service Name"><Input value={serviceName} onChange={e => setServiceName(e.detail.value)} /></FormField>
      <FormField label="User ID"><Input value={userId} onChange={e => setUserId(e.detail.value)} /></FormField>
      <Button onClick={check}>Check</Button>
      {checkResult && <Box>Allowed: {String(checkResult.Allowed)}, Remaining: {checkResult.Remaining}</Box>}
    </Container>
  );
}
