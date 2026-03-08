import React, { useEffect, useState } from 'react';
import Table from '@cloudscape-design/components/table';
import Header from '@cloudscape-design/components/header';
import { apiGet } from '../api/client';
import LoadingSpinner from '../components/LoadingSpinner';
import ErrorAlert from '../components/ErrorAlert';

interface Route {
  Path: string;
  Method: string;
  TargetService: string;
  Version: string;
  Headers: Record<string, string>;
}

export default function GatewayPage() {
  const [routes, setRoutes] = useState<Route[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    apiGet<any>('/api/gateway/routes').then(d => setRoutes(d.Routes || []))
      .catch(e => setError(e.message)).finally(() => setLoading(false));
  }, []);

  if (loading) return <LoadingSpinner />;
  if (error) return <ErrorAlert message={error} />;

  return (
    <Table
      header={<Header variant="h1">Gateway Routes</Header>}
      items={routes}
      columnDefinitions={[
        { id: 'path', header: 'Path', cell: r => r.Path },
        { id: 'method', header: 'Method', cell: r => r.Method },
        { id: 'target', header: 'Target Service', cell: r => r.TargetService },
        { id: 'version', header: 'Version', cell: r => r.Version || '-' },
        { id: 'headers', header: 'Headers', cell: r => JSON.stringify(r.Headers) },
      ]}
    />
  );
}
