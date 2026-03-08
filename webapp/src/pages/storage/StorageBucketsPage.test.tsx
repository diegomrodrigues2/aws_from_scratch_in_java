import React from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter } from 'react-router-dom';
import StorageBucketsPage from './StorageBucketsPage';
import * as storageApi from '../../api/storage';

jest.mock('../../api/storage', () => ({
  ...jest.requireActual('../../api/storage'),
  listBuckets: jest.fn(),
  createBucket: jest.fn(),
  deleteBucket: jest.fn(),
}));

const mockListBuckets = storageApi.listBuckets as jest.MockedFunction<typeof storageApi.listBuckets>;
const mockCreateBucket = storageApi.createBucket as jest.MockedFunction<typeof storageApi.createBucket>;

const bucket = {
  BucketName: 'photos',
  BucketId: 'bucket-photos',
  OwnerTenantId: 'tenant-a',
  HomeRegion: 'sa-east-1',
  VersioningState: 'ENABLED' as const,
  LifecycleConfigRef: null,
  ReplicationConfigRef: null,
  Status: 'ACTIVE' as const,
  CreatedAt: 1700000000000,
};

function renderPage() {
  return render(
    <MemoryRouter>
      <StorageBucketsPage />
    </MemoryRouter>
  );
}

describe('StorageBucketsPage', () => {
  beforeEach(() => {
    jest.clearAllMocks();
  });

  test('loads and renders buckets', async () => {
    mockListBuckets.mockResolvedValue({ Buckets: [bucket] });

    renderPage();

    await waitFor(() => {
      expect(screen.getByText('photos')).toBeInTheDocument();
      expect(screen.getByText('bucket-photos')).toBeInTheDocument();
      expect(screen.getByText('ENABLED')).toBeInTheDocument();
    });
  });

  test('creates a bucket from the modal', async () => {
    const createdBucket = {
      ...bucket,
      BucketName: 'archive',
      BucketId: 'bucket-archive',
      VersioningState: 'DISABLED' as const,
    };

    mockListBuckets
      .mockResolvedValueOnce({ Buckets: [bucket] })
      .mockResolvedValue({ Buckets: [bucket, createdBucket] });
    mockCreateBucket.mockResolvedValue(createdBucket);

    renderPage();

    await waitFor(() => expect(screen.getByText('photos')).toBeInTheDocument());

    fireEvent.click(screen.getAllByRole('button', { name: 'Create bucket' })[0]);
    fireEvent.change(screen.getByPlaceholderText('my-bucket'), {
      target: { value: 'archive' },
    });
    fireEvent.click(screen.getByText('Create'));

    await waitFor(() => {
      expect(mockCreateBucket).toHaveBeenCalledWith({ BucketName: 'archive' });
    });
  });
});
