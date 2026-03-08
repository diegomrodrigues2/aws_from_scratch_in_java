import React, { useState } from 'react';
import Container from '@cloudscape-design/components/container';
import Header from '@cloudscape-design/components/header';
import FormField from '@cloudscape-design/components/form-field';
import Input from '@cloudscape-design/components/input';
import Button from '@cloudscape-design/components/button';
import KeyValuePairs from '@cloudscape-design/components/key-value-pairs';
import StatusIndicator from '@cloudscape-design/components/status-indicator';
import { apiGet } from '../api/client';
import ErrorAlert from '../components/ErrorAlert';

export default function LocksPage() {
  const [lockKey, setLockKey] = useState('');
  const [lock, setLock] = useState<any>(null);
  const [error, setError] = useState<string | null>(null);

  const lookup = () => {
    setError(null); setLock(null);
    apiGet<any>(`/api/locks/${lockKey}`).then(d => setLock(d.Lock)).catch(e => setError(e.message));
  };

  return (
    <Container header={<Header variant="h1">Locks</Header>}>
      {error && <ErrorAlert message={error} />}
      <FormField label="Lock Key"><Input value={lockKey} onChange={e => setLockKey(e.detail.value)} /></FormField>
      <Button onClick={lookup}>Lookup</Button>
      {lock && (
        <KeyValuePairs columns={3} items={[
          { label: 'Lock Key', value: lock.LockKey },
          { label: 'Holder', value: lock.Holder },
          { label: 'Fencing Token', value: String(lock.FencingToken) },
          { label: 'Expires At', value: lock.ExpiresAt },
          { label: 'Created At', value: lock.CreatedAt },
          { label: 'Status', value: <StatusIndicator type={lock.IsExpired ? 'error' : 'success'}>{lock.IsExpired ? 'Expired' : 'Active'}</StatusIndicator> },
        ]} />
      )}
    </Container>
  );
}
