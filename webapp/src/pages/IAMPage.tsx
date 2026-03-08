import React, { useState } from 'react';
import Container from '@cloudscape-design/components/container';
import Header from '@cloudscape-design/components/header';
import FormField from '@cloudscape-design/components/form-field';
import Input from '@cloudscape-design/components/input';
import Button from '@cloudscape-design/components/button';
import Box from '@cloudscape-design/components/box';
import { apiPost } from '../api/client';
import ErrorAlert from '../components/ErrorAlert';

export default function IAMPage() {
  const [principalId, setPrincipalId] = useState('');
  const [action, setAction] = useState('');
  const [resourceUrn, setResourceUrn] = useState('');
  const [result, setResult] = useState<any>(null);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);

  const evaluate = () => {
    setLoading(true); setError(null); setResult(null);
    apiPost<any>('/api/iam/evaluate', { PrincipalId: principalId, Action: action, ResourceUrn: resourceUrn })
      .then(d => setResult(d.AuthorizationResult))
      .catch(e => setError(e.message))
      .finally(() => setLoading(false));
  };

  return (
    <Container header={<Header variant="h1">IAM</Header>}>
      {error && <ErrorAlert message={error} />}
      <FormField label="Principal ID"><Input value={principalId} onChange={e => setPrincipalId(e.detail.value)} /></FormField>
      <FormField label="Action"><Input value={action} onChange={e => setAction(e.detail.value)} /></FormField>
      <FormField label="Resource URN"><Input value={resourceUrn} onChange={e => setResourceUrn(e.detail.value)} /></FormField>
      <Button onClick={evaluate} loading={loading}>Evaluate</Button>
      {result && <Box><strong>Decision:</strong> {result.Decision} — {result.Reason}</Box>}
    </Container>
  );
}
