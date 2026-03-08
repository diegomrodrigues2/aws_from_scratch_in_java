import React from 'react';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter } from 'react-router-dom';
import ComputeInstancesPage from './ComputeInstancesPage';
import * as computeApi from '../../api/compute';
import { InstanceSummary, InstanceActionResponse, DescribeInstancesResponse } from '../../api/compute';

// Mock the compute API module
jest.mock('../../api/compute', () => ({
  ...jest.requireActual('../../api/compute'),
  describeInstances: jest.fn(),
  stopInstances: jest.fn(),
  startInstances: jest.fn(),
  rebootInstances: jest.fn(),
  terminateInstances: jest.fn(),
}));

const mockDescribeInstances = computeApi.describeInstances as jest.MockedFunction<typeof computeApi.describeInstances>;
const mockStopInstances = computeApi.stopInstances as jest.MockedFunction<typeof computeApi.stopInstances>;
const mockStartInstances = computeApi.startInstances as jest.MockedFunction<typeof computeApi.startInstances>;
const mockRebootInstances = computeApi.rebootInstances as jest.MockedFunction<typeof computeApi.rebootInstances>;
const mockTerminateInstances = computeApi.terminateInstances as jest.MockedFunction<typeof computeApi.terminateInstances>;

// Sample instance data
const runningInstance: InstanceSummary = {
  InstanceId: 'i-running001',
  AccountId: 'system',
  Region: 'us-east-1',
  AvailabilityZone: 'us-east-1a',
  State: 'RUNNING',
  InstanceTypeId: 'm5.large',
  VCPUs: 2,
  MemoryMB: 8192,
  PrivateIpAddress: '10.0.1.5',
  PublicIpAddress: '54.1.2.3',
  Tags: { Name: 'web-server-1' },
  CreatedAt: 1700000000000,
};

const stoppedInstance: InstanceSummary = {
  InstanceId: 'i-stopped002',
  AccountId: 'system',
  Region: 'us-east-1',
  AvailabilityZone: 'us-east-1b',
  State: 'STOPPED',
  InstanceTypeId: 't3.micro',
  VCPUs: 2,
  MemoryMB: 1024,
  PrivateIpAddress: '10.0.2.10',
  PublicIpAddress: '',
  Tags: {},
  CreatedAt: 1700001000000,
};

const pendingInstance: InstanceSummary = {
  InstanceId: 'i-pending003',
  AccountId: 'system',
  Region: 'us-east-1',
  AvailabilityZone: 'us-east-1a',
  State: 'PENDING',
  InstanceTypeId: 'c5.xlarge',
  VCPUs: 4,
  MemoryMB: 8192,
  PrivateIpAddress: '10.0.3.20',
  PublicIpAddress: '',
  Tags: {},
  CreatedAt: 1700002000000,
};

const successResponse: DescribeInstancesResponse = {
  RequestId: 'req-001',
  Instances: [runningInstance, stoppedInstance],
};

const actionResponse: InstanceActionResponse = {
  RequestId: 'req-002',
  InstanceIds: ['i-running001'],
};

function renderPage() {
  return render(
    <MemoryRouter>
      <ComputeInstancesPage />
    </MemoryRouter>
  );
}

// Helper: find a button by its visible text label — returns the FIRST match (header button)
function getButtonByLabel(label: string): HTMLElement {
  const buttons = screen.getAllByRole('button');
  const match = buttons.find((btn) => btn.textContent?.trim() === label);
  if (!match) throw new Error(`Button with label "${label}" not found`);
  return match;
}

// Helper: find a button by label that is expected to be disabled
function getDisabledButtonByLabel(label: string): HTMLElement {
  const buttons = screen.getAllByRole('button');
  const match = buttons.find((btn) => btn.textContent?.trim() === label && btn.hasAttribute('disabled'));
  if (!match) {
    // Fall back to first match
    const first = buttons.find((btn) => btn.textContent?.trim() === label);
    if (!first) throw new Error(`Button with label "${label}" not found`);
    return first;
  }
  return match;
}

// Helper: find a button by label — returns the first match regardless of state
function findButtonByLabel(label: string): HTMLElement | undefined {
  const buttons = screen.getAllByRole('button');
  return buttons.find((btn) => btn.textContent?.trim() === label);
}

