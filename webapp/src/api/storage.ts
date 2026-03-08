import { apiDelete, apiGet, apiPost } from './client';

export const DEFAULT_STORAGE_TENANT = 'tenant-a';
export const DEFAULT_STORAGE_REGION = 'sa-east-1';

export type BucketStatus = 'CREATING' | 'ACTIVE' | 'DELETING';
export type VersioningState = 'DISABLED' | 'ENABLED' | 'SUSPENDED';
export type StorageClass = 'STANDARD' | 'INFREQUENT_ACCESS' | 'GLACIER';
export type ChecksumAlgorithm = 'CRC32' | 'CRC32C' | 'SHA1' | 'SHA256';
export type MultipartUploadState = 'INITIATED' | 'COMPLETED' | 'ABORTED';
export type ObjectVersionState = 'COMMITTED' | 'GC_ELIGIBLE';

export interface BucketSummary {
  BucketName: string;
  BucketId: string;
  OwnerTenantId: string;
  HomeRegion: string;
  VersioningState: VersioningState;
  LifecycleConfigRef: string | null;
  ReplicationConfigRef: string | null;
  Status: BucketStatus;
  CreatedAt: number;
}

export interface VersioningInfo {
  BucketId: string;
  State: VersioningState;
  UpdatedAt: number;
}

export interface LifecycleTransition {
  Days: number;
  TargetStorageClass: StorageClass;
}

export interface LifecycleRuleInfo {
  RuleId: string;
  Enabled: boolean;
  FilterPrefix: string;
  FilterTags: Record<string, string>;
  Transitions: LifecycleTransition[];
  ExpirationDays: number;
  NoncurrentVersionExpirationDays: number;
}

export interface ReplicationRuleInfo {
  RuleId: string;
  DestinationBucketId: string;
  DestinationBucketName: string;
  DestinationRegion: string;
  Enabled: boolean;
  FilterPrefix: string;
  ReplicateDeleteMarkers: boolean;
  MaxRetries: number;
}

export interface ObjectSummary {
  ObjectKey: string;
  CurrentVersionId: string | null;
  DeletedCurrent: boolean;
  ETag: string | null;
  ChecksumAlgorithm: ChecksumAlgorithm | null;
  ChecksumValue: string | null;
  SizeBytes: number;
  StorageClass: StorageClass;
  LastModifiedHlc: number;
}

export interface ObjectVersionInfo {
  ObjectKey: string;
  VersionId: string;
  State: ObjectVersionState;
  ManifestId: string | null;
  DeleteMarker: boolean;
  Metadata: Record<string, string>;
  Tags: Record<string, string>;
  ACL: string | null;
  CreatedAt: number;
  SourceRegion: string | null;
  ReplicationStatus: string | null;
  ETag: string | null;
  ChecksumAlgorithm: ChecksumAlgorithm | null;
  ChecksumValue: string | null;
  SizeBytes: number;
  StorageClass: StorageClass;
  SourceVersionId: string | null;
}

export interface HeadObjectResponse {
  Head: ObjectSummary;
  Version: ObjectVersionInfo | null;
}

export interface GetObjectResponse {
  BucketName: string;
  ObjectKey: string;
  VersionId: string | null;
  PayloadBase64: string;
  ETag: string | null;
  ChecksumValue: string | null;
  SizeBytes: number;
  StatusCode: number;
  RangeStart: number;
  RangeEnd: number;
}

export interface PutObjectResponse {
  BucketName: string;
  ObjectKey: string;
  VersionId: string | null;
  ETag: string;
  ChecksumValue: string | null;
}

export interface CopyObjectResponse {
  DestinationBucketName: string;
  DestinationKey: string;
  VersionId: string | null;
  ETag: string;
}

export interface DeleteObjectResponse {
  BucketName: string;
  ObjectKey: string;
  VersionId: string | null;
  DeleteMarkerCreated: boolean;
  Deleted: boolean;
}

