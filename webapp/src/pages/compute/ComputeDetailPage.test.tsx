import React from 'react';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import ComputeDetailPage from './ComputeDetailPage';
import * as computeApi from '../../api/compute';
import {
  InstanceSummary,
  InstanceStatus,
  DescribeInstancesResponse,
  DescribeInstanceStatusResponse,
  InstanceActionResponse,
} from '../../api/compute';

// Mock the compute API module
jest.mock('../../api/compute', () => ({
  ...jest.requireActual('../../api/compute'),
  describeInstances: jest.fn(),
  describeInstanceStatus: jest.fn(),
  stopInstances: jest.fn(),
  startInstances: jest.fn(),
  rebootInstances: jest.fn(),
  terminateInstances: jest.fn(),
}));

const mockDescribeInstances = computeApi.describeInstances as jest.MockedFunction<typeof computeApi.describeInstances>;
const mockDescribeInstanceStatus = computeApi.describeInstanceStatus as jest.MockedFunction<typeof computeApi.describeInstanceStatus>;
const mockStopInstances = computeApi.stopInstances as jest.MockedFunction<typeof computeApi.stopInstances>;
const mockStartInstances = computeApi.startInstances as jest.MockedFunction<typeof computeApi.startInstances>;
const mockRebootInstances = computeApi.rebootInstances as jest.MockedFunction<typeof computeApi.rebootInstances>;
const mockTerminateInstances = computeApi.terminateInstances as jest.MockedFunction<typeof computeApi.terminateInstances>;

// Sample data
const runningInstance: InstanceSummary = {
  InstanceId: 'i-abc123',
  AccountId: 'system',
  Region: 'us-east-1',
  AvailabilityZone: 'us-east-1a',
  State: 'RUNNING',
  InstanceTypeId: 'm5.large',
  VCPUs: 2,
  MemoryMB: 8192,
  PrivateIpAddress: '10.0.1.5',
  PublicIpAddress: '54.1.2.3',
  Tags: { Name: 'web-server-1', Env: 'prod' },
  CreatedAt: 1700000000000,
};

const stoppedInstance: InstanceSummary = {
  ...runningInstance,
  State: 'STOPPED',
  PublicIpAddress: '',
};

const pendingInstance: InstanceSummary = {
  ...runningInstance,
  State: 'PENDING',
};

const terminatedInstance: InstanceSummary = {
  ...runningInstance,
  State: 'TERMINATED',
};

const healthyStatus: InstanceStatus = {
  InstanceId: 'i-abc123',
  State: 'RUNNING',
  Health: 'healthy',
  AppliedVersion: 3,
  Error: null,
  ErrorIsTransient: false,
  LastReportedAt: 1700000001000,
};

const errorStatus: InstanceStatus = {
  ...healthyStatus,
  Health: 'unhealthy',
  Error: 'Disk full',
  ErrorIsTransient: true,
};

const instancesResponse = (inst: InstanceSummary): DescribeInstancesResponse => ({
  RequestId: 'req-001',
  Instances: [inst],
});

const statusResponse = (st: InstanceStatus): DescribeInstanceStatusResponse => ({
  RequestId: 'req-002',
  Statuses: [st],
});

const actionResponse: InstanceActionResponse = {
  RequestId: 'req-003',
  InstanceIds: ['i-abc123'],
};

function renderPage(instanceId = 'i-abc123') {
  return render(
    <MemoryRouter initialEntries={[`/compute/instances/${instanceId}`]}>
      <Routes>
        <Route path="/compute/instances/:instanceId" element={<ComputeDetailPage />} />
      </Routes>
    </MemoryRouter>
  );
}

function setupMocks(inst: InstanceSummary, st: InstanceStatus) {
  mockDescribeInstances.mockResolvedValue(instancesResponse(inst));
  mockDescribeInstanceStatus.mockResolvedValue(statusResponse(st));
}

beforeEach(() => {
  jest.clearAllMocks();
});

// ─── LoadingSpinner ───────────────────────────────────────────────────────────

