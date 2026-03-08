import React, { useEffect, useState } from 'react';
import ColumnLayout from '@cloudscape-design/components/column-layout';
import Container from '@cloudscape-design/components/container';
import Header from '@cloudscape-design/components/header';
import Box from '@cloudscape-design/components/box';
import { apiGet } from '../api/client';
import LoadingSpinner from '../components/LoadingSpinner';
import ErrorAlert from '../components/ErrorAlert';

export default function DashboardPage() {
  const [health, setHealth] = useState<any>(null);
  const [services, setServices] = useState<any>(null);
  const [routes, setRoutes] = useState<any>(null);
  const [slos, setSlos] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    Promise.all([
      apiGet('/api/health'),
      apiGet('/api/services'),
      apiGet('/api/gateway/routes'),
      apiGet('/api/slos'),
    ]).then(([h, s, r, sl]) => {
      setHealth(h); setServices(s); setRoutes(r); setSlos(sl);
    }).catch(e => setError(e.message)).finally(() => setLoading(false));
  }, []);

  if (loading) return <LoadingSpinner />;
  if (error) return <ErrorAlert message={error} />;

  const healthStatus = (health as any)?.HealthCheck?.Status || 'UNKNOWN';
  const serviceCount = Object.keys((services as any)?.Services || {}).length;
  const routeCount = ((routes as any)?.Routes || []).length;
  const sloCount = ((slos as any)?.SLOs || []).length;

  return (
    <Container header={<Header variant="h1">Dashboard</Header>}>
      <ColumnLayout columns={4} variant="text-grid">
        <div><Box variant="awsui-key-label">Services</Box><Box variant="h2">{serviceCount}</Box></div>
        <div><Box variant="awsui-key-label">Health</Box><Box variant="h2">{healthStatus}</Box></div>
        <div><Box variant="awsui-key-label">Routes</Box><Box variant="h2">{routeCount}</Box></div>
        <div><Box variant="awsui-key-label">SLOs</Box><Box variant="h2">{sloCount}</Box></div>
      </ColumnLayout>
    </Container>
  );
}
