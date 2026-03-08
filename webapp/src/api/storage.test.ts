import { TextDecoder, TextEncoder } from 'util';
import { ApiError } from './client';
import {
  buildStorageQuery,
  createBucket,
  decodePayloadText,
  encodePayloadBase64,
  listBuckets,
} from './storage';

describe('storage API client', () => {
  const originalFetch = global.fetch;

  beforeAll(() => {
    Object.defineProperty(global, 'TextEncoder', { value: TextEncoder, configurable: true });
    Object.defineProperty(global, 'TextDecoder', { value: TextDecoder, configurable: true });
  });

  beforeEach(() => {
    global.fetch = jest.fn();
  });

  afterEach(() => {
    jest.resetAllMocks();
  });

  afterAll(() => {
    global.fetch = originalFetch;
  });

  test('buildStorageQuery skips empty values and preserves defined params', () => {
    expect(buildStorageQuery({
      bucketName: 'photos',
      prefix: '',
      maxKeys: 100,
      continuationToken: null,
    })).toBe('?bucketName=photos&maxKeys=100');
  });

  test('encodes and decodes payload text via base64', () => {
    const encoded = encodePayloadBase64('hello storage');
    expect(decodePayloadText(encoded)).toBe('hello storage');
  });

  test('listBuckets calls the storage buckets endpoint with default tenant', async () => {
    (global.fetch as jest.Mock).mockResolvedValue({
      ok: true,
      json: async () => ({ Buckets: [] }),
    } as Response);

    await listBuckets();

    expect(global.fetch).toHaveBeenCalledWith('/api/storage/buckets?tenantId=tenant-a');
  });

  test('createBucket applies default tenant and region', async () => {
    (global.fetch as jest.Mock).mockResolvedValue({
      ok: true,
      json: async () => ({
        Bucket: {
          BucketName: 'archive',
          BucketId: 'bucket-1',
          OwnerTenantId: 'tenant-a',
          HomeRegion: 'sa-east-1',
          VersioningState: 'DISABLED',
          LifecycleConfigRef: null,
          ReplicationConfigRef: null,
          Status: 'ACTIVE',
          CreatedAt: 1,
        },
      }),
    } as Response);

    await createBucket({ BucketName: 'archive' });

    const [path, options] = (global.fetch as jest.Mock).mock.calls[0];
    expect(path).toBe('/api/storage/buckets');
    expect(options.method).toBe('POST');
    expect(JSON.parse(options.body as string)).toEqual({
      BucketName: 'archive',
      OwnerTenantId: 'tenant-a',
      HomeRegion: 'sa-east-1',
    });
  });

  test('throws ApiError with backend code and message', async () => {
    (global.fetch as jest.Mock).mockResolvedValue({
      ok: false,
      json: async () => ({
        Error: {
          Code: 'NoSuchBucket',
          Message: 'missing bucket',
        },
      }),
    } as Response);

    await expect(listBuckets('tenant-z')).rejects.toEqual(
      new ApiError('NoSuchBucket', 'missing bucket')
    );
  });
});
