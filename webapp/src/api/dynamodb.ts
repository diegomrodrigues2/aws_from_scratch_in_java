import { apiGet, apiPost, apiDelete } from './client';

// ── Types ────────────────────────────────────────────────────────────────

export type TableStatus = 'CREATING' | 'ACTIVE' | 'UPDATING' | 'DELETING';

export interface AttributeDef {
  AttributeName: string;
  AttributeType: 'STRING' | 'NUMBER' | 'BINARY';
}

export interface TableSummary {
  TableName: string;
  TableId: string;
  Status: TableStatus;
  PartitionKey: AttributeDef;
  SortKey: AttributeDef | null;
  ReadCapacityUnits: number;
  WriteCapacityUnits: number;
  LSICount: number;
  GSICount: number;
  CreatedAt: number;
}

export interface LSIDescription {
  IndexName: string;
  SortKey: AttributeDef;
  ProjectionType: string;
  NonKeyAttributes: string[];
}

export interface GSIDescription {
  IndexName: string;
  PartitionKey: AttributeDef;
  SortKey: AttributeDef | null;
  ProjectionType: string;
  NonKeyAttributes: string[];
  ReadCapacityUnits: number;
  WriteCapacityUnits: number;
}

export interface StreamSpec {
  StreamEnabled: boolean;
  StreamViewType: string | null;
}

export interface TableDescription {
  TableId: string;
  TableName: string;
  Status: TableStatus;
  PartitionKey: AttributeDef;
  SortKey: AttributeDef | null;
  ReadCapacityUnits: number;
  WriteCapacityUnits: number;
  PartitionCount: number;
  LocalSecondaryIndexes: LSIDescription[];
  GlobalSecondaryIndexes: GSIDescription[];
  StreamSpecification?: StreamSpec;
  CreatedAt: number;
}

export interface AttributeValueObj {
  Type: string;
  Value: string;
}

export interface ItemRecord {
  [key: string]: AttributeValueObj;
}

export interface StorageNodeSummary {
  NodeId: string;
  AvailabilityZone: string;
  Host: string;
  Port: number;
  Status: string;
}

export interface StorageNodeStatusInfo {
  NodeId: string;
  AvailabilityZone: string;
  Health: string;
  DiskUsageBytes: number;
  WalSizeBytes: number;
  LastCheckpointLSN: number;
  UptimeMs: number;
}

// ── Request types ────────────────────────────────────────────────────────

export interface CreateTableInput {
  TableName: string;
  PartitionKeyName: string;
  PartitionKeyType: string;
  SortKeyName?: string;
  SortKeyType?: string;
  ReadCapacityUnits: number;
  WriteCapacityUnits: number;
  StreamEnabled?: boolean;
  StreamViewType?: string;
  LocalSecondaryIndexes?: LSIInput[];
  GlobalSecondaryIndexes?: GSIInput[];
}

export interface LSIInput {
  IndexName: string;
  SortKeyName: string;
  SortKeyType: string;
  ProjectionType: string;
  NonKeyAttributes?: string[];
}

export interface GSIInput {
  IndexName: string;
  PartitionKeyName: string;
  PartitionKeyType: string;
  SortKeyName?: string;
  SortKeyType?: string;
  ProjectionType: string;
  ReadCapacityUnits: number;
  WriteCapacityUnits: number;
  NonKeyAttributes?: string[];
}

export interface PutItemInput {
  TableName: string;
  PartitionKey: string;
  SortKey?: string;
  Item: Record<string, { Type: string; Value: string }>;
  ConditionExpression?: string;
}

export interface QueryInput {
  TableName: string;
  PartitionKey: string;
  IndexName?: string;
  ConsistentRead?: boolean;
  Limit?: number;
}

// ── Response types ───────────────────────────────────────────────────────

interface ListTablesResponse { Tables: TableSummary[]; }
interface QueryItemsResponse { Items: ItemRecord[]; Count: number; LastEvaluatedKey: string | null; }
interface GetItemResponse { Item: ItemRecord | null; Found: boolean; }
interface ListNodesResponse { Nodes: StorageNodeSummary[]; }

// ── API functions ────────────────────────────────────────────────────────

export async function listTables(): Promise<ListTablesResponse> {
  return apiGet<ListTablesResponse>('/api/dynamodb/tables');
}

export async function describeTable(name: string): Promise<TableDescription> {
  return apiGet<TableDescription>(`/api/dynamodb/tables/describe?name=${encodeURIComponent(name)}`);
}

export async function createTable(input: CreateTableInput): Promise<TableDescription> {
  return apiPost<TableDescription>('/api/dynamodb/tables', input);
}

export async function deleteTable(name: string): Promise<void> {
  await apiDelete(`/api/dynamodb/tables?name=${encodeURIComponent(name)}`);
}

export async function putItem(input: PutItemInput): Promise<void> {
  await apiPost('/api/dynamodb/items/put', input);
}

export async function getItem(tableName: string, pk: string, sk?: string): Promise<GetItemResponse> {
  return apiPost<GetItemResponse>('/api/dynamodb/items/get', {
    TableName: tableName, PartitionKey: pk, SortKey: sk ?? null,
  });
}

export async function deleteItem(tableName: string, pk: string, sk?: string): Promise<void> {
  await apiPost('/api/dynamodb/items/delete', {
    TableName: tableName, PartitionKey: pk, SortKey: sk ?? null,
  });
}

export async function queryItems(input: QueryInput): Promise<QueryItemsResponse> {
  return apiPost<QueryItemsResponse>('/api/dynamodb/items/query', input);
}

export async function listStorageNodes(): Promise<ListNodesResponse> {
  return apiGet<ListNodesResponse>('/api/dynamodb/storage-nodes');
}

export async function getStorageNodeStatus(nodeId: string): Promise<StorageNodeStatusInfo> {
  return apiGet<StorageNodeStatusInfo>(`/api/dynamodb/storage-nodes/status?nodeId=${encodeURIComponent(nodeId)}`);
}