export interface MultipartUploadInfo {
  UploadId: string;
  ObjectKey: string;
  TentativeVersionId: string;
  ChecksumAlgorithm: ChecksumAlgorithm | null;
  Metadata: Record<string, string>;
  InitiatedAt: number;
  State: MultipartUploadState;
}

export interface MultipartPartInfo {
  PartNumber: number;
  TempManifestId: string;
  ETag: string;
  Checksum: string | null;
  SizeBytes: number;
}

export interface ListBucketsResponse {
  Buckets: BucketSummary[];
}

export interface ListObjectsResponse {
  BucketName: string;
  Prefix: string;
  Delimiter: string;
  MaxKeys: number;
  Truncated: boolean;
  ContinuationToken: string | null;
  NextContinuationToken: string | null;
  Contents: ObjectSummary[];
  CommonPrefixes: string[];
  KeyCount: number;
}

export interface ListObjectVersionsResponse {
  BucketName: string;
  Versions: ObjectVersionInfo[];
  Truncated: boolean;
  NextKeyMarker: string | null;
}

export interface ListMultipartUploadsResponse {
  BucketName: string;
  Uploads: MultipartUploadInfo[];
}

export interface ListPartsResponse {
  UploadId: string;
  Parts: MultipartPartInfo[];
}

export interface DeleteObjectsBatchResponse {
  Deleted: DeleteObjectResponse[];
  Errors: string[];
}

export interface CreateBucketInput {
  BucketName: string;
  OwnerTenantId?: string;
  HomeRegion?: string;
}

export interface PutBucketVersioningInput {
  BucketName: string;
  State: VersioningState;
}

export interface PutBucketLifecycleInput {
  BucketName: string;
  Rules: LifecycleRuleInfo[];
}

export interface PutBucketReplicationInput {
  BucketName: string;
  Rules: Array<{
    RuleId?: string;
    DestinationBucketName: string;
    DestinationRegion?: string;
    Enabled: boolean;
    FilterPrefix: string;
    ReplicateDeleteMarkers: boolean;
    MaxRetries: number;
  }>;
}

export interface ListObjectsInput {
  bucketName: string;
  prefix?: string;
  delimiter?: string;
  maxKeys?: number;
  continuationToken?: string;
}

export interface PutObjectInput {
  BucketName: string;
  ObjectKey: string;
  PayloadBase64: string;
  Metadata?: Record<string, string>;
  Tags?: Record<string, string>;
  ACL?: string;
  ChecksumAlgorithm?: ChecksumAlgorithm;
  ExpectedChecksum?: string;
  IfMatch?: string;
  IfNoneMatch?: string;
  StorageClass?: StorageClass;
}

export interface CopyObjectInput {
  SourceBucketName: string;
  SourceKey: string;
  SourceVersionId?: string;
  DestinationBucketName: string;
  DestinationKey: string;
  MetadataOverride?: Record<string, string>;
  TagsOverride?: Record<string, string>;
  StorageClass?: StorageClass;
}

export interface DeleteObjectEntry {
  ObjectKey: string;
  VersionId?: string;
}

export interface CreateMultipartUploadInput {
  BucketName: string;
  ObjectKey: string;
  Metadata?: Record<string, string>;
  ChecksumAlgorithm?: ChecksumAlgorithm;
}

export interface UploadPartInput {
  BucketName: string;
  ObjectKey: string;
  UploadId: string;
  PartNumber: number;
  PayloadBase64: string;
  ChecksumAlgorithm?: ChecksumAlgorithm;
  ExpectedChecksum?: string;
}

export interface CompleteMultipartUploadInput {
  BucketName: string;
  ObjectKey: string;
  UploadId: string;
  Parts: Array<{
    PartNumber: number;
    ETag: string;
  }>;
}

function buildStorageQuery(params: Record<string, string | number | undefined | null>): string {
  const search = new URLSearchParams();
  Object.entries(params).forEach(([key, value]) => {
    if (value !== undefined && value !== null && value !== '') {
      search.set(key, String(value));
    }
  });
  const query = search.toString();
  return query ? `?${query}` : '';
}

