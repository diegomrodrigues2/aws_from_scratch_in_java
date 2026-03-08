import React, { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import Form from '@cloudscape-design/components/form';
import FormField from '@cloudscape-design/components/form-field';
import Input from '@cloudscape-design/components/input';
import Textarea from '@cloudscape-design/components/textarea';
import Button from '@cloudscape-design/components/button';
import SpaceBetween from '@cloudscape-design/components/space-between';
import Header from '@cloudscape-design/components/header';
import Container from '@cloudscape-design/components/container';
import AttributeEditor from '@cloudscape-design/components/attribute-editor';
import TokenGroup from '@cloudscape-design/components/token-group';
import Flashbar from '@cloudscape-design/components/flashbar';
import Toggle from '@cloudscape-design/components/toggle';
import { runInstances, RunInstancesRequest } from '../../api/compute';
import ErrorAlert from '../../components/ErrorAlert';

interface BlockDeviceRow {
  deviceName: string;
  sizeGB: string;
  volumeType: string;
  deleteOnTermination: boolean;
}

interface TagRow {
  key: string;
  value: string;
}

export default function ComputeLaunchPage() {
  const navigate = useNavigate();

  // Required fields
  const [instanceTypeId, setInstanceTypeId] = useState('');
  const [imageId, setImageId] = useState('');
  const [subnetId, setSubnetId] = useState('');
  const [minCount, setMinCount] = useState('1');
  const [maxCount, setMaxCount] = useState('1');

  // Optional fields
  const [securityGroupInput, setSecurityGroupInput] = useState('');
  const [securityGroupIds, setSecurityGroupIds] = useState<string[]>([]);
  const [userData, setUserData] = useState('');
  const [placementGroupId, setPlacementGroupId] = useState('');
  const [availabilityZone, setAvailabilityZone] = useState('');
  const [tags, setTags] = useState<TagRow[]>([]);
  const [blockDeviceMappings, setBlockDeviceMappings] = useState<BlockDeviceRow[]>([]);

  // Validation errors
  const [minCountError, setMinCountError] = useState('');
  const [maxCountError, setMaxCountError] = useState('');

  // Submission state
  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [successIds, setSuccessIds] = useState<string[] | null>(null);

  const validateCounts = (): boolean => {
    let valid = true;
    const min = parseInt(minCount, 10);
    const max = parseInt(maxCount, 10);

    if (isNaN(min) || min < 1) {
      setMinCountError('Min Count must be at least 1');
      valid = false;
    } else {
      setMinCountError('');
    }

    if (isNaN(max) || (!isNaN(min) && max < min)) {
      setMaxCountError('Max Count must be greater than or equal to Min Count');
      valid = false;
    } else {
      setMaxCountError('');
    }

    return valid;
  };

  const handleAddSecurityGroup = () => {
    const trimmed = securityGroupInput.trim();
    if (trimmed && !securityGroupIds.includes(trimmed)) {
      setSecurityGroupIds((prev) => [...prev, trimmed]);
    }
    setSecurityGroupInput('');
  };

  const handleSubmit = async () => {
    if (!validateCounts()) return;

    const request: RunInstancesRequest = {
      InstanceTypeId: instanceTypeId,
      ImageId: imageId,
      SubnetId: subnetId,
      MinCount: parseInt(minCount, 10),
      MaxCount: parseInt(maxCount, 10),
    };

    if (securityGroupIds.length > 0) request.SecurityGroupIds = securityGroupIds;
    if (userData.trim()) request.UserData = userData;
    if (placementGroupId.trim()) request.PlacementGroupId = placementGroupId;
    if (availabilityZone.trim()) request.AvailabilityZone = availabilityZone;

    if (tags.length > 0) {
      request.Tags = Object.fromEntries(tags.map((t) => [t.key, t.value]));
    }

    if (blockDeviceMappings.length > 0) {
      request.BlockDeviceMappings = blockDeviceMappings.map((bdm) => ({
        DeviceName: bdm.deviceName,
        SizeGB: parseInt(bdm.sizeGB, 10) || 0,
        VolumeType: bdm.volumeType,
        DeleteOnTermination: bdm.deleteOnTermination,
      }));
    }

    setSubmitting(true);
    setSubmitError(null);

    try {
      const response = await runInstances(request);
      setSuccessIds(response.InstanceIds);
      setTimeout(() => navigate('/compute'), 2000);
    } catch (e: any) {
      setSubmitError(e.message);
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <SpaceBetween size="l">
      {successIds && (
        <Flashbar
          items={[
            {
              type: 'success',
              content: `Instances launched successfully: ${successIds.join(', ')}`,
              dismissible: false,
            },
          ]}
        />
      )}

      {submitError && <ErrorAlert message={submitError} />}

      <Form
        header={<Header variant="h1">Launch Instance</Header>}
        actions={
          <SpaceBetween direction="horizontal" size="xs">
            <Button variant="link" onClick={() => navigate('/compute')}>
              Cancel
            </Button>
            <Button
              variant="primary"
              onClick={handleSubmit}
              loading={submitting}
              disabled={submitting}
            >
              Launch
            </Button>
          </SpaceBetween>
        }
      >
        <SpaceBetween size="l">
          {/* Required fields */}
          <Container header={<Header variant="h2">Instance Configuration</Header>}>
            <SpaceBetween size="m">
              <FormField label="Instance Type" constraintText="Required">
                <Input
                  value={instanceTypeId}
                  onChange={({ detail }) => setInstanceTypeId(detail.value)}
                  placeholder="e.g. m5.large"
                />
              </FormField>

              <FormField label="Image ID" constraintText="Required">
                <Input
                  value={imageId}
                  onChange={({ detail }) => setImageId(detail.value)}
                  placeholder="e.g. ami-12345678"
                />
              </FormField>

              <FormField label="Subnet ID" constraintText="Required">
                <Input
                  value={subnetId}
                  onChange={({ detail }) => setSubnetId(detail.value)}
                  placeholder="e.g. subnet-abc123"
                />
              </FormField>

              <FormField
                label="Min Count"
                constraintText="Required. Must be at least 1."
                errorText={minCountError}
              >
                <Input
                  value={minCount}
                  inputMode="numeric"
                  type="number"
                  onChange={({ detail }) => setMinCount(detail.value)}
                />
              </FormField>

              <FormField
                label="Max Count"
                constraintText="Required. Must be ≥ Min Count."
                errorText={maxCountError}
              >
                <Input
                  value={maxCount}
                  inputMode="numeric"
                  type="number"
                  onChange={({ detail }) => setMaxCount(detail.value)}
                />
              </FormField>
            </SpaceBetween>
          </Container>

          {/* Optional fields */}
          <Container header={<Header variant="h2">Optional Configuration</Header>}>
            <SpaceBetween size="m">
              <FormField label="Security Group IDs">
                <SpaceBetween size="xs">
                  <SpaceBetween direction="horizontal" size="xs">
                    <Input
                      value={securityGroupInput}
                      onChange={({ detail }) => setSecurityGroupInput(detail.value)}
                      placeholder="e.g. sg-abc123"
                      onKeyDown={({ detail }) => {
                        if (detail.key === 'Enter') handleAddSecurityGroup();
                      }}
                    />
                    <Button onClick={handleAddSecurityGroup}>Add</Button>
                  </SpaceBetween>
                  {securityGroupIds.length > 0 && (
                    <TokenGroup
                      items={securityGroupIds.map((id) => ({ label: id }))}
                      onDismiss={({ detail }) =>
                        setSecurityGroupIds((prev) =>
                          prev.filter((_, i) => i !== detail.itemIndex)
                        )
                      }
                    />
                  )}
                </SpaceBetween>
              </FormField>

              <FormField label="User Data">
                <Textarea
                  value={userData}
                  onChange={({ detail }) => setUserData(detail.value)}
                  placeholder="#!/bin/bash&#10;echo 'Hello World'"
                  rows={4}
                />
              </FormField>

              <FormField label="Placement Group ID">
                <Input
                  value={placementGroupId}
                  onChange={({ detail }) => setPlacementGroupId(detail.value)}
                  placeholder="e.g. pg-abc123"
                />
              </FormField>

              <FormField label="Availability Zone">
                <Input
                  value={availabilityZone}
                  onChange={({ detail }) => setAvailabilityZone(detail.value)}
                  placeholder="e.g. us-east-1a"
                />
              </FormField>

              <FormField label="Tags">
                <AttributeEditor
                  onAddButtonClick={() => setTags((prev) => [...prev, { key: '', value: '' }])}
                  onRemoveButtonClick={({ detail }) =>
                    setTags((prev) => prev.filter((_, i) => i !== detail.itemIndex))
                  }
                  items={tags}
                  addButtonText="Add tag"
                  definition={[
                    {
                      label: 'Key',
                      control: (item, itemIndex) => (
                        <Input
                          value={item.key}
                          placeholder="Key"
                          onChange={({ detail }) =>
                            setTags((prev) =>
                              prev.map((t, i) => (i === itemIndex ? { ...t, key: detail.value } : t))
                            )
                          }
                        />
                      ),
                    },
                    {
                      label: 'Value',
                      control: (item, itemIndex) => (
                        <Input
                          value={item.value}
                          placeholder="Value"
                          onChange={({ detail }) =>
                            setTags((prev) =>
                              prev.map((t, i) =>
                                i === itemIndex ? { ...t, value: detail.value } : t
                              )
                            )
                          }
                        />
                      ),
                    },
                  ]}
                />
              </FormField>
            </SpaceBetween>
          </Container>

          {/* Block Device Mappings */}
          <Container header={<Header variant="h2">Block Device Mappings</Header>}>
            <AttributeEditor
              onAddButtonClick={() =>
                setBlockDeviceMappings((prev) => [
                  ...prev,
                  { deviceName: '', sizeGB: '8', volumeType: 'gp2', deleteOnTermination: true },
                ])
              }
              onRemoveButtonClick={({ detail }) =>
                setBlockDeviceMappings((prev) =>
                  prev.filter((_, i) => i !== detail.itemIndex)
                )
              }
              items={blockDeviceMappings}
              addButtonText="Add block device"
              definition={[
                {
                  label: 'Device Name',
                  control: (item, itemIndex) => (
                    <Input
                      value={item.deviceName}
                      placeholder="/dev/xvda"
                      onChange={({ detail }) =>
                        setBlockDeviceMappings((prev) =>
                          prev.map((b, i) =>
                            i === itemIndex ? { ...b, deviceName: detail.value } : b
                          )
                        )
                      }
                    />
                  ),
                },
                {
                  label: 'Size (GB)',
                  control: (item, itemIndex) => (
                    <Input
                      value={item.sizeGB}
                      type="number"
                      inputMode="numeric"
                      onChange={({ detail }) =>
                        setBlockDeviceMappings((prev) =>
                          prev.map((b, i) =>
                            i === itemIndex ? { ...b, sizeGB: detail.value } : b
                          )
                        )
                      }
                    />
                  ),
                },
                {
                  label: 'Volume Type',
                  control: (item, itemIndex) => (
                    <Input
                      value={item.volumeType}
                      placeholder="gp2"
                      onChange={({ detail }) =>
                        setBlockDeviceMappings((prev) =>
                          prev.map((b, i) =>
                            i === itemIndex ? { ...b, volumeType: detail.value } : b
                          )
                        )
                      }
                    />
                  ),
                },
                {
                  label: 'Delete on Termination',
                  control: (item, itemIndex) => (
                    <Toggle
                      checked={item.deleteOnTermination}
                      onChange={({ detail }) =>
                        setBlockDeviceMappings((prev) =>
                          prev.map((b, i) =>
                            i === itemIndex
                              ? { ...b, deleteOnTermination: detail.checked }
                              : b
                          )
                        )
                      }
                    >
                      {item.deleteOnTermination ? 'Yes' : 'No'}
                    </Toggle>
                  ),
                },
              ]}
            />
          </Container>
        </SpaceBetween>
      </Form>
    </SpaceBetween>
  );
}