// Helper: select the first row checkbox in the table
async function selectFirstRow() {
  const checkboxes = screen.getAllByRole('checkbox');
  // Cloudscape renders a "select all" checkbox first, then row checkboxes
  // We click the second checkbox (first row)
  const rowCheckbox = checkboxes.length > 1 ? checkboxes[1] : checkboxes[0];
  fireEvent.click(rowCheckbox);
}

beforeEach(() => {
  jest.clearAllMocks();
});

// ─── Table rendering ──────────────────────────────────────────────────────────

describe('Table rendering with mocked data', () => {
  test('renders instance IDs in the table', async () => {
    mockDescribeInstances.mockResolvedValue(successResponse);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('i-running001')).toBeInTheDocument();
      expect(screen.getByText('i-stopped002')).toBeInTheDocument();
    });
  });

  test('renders instance type column values', async () => {
    mockDescribeInstances.mockResolvedValue(successResponse);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('m5.large')).toBeInTheDocument();
      expect(screen.getByText('t3.micro')).toBeInTheDocument();
    });
  });

  test('renders memory values', async () => {
    mockDescribeInstances.mockResolvedValue(successResponse);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('8192')).toBeInTheDocument();
      expect(screen.getByText('1024')).toBeInTheDocument();
    });
  });

  test('renders private IP addresses', async () => {
    mockDescribeInstances.mockResolvedValue(successResponse);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('10.0.1.5')).toBeInTheDocument();
      expect(screen.getByText('10.0.2.10')).toBeInTheDocument();
    });
  });

  test('renders empty table when no instances returned', async () => {
    mockDescribeInstances.mockResolvedValue({ RequestId: 'req-empty', Instances: [] });
    renderPage();

    await waitFor(() => {
      expect(screen.queryByText('i-running001')).not.toBeInTheDocument();
    });
  });

  test('renders Launch Instance button', async () => {
    mockDescribeInstances.mockResolvedValue(successResponse);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('Launch Instance')).toBeInTheDocument();
    });
  });

  test('renders table header columns', async () => {
    mockDescribeInstances.mockResolvedValue(successResponse);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('Instance ID')).toBeInTheDocument();
      expect(screen.getByText('State')).toBeInTheDocument();
      expect(screen.getByText('Instance Type')).toBeInTheDocument();
    });
  });
});

// ─── LoadingSpinner ───────────────────────────────────────────────────────────

describe('LoadingSpinner display', () => {
  test('shows spinner while loading (table not yet visible)', () => {
    // Never resolves during this test
    mockDescribeInstances.mockReturnValue(new Promise(() => {}));
    renderPage();

    // While loading, the table header "Instances" should not be visible
    expect(screen.queryByText('Instances')).not.toBeInTheDocument();
    // And no instance data should be visible
    expect(screen.queryByText('i-running001')).not.toBeInTheDocument();
  });

  test('shows table after data loads successfully', async () => {
    mockDescribeInstances.mockResolvedValue(successResponse);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('Instances')).toBeInTheDocument();
    });
  });
});

// ─── ErrorAlert ───────────────────────────────────────────────────────────────

describe('ErrorAlert display', () => {
  test('shows error message when API call fails', async () => {
    mockDescribeInstances.mockRejectedValue(new Error('Network error'));
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('Network error')).toBeInTheDocument();
    });
  });

  test('does not show error when API call succeeds', async () => {
    mockDescribeInstances.mockResolvedValue(successResponse);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('i-running001')).toBeInTheDocument();
    });

    expect(screen.queryByText('Network error')).not.toBeInTheDocument();
  });
});

// ─── Action button states (no selection) ─────────────────────────────────────

describe('Action buttons disabled when no selection', () => {
  test('all action buttons are disabled with no selection', async () => {
    mockDescribeInstances.mockResolvedValue(successResponse);
    renderPage();

    await waitFor(() => screen.getByText('Instances'));

    // The header action buttons are the FIRST occurrence of each label in the DOM
    // (Cloudscape renders modal content in DOM even when hidden)
    const buttons = screen.getAllByRole('button');
    const firstStop = buttons.find((btn) => btn.textContent?.trim() === 'Stop');
    const firstStart = buttons.find((btn) => btn.textContent?.trim() === 'Start');
    const firstReboot = buttons.find((btn) => btn.textContent?.trim() === 'Reboot');
    const firstTerminate = buttons.find((btn) => btn.textContent?.trim() === 'Terminate');

    expect(firstStop).toBeDisabled();
    expect(firstStart).toBeDisabled();
    expect(firstReboot).toBeDisabled();
    expect(firstTerminate).toBeDisabled();
  });
});

