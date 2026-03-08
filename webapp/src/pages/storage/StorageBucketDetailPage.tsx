import React, { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import Box from '@cloudscape-design/components/box';
import BreadcrumbGroup from '@cloudscape-design/components/breadcrumb-group';
import Button from '@cloudscape-design/components/button';
import ColumnLayout from '@cloudscape-design/components/column-layout';
import Container from '@cloudscape-design/components/container';
import Flashbar from '@cloudscape-design/components/flashbar';
import FormField from '@cloudscape-design/components/form-field';
import Header from '@cloudscape-design/components/header';
import Input from '@cloudscape-design/components/input';
import Modal from '@cloudscape-design/components/modal';
import Select from '@cloudscape-design/components/select';
import SpaceBetween from '@cloudscape-design/components/space-between';
import StatusIndicator, { StatusIndicatorProps } from '@cloudscape-design/components/status-indicator';
import Table from '@cloudscape-design/components/table';
import Tabs from '@cloudscape-design/components/tabs';
import Textarea from '@cloudscape-design/components/textarea';
import Toggle from '@cloudscape-design/components/toggle';
import {
  abortMultipartUpload,
  BucketStatus,
  BucketSummary,
  completeMultipartUpload,
  CopyObjectInput,
  copyObject,
  createMultipartUpload,
  deleteBucket,
  deleteObject,
  deleteObjectsBatch,
  downloadPayloadBase64,
  encodePayloadBase64,
  getBucketLifecycle,
  getBucketReplication,
  getBucketVersioning,
  getObject,
  headBucket,
  headObject,
  LifecycleRuleInfo,
  LifecycleTransition,
  listMultipartUploads,
  listObjectVersions,
  listObjects,
  listParts,
  MultipartPartInfo,
  MultipartUploadInfo,
  ObjectSummary,
  ObjectVersionInfo,
  putBucketLifecycle,
  putBucketReplication,
  putBucketVersioning,
  putObject,
  ReplicationRuleInfo,
  StorageClass,
  uploadPart,
  VersioningState,
} from '../../api/storage';
import ErrorAlert from '../../components/ErrorAlert';
import LoadingSpinner from '../../components/LoadingSpinner';

interface SelectOption {
  label: string;
  value: string;
}

interface LifecycleRuleFormState {
  ruleId: string;
  enabled: boolean;
  filterPrefix: string;
  filterTagsJson: string;
  transitionsJson: string;
  expirationDays: string;
  noncurrentVersionExpirationDays: string;
}

interface ReplicationRuleFormState {
  ruleId: string;
  destinationBucketName: string;
  destinationRegion: string;
  enabled: boolean;
  filterPrefix: string;
  replicateDeleteMarkers: boolean;
  maxRetries: string;
}

interface UploadObjectFormState {
  objectKey: string;
  payloadText: string;
  metadataJson: string;
  tagsJson: string;
  storageClass: StorageClass;
  fileBase64: string | null;
  fileName: string;
}

interface CopyObjectFormState {
  destinationBucketName: string;
  destinationKey: string;
  metadataOverrideJson: string;
  tagsOverrideJson: string;
  storageClass: StorageClass;
}

interface MultipartCreateFormState {
  objectKey: string;
  metadataJson: string;
}

interface UploadPartFormState {
  partNumber: string;
  payloadText: string;
  fileBase64: string | null;
  fileName: string;
}

const VERSIONING_OPTIONS: SelectOption[] = [
  { label: 'Disabled', value: 'DISABLED' },
  { label: 'Enabled', value: 'ENABLED' },
  { label: 'Suspended', value: 'SUSPENDED' },
];

const STORAGE_CLASS_OPTIONS: SelectOption[] = [
  { label: 'Standard', value: 'STANDARD' },
  { label: 'Infrequent access', value: 'INFREQUENT_ACCESS' },
  { label: 'Glacier', value: 'GLACIER' },
];

function optionForValue(value: string, options: SelectOption[]): SelectOption {
  return options.find((option) => option.value === value) ?? options[0];
}

function bucketStatusType(status: BucketStatus): StatusIndicatorProps.Type {
  switch (status) {
    case 'ACTIVE':
      return 'success';
    case 'CREATING':
      return 'in-progress';
    case 'DELETING':
      return 'pending';
    default:
      return 'info';
  }
}

function parseStringMap(input: string, fieldLabel: string): Record<string, string> {
  if (!input.trim()) {
    return {};
  }
  let parsed: unknown;
  try {
    parsed = JSON.parse(input);
  } catch (error) {
    throw new Error(`${fieldLabel} must be valid JSON`);
  }
  if (!parsed || Array.isArray(parsed) || typeof parsed !== 'object') {
    throw new Error(`${fieldLabel} must be a JSON object`);
  }
  const result: Record<string, string> = {};
  Object.entries(parsed as Record<string, unknown>).forEach(([key, value]) => {
    result[key] = String(value);
  });
  return result;
}

function parseTransitions(input: string): LifecycleTransition[] {
  if (!input.trim()) {
    return [];
  }
  let parsed: unknown;
  try {
    parsed = JSON.parse(input);
  } catch (error) {
    throw new Error('Transitions must be valid JSON');
  }
  if (!Array.isArray(parsed)) {
    throw new Error('Transitions must be a JSON array');
  }
  return parsed.map((entry, index) => {
    if (!entry || typeof entry !== 'object' || Array.isArray(entry)) {
      throw new Error(`Transition ${index + 1} must be an object`);
    }
    const record = entry as Record<string, unknown>;
    const days = Number(record.Days);
    const targetStorageClass = String(record.TargetStorageClass ?? '').toUpperCase();
    if (!Number.isFinite(days)) {
      throw new Error(`Transition ${index + 1} requires numeric Days`);
    }
    if (!STORAGE_CLASS_OPTIONS.some((option) => option.value === targetStorageClass)) {
      throw new Error(`Transition ${index + 1} has invalid TargetStorageClass`);
    }
    return {
      Days: days,
      TargetStorageClass: targetStorageClass as StorageClass,
    };
  });
}

function parseNumberField(input: string, fieldLabel: string, defaultValue = 0): number {
  if (!input.trim()) {
    return defaultValue;
  }
  const parsed = Number(input);
  if (!Number.isFinite(parsed)) {
    throw new Error(`${fieldLabel} must be numeric`);
  }
  return parsed;
}

function stringifyJson(value: unknown): string {
  return JSON.stringify(value, null, 2);
}

function createEmptyLifecycleForm(): LifecycleRuleFormState {
  return {
    ruleId: '',
    enabled: true,
    filterPrefix: '',
    filterTagsJson: '{}',
    transitionsJson: '[]',
    expirationDays: '0',
    noncurrentVersionExpirationDays: '0',
  };
}

function createEmptyReplicationForm(): ReplicationRuleFormState {
  return {
    ruleId: '',
    destinationBucketName: '',
    destinationRegion: '',
    enabled: true,
    filterPrefix: '',
    replicateDeleteMarkers: false,
    maxRetries: '3',
  };
}

function createEmptyUploadForm(): UploadObjectFormState {
  return {
    objectKey: '',
    payloadText: '',
    metadataJson: '{}',
    tagsJson: '{}',
    storageClass: 'STANDARD',
    fileBase64: null,
    fileName: '',
  };
}

function createEmptyCopyForm(bucketName: string, objectKey: string): CopyObjectFormState {
  return {
    destinationBucketName: bucketName,
    destinationKey: objectKey ? `${objectKey}-copy` : '',
    metadataOverrideJson: '{}',
    tagsOverrideJson: '{}',
    storageClass: 'STANDARD',
  };
}

function createEmptyMultipartForm(): MultipartCreateFormState {
  return {
    objectKey: '',
    metadataJson: '{}',
  };
}

function createEmptyPartForm(): UploadPartFormState {
  return {
    partNumber: '1',
    payloadText: '',
    fileBase64: null,
    fileName: '',
  };
}

function readFileAsBase64(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onerror = () => reject(new Error(`Failed to read file "${file.name}"`));
    reader.onload = () => resolve(encodePayloadBase64(reader.result as ArrayBuffer));
    reader.readAsArrayBuffer(file);
  });
}

