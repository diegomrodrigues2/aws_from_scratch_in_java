import React from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { TextDecoder, TextEncoder } from 'util';
import StorageBucketDetailPage from './StorageBucketDetailPage';
import * as storageApi from '../../api/storage';

jest.mock('../../api/storage', () => ({
  ...jest.requireActual('../../api/storage'),
  headBucket: jest.fn(),
  getBucketVersioning: jest.fn(),
  getBucketLifecycle: jest.fn(),
  getBucketReplication: jest.fn(),
  listObjects: jest.fn(),
  listObjectVersions: jest.fn(),
  listMultipartUploads: jest.fn(),
  putObject: jest.fn(),
}));

const mockHeadBucket = storageApi.headBucket as jest.MockedFunction<typeof storageApi.headBucket>;
const mockGetBucketVersioning = storageApi.getBucketVersioning as jest.MockedFunction<typeof storageApi.getBucketVersioning>;
const mockGetBucketLifecycle = storageApi.getBucketLifecycle as jest.MockedFunction<typeof storageApi.getBucketLifecycle>;
const mockGetBucketReplication = storageApi.getBucketReplication as jest.MockedFunction<typeof storageApi.getBucketReplication>;
const mockListObjects = storageApi.listObjects as jest.MockedFunction<typeof storageApi.listObjects>;
const mockListObjectVersions = storageApi.listObjectVersions as jest.MockedFunction<typeof storageApi.listObjectVersions>;
const mockListMultipartUploads = storageApi.listMultipartUploads as jest.MockedFunction<typeof storageApi.listMultipartUploads>;
const mockPutObject = storageApi.putObject as jest.MockedFunction<typeof storageApi.putObject>;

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

function setupMocks() {
  mockHeadBucket.mockResolvedValue(bucket);
  mockGetBucketVersioning.mockResolvedValue({
    BucketId: bucket.BucketId,
    State: 'ENABLED',
    UpdatedAt: 1700000000001,
  });
  mockGetBucketLifecycle.mockResolvedValue([]);
  mockGetBucketReplication.mockResolvedValue([]);
  mockListObjects.mockResolvedValue({
    BucketName: 'photos',
    Prefix: '',
    Delimiter: '',
    MaxKeys: 100,
    Truncated: false,
    ContinuationToken: null,
    NextContinuationToken: null,
    Contents: [{
      ObjectKey: 'docs/readme.txt',
      CurrentVersionId: 'v1',
      DeletedCurrent: false,
      ETag: 'etag-1',
      ChecksumAlgorithm: null,
      ChecksumValue: null,
      SizeBytes: 12,
      StorageClass: 'STANDARD',
      LastModifiedHlc: 1,
    }],
    CommonPrefixes: [],
    KeyCount: 1,
  });
  mockListObjectVersions.mockResolvedValue({
    BucketName: 'photos',
    Versions: [],
    Truncated: false,
    NextKeyMarker: null,
  });
  mockListMultipartUploads.mockResolvedValue({
    BucketName: 'photos',
    Uploads: [],
  });
}

function renderPage() {
  return render(
    <MemoryRouter initialEntries={['/storage/buckets/photos']}>
      <Routes>
        <Route path="/storage/buckets/:bucketName" element={<StorageBucketDetailPage />} />
      </Routes>
    </MemoryRouter>
  );
}

describe('StorageBucketDetailPage', () => {
  beforeAll(() => {
    Object.defineProperty(global, 'TextEncoder', { value: TextEncoder, configurable: true });
    Object.defineProperty(global, 'TextDecoder', { value: TextDecoder, configurable: true });
  });

  beforeEach(() => {
    jest.clearAllMocks();
    setupMocks();
  });

  test('renders bucket details and allows switching tabs', async () => {
    renderPage();

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: 'photos' })).toBeInTheDocument();
      expect(screen.getByText('docs/readme.txt')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByText('Settings'));

    await waitFor(() => {
      expect(screen.getByText('Bucket details')).toBeInTheDocument();
      expect(screen.getByText('Versioning')).toBeInTheDocument();
    });
  });

  test('uploads an object from the modal', async () => {
    mockPutObject.mockResolvedValue({
      BucketName: 'photos',
      ObjectKey: 'new/object.txt',
      VersionId: 'v2',
      ETag: 'etag-2',
      ChecksumValue: null,
    });

    renderPage();

    await waitFor(() => expect(screen.getByText('docs/readme.txt')).toBeInTheDocument());

    fireEvent.click(screen.getAllByRole('button', { name: 'Upload object' })[0]);
    fireEvent.change(screen.getByPlaceholderText('docs/readme.txt'), {
      target: { value: 'new/object.txt' },
    });
    fireEvent.change(screen.getByPlaceholderText('File contents'), {
      target: { value: 'hello storage' },
    });
    fireEvent.click(screen.getByText('Upload'));

    await waitFor(() => {
      expect(mockPutObject).toHaveBeenCalledWith(expect.objectContaining({
        BucketName: 'photos',
        ObjectKey: 'new/object.txt',
        PayloadBase64: storageApi.encodePayloadBase64('hello storage'),
      }));
    });
  });
});