// ─── Action button states (with selection) ────────────────────────────────────

describe('Action buttons enabled/disabled based on selected instance states', () => {
  test('Stop and Reboot enabled, Start disabled when RUNNING instance selected', async () => {
    mockDescribeInstances.mockResolvedValue({ RequestId: 'r', Instances: [runningInstance] });
    renderPage();

    await waitFor(() => screen.getByText('i-running001'));
    await selectFirstRow();

    await waitFor(() => {
      expect(getButtonByLabel('Stop')).not.toBeDisabled();
      expect(getButtonByLabel('Reboot')).not.toBeDisabled();
      expect(getButtonByLabel('Terminate')).not.toBeDisabled();
      expect(getButtonByLabel('Start')).toBeDisabled();
    });
  });

  test('Start and Terminate enabled, Stop and Reboot disabled when STOPPED instance selected', async () => {
    mockDescribeInstances.mockResolvedValue({ RequestId: 'r', Instances: [stoppedInstance] });
    renderPage();

    await waitFor(() => screen.getByText('i-stopped002'));
    await selectFirstRow();

    await waitFor(() => {
      expect(getButtonByLabel('Start')).not.toBeDisabled();
      expect(getButtonByLabel('Terminate')).not.toBeDisabled();
      expect(getButtonByLabel('Stop')).toBeDisabled();
      expect(getButtonByLabel('Reboot')).toBeDisabled();
    });
  });

  test('Only Terminate enabled when PENDING instance selected', async () => {
    mockDescribeInstances.mockResolvedValue({ RequestId: 'r', Instances: [pendingInstance] });
    renderPage();

    await waitFor(() => screen.getByText('i-pending003'));
    await selectFirstRow();

    await waitFor(() => {
      expect(getButtonByLabel('Terminate')).not.toBeDisabled();
      expect(getButtonByLabel('Stop')).toBeDisabled();
      expect(getButtonByLabel('Start')).toBeDisabled();
      expect(getButtonByLabel('Reboot')).toBeDisabled();
    });
  });
});

// ─── Stop modal ───────────────────────────────────────────────────────────────

describe('Stop modal behavior', () => {
  async function setupAndOpenStopModal() {
    mockDescribeInstances.mockResolvedValue({ RequestId: 'r', Instances: [runningInstance] });
    renderPage();

    await waitFor(() => screen.getByText('i-running001'));
    await selectFirstRow();

    await waitFor(() => {
      expect(getButtonByLabel('Stop')).not.toBeDisabled();
    });

    fireEvent.click(getButtonByLabel('Stop'));
  }

  test('Stop modal opens when Stop button is clicked', async () => {
    await setupAndOpenStopModal();

    await waitFor(() => {
      expect(screen.getByText('Stop Instances')).toBeInTheDocument();
    });
  });

  test('Stop modal lists the selected instance IDs', async () => {
    await setupAndOpenStopModal();

    await waitFor(() => {
      expect(screen.getByText('Stop Instances')).toBeInTheDocument();
    });

    // The instance ID should appear in the modal list
    expect(screen.getAllByText('i-running001').length).toBeGreaterThan(0);
  });

  test('Stop modal closes when Cancel is clicked', async () => {
    await setupAndOpenStopModal();

    await waitFor(() => screen.getByText('Stop Instances'));

    // Click the first Cancel button — it belongs to the Stop modal
    // (Terminate modal's Cancel is also in DOM but hidden)
    const cancelButtons = screen.getAllByText('Cancel');
    fireEvent.click(cancelButtons[0]);

    // After closing, the modal overlay should be gone (body should not have modal-open class)
    await waitFor(() => {
      expect(document.body).not.toHaveClass('awsui_modal-open_1d2i7_1e7ip_433');
    });
  });

  test('Stop modal calls stopInstances API on confirm', async () => {
    mockStopInstances.mockResolvedValue(actionResponse);
    mockDescribeInstances
      .mockResolvedValueOnce({ RequestId: 'r', Instances: [runningInstance] })
      .mockResolvedValue({ RequestId: 'r2', Instances: [] });

    await setupAndOpenStopModal();

    await waitFor(() => screen.getByText('Stop Instances'));

    // The modal footer has a "Stop" confirm button — find the last Stop button in DOM
    // (modal footer button appears after the header button in DOM order)
    const allButtons = screen.getAllByRole('button');
    const stopButtons = allButtons.filter((btn) => btn.textContent?.trim() === 'Stop');
    fireEvent.click(stopButtons[stopButtons.length - 1]);

    await waitFor(() => {
      expect(mockStopInstances).toHaveBeenCalledWith(['i-running001']);
    });
  });
});