describe('LoadingSpinner', () => {
  test('shows spinner while data is loading', () => {
    mockDescribeInstances.mockReturnValue(new Promise(() => {}));
    mockDescribeInstanceStatus.mockReturnValue(new Promise(() => {}));
    renderPage();

    // While loading, sections should not be visible
    expect(screen.queryByText('Resumo')).not.toBeInTheDocument();
    expect(screen.queryByText('i-abc123')).not.toBeInTheDocument();
  });

  test('hides spinner after data loads', async () => {
    setupMocks(runningInstance, healthyStatus);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('Resumo')).toBeInTheDocument();
    });
  });
});

// ─── ErrorAlert ───────────────────────────────────────────────────────────────

describe('ErrorAlert', () => {
  test('shows error when describeInstances fails', async () => {
    mockDescribeInstances.mockRejectedValue(new Error('Network error'));
    mockDescribeInstanceStatus.mockResolvedValue(statusResponse(healthyStatus));
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('Network error')).toBeInTheDocument();
    });
  });

  test('shows error when describeInstanceStatus fails', async () => {
    mockDescribeInstances.mockResolvedValue(instancesResponse(runningInstance));
    mockDescribeInstanceStatus.mockRejectedValue(new Error('Status unavailable'));
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('Status unavailable')).toBeInTheDocument();
    });
  });

  test('shows not-found error when instance list is empty', async () => {
    mockDescribeInstances.mockResolvedValue({ RequestId: 'r', Instances: [] });
    mockDescribeInstanceStatus.mockResolvedValue({ RequestId: 'r', Statuses: [] });
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('Instance i-abc123 not found')).toBeInTheDocument();
    });
  });
});

// ─── Resumo section ───────────────────────────────────────────────────────────

describe('Resumo section', () => {
  test('renders Instance ID', async () => {
    setupMocks(runningInstance, healthyStatus);
    renderPage();

    await waitFor(() => {
      // Multiple elements may contain the instance ID (breadcrumb + content)
      const matches = screen.getAllByText('i-abc123');
      expect(matches.length).toBeGreaterThan(0);
    });
  });

  test('renders Instance Type', async () => {
    setupMocks(runningInstance, healthyStatus);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('m5.large')).toBeInTheDocument();
    });
  });

  test('renders Account ID', async () => {
    setupMocks(runningInstance, healthyStatus);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('system')).toBeInTheDocument();
    });
  });

  test('renders Region', async () => {
    setupMocks(runningInstance, healthyStatus);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('us-east-1')).toBeInTheDocument();
    });
  });

  test('renders Availability Zone', async () => {
    setupMocks(runningInstance, healthyStatus);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('us-east-1a')).toBeInTheDocument();
    });
  });

  test('renders state indicator for RUNNING', async () => {
    setupMocks(runningInstance, healthyStatus);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('Running')).toBeInTheDocument();
    });
  });

  test('renders state indicator for STOPPED', async () => {
    setupMocks(stoppedInstance, healthyStatus);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('Stopped')).toBeInTheDocument();
    });
  });
});

// ─── Rede section ─────────────────────────────────────────────────────────────

describe('Rede section', () => {
  test('renders Private IP Address', async () => {
    setupMocks(runningInstance, healthyStatus);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('10.0.1.5')).toBeInTheDocument();
    });
  });

  test('renders Public IP Address', async () => {
    setupMocks(runningInstance, healthyStatus);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('54.1.2.3')).toBeInTheDocument();
    });
  });

  test('renders dash when Public IP is empty', async () => {
    setupMocks(stoppedInstance, healthyStatus);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('Public IP Address')).toBeInTheDocument();
    });
    // The dash for empty public IP
    const dashes = screen.getAllByText('-');
    expect(dashes.length).toBeGreaterThan(0);
  });
});

// ─── Saúde section ────────────────────────────────────────────────────────────

