import React from 'react';
import { BrowserRouter, Routes, Route } from 'react-router-dom';
import AppLayout from './components/AppLayout';
import DashboardPage from './pages/DashboardPage';
import ServicesPage from './pages/ServicesPage';
import MetricsPage from './pages/MetricsPage';
import IAMPage from './pages/IAMPage';
import RateLimitPage from './pages/RateLimitPage';
import LocksPage from './pages/LocksPage';
import GatewayPage from './pages/GatewayPage';
import ComputeInstancesPage from './pages/compute/ComputeInstancesPage';
import ComputeLaunchPage from './pages/compute/ComputeLaunchPage';
import ComputeDetailPage from './pages/compute/ComputeDetailPage';
import VpcListPage from './pages/vpc/VpcListPage';
import VpcDetailPage from './pages/vpc/VpcDetailPage';
import DynamoDBTablesPage from './pages/dynamodb/DynamoDBTablesPage';
import DynamoDBCreateTablePage from './pages/dynamodb/DynamoDBCreateTablePage';
import DynamoDBTableDetailPage from './pages/dynamodb/DynamoDBTableDetailPage';
import DynamoDBStorageNodesPage from './pages/dynamodb/DynamoDBStorageNodesPage';
import StorageBucketsPage from './pages/storage/StorageBucketsPage';
import StorageBucketDetailPage from './pages/storage/StorageBucketDetailPage';

export default function App() {
  return (
    <BrowserRouter>
      <AppLayout>
        <Routes>
          <Route path="/" element={<DashboardPage />} />
          <Route path="/services" element={<ServicesPage />} />
          <Route path="/metrics" element={<MetricsPage />} />
          <Route path="/iam" element={<IAMPage />} />
          <Route path="/ratelimit" element={<RateLimitPage />} />
          <Route path="/locks" element={<LocksPage />} />
          <Route path="/gateway" element={<GatewayPage />} />
          <Route path="/compute" element={<ComputeInstancesPage />} />
          <Route path="/compute/launch" element={<ComputeLaunchPage />} />
          <Route path="/compute/instances/:instanceId" element={<ComputeDetailPage />} />
          <Route path="/vpc" element={<VpcListPage />} />
          <Route path="/vpc/:vpcId" element={<VpcDetailPage />} />
          <Route path="/dynamodb" element={<DynamoDBTablesPage />} />
          <Route path="/dynamodb/create-table" element={<DynamoDBCreateTablePage />} />
          <Route path="/dynamodb/tables/:tableName" element={<DynamoDBTableDetailPage />} />
          <Route path="/dynamodb/storage-nodes" element={<DynamoDBStorageNodesPage />} />
          <Route path="/storage" element={<StorageBucketsPage />} />
          <Route path="/storage/buckets/:bucketName" element={<StorageBucketDetailPage />} />
        </Routes>
      </AppLayout>
    </BrowserRouter>
  );
}