// ─── Terminate modal ──────────────────────────────────────────────────────────

describe('Terminate modal behavior', () => {
  async function setupAndOpenTerminateModal() {
    mockDescribeInstances.mockResolvedValue({ RequestId: 'r', Instances: [runningInstance] });
    renderPage();

    await waitFor(() => screen.getByText('i-running001'));
    await selectFirstRow();

    await waitFor(() => {
      expect(getButtonByLabel('Terminate')).not.toBeDisabled();
    });

    fireEvent.click(getButtonByLabel('Terminate'));

    await waitFor(() => {
      expect(screen.getByText('Terminate Instances')).toBeInTheDocument();
    });
  }

  test('Terminate modal opens when Terminate button is clicked', async () => {
    await setupAndOpenTerminateModal();
    expect(screen.getByText('Terminate Instances')).toBeInTheDocument();
  });

  test('Terminate modal shows confirmation instruction text', async () => {
    await setupAndOpenTerminateModal();
    // Check for the confirmation input field
    expect(screen.getByPlaceholderText('terminate')).toBeInTheDocument();
    // Check for the "Confirmation" label
    expect(screen.getByText('Confirmation')).toBeInTheDocument();
  });

  test('Terminate confirm button is disabled initially (empty input)', async () => {
    await setupAndOpenTerminateModal();

    // The confirm button in the modal footer — find the primary button inside the modal
    const allButtons = screen.getAllByRole('button');
    // The modal confirm button has text "Terminate" and is inside the modal
    // Since the header "Terminate" button is now disabled (modal is open), we look for the modal one
    const terminateButtons = allButtons.filter((btn) => btn.textContent?.trim() === 'Terminate');
    // The last one should be the modal confirm button
    const confirmButton = terminateButtons[terminateButtons.length - 1];
    expect(confirmButton).toBeDisabled();
  });

  test('Terminate confirm button remains disabled with wrong text', async () => {
    await setupAndOpenTerminateModal();

    const input = screen.getByPlaceholderText('terminate');
    fireEvent.change(input, { target: { value: 'Terminate' } });

    const allButtons = screen.getAllByRole('button');
    const terminateButtons = allButtons.filter((btn) => btn.textContent?.trim() === 'Terminate');
    const confirmButton = terminateButtons[terminateButtons.length - 1];
    expect(confirmButton).toBeDisabled();
  });

  test('Terminate confirm button enabled when "terminate" is typed', async () => {
    await setupAndOpenTerminateModal();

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
    await setupAndOpenTerminateModal();

    const cancelButtons = screen.getAllByText('Cancel');
    fireEvent.click(cancelButtons[cancelButtons.length - 1]);

    // After closing, the modal overlay should be gone
    await waitFor(() => {
      expect(document.body).not.toHaveClass('awsui_modal-open_1d2i7_1e7ip_433');
    });
  });

  test('Terminate modal calls terminateInstances API after typing "terminate" and confirming', async () => {
    mockTerminateInstances.mockResolvedValue(actionResponse);
    mockDescribeInstances
      .mockResolvedValueOnce({ RequestId: 'r', Instances: [runningInstance] })
      .mockResolvedValue({ RequestId: 'r2', Instances: [] });

    await setupAndOpenTerminateModal();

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
      expect(mockTerminateInstances).toHaveBeenCalledWith(['i-running001']);
    });
  });
});