describe('Saúde section', () => {
  test('renders Health status', async () => {
    setupMocks(runningInstance, healthyStatus);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('healthy')).toBeInTheDocument();
    });
  });

  test('renders Applied Version', async () => {
    setupMocks(runningInstance, healthyStatus);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('3')).toBeInTheDocument();
    });
  });

  test('renders Error Is Transient as No when false', async () => {
    setupMocks(runningInstance, healthyStatus);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('No')).toBeInTheDocument();
    });
  });

  test('renders Error Is Transient as Yes when true', async () => {
    setupMocks(runningInstance, errorStatus);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('Yes')).toBeInTheDocument();
    });
  });

  test('renders error message when Error is present', async () => {
    setupMocks(runningInstance, errorStatus);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('Disk full')).toBeInTheDocument();
    });
  });

  test('does not render Error field when Error is null', async () => {
    setupMocks(runningInstance, healthyStatus);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('healthy')).toBeInTheDocument();
    });

    expect(screen.queryByText('Disk full')).not.toBeInTheDocument();
  });

  test('shows no health status message when status is absent', async () => {
    mockDescribeInstances.mockResolvedValue(instancesResponse(runningInstance));
    mockDescribeInstanceStatus.mockResolvedValue({ RequestId: 'r', Statuses: [] });
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('No health status available')).toBeInTheDocument();
    });
  });
});

// ─── Tags section ─────────────────────────────────────────────────────────────

describe('Tags section', () => {
  test('renders tag keys and values', async () => {
    setupMocks(runningInstance, healthyStatus);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('Name')).toBeInTheDocument();
      expect(screen.getByText('web-server-1')).toBeInTheDocument();
      expect(screen.getByText('Env')).toBeInTheDocument();
      expect(screen.getByText('prod')).toBeInTheDocument();
    });
  });

  test('renders empty tags message when no tags', async () => {
    const noTagsInstance = { ...runningInstance, Tags: {} };
    mockDescribeInstances.mockResolvedValue(instancesResponse(noTagsInstance));
    mockDescribeInstanceStatus.mockResolvedValue(statusResponse(healthyStatus));
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('No tags')).toBeInTheDocument();
    });
  });
});

// ─── Breadcrumb ───────────────────────────────────────────────────────────────

describe('BreadcrumbGroup', () => {
  test('renders breadcrumb with Compute, Instances, and instanceId', async () => {
    setupMocks(runningInstance, healthyStatus);
    renderPage();

    await waitFor(() => {
      // Cloudscape BreadcrumbGroup renders items in both visible and hidden spans
      expect(screen.getAllByText('Compute').length).toBeGreaterThan(0);
      expect(screen.getAllByText('Instances').length).toBeGreaterThan(0);
      expect(screen.getAllByText('i-abc123').length).toBeGreaterThan(0);
    });
  });
});

// ─── Action button states ─────────────────────────────────────────────────────

describe('Action button states based on instance state', () => {
  function getActionButton(label: string): HTMLElement {
    const buttons = screen.getAllByRole('button');
    const match = buttons.find((btn) => btn.textContent?.trim() === label);
    if (!match) throw new Error(`Button "${label}" not found`);
    return match;
  }

  test('Stop and Reboot enabled, Start disabled for RUNNING instance', async () => {
    setupMocks(runningInstance, healthyStatus);
    renderPage();

    await waitFor(() => screen.getByText('Resumo'));

    expect(getActionButton('Stop')).not.toBeDisabled();
    expect(getActionButton('Reboot')).not.toBeDisabled();
    expect(getActionButton('Terminate')).not.toBeDisabled();
    expect(getActionButton('Start')).toBeDisabled();
  });

  test('Start and Terminate enabled, Stop and Reboot disabled for STOPPED instance', async () => {
    setupMocks(stoppedInstance, healthyStatus);
    renderPage();

    await waitFor(() => screen.getByText('Resumo'));

    expect(getActionButton('Start')).not.toBeDisabled();
    expect(getActionButton('Terminate')).not.toBeDisabled();
    expect(getActionButton('Stop')).toBeDisabled();
    expect(getActionButton('Reboot')).toBeDisabled();
  });

  test('Only Terminate enabled for PENDING instance', async () => {
    setupMocks(pendingInstance, healthyStatus);
    renderPage();

    await waitFor(() => screen.getByText('Resumo'));

    expect(getActionButton('Terminate')).not.toBeDisabled();
    expect(getActionButton('Stop')).toBeDisabled();
    expect(getActionButton('Start')).toBeDisabled();
    expect(getActionButton('Reboot')).toBeDisabled();
  });

  test('All action buttons disabled for TERMINATED instance', async () => {
    setupMocks(terminatedInstance, healthyStatus);
    renderPage();

    await waitFor(() => screen.getByText('Resumo'));

    expect(getActionButton('Stop')).toBeDisabled();
    expect(getActionButton('Start')).toBeDisabled();
    expect(getActionButton('Reboot')).toBeDisabled();
    expect(getActionButton('Terminate')).toBeDisabled();
  });
});

