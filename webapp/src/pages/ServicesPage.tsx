import React, { useEffect, useState } from 'react';
import Table from '@cloudscape-design/components/table';
import Header from '@cloudscape-design/components/header';
import StatusIndicator from '@cloudscape-design/components/status-indicator';
import { apiGet } from '../api/client';
import LoadingSpinner from '../components/LoadingSpinner';
import ErrorAlert from '../components/ErrorAlert';

interface ServiceInstance {
  ServiceId: string;
  InstanceId: string;
  Host: string;
  Port: number;
  Version: string;
  HealthStatus: string;
}

export default function ServicesPage() {
  const [instances, setInstances] = useState<ServiceInstance[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    apiGet<any>('/api/services').then(data => {
      const all: ServiceInstance[] = [];
      Object.values(data.Services || {}).forEach((list: any) => all.push(...list));
      setInstances(all);
    }).catch(e => setError(e.message)).finally(() => setLoading(false));
  }, []);

  if (loading) return <LoadingSpinner />;
  if (error) return <ErrorAlert message={error} />;

  return (
    <Table
      header={<Header variant="h1">Services</Header>}
      items={instances}
      columnDefinitions={[
        { id: 'serviceId', header: 'ServiceId', cell: i => i.ServiceId },
        { id: 'instanceId', header: 'InstanceId', cell: i => i.InstanceId },
        { id: 'host', header: 'Host', cell: i => i.Host },
        { id: 'port', header: 'Port', cell: i => i.Port },
        { id: 'version', header: 'Version', cell: i => i.Version },
        { id: 'status', header: 'Status', cell: i => (
          <StatusIndicator type={i.HealthStatus === 'HEALTHY' ? 'success' : i.HealthStatus === 'UNHEALTHY' ? 'error' : 'stopped'}>
            {i.HealthStatus}
          </StatusIndicator>
        )},
      ]}
    />
  );
}
