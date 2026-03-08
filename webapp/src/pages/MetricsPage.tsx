import React, { useEffect, useState } from 'react';
import Container from '@cloudscape-design/components/container';
import Header from '@cloudscape-design/components/header';
import Select from '@cloudscape-design/components/select';
import KeyValuePairs from '@cloudscape-design/components/key-value-pairs';
import { apiGet } from '../api/client';
import LoadingSpinner from '../components/LoadingSpinner';
import ErrorAlert from '../components/ErrorAlert';

export default function MetricsPage() {
  const [services, setServices] = useState<string[]>([]);
  const [selected, setSelected] = useState<string | null>(null);
  const [metrics, setMetrics] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [metricsLoading, setMetricsLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    apiGet<any>('/api/metrics').then(d => setServices(d.Services || []))
      .catch(e => setError(e.message)).finally(() => setLoading(false));
  }, []);

  const loadMetrics = (svc: string) => {
    setMetricsLoading(true);
    apiGet<any>(`/api/metrics/${svc}`).then(d => setMetrics(d.Metrics))
      .catch(e => setError(e.message)).finally(() => setMetricsLoading(false));
  };

  if (loading) return <LoadingSpinner />;
  if (error) return <ErrorAlert message={error} />;

  return (
    <Container header={<Header variant="h1">Metrics</Header>}>
      <Select
        selectedOption={selected ? { value: selected, label: selected } : null}
        onChange={e => { setSelected(e.detail.selectedOption.value!); loadMetrics(e.detail.selectedOption.value!); }}
        options={services.map(s => ({ value: s, label: s }))}
        placeholder="Select a service"
      />
      {metricsLoading && <LoadingSpinner />}
      {metrics && (
        <KeyValuePairs
          columns={4}
          items={[
            { label: 'Latency P50', value: String(metrics.Latency?.P50) },
            { label: 'Latency P95', value: String(metrics.Latency?.P95) },
            { label: 'Latency P99', value: String(metrics.Latency?.P99) },
            { label: 'Traffic Rate', value: String(metrics.Traffic?.Rate) },
            { label: 'Error Rate', value: String(metrics.Errors?.Rate) },
            { label: 'Saturation P99', value: String(metrics.Saturation?.P99) },
          ]}
        />
      )}
    </Container>
  );
}