// ─── Stop modal ───────────────────────────────────────────────────────────────

describe('Stop modal', () => {
  async function openStopModal() {
    setupMocks(runningInstance, healthyStatus);
    renderPage();
    await waitFor(() => screen.getByText('Resumo'));

    const buttons = screen.getAllByRole('button');
    const stopBtn = buttons.find((btn) => btn.textContent?.trim() === 'Stop');
    fireEvent.click(stopBtn!);

    await waitFor(() => {
      expect(screen.getByText('Stop Instance')).toBeInTheDocument();
    });
  }

  test('Stop modal opens when Stop button is clicked', async () => {
    await openStopModal();
    expect(screen.getByText('Stop Instance')).toBeInTheDocument();
  });

  test('Stop modal lists the instance ID', async () => {
    await openStopModal();
    const instanceIds = screen.getAllByText('i-abc123');
    expect(instanceIds.length).toBeGreaterThan(0);
  });

  test('Stop modal closes when Cancel is clicked', async () => {
    await openStopModal();

    const cancelButtons = screen.getAllByText('Cancel');
    fireEvent.click(cancelButtons[0]);

    // After closing, the modal should no longer be open (body class removed)
    await waitFor(() => {
      // Cloudscape Modal keeps header in DOM but removes the open body class
      expect(document.body.className).not.toContain('modal-open');
    });
  });

  test('Stop modal calls stopInstances on confirm', async () => {
    mockStopInstances.mockResolvedValue(actionResponse);
    mockDescribeInstances
      .mockResolvedValueOnce(instancesResponse(runningInstance))
      .mockResolvedValue(instancesResponse(stoppedInstance));
    mockDescribeInstanceStatus.mockResolvedValue(statusResponse(healthyStatus));

    renderPage();
    await waitFor(() => screen.getByText('Resumo'));

    const buttons = screen.getAllByRole('button');
    const stopBtn = buttons.find((btn) => btn.textContent?.trim() === 'Stop');
    fireEvent.click(stopBtn!);

    await waitFor(() => screen.getByText('Stop Instance'));

    // Click the confirm Stop button in the modal footer
    const allButtons = screen.getAllByRole('button');
    const stopButtons = allButtons.filter((btn) => btn.textContent?.trim() === 'Stop');
    fireEvent.click(stopButtons[stopButtons.length - 1]);

    await waitFor(() => {
      expect(mockStopInstances).toHaveBeenCalledWith(['i-abc123']);
    });
  });
});

// ─── Terminate modal ──────────────────────────────────────────────────────────