export default function StorageBucketDetailPage() {
  const { bucketName } = useParams<{ bucketName: string }>();
  const navigate = useNavigate();
  const resolvedBucketName = bucketName ?? '';

  const [bucket, setBucket] = useState<BucketSummary | null>(null);
  const [versioningDraft, setVersioningDraft] = useState<VersioningState>('DISABLED');
  const [lifecycleRules, setLifecycleRules] = useState<LifecycleRuleInfo[]>([]);
  const [replicationRules, setReplicationRules] = useState<ReplicationRuleInfo[]>([]);
  const [activeTabId, setActiveTabId] = useState('objects');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [flashItems, setFlashItems] = useState<any[]>([]);

  const [objectFilters, setObjectFilters] = useState({
    prefix: '',
    delimiter: '',
    maxKeys: '100',
    continuationToken: '',
  });
  const [objectList, setObjectList] = useState<Awaited<ReturnType<typeof listObjects>> | null>(null);
  const [objectsLoading, setObjectsLoading] = useState(false);
  const [objectsError, setObjectsError] = useState<string | null>(null);
  const [selectedObjects, setSelectedObjects] = useState<ObjectSummary[]>([]);

  const [versionFilters, setVersionFilters] = useState({
    prefix: '',
    maxKeys: '100',
  });
  const [versions, setVersions] = useState<ObjectVersionInfo[]>([]);
  const [versionsLoading, setVersionsLoading] = useState(false);
  const [versionsError, setVersionsError] = useState<string | null>(null);
  const [selectedVersions, setSelectedVersions] = useState<ObjectVersionInfo[]>([]);

  const [uploads, setUploads] = useState<MultipartUploadInfo[]>([]);
  const [uploadsLoading, setUploadsLoading] = useState(false);
  const [uploadsError, setUploadsError] = useState<string | null>(null);
  const [selectedUploads, setSelectedUploads] = useState<MultipartUploadInfo[]>([]);
  const [parts, setParts] = useState<MultipartPartInfo[]>([]);
  const [partsLoading, setPartsLoading] = useState(false);
  const [partsError, setPartsError] = useState<string | null>(null);

  const [uploadModalVisible, setUploadModalVisible] = useState(false);
  const [uploadForm, setUploadForm] = useState<UploadObjectFormState>(createEmptyUploadForm());
  const [headModal, setHeadModal] = useState<{ visible: boolean; title: string; content: unknown }>({
    visible: false,
    title: '',
    content: null,
  });
  const [copyModalVisible, setCopyModalVisible] = useState(false);
  const [copyForm, setCopyForm] = useState<CopyObjectFormState>(createEmptyCopyForm(resolvedBucketName, ''));
  const [deleteObjectsModalVisible, setDeleteObjectsModalVisible] = useState(false);
  const [deleteObjectsConfirmText, setDeleteObjectsConfirmText] = useState('');

  const [createMultipartModalVisible, setCreateMultipartModalVisible] = useState(false);
  const [createMultipartForm, setCreateMultipartForm] = useState<MultipartCreateFormState>(
    createEmptyMultipartForm()
  );
  const [uploadPartModalVisible, setUploadPartModalVisible] = useState(false);
  const [uploadPartForm, setUploadPartForm] = useState<UploadPartFormState>(createEmptyPartForm());

  const [lifecycleModalVisible, setLifecycleModalVisible] = useState(false);
  const [lifecycleForm, setLifecycleForm] = useState<LifecycleRuleFormState>(createEmptyLifecycleForm());
  const [editingLifecycleIndex, setEditingLifecycleIndex] = useState<number | null>(null);
  const [replicationModalVisible, setReplicationModalVisible] = useState(false);
  const [replicationForm, setReplicationForm] = useState<ReplicationRuleFormState>(createEmptyReplicationForm());
  const [editingReplicationIndex, setEditingReplicationIndex] = useState<number | null>(null);

  const [deleteBucketModalVisible, setDeleteBucketModalVisible] = useState(false);
  const [deleteBucketConfirmText, setDeleteBucketConfirmText] = useState('');

  const showSuccess = (content: string) => {
    setFlashItems([{
      type: 'success',
      content,
      dismissible: true,
      onDismiss: () => setFlashItems([]),
    }]);
  };

  const setErrorFromException = (exception: unknown) => {
    setActionError(exception instanceof Error ? exception.message : 'Unknown error');
  };

  const loadBucketSettings = async () => {
    if (!bucketName) {
      return;
    }
    const [bucketResponse, versioningResponse, lifecycleResponse, replicationResponse] = await Promise.all([
      headBucket(bucketName),
      getBucketVersioning(bucketName),
      getBucketLifecycle(bucketName),
      getBucketReplication(bucketName),
    ]);
    setBucket(bucketResponse);
    setVersioningDraft(versioningResponse.State);
    setLifecycleRules(lifecycleResponse);
    setReplicationRules(replicationResponse);
  };

  const loadObjectsData = async (override?: Partial<typeof objectFilters>) => {
    if (!bucketName) {
      return;
    }
    const request = { ...objectFilters, ...override };
    setObjectsLoading(true);
    setObjectsError(null);
    try {
      setObjectList(await listObjects({
        bucketName,
        prefix: request.prefix,
        delimiter: request.delimiter,
        maxKeys: parseNumberField(request.maxKeys, 'Max keys', 100),
        continuationToken: request.continuationToken,
      }));
    } catch (exception) {
      setObjectsError(exception instanceof Error ? exception.message : 'Failed to load objects');
    } finally {
      setObjectsLoading(false);
    }
  };

  const loadVersionsData = async (override?: Partial<typeof versionFilters>) => {
    if (!bucketName) {
      return;
    }
    const request = { ...versionFilters, ...override };
    setVersionsLoading(true);
    setVersionsError(null);
    try {
      const response = await listObjectVersions(
        bucketName,
        request.prefix,
        parseNumberField(request.maxKeys, 'Max keys', 100)
      );
      setVersions(response.Versions);
    } catch (exception) {
      setVersionsError(exception instanceof Error ? exception.message : 'Failed to load versions');
    } finally {
      setVersionsLoading(false);
    }
  };

  const loadUploadsData = async () => {
    if (!bucketName) {
      return;
    }
    setUploadsLoading(true);
    setUploadsError(null);
    try {
      const response = await listMultipartUploads(bucketName);
      setUploads(response.Uploads);
    } catch (exception) {
      setUploadsError(exception instanceof Error ? exception.message : 'Failed to load multipart uploads');
    } finally {
      setUploadsLoading(false);
    }
  };

  const loadPartsData = async (upload?: MultipartUploadInfo | null) => {
    const targetUpload = upload ?? selectedUploads[0] ?? null;
    if (!bucketName || !targetUpload) {
      setParts([]);
      setPartsError(null);
      return;
    }
    setPartsLoading(true);
    setPartsError(null);
    try {
      const response = await listParts(bucketName, targetUpload.ObjectKey, targetUpload.UploadId);
      setParts(response.Parts);
    } catch (exception) {
      setPartsError(exception instanceof Error ? exception.message : 'Failed to load parts');
    } finally {
      setPartsLoading(false);
    }
  };

  useEffect(() => {
    if (!bucketName) {
      setError('Bucket name is required');
      setLoading(false);
      return;
    }

    let mounted = true;
    setLoading(true);
    setError(null);
    setActionError(null);

    (async () => {
      try {
        await loadBucketSettings();
        await Promise.allSettled([loadObjectsData(), loadVersionsData(), loadUploadsData()]);
      } catch (exception) {
        if (mounted) {
          setError(exception instanceof Error ? exception.message : 'Failed to load bucket');
        }
      } finally {
        if (mounted) {
          setLoading(false);
        }
      }
    })();

    return () => {
      mounted = false;
    };
  }, [bucketName]);

  useEffect(() => {
    const selectedUpload = selectedUploads[0];
    if (!selectedUpload) {
      setParts([]);
      setPartsError(null);
      return;
    }
    void loadPartsData(selectedUpload);
  }, [selectedUploads]);

  const refreshAll = async () => {
    setActionError(null);
    try {
      await loadBucketSettings();
      await Promise.all([loadObjectsData(), loadVersionsData(), loadUploadsData()]);
      if (selectedUploads[0]) {
        await loadPartsData(selectedUploads[0]);
      }
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const handleObjectFileSelected = async (fileList: FileList | null) => {
    const file = fileList?.[0];
    if (!file) {
      setUploadForm((current) => ({ ...current, fileBase64: null, fileName: '' }));
      return;
    }
    try {
      const payloadBase64 = await readFileAsBase64(file);
      setUploadForm((current) => ({
        ...current,
        objectKey: current.objectKey || file.name,
        fileBase64: payloadBase64,
        fileName: file.name,
      }));
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const handlePartFileSelected = async (fileList: FileList | null) => {
    const file = fileList?.[0];
    if (!file) {
      setUploadPartForm((current) => ({ ...current, fileBase64: null, fileName: '' }));
      return;
    }
    try {
      const payloadBase64 = await readFileAsBase64(file);
      setUploadPartForm((current) => ({
        ...current,
        fileBase64: payloadBase64,
        fileName: file.name,
      }));
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const handleUploadObject = async () => {
    setActionError(null);
    try {
      await putObject({
        BucketName: resolvedBucketName,
        ObjectKey: uploadForm.objectKey.trim(),
        PayloadBase64: uploadForm.fileBase64 ?? encodePayloadBase64(uploadForm.payloadText),
        Metadata: parseStringMap(uploadForm.metadataJson, 'Metadata'),
        Tags: parseStringMap(uploadForm.tagsJson, 'Tags'),
        StorageClass: uploadForm.storageClass,
      });
      setUploadModalVisible(false);
      setUploadForm(createEmptyUploadForm());
      showSuccess('Object uploaded');
      await Promise.all([loadObjectsData(), loadVersionsData()]);
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const handleInspectObject = async (objectKey: string, versionId?: string) => {
    setActionError(null);
    try {
      const response = await headObject(resolvedBucketName, objectKey, versionId);
      setHeadModal({
        visible: true,
        title: versionId ? `Object version: ${objectKey}` : `Object head: ${objectKey}`,
        content: response,
      });
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const handleDownloadObject = async (objectKey: string, versionId?: string) => {
    setActionError(null);
    try {
      const response = await getObject(resolvedBucketName, objectKey, versionId ? { versionId } : undefined);
      downloadPayloadBase64(objectKey.split('/').pop() || objectKey, response.PayloadBase64);
      showSuccess('Download started');
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const handleCopyObject = async () => {
    if (!selectedObject) {
      return;
    }
    setActionError(null);
    try {
      const request: CopyObjectInput = {
        SourceBucketName: resolvedBucketName,
        SourceKey: selectedObject.ObjectKey,
        DestinationBucketName: copyForm.destinationBucketName.trim(),
        DestinationKey: copyForm.destinationKey.trim(),
        MetadataOverride: parseStringMap(copyForm.metadataOverrideJson, 'Metadata override'),
        TagsOverride: parseStringMap(copyForm.tagsOverrideJson, 'Tags override'),
        StorageClass: copyForm.storageClass,
      };
      await copyObject(request);
      setCopyModalVisible(false);
      showSuccess('Object copied');
      await Promise.all([loadObjectsData(), loadVersionsData()]);
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const handleDeleteObjects = async () => {
    if (selectedObjects.length === 0) {
      return;
    }
    setActionError(null);
    try {
      await deleteObjectsBatch(
        resolvedBucketName,
        selectedObjects.map((object) => ({ ObjectKey: object.ObjectKey }))
      );
      setDeleteObjectsModalVisible(false);
      setDeleteObjectsConfirmText('');
      setSelectedObjects([]);
      showSuccess(selectedObjects.length === 1 ? 'Object deleted' : `${selectedObjects.length} objects deleted`);
      await Promise.all([loadObjectsData(), loadVersionsData()]);
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const handleDeleteVersion = async () => {
    if (!selectedVersion) {
      return;
    }
    setActionError(null);
    try {
      await deleteObject(resolvedBucketName, selectedVersion.ObjectKey, selectedVersion.VersionId);
      setSelectedVersions([]);
      showSuccess('Version deleted');
      await Promise.all([loadObjectsData(), loadVersionsData()]);
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const handleCreateMultipartUpload = async () => {
    setActionError(null);
    try {
      await createMultipartUpload({
        BucketName: resolvedBucketName,
        ObjectKey: createMultipartForm.objectKey.trim(),
        Metadata: parseStringMap(createMultipartForm.metadataJson, 'Metadata'),
      });
      setCreateMultipartModalVisible(false);
      setCreateMultipartForm(createEmptyMultipartForm());
      showSuccess('Multipart upload created');
      await loadUploadsData();
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const handleUploadPart = async () => {
    if (!selectedUpload) {
      return;
    }
    setActionError(null);
    try {
      await uploadPart({
        BucketName: resolvedBucketName,
        ObjectKey: selectedUpload.ObjectKey,
        UploadId: selectedUpload.UploadId,
        PartNumber: parseNumberField(uploadPartForm.partNumber, 'Part number', 1),
        PayloadBase64: uploadPartForm.fileBase64 ?? encodePayloadBase64(uploadPartForm.payloadText),
      });
      setUploadPartModalVisible(false);
      setUploadPartForm(createEmptyPartForm());
      showSuccess('Part uploaded');
      await loadPartsData(selectedUpload);
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const handleCompleteMultipartUpload = async () => {
    if (!selectedUpload) {
      return;
    }
    setActionError(null);
    try {
      let currentParts = parts;
      if (currentParts.length === 0) {
        const response = await listParts(resolvedBucketName, selectedUpload.ObjectKey, selectedUpload.UploadId);
        currentParts = response.Parts;
        setParts(currentParts);
      }
      if (currentParts.length === 0) {
        throw new Error('Upload has no parts to complete');
      }
      const sortedParts = [...currentParts].sort((left, right) => left.PartNumber - right.PartNumber);
      await completeMultipartUpload({
        BucketName: resolvedBucketName,
        ObjectKey: selectedUpload.ObjectKey,
        UploadId: selectedUpload.UploadId,
        Parts: sortedParts.map((part) => ({
          PartNumber: part.PartNumber,
          ETag: part.ETag,
        })),
      });
      setSelectedUploads([]);
      setParts([]);
      showSuccess('Multipart upload completed');
      await Promise.all([loadUploadsData(), loadObjectsData(), loadVersionsData()]);
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const handleAbortMultipartUpload = async () => {
    if (!selectedUpload) {
      return;
    }
    setActionError(null);
    try {
      await abortMultipartUpload(resolvedBucketName, selectedUpload.ObjectKey, selectedUpload.UploadId);
      setSelectedUploads([]);
      setParts([]);
      showSuccess('Multipart upload aborted');
      await loadUploadsData();
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const handleSaveVersioning = async () => {
    setActionError(null);
    try {
      const response = await putBucketVersioning({
        BucketName: resolvedBucketName,
        State: versioningDraft,
      });
      setVersioningDraft(response.State);
      showSuccess('Bucket versioning updated');
      await loadBucketSettings();
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const openLifecycleModal = (index?: number) => {
    if (typeof index === 'number') {
      const rule = lifecycleRules[index];
      setEditingLifecycleIndex(index);
      setLifecycleForm({
        ruleId: rule.RuleId,
        enabled: rule.Enabled,
        filterPrefix: rule.FilterPrefix,
        filterTagsJson: stringifyJson(rule.FilterTags),
        transitionsJson: stringifyJson(rule.Transitions),
        expirationDays: String(rule.ExpirationDays),
        noncurrentVersionExpirationDays: String(rule.NoncurrentVersionExpirationDays),
      });
    } else {
      setEditingLifecycleIndex(null);
      setLifecycleForm(createEmptyLifecycleForm());
    }
    setLifecycleModalVisible(true);
  };

  const handleSaveLifecycleRuleDraft = () => {
    try {
      const rule: LifecycleRuleInfo = {
        RuleId: lifecycleForm.ruleId.trim(),
        Enabled: lifecycleForm.enabled,
        FilterPrefix: lifecycleForm.filterPrefix.trim(),
        FilterTags: parseStringMap(lifecycleForm.filterTagsJson, 'Filter tags'),
        Transitions: parseTransitions(lifecycleForm.transitionsJson),
        ExpirationDays: parseNumberField(lifecycleForm.expirationDays, 'Expiration days', 0),
        NoncurrentVersionExpirationDays: parseNumberField(
          lifecycleForm.noncurrentVersionExpirationDays,
          'Noncurrent version expiration days',
          0
        ),
      };
      setLifecycleRules((current) => {
        if (editingLifecycleIndex === null) {
          return [...current, rule];
        }
        return current.map((entry, index) => (index === editingLifecycleIndex ? rule : entry));
      });
      setLifecycleModalVisible(false);
      setEditingLifecycleIndex(null);
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const handleSaveLifecycleConfiguration = async () => {
    setActionError(null);
    try {
      const response = await putBucketLifecycle({
        BucketName: resolvedBucketName,
        Rules: lifecycleRules,
      });
      setLifecycleRules(response);
      showSuccess('Lifecycle configuration saved');
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const openReplicationModal = (index?: number) => {
    if (typeof index === 'number') {
      const rule = replicationRules[index];
      setEditingReplicationIndex(index);
      setReplicationForm({
        ruleId: rule.RuleId,
        destinationBucketName: rule.DestinationBucketName,
        destinationRegion: rule.DestinationRegion,
        enabled: rule.Enabled,
        filterPrefix: rule.FilterPrefix,
        replicateDeleteMarkers: rule.ReplicateDeleteMarkers,
        maxRetries: String(rule.MaxRetries),
      });
    } else {
      setEditingReplicationIndex(null);
      setReplicationForm(createEmptyReplicationForm());
    }
    setReplicationModalVisible(true);
  };

  const handleSaveReplicationRuleDraft = () => {
    try {
      const rule: ReplicationRuleInfo = {
        RuleId: replicationForm.ruleId.trim(),
        DestinationBucketId: '',
        DestinationBucketName: replicationForm.destinationBucketName.trim(),
        DestinationRegion: replicationForm.destinationRegion.trim(),
        Enabled: replicationForm.enabled,
        FilterPrefix: replicationForm.filterPrefix.trim(),
        ReplicateDeleteMarkers: replicationForm.replicateDeleteMarkers,
        MaxRetries: parseNumberField(replicationForm.maxRetries, 'Max retries', 3),
      };
      setReplicationRules((current) => {
        if (editingReplicationIndex === null) {
          return [...current, rule];
        }
        return current.map((entry, index) => (index === editingReplicationIndex ? rule : entry));
      });
      setReplicationModalVisible(false);
      setEditingReplicationIndex(null);
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const handleSaveReplicationConfiguration = async () => {
    setActionError(null);
    try {
      const response = await putBucketReplication({
        BucketName: resolvedBucketName,
        Rules: replicationRules.map((rule) => ({
          RuleId: rule.RuleId || undefined,
          DestinationBucketName: rule.DestinationBucketName,
          DestinationRegion: rule.DestinationRegion || undefined,
          Enabled: rule.Enabled,
          FilterPrefix: rule.FilterPrefix,
          ReplicateDeleteMarkers: rule.ReplicateDeleteMarkers,
          MaxRetries: rule.MaxRetries,
        })),
      });
      setReplicationRules(response);
      showSuccess('Replication configuration saved');
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const handleDeleteBucket = async () => {
    setActionError(null);
    try {
      await deleteBucket(resolvedBucketName);
      navigate('/storage');
    } catch (exception) {
      setErrorFromException(exception);
    }
  };

  const selectedObject = selectedObjects[0] ?? null;
  const selectedVersion = selectedVersions[0] ?? null;
  const selectedUpload = selectedUploads[0] ?? null;

  if (loading) {
    return <LoadingSpinner />;
  }

  if (error || !bucketName || !bucket) {
    return <ErrorAlert message={error || 'Bucket not found'} />;
  }

  return (
    <SpaceBetween size="l">
      <BreadcrumbGroup
        items={[
          { text: 'Storage', href: '/storage' },
          { text: bucketName, href: '#' },
        ]}
        onFollow={(event) => {
          event.preventDefault();
          navigate(event.detail.href);
        }}
      />

      {flashItems.length > 0 && <Flashbar items={flashItems} />}
      {actionError && <ErrorAlert message={actionError} />}

      <Header
        variant="h1"
        actions={<Button iconName="refresh" onClick={refreshAll} />}
      >
        {bucket.BucketName}
      </Header>

      <Tabs
        activeTabId={activeTabId}
        onChange={({ detail }) => setActiveTabId(detail.activeTabId)}
        tabs={[
          {
            id: 'objects',
            label: 'Objects',
            content: (
              <SpaceBetween size="l">
                {objectsError && <ErrorAlert message={objectsError} />}
                <Container header={<Header variant="h2">Browse objects</Header>}>
                  <SpaceBetween size="m">
                    <SpaceBetween direction="horizontal" size="m">
                      <FormField label="Prefix">
                        <Input
                          value={objectFilters.prefix}
                          onChange={({ detail }) => setObjectFilters((current) => ({ ...current, prefix: detail.value }))}
                          placeholder="photos/2026/"
                        />
                      </FormField>
                      <FormField label="Delimiter">
                        <Input
                          value={objectFilters.delimiter}
                          onChange={({ detail }) => setObjectFilters((current) => ({ ...current, delimiter: detail.value }))}
                          placeholder="/"
                        />
                      </FormField>
                      <FormField label="Max keys">
                        <Input
                          value={objectFilters.maxKeys}
                          inputMode="numeric"
                          type="number"
                          onChange={({ detail }) => setObjectFilters((current) => ({ ...current, maxKeys: detail.value }))}
                        />
                      </FormField>
                      <FormField label="Continuation token">
                        <Input
                          value={objectFilters.continuationToken}
                          onChange={({ detail }) =>
                            setObjectFilters((current) => ({ ...current, continuationToken: detail.value }))
                          }
                          placeholder="Optional"
                        />
                      </FormField>
                      <FormField label="&nbsp;">
                        <Button loading={objectsLoading} onClick={() => loadObjectsData()}>
                          Load objects
                        </Button>
                      </FormField>
                    </SpaceBetween>

                    {objectList && objectList.CommonPrefixes.length > 0 && (
                      <Box>
                        <Box variant="awsui-key-label">Common prefixes</Box>
                        <div>{objectList.CommonPrefixes.join(', ')}</div>
                      </Box>
                    )}

                    <Table
                      trackBy="ObjectKey"
                      items={objectList?.Contents ?? []}
                      loading={objectsLoading}
                      selectionType="multi"
                      selectedItems={selectedObjects}
                      onSelectionChange={({ detail }) => setSelectedObjects(detail.selectedItems)}
                      empty={<Box textAlign="center" color="inherit">No objects found.</Box>}
                      header={
                        <Header
                          counter={`(${objectList?.KeyCount ?? 0})`}
                          actions={
                            <SpaceBetween direction="horizontal" size="xs">
                              <Button onClick={() => setUploadModalVisible(true)}>Upload object</Button>
                              <Button disabled={!selectedObject} onClick={() => selectedObject && handleInspectObject(selectedObject.ObjectKey)}>
                                Inspect
                              </Button>
                              <Button disabled={!selectedObject} onClick={() => selectedObject && handleDownloadObject(selectedObject.ObjectKey)}>
                                Download
                              </Button>
                              <Button
                                disabled={!selectedObject}
                                onClick={() => {
                                  if (!selectedObject) {
                                    return;
                                  }
                                  setCopyForm(createEmptyCopyForm(resolvedBucketName, selectedObject.ObjectKey));
                                  setCopyModalVisible(true);
                                }}
                              >
                                Copy
                              </Button>
                              <Button
                                disabled={selectedObjects.length === 0}
                                onClick={() => {
                                  setDeleteObjectsConfirmText('');
                                  setDeleteObjectsModalVisible(true);
                                }}
                              >
                                Delete
                              </Button>
                              <Button
                                disabled={!objectList?.NextContinuationToken}
                                onClick={() => {
                                  const nextToken = objectList?.NextContinuationToken ?? '';
                                  setObjectFilters((current) => ({ ...current, continuationToken: nextToken }));
                                  void loadObjectsData({ continuationToken: nextToken });
                                }}
                              >
                                Next page
                              </Button>
                            </SpaceBetween>
                          }
                        >
                          Objects
                        </Header>
                      }
                      columnDefinitions={[
                        { id: 'key', header: 'Key', cell: (item) => item.ObjectKey },
                        { id: 'version', header: 'Current version', cell: (item) => item.CurrentVersionId ?? '-' },
                        { id: 'size', header: 'Size (bytes)', cell: (item) => item.SizeBytes },
                        { id: 'storageClass', header: 'Storage class', cell: (item) => item.StorageClass },
                        { id: 'etag', header: 'ETag', cell: (item) => item.ETag ?? '-' },
                        { id: 'deleted', header: 'Deleted current', cell: (item) => item.DeletedCurrent ? 'Yes' : 'No' },
                        { id: 'modified', header: 'Last modified', cell: (item) => String(item.LastModifiedHlc) },
                      ]}
                    />
                  </SpaceBetween>
                </Container>
              </SpaceBetween>
            ),
          },
          {
            id: 'versions',
            label: 'Versions',
            content: (
              <SpaceBetween size="l">
                {versionsError && <ErrorAlert message={versionsError} />}
                <Container header={<Header variant="h2">Object versions</Header>}>
                  <SpaceBetween size="m">
                    <SpaceBetween direction="horizontal" size="m">
                      <FormField label="Prefix">
                        <Input
                          value={versionFilters.prefix}
                          onChange={({ detail }) => setVersionFilters((current) => ({ ...current, prefix: detail.value }))}
                          placeholder="photos/2026/"
                        />
                      </FormField>
                      <FormField label="Max keys">
                        <Input
                          value={versionFilters.maxKeys}
                          inputMode="numeric"
                          type="number"
                          onChange={({ detail }) => setVersionFilters((current) => ({ ...current, maxKeys: detail.value }))}
                        />
                      </FormField>
                      <FormField label="&nbsp;">
                        <Button loading={versionsLoading} onClick={() => loadVersionsData()}>
                          Load versions
                        </Button>
                      </FormField>
                    </SpaceBetween>

                    <Table
                      trackBy="VersionId"
                      items={versions}
                      loading={versionsLoading}
                      selectionType="single"
                      selectedItems={selectedVersions}
                      onSelectionChange={({ detail }) => setSelectedVersions(detail.selectedItems)}
                      empty={<Box textAlign="center" color="inherit">No versions found.</Box>}
                      header={
                        <Header
                          counter={`(${versions.length})`}
                          actions={
                            <SpaceBetween direction="horizontal" size="xs">
                              <Button
                                disabled={!selectedVersion}
                                onClick={() => selectedVersion && handleInspectObject(selectedVersion.ObjectKey, selectedVersion.VersionId)}
                              >
                                Inspect version
                              </Button>
                              <Button
                                disabled={!selectedVersion || selectedVersion.DeleteMarker}
                                onClick={() =>
                                  selectedVersion &&
                                  !selectedVersion.DeleteMarker &&
                                  handleDownloadObject(selectedVersion.ObjectKey, selectedVersion.VersionId)
                                }
                              >
                                Download version
                              </Button>
                              <Button disabled={!selectedVersion} onClick={handleDeleteVersion}>
                                Delete version
                              </Button>
                            </SpaceBetween>
                          }
                        >
                          Versions
                        </Header>
                      }
                      columnDefinitions={[
                        { id: 'key', header: 'Key', cell: (item) => item.ObjectKey },
                        { id: 'versionId', header: 'Version ID', cell: (item) => item.VersionId },
                        { id: 'state', header: 'State', cell: (item) => item.State },
                        { id: 'deleteMarker', header: 'Delete marker', cell: (item) => item.DeleteMarker ? 'Yes' : 'No' },
                        { id: 'size', header: 'Size (bytes)', cell: (item) => item.SizeBytes },
                        { id: 'storageClass', header: 'Storage class', cell: (item) => item.StorageClass },
                        { id: 'created', header: 'Created', cell: (item) => String(item.CreatedAt) },
                      ]}
                    />
                  </SpaceBetween>
                </Container>
              </SpaceBetween>
            ),
          },
          {
            id: 'multipart',
            label: 'Multipart',
            content: (
              <SpaceBetween size="l">
                {uploadsError && <ErrorAlert message={uploadsError} />}
                {partsError && <ErrorAlert message={partsError} />}
                <Container header={<Header variant="h2">Multipart uploads</Header>}>
                  <SpaceBetween size="m">
                    <Table
                      trackBy="UploadId"
                      items={uploads}
                      loading={uploadsLoading}
                      selectionType="single"
                      selectedItems={selectedUploads}
                      onSelectionChange={({ detail }) => setSelectedUploads(detail.selectedItems)}
                      empty={<Box textAlign="center" color="inherit">No multipart uploads found.</Box>}
                      header={
                        <Header
                          counter={`(${uploads.length})`}
                          actions={
                            <SpaceBetween direction="horizontal" size="xs">
                              <Button iconName="refresh" onClick={() => loadUploadsData()} />
                              <Button onClick={() => setCreateMultipartModalVisible(true)}>Create upload</Button>
                              <Button disabled={!selectedUpload} onClick={() => selectedUpload && loadPartsData(selectedUpload)}>
                                Load parts
                              </Button>
                              <Button
                                disabled={!selectedUpload}
                                onClick={() => {
                                  setUploadPartForm(createEmptyPartForm());
                                  setUploadPartModalVisible(true);
                                }}
                              >
                                Upload part
                              </Button>
                              <Button disabled={!selectedUpload} onClick={handleCompleteMultipartUpload}>
                                Complete upload
                              </Button>
                              <Button disabled={!selectedUpload} onClick={handleAbortMultipartUpload}>
                                Abort upload
                              </Button>
                            </SpaceBetween>
                          }
                        >
                          Uploads
                        </Header>
                      }
                      columnDefinitions={[
                        { id: 'uploadId', header: 'Upload ID', cell: (item) => item.UploadId },
                        { id: 'objectKey', header: 'Object key', cell: (item) => item.ObjectKey },
                        { id: 'tentativeVersion', header: 'Tentative version', cell: (item) => item.TentativeVersionId },
                        {
                          id: 'state',
                          header: 'State',
                          cell: (item) => (
                            <StatusIndicator type={item.State === 'INITIATED' ? 'in-progress' : 'info'}>
                              {item.State}
                            </StatusIndicator>
                          ),
                        },
                        { id: 'initiated', header: 'Initiated', cell: (item) => String(item.InitiatedAt) },
                      ]}
                    />

                    <Table
                      trackBy="PartNumber"
                      items={parts}
                      loading={partsLoading}
                      empty={<Box textAlign="center" color="inherit">Select an upload to view parts.</Box>}
                      header={<Header variant="h3">Parts {selectedUpload ? `for ${selectedUpload.UploadId}` : ''}</Header>}
                      columnDefinitions={[
                        { id: 'partNumber', header: 'Part number', cell: (item) => item.PartNumber },
                        { id: 'etag', header: 'ETag', cell: (item) => item.ETag },
                        { id: 'checksum', header: 'Checksum', cell: (item) => item.Checksum ?? '-' },
                        { id: 'size', header: 'Size (bytes)', cell: (item) => item.SizeBytes },
                        { id: 'manifest', header: 'Temp manifest ID', cell: (item) => item.TempManifestId },
                      ]}
                    />
                  </SpaceBetween>
                </Container>
              </SpaceBetween>
            ),
          },
          {
            id: 'settings',
            label: 'Settings',
            content: (
              <SpaceBetween size="l">
                <Container header={<Header variant="h2">Bucket details</Header>}>
                  <ColumnLayout columns={3} variant="text-grid">
                    <div><Box variant="awsui-key-label">Bucket name</Box><div>{bucket.BucketName}</div></div>
                    <div><Box variant="awsui-key-label">Bucket ID</Box><div>{bucket.BucketId}</div></div>
                    <div>
                      <Box variant="awsui-key-label">Status</Box>
                      <StatusIndicator type={bucketStatusType(bucket.Status)}>{bucket.Status}</StatusIndicator>
                    </div>
                    <div><Box variant="awsui-key-label">Tenant</Box><div>{bucket.OwnerTenantId}</div></div>
                    <div><Box variant="awsui-key-label">Region</Box><div>{bucket.HomeRegion}</div></div>
                    <div><Box variant="awsui-key-label">Created</Box><div>{new Date(bucket.CreatedAt).toLocaleString()}</div></div>
                  </ColumnLayout>
                </Container>

                <Container
                  header={
                    <Header
                      variant="h2"
                      actions={<Button variant="primary" onClick={handleSaveVersioning}>Save versioning</Button>}
                    >
                      Versioning
                    </Header>
                  }
                >
                  <FormField label="Versioning state">
                    <Select
                      selectedOption={optionForValue(versioningDraft, VERSIONING_OPTIONS)}
                      onChange={({ detail }) => setVersioningDraft((detail.selectedOption.value || 'DISABLED') as VersioningState)}
                      options={VERSIONING_OPTIONS}
                    />
                  </FormField>
                </Container>

                <Container
                  header={
                    <Header
                      variant="h2"
                      actions={
                        <SpaceBetween direction="horizontal" size="xs">
                          <Button onClick={() => openLifecycleModal()}>Add rule</Button>
                          <Button variant="primary" onClick={handleSaveLifecycleConfiguration}>Save lifecycle</Button>
                        </SpaceBetween>
                      }
                    >
                      Lifecycle rules
                    </Header>
                  }
                >
                  <Table
                    items={lifecycleRules}
                    empty={<Box textAlign="center" color="inherit">No lifecycle rules configured.</Box>}
                    columnDefinitions={[
                      { id: 'ruleId', header: 'Rule ID', cell: (item) => item.RuleId || '(generated on save)' },
                      { id: 'enabled', header: 'Enabled', cell: (item) => item.Enabled ? 'Yes' : 'No' },
                      { id: 'prefix', header: 'Filter prefix', cell: (item) => item.FilterPrefix || '-' },
                      { id: 'tags', header: 'Filter tags', cell: (item) => Object.keys(item.FilterTags).length > 0 ? stringifyJson(item.FilterTags) : '-' },
                      { id: 'transitions', header: 'Transitions', cell: (item) => item.Transitions.length > 0 ? stringifyJson(item.Transitions) : '-' },
                      { id: 'expiration', header: 'Expiration days', cell: (item) => item.ExpirationDays },
                      { id: 'noncurrent', header: 'Noncurrent expiration', cell: (item) => item.NoncurrentVersionExpirationDays },
                      {
                        id: 'actions',
                        header: 'Actions',
                        cell: (item) => (
                          <SpaceBetween direction="horizontal" size="xs">
                            <Button onClick={() => openLifecycleModal(lifecycleRules.indexOf(item))}>Edit</Button>
                            <Button
                              onClick={() =>
                                setLifecycleRules((current) => current.filter((entry) => entry !== item))
                              }
                            >
                              Remove
                            </Button>
                          </SpaceBetween>
                        ),
                      },
                    ]}
                  />
                </Container>

                <Container
                  header={
                    <Header
                      variant="h2"
                      actions={
                        <SpaceBetween direction="horizontal" size="xs">
                          <Button onClick={() => openReplicationModal()}>Add rule</Button>
                          <Button variant="primary" onClick={handleSaveReplicationConfiguration}>Save replication</Button>
                        </SpaceBetween>
                      }
                    >
                      Replication rules
                    </Header>
                  }
                >
                  <Table
                    items={replicationRules}
                    empty={<Box textAlign="center" color="inherit">No replication rules configured.</Box>}
                    columnDefinitions={[
                      { id: 'ruleId', header: 'Rule ID', cell: (item) => item.RuleId || '(generated on save)' },
                      { id: 'destinationBucket', header: 'Destination bucket', cell: (item) => item.DestinationBucketName },
                      { id: 'destinationRegion', header: 'Destination region', cell: (item) => item.DestinationRegion },
                      { id: 'enabled', header: 'Enabled', cell: (item) => item.Enabled ? 'Yes' : 'No' },
                      { id: 'prefix', header: 'Filter prefix', cell: (item) => item.FilterPrefix || '-' },
                      { id: 'deleteMarkers', header: 'Delete markers', cell: (item) => item.ReplicateDeleteMarkers ? 'Replicated' : 'Ignored' },
                      { id: 'maxRetries', header: 'Max retries', cell: (item) => item.MaxRetries },
                      {
                        id: 'actions',
                        header: 'Actions',
                        cell: (item) => (
                          <SpaceBetween direction="horizontal" size="xs">
                            <Button onClick={() => openReplicationModal(replicationRules.indexOf(item))}>Edit</Button>
                            <Button
                              onClick={() =>
                                setReplicationRules((current) => current.filter((entry) => entry !== item))
                              }
                            >
                              Remove
                            </Button>
                          </SpaceBetween>
                        ),
                      },
                    ]}
                  />
                </Container>

                <Container header={<Header variant="h2">Danger zone</Header>}>
                  <SpaceBetween size="m">
                    <Box color="text-body-secondary">
                      Deleting the bucket is permanent. The bucket must be empty before deletion.
                    </Box>
                    <Button onClick={() => setDeleteBucketModalVisible(true)}>Delete bucket</Button>
                  </SpaceBetween>
                </Container>
              </SpaceBetween>
            ),
          },
        ]}
      />

      <Modal
        visible={uploadModalVisible}
        onDismiss={() => {
          setUploadModalVisible(false);
          setUploadForm(createEmptyUploadForm());
        }}
        header="Upload object"
        footer={
          <Box float="right">
            <SpaceBetween direction="horizontal" size="xs">
              <Button
                variant="link"
                onClick={() => {
                  setUploadModalVisible(false);
                  setUploadForm(createEmptyUploadForm());
                }}
              >
                Cancel
              </Button>
              <Button variant="primary" onClick={handleUploadObject}>Upload</Button>
            </SpaceBetween>
          </Box>
        }
      >
        <SpaceBetween size="m">
          <FormField label="Object key">
            <Input
              value={uploadForm.objectKey}
              onChange={({ detail }) => setUploadForm((current) => ({ ...current, objectKey: detail.value }))}
              placeholder="docs/readme.txt"
            />
          </FormField>
          <FormField label="Payload text" description="Used when no file is selected.">
            <Textarea
              value={uploadForm.payloadText}
              onChange={({ detail }) => setUploadForm((current) => ({ ...current, payloadText: detail.value }))}
              placeholder="File contents"
              rows={6}
            />
          </FormField>
          <FormField label="Choose file" description={uploadForm.fileName ? `Selected: ${uploadForm.fileName}` : 'Optional'}>
            <input
              type="file"
              onChange={(event) => {
                void handleObjectFileSelected(event.target.files);
              }}
            />
          </FormField>
          <FormField label="Storage class">
            <Select
              selectedOption={optionForValue(uploadForm.storageClass, STORAGE_CLASS_OPTIONS)}
              onChange={({ detail }) =>
                setUploadForm((current) => ({
                  ...current,
                  storageClass: (detail.selectedOption.value || 'STANDARD') as StorageClass,
                }))
              }
              options={STORAGE_CLASS_OPTIONS}
            />
          </FormField>
          <FormField label="Metadata (JSON object)">
            <Textarea
              value={uploadForm.metadataJson}
              onChange={({ detail }) => setUploadForm((current) => ({ ...current, metadataJson: detail.value }))}
              rows={4}
            />
          </FormField>
          <FormField label="Tags (JSON object)">
            <Textarea
              value={uploadForm.tagsJson}
              onChange={({ detail }) => setUploadForm((current) => ({ ...current, tagsJson: detail.value }))}
              rows={4}
            />
          </FormField>
        </SpaceBetween>
      </Modal>

      <Modal
        visible={copyModalVisible}
        onDismiss={() => setCopyModalVisible(false)}
        header="Copy object"
        footer={
          <Box float="right">
            <SpaceBetween direction="horizontal" size="xs">
              <Button variant="link" onClick={() => setCopyModalVisible(false)}>Cancel</Button>
              <Button variant="primary" onClick={handleCopyObject}>Copy</Button>
            </SpaceBetween>
          </Box>
        }
      >
        <SpaceBetween size="m">
          <FormField label="Destination bucket name">
            <Input
              value={copyForm.destinationBucketName}
              onChange={({ detail }) =>
                setCopyForm((current) => ({ ...current, destinationBucketName: detail.value }))
              }
              placeholder="target-bucket"
            />
          </FormField>
          <FormField label="Destination key">
            <Input
              value={copyForm.destinationKey}
              onChange={({ detail }) => setCopyForm((current) => ({ ...current, destinationKey: detail.value }))}
              placeholder="docs/readme-copy.txt"
            />
          </FormField>
          <FormField label="Storage class">
            <Select
              selectedOption={optionForValue(copyForm.storageClass, STORAGE_CLASS_OPTIONS)}
              onChange={({ detail }) =>
                setCopyForm((current) => ({
                  ...current,
                  storageClass: (detail.selectedOption.value || 'STANDARD') as StorageClass,
                }))
              }
              options={STORAGE_CLASS_OPTIONS}
            />
          </FormField>
          <FormField label="Metadata override (JSON object)">
            <Textarea
              value={copyForm.metadataOverrideJson}
              onChange={({ detail }) =>
                setCopyForm((current) => ({ ...current, metadataOverrideJson: detail.value }))
              }
              rows={4}
            />
          </FormField>
          <FormField label="Tags override (JSON object)">
            <Textarea
              value={copyForm.tagsOverrideJson}
              onChange={({ detail }) =>
                setCopyForm((current) => ({ ...current, tagsOverrideJson: detail.value }))
              }
              rows={4}
            />
          </FormField>
        </SpaceBetween>
      </Modal>

      <Modal
        visible={deleteObjectsModalVisible}
        onDismiss={() => {
          setDeleteObjectsModalVisible(false);
          setDeleteObjectsConfirmText('');
        }}
        header="Delete objects"
        footer={
          <Box float="right">
            <SpaceBetween direction="horizontal" size="xs">
              <Button
                variant="link"
                onClick={() => {
                  setDeleteObjectsModalVisible(false);
                  setDeleteObjectsConfirmText('');
                }}
              >
                Cancel
              </Button>
              <Button
                variant="primary"
                disabled={deleteObjectsConfirmText !== 'delete'}
                onClick={handleDeleteObjects}
              >
                Delete
              </Button>
            </SpaceBetween>
          </Box>
        }
      >
        <SpaceBetween size="m">
          <Box>This permanently deletes the selected objects from the current bucket.</Box>
          <ul>
            {selectedObjects.map((object) => (
              <li key={object.ObjectKey}>{object.ObjectKey}</li>
            ))}
          </ul>
          <FormField label="Type 'delete' to confirm">
            <Input
              value={deleteObjectsConfirmText}
              onChange={({ detail }) => setDeleteObjectsConfirmText(detail.value)}
              placeholder="delete"
            />
          </FormField>
        </SpaceBetween>
      </Modal>

      <Modal
        visible={headModal.visible}
        onDismiss={() => setHeadModal({ visible: false, title: '', content: null })}
        header={headModal.title}
        footer={
          <Box float="right">
            <Button onClick={() => setHeadModal({ visible: false, title: '', content: null })}>
              Close
            </Button>
          </Box>
        }
      >
        <pre style={{ margin: 0, whiteSpace: 'pre-wrap', wordBreak: 'break-word' }}>
          {stringifyJson(headModal.content)}
        </pre>
      </Modal>

      <Modal
        visible={createMultipartModalVisible}
        onDismiss={() => {
          setCreateMultipartModalVisible(false);
          setCreateMultipartForm(createEmptyMultipartForm());
        }}
        header="Create multipart upload"
        footer={
          <Box float="right">
            <SpaceBetween direction="horizontal" size="xs">
              <Button
                variant="link"
                onClick={() => {
                  setCreateMultipartModalVisible(false);
                  setCreateMultipartForm(createEmptyMultipartForm());
                }}
              >
                Cancel
              </Button>
              <Button variant="primary" onClick={handleCreateMultipartUpload}>
                Create upload
              </Button>
            </SpaceBetween>
          </Box>
        }
      >
        <SpaceBetween size="m">
          <FormField label="Object key">
            <Input
              value={createMultipartForm.objectKey}
              onChange={({ detail }) =>
                setCreateMultipartForm((current) => ({ ...current, objectKey: detail.value }))
              }
              placeholder="videos/segment.bin"
            />
          </FormField>
          <FormField label="Metadata (JSON object)">
            <Textarea
              value={createMultipartForm.metadataJson}
              onChange={({ detail }) =>
                setCreateMultipartForm((current) => ({ ...current, metadataJson: detail.value }))
              }
              rows={4}
            />
          </FormField>
        </SpaceBetween>
      </Modal>

      <Modal
        visible={uploadPartModalVisible}
        onDismiss={() => {
          setUploadPartModalVisible(false);
          setUploadPartForm(createEmptyPartForm());
        }}
        header={selectedUpload ? `Upload part to ${selectedUpload.UploadId}` : 'Upload part'}
        footer={
          <Box float="right">
            <SpaceBetween direction="horizontal" size="xs">
              <Button
                variant="link"
                onClick={() => {
                  setUploadPartModalVisible(false);
                  setUploadPartForm(createEmptyPartForm());
                }}
              >
                Cancel
              </Button>
              <Button variant="primary" onClick={handleUploadPart}>Upload part</Button>
            </SpaceBetween>
          </Box>
        }
      >
        <SpaceBetween size="m">
          <FormField label="Part number">
            <Input
              value={uploadPartForm.partNumber}
              type="number"
              inputMode="numeric"
              onChange={({ detail }) => setUploadPartForm((current) => ({ ...current, partNumber: detail.value }))}
            />
          </FormField>
          <FormField label="Payload text" description="Used when no file is selected.">
            <Textarea
              value={uploadPartForm.payloadText}
              onChange={({ detail }) => setUploadPartForm((current) => ({ ...current, payloadText: detail.value }))}
              rows={6}
              placeholder="Chunk contents"
            />
          </FormField>
          <FormField label="Choose file" description={uploadPartForm.fileName ? `Selected: ${uploadPartForm.fileName}` : 'Optional'}>
            <input
              type="file"
              onChange={(event) => {
                void handlePartFileSelected(event.target.files);
              }}
            />
          </FormField>
        </SpaceBetween>
      </Modal>

      <Modal
        visible={lifecycleModalVisible}
        onDismiss={() => {
          setLifecycleModalVisible(false);
          setEditingLifecycleIndex(null);
        }}
        header={editingLifecycleIndex === null ? 'Add lifecycle rule' : 'Edit lifecycle rule'}
        footer={
          <Box float="right">
            <SpaceBetween direction="horizontal" size="xs">
              <Button
                variant="link"
                onClick={() => {
                  setLifecycleModalVisible(false);
                  setEditingLifecycleIndex(null);
                }}
              >
                Cancel
              </Button>
              <Button variant="primary" onClick={handleSaveLifecycleRuleDraft}>
                Save rule
              </Button>
            </SpaceBetween>
          </Box>
        }
      >
        <SpaceBetween size="m">
          <FormField label="Rule ID">
            <Input
              value={lifecycleForm.ruleId}
              onChange={({ detail }) => setLifecycleForm((current) => ({ ...current, ruleId: detail.value }))}
              placeholder="rule-archive-30d"
            />
          </FormField>
          <Toggle
            checked={lifecycleForm.enabled}
            onChange={({ detail }) => setLifecycleForm((current) => ({ ...current, enabled: detail.checked }))}
          >
            Rule enabled
          </Toggle>
          <FormField label="Filter prefix">
            <Input
              value={lifecycleForm.filterPrefix}
              onChange={({ detail }) => setLifecycleForm((current) => ({ ...current, filterPrefix: detail.value }))}
              placeholder="logs/"
            />
          </FormField>
          <FormField label="Filter tags (JSON object)">
            <Textarea
              value={lifecycleForm.filterTagsJson}
              onChange={({ detail }) => setLifecycleForm((current) => ({ ...current, filterTagsJson: detail.value }))}
              rows={4}
            />
          </FormField>
          <FormField
            label="Transitions (JSON array)"
            description='Example: [{"Days":30,"TargetStorageClass":"GLACIER"}]'
          >
            <Textarea
              value={lifecycleForm.transitionsJson}
              onChange={({ detail }) => setLifecycleForm((current) => ({ ...current, transitionsJson: detail.value }))}
              rows={4}
            />
          </FormField>
          <FormField label="Expiration days">
            <Input
              value={lifecycleForm.expirationDays}
              type="number"
              inputMode="numeric"
              onChange={({ detail }) => setLifecycleForm((current) => ({ ...current, expirationDays: detail.value }))}
            />
          </FormField>
          <FormField label="Noncurrent version expiration days">
            <Input
              value={lifecycleForm.noncurrentVersionExpirationDays}
              type="number"
              inputMode="numeric"
              onChange={({ detail }) =>
                setLifecycleForm((current) => ({ ...current, noncurrentVersionExpirationDays: detail.value }))
              }
            />
          </FormField>
        </SpaceBetween>
      </Modal>

      <Modal
        visible={replicationModalVisible}
        onDismiss={() => {
          setReplicationModalVisible(false);
          setEditingReplicationIndex(null);
        }}
        header={editingReplicationIndex === null ? 'Add replication rule' : 'Edit replication rule'}
        footer={
          <Box float="right">
            <SpaceBetween direction="horizontal" size="xs">
              <Button
                variant="link"
                onClick={() => {
                  setReplicationModalVisible(false);
                  setEditingReplicationIndex(null);
                }}
              >
                Cancel
              </Button>
              <Button variant="primary" onClick={handleSaveReplicationRuleDraft}>
                Save rule
              </Button>
            </SpaceBetween>
          </Box>
        }
      >
        <SpaceBetween size="m">
          <FormField label="Rule ID">
            <Input
              value={replicationForm.ruleId}
              onChange={({ detail }) => setReplicationForm((current) => ({ ...current, ruleId: detail.value }))}
              placeholder="replicate-dr"
            />
          </FormField>
          <FormField label="Destination bucket name">
            <Input
              value={replicationForm.destinationBucketName}
              onChange={({ detail }) =>
                setReplicationForm((current) => ({ ...current, destinationBucketName: detail.value }))
              }
              placeholder="backup-bucket"
            />
          </FormField>
          <FormField label="Destination region">
            <Input
              value={replicationForm.destinationRegion}
              onChange={({ detail }) =>
                setReplicationForm((current) => ({ ...current, destinationRegion: detail.value }))
              }
              placeholder="sa-east-1"
            />
          </FormField>
          <Toggle
            checked={replicationForm.enabled}
            onChange={({ detail }) => setReplicationForm((current) => ({ ...current, enabled: detail.checked }))}
          >
            Rule enabled
          </Toggle>
          <FormField label="Filter prefix">
            <Input
              value={replicationForm.filterPrefix}
              onChange={({ detail }) =>
                setReplicationForm((current) => ({ ...current, filterPrefix: detail.value }))
              }
              placeholder="archive/"
            />
          </FormField>
          <Toggle
            checked={replicationForm.replicateDeleteMarkers}
            onChange={({ detail }) =>
              setReplicationForm((current) => ({ ...current, replicateDeleteMarkers: detail.checked }))
            }
          >
            Replicate delete markers
          </Toggle>
          <FormField label="Max retries">
            <Input
              value={replicationForm.maxRetries}
              type="number"
              inputMode="numeric"
              onChange={({ detail }) => setReplicationForm((current) => ({ ...current, maxRetries: detail.value }))}
            />
          </FormField>
        </SpaceBetween>
      </Modal>

      <Modal
        visible={deleteBucketModalVisible}
        onDismiss={() => {
          setDeleteBucketModalVisible(false);
          setDeleteBucketConfirmText('');
        }}
        header="Delete bucket"
        footer={
          <Box float="right">
            <SpaceBetween direction="horizontal" size="xs">
              <Button
                variant="link"
                onClick={() => {
                  setDeleteBucketModalVisible(false);
                  setDeleteBucketConfirmText('');
                }}
              >
                Cancel
              </Button>
              <Button
                variant="primary"
                disabled={deleteBucketConfirmText !== 'delete'}
                onClick={handleDeleteBucket}
              >
                Delete bucket
              </Button>
            </SpaceBetween>
          </Box>
        }
      >
        <SpaceBetween size="m">
          <Box>This permanently deletes bucket <strong>{bucket.BucketName}</strong>.</Box>
          <FormField label="Type 'delete' to confirm">
            <Input
              value={deleteBucketConfirmText}
              onChange={({ detail }) => setDeleteBucketConfirmText(detail.value)}
              placeholder="delete"
            />
          </FormField>
        </SpaceBetween>
      </Modal>
    </SpaceBetween>
  );
}