export function encodePayloadBase64(input: string | Uint8Array | ArrayBuffer): string {
  const bytes =
    typeof input === 'string'
      ? new TextEncoder().encode(input)
      : input instanceof Uint8Array
        ? input
        : new Uint8Array(input);
  let binary = '';
  bytes.forEach((value) => {
    binary += String.fromCharCode(value);
  });
  return btoa(binary);
}

export function decodePayloadBase64(payloadBase64: string): Uint8Array {
  const binary = atob(payloadBase64);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i += 1) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

export function decodePayloadText(payloadBase64: string): string {
  return new TextDecoder().decode(decodePayloadBase64(payloadBase64));
}

export function downloadPayloadBase64(filename: string, payloadBase64: string): void {
  const payload = Uint8Array.from(decodePayloadBase64(payloadBase64));
  const blob = new Blob([payload.buffer], {
    type: 'application/octet-stream',
  });
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = filename;
  anchor.click();
  URL.revokeObjectURL(url);
}

export async function listBuckets(tenantId = DEFAULT_STORAGE_TENANT): Promise<ListBucketsResponse> {
  return apiGet<ListBucketsResponse>(`/api/storage/buckets${buildStorageQuery({ tenantId })}`);
}

export async function createBucket(input: CreateBucketInput): Promise<BucketSummary> {
  const response = await apiPost<{ Bucket: BucketSummary }>('/api/storage/buckets', {
    OwnerTenantId: DEFAULT_STORAGE_TENANT,
    HomeRegion: DEFAULT_STORAGE_REGION,
    ...input,
  });
  return response.Bucket;
}

export async function headBucket(bucketName: string): Promise<BucketSummary> {
  const response = await apiGet<{ Bucket: BucketSummary }>(
    `/api/storage/buckets/head${buildStorageQuery({ bucketName })}`
  );
  return response.Bucket;
}

export async function deleteBucket(
  bucketName: string,
  tenantId = DEFAULT_STORAGE_TENANT
): Promise<{ BucketName: string; Deleted: boolean }> {
  return apiDelete(`/api/storage/buckets${buildStorageQuery({ bucketName, tenantId })}`);
}

export async function getBucketVersioning(bucketName: string): Promise<VersioningInfo> {
  const response = await apiGet<{ Versioning: VersioningInfo }>(
    `/api/storage/buckets/versioning${buildStorageQuery({ bucketName })}`
  );
  return response.Versioning;
}

export async function putBucketVersioning(input: PutBucketVersioningInput): Promise<VersioningInfo> {
  const response = await apiPost<{ Versioning: VersioningInfo }>(
    '/api/storage/buckets/versioning',
    input
  );
  return response.Versioning;
}

export async function getBucketLifecycle(bucketName: string): Promise<LifecycleRuleInfo[]> {
  const response = await apiGet<{ BucketName: string; Rules: LifecycleRuleInfo[] }>(
    `/api/storage/buckets/lifecycle${buildStorageQuery({ bucketName })}`
  );
  return response.Rules;
}

export async function putBucketLifecycle(input: PutBucketLifecycleInput): Promise<LifecycleRuleInfo[]> {
  const response = await apiPost<{ BucketName: string; Rules: LifecycleRuleInfo[] }>(
    '/api/storage/buckets/lifecycle',
    input
  );
  return response.Rules;
}

export async function getBucketReplication(bucketName: string): Promise<ReplicationRuleInfo[]> {
  const response = await apiGet<{ BucketName: string; Rules: ReplicationRuleInfo[] }>(
    `/api/storage/buckets/replication${buildStorageQuery({ bucketName })}`
  );
  return response.Rules;
}

export async function putBucketReplication(input: PutBucketReplicationInput): Promise<ReplicationRuleInfo[]> {
  const response = await apiPost<{ BucketName: string; Rules: ReplicationRuleInfo[] }>(
    '/api/storage/buckets/replication',
    input
  );
  return response.Rules;
}