describe('Terminate modal', () => {
  async function openTerminateModal() {
    setupMocks(runningInstance, healthyStatus);
    renderPage();
    await waitFor(() => screen.getByText('Resumo'));

    const buttons = screen.getAllByRole('button');
    const terminateBtn = buttons.find((btn) => btn.textContent?.trim() === 'Terminate');
    fireEvent.click(terminateBtn!);

    await waitFor(() => {
      expect(screen.getByText('Terminate Instance')).toBeInTheDocument();
    });
  }

  test('Terminate modal opens when Terminate button is clicked', async () => {
    await openTerminateModal();
    expect(screen.getByText('Terminate Instance')).toBeInTheDocument();
  });

  test('Terminate modal shows confirmation input', async () => {
    await openTerminateModal();
    expect(screen.getByPlaceholderText('terminate')).toBeInTheDocument();
    expect(screen.getByText('Confirmation')).toBeInTheDocument();
  });

  test('Terminate confirm button is disabled initially', async () => {
    await openTerminateModal();

    const allButtons = screen.getAllByRole('button');
    const terminateButtons = allButtons.filter((btn) => btn.textContent?.trim() === 'Terminate');
    const confirmButton = terminateButtons[terminateButtons.length - 1];
    expect(confirmButton).toBeDisabled();
  });

  test('Terminate confirm button remains disabled with wrong text', async () => {
    await openTerminateModal();

    const input = screen.getByPlaceholderText('terminate');
    fireEvent.change(input, { target: { value: 'TERMINATE' } });

    const allButtons = screen.getAllByRole('button');
    const terminateButtons = allButtons.filter((btn) => btn.textContent?.trim() === 'Terminate');
    const confirmButton = terminateButtons[terminateButtons.length - 1];
    expect(confirmButton).toBeDisabled();
  });

  test('Terminate confirm button enabled when "terminate" is typed', async () => {
    await openTerminateModal();

    const input = screen.getByPlaceholderText('terminate');
    fireEvent.change(input, { target: { value: 'terminate' } });

    await waitFor(() => {
      const allButtons = screen.getAllByRole('button');
      const terminateButtons = allButtons.filter((btn) => btn.textContent?.trim() === 'Terminate');
      const confirmButton = terminateButtons[terminateButtons.length - 1];
      expect(confirmButton).not.toBeDisabled();
    });
  });

  test('Terminate modal closes when Cancel is clicked', async () => {
    await openTerminateModal();

    const cancelButtons = screen.getAllByText('Cancel');
    fireEvent.click(cancelButtons[cancelButtons.length - 1]);

    // After closing, the modal should no longer be open (body class removed)
    await waitFor(() => {
      expect(document.body.className).not.toContain('modal-open');
    });
  });

  test('Terminate modal calls terminateInstances after typing "terminate" and confirming', async () => {
    mockTerminateInstances.mockResolvedValue(actionResponse);
    mockDescribeInstances
      .mockResolvedValueOnce(instancesResponse(runningInstance))
      .mockResolvedValue(instancesResponse(terminatedInstance));
    mockDescribeInstanceStatus.mockResolvedValue(statusResponse(healthyStatus));

    renderPage();
    await waitFor(() => screen.getByText('Resumo'));

    const buttons = screen.getAllByRole('button');
    const terminateBtn = buttons.find((btn) => btn.textContent?.trim() === 'Terminate');
    fireEvent.click(terminateBtn!);

    await waitFor(() => screen.getByText('Terminate Instance'));

    const input = screen.getByPlaceholderText('terminate');
    fireEvent.change(input, { target: { value: 'terminate' } });

    await waitFor(() => {
      const allButtons = screen.getAllByRole('button');
      const terminateButtons = allButtons.filter((btn) => btn.textContent?.trim() === 'Terminate');
      const confirmButton = terminateButtons[terminateButtons.length - 1];
      expect(confirmButton).not.toBeDisabled();
      fireEvent.click(confirmButton);
    });

    await waitFor(() => {
      expect(mockTerminateInstances).toHaveBeenCalledWith(['i-abc123']);
    });
  });
});

// ─── Data reload after action ─────────────────────────────────────────────────

describe('Data reload after actions', () => {
  test('reloads data after Start action', async () => {
    mockStartInstances.mockResolvedValue(actionResponse);
    mockDescribeInstances
      .mockResolvedValueOnce(instancesResponse(stoppedInstance))
      .mockResolvedValue(instancesResponse(runningInstance));
    mockDescribeInstanceStatus.mockResolvedValue(statusResponse(healthyStatus));

    renderPage();
    await waitFor(() => screen.getByText('Stopped'));

    const buttons = screen.getAllByRole('button');
    const startBtn = buttons.find((btn) => btn.textContent?.trim() === 'Start');
    fireEvent.click(startBtn!);

    await waitFor(() => {
      expect(mockStartInstances).toHaveBeenCalledWith(['i-abc123']);
      expect(mockDescribeInstances).toHaveBeenCalledTimes(2);
    });
  });

  test('reloads data after Reboot action', async () => {
    mockRebootInstances.mockResolvedValue(actionResponse);
    mockDescribeInstances.mockResolvedValue(instancesResponse(runningInstance));
    mockDescribeInstanceStatus.mockResolvedValue(statusResponse(healthyStatus));

    renderPage();
    await waitFor(() => screen.getByText('Running'));

    const buttons = screen.getAllByRole('button');
    const rebootBtn = buttons.find((btn) => btn.textContent?.trim() === 'Reboot');
    fireEvent.click(rebootBtn!);

    await waitFor(() => {
      expect(mockRebootInstances).toHaveBeenCalledWith(['i-abc123']);
      expect(mockDescribeInstances).toHaveBeenCalledTimes(2);
    });
  });
});