export async function listObjects(input: ListObjectsInput): Promise<ListObjectsResponse> {
  return apiGet<ListObjectsResponse>(
    `/api/storage/objects${buildStorageQuery({
      bucketName: input.bucketName,
      prefix: input.prefix,
      delimiter: input.delimiter,
      maxKeys: input.maxKeys,
      continuationToken: input.continuationToken,
    })}`
  );
}

export async function headObject(
  bucketName: string,
  objectKey: string,
  versionId?: string
): Promise<HeadObjectResponse> {
  return apiGet<HeadObjectResponse>(
    `/api/storage/objects/head${buildStorageQuery({ bucketName, objectKey, versionId })}`
  );
}

export async function getObject(
  bucketName: string,
  objectKey: string,
  options?: { versionId?: string; rangeStart?: number; rangeLength?: number }
): Promise<GetObjectResponse> {
  return apiGet<GetObjectResponse>(
    `/api/storage/objects/get${buildStorageQuery({
      bucketName,
      objectKey,
      versionId: options?.versionId,
      rangeStart: options?.rangeStart,
      rangeLength: options?.rangeLength,
    })}`
  );
}

export async function putObject(input: PutObjectInput): Promise<PutObjectResponse> {
  return apiPost<PutObjectResponse>('/api/storage/objects', input);
}

export async function copyObject(input: CopyObjectInput): Promise<CopyObjectResponse> {
  return apiPost<CopyObjectResponse>('/api/storage/objects/copy', input);
}

export async function deleteObject(
  bucketName: string,
  objectKey: string,
  versionId?: string
): Promise<DeleteObjectResponse> {
  return apiDelete(
    `/api/storage/objects${buildStorageQuery({ bucketName, objectKey, versionId })}`
  );
}

export async function deleteObjectsBatch(
  bucketName: string,
  objects: DeleteObjectEntry[]
): Promise<DeleteObjectsBatchResponse> {
  return apiPost<DeleteObjectsBatchResponse>('/api/storage/objects/delete-batch', {
    BucketName: bucketName,
    Objects: objects,
  });
}

export async function listObjectVersions(
  bucketName: string,
  prefix?: string,
  maxKeys = 1000
): Promise<ListObjectVersionsResponse> {
  return apiGet<ListObjectVersionsResponse>(
    `/api/storage/objects/versions${buildStorageQuery({ bucketName, prefix, maxKeys })}`
  );
}

export async function listMultipartUploads(bucketName: string): Promise<ListMultipartUploadsResponse> {
  return apiGet<ListMultipartUploadsResponse>(
    `/api/storage/multipart${buildStorageQuery({ bucketName })}`
  );
}

export async function createMultipartUpload(
  input: CreateMultipartUploadInput
): Promise<{ BucketName: string; ObjectKey: string; UploadId: string; TentativeVersionId: string }> {
  return apiPost('/api/storage/multipart', input);
}

export async function listParts(
  bucketName: string,
  objectKey: string,
  uploadId: string
): Promise<ListPartsResponse> {
  return apiGet<ListPartsResponse>(
    `/api/storage/multipart/parts${buildStorageQuery({ bucketName, objectKey, uploadId })}`
  );
}

export async function uploadPart(
  input: UploadPartInput
): Promise<{ UploadId: string; PartNumber: number; ETag: string; Checksum: string | null }> {
  return apiPost('/api/storage/multipart/parts', input);
}

export async function completeMultipartUpload(
  input: CompleteMultipartUploadInput
): Promise<{ BucketName: string; ObjectKey: string; VersionId: string | null; ETag: string }> {
  return apiPost('/api/storage/multipart/complete', input);
}

export async function abortMultipartUpload(
  bucketName: string,
  objectKey: string,
  uploadId: string
): Promise<{ BucketName: string; ObjectKey: string; UploadId: string; Aborted: boolean }> {
  return apiDelete(
    `/api/storage/multipart${buildStorageQuery({ bucketName, objectKey, uploadId })}`
  );
}

export { buildStorageQuery };
