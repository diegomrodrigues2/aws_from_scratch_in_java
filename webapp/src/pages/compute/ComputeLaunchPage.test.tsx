import React from 'react';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter } from 'react-router-dom';
import ComputeLaunchPage from './ComputeLaunchPage';
import * as computeApi from '../../api/compute';
import { RunInstancesResponse } from '../../api/compute';

// Mock navigation
const mockNavigate = jest.fn();
jest.mock('react-router-dom', () => ({
  ...jest.requireActual('react-router-dom'),
  useNavigate: () => mockNavigate,
}));

// Mock the compute API module
jest.mock('../../api/compute', () => ({
  ...jest.requireActual('../../api/compute'),
  runInstances: jest.fn(),
}));

const mockRunInstances = computeApi.runInstances as jest.MockedFunction<typeof computeApi.runInstances>;

const successResponse: RunInstancesResponse = {
  RequestId: 'req-001',
  InstanceIds: ['i-abc123', 'i-def456'],
};

function renderPage() {
  return render(
    <MemoryRouter>
      <ComputeLaunchPage />
    </MemoryRouter>
  );
}

// Fill in the required fields to make the form submittable
function fillRequiredFields() {
  fireEvent.change(screen.getByPlaceholderText('e.g. m5.large'), {
    target: { value: 'm5.large' },
  });
  fireEvent.change(screen.getByPlaceholderText('e.g. ami-12345678'), {
    target: { value: 'ami-12345678' },
  });
  fireEvent.change(screen.getByPlaceholderText('e.g. subnet-abc123'), {
    target: { value: 'subnet-abc123' },
  });
}

function getLaunchButton(): HTMLElement {
  const buttons = screen.getAllByRole('button');
  const match = buttons.find((btn) => btn.textContent?.trim() === 'Launch');
  if (!match) throw new Error('Launch button not found');
  return match;
}

function getCancelButton(): HTMLElement {
  const buttons = screen.getAllByRole('button');
  const match = buttons.find((btn) => btn.textContent?.trim() === 'Cancel');
  if (!match) throw new Error('Cancel button not found');
  return match;
}

beforeEach(() => {
  jest.clearAllMocks();
  jest.useFakeTimers();
});

afterEach(() => {
  jest.useRealTimers();
});

// ─── Form rendering ───────────────────────────────────────────────────────────

describe('Form rendering', () => {
  test('renders required fields', () => {
    renderPage();
    expect(screen.getByText('Instance Type')).toBeInTheDocument();
    expect(screen.getByText('Image ID')).toBeInTheDocument();
    expect(screen.getByText('Subnet ID')).toBeInTheDocument();
    expect(screen.getByText('Min Count')).toBeInTheDocument();
    expect(screen.getByText('Max Count')).toBeInTheDocument();
  });

  test('renders optional fields', () => {
    renderPage();
    expect(screen.getByText('Security Group IDs')).toBeInTheDocument();
    expect(screen.getByText('User Data')).toBeInTheDocument();
    expect(screen.getByText('Placement Group ID')).toBeInTheDocument();
    expect(screen.getByText('Availability Zone')).toBeInTheDocument();
    expect(screen.getByText('Tags')).toBeInTheDocument();
  });

  test('renders Block Device Mappings section', () => {
    renderPage();
    expect(screen.getByText('Block Device Mappings')).toBeInTheDocument();
    expect(screen.getByText('Add block device')).toBeInTheDocument();
  });

  test('renders Launch and Cancel buttons', () => {
    renderPage();
    expect(getLaunchButton()).toBeInTheDocument();
    expect(getCancelButton()).toBeInTheDocument();
  });

  test('Min Count defaults to 1', () => {
    renderPage();
    // Find the Min Count input — it's a number input with default value 1
    const inputs = screen.getAllByRole('spinbutton');
    expect(inputs[0]).toHaveValue(1);
  });

  test('Max Count defaults to 1', () => {
    renderPage();
    const inputs = screen.getAllByRole('spinbutton');
    expect(inputs[1]).toHaveValue(1);
  });
});

// ─── Validation: Min Count ────────────────────────────────────────────────────

describe('Form validation — Min Count', () => {
  test('shows error when Min Count is 0', async () => {
    renderPage();

    const inputs = screen.getAllByRole('spinbutton');
    fireEvent.change(inputs[0], { target: { value: '0' } });

    fireEvent.click(getLaunchButton());

    await waitFor(() => {
      expect(screen.getByText('Min Count must be at least 1')).toBeInTheDocument();
    });

    expect(mockRunInstances).not.toHaveBeenCalled();
  });

  test('shows error when Min Count is negative', async () => {
    renderPage();

    const inputs = screen.getAllByRole('spinbutton');
    fireEvent.change(inputs[0], { target: { value: '-1' } });

    fireEvent.click(getLaunchButton());

    await waitFor(() => {
      expect(screen.getByText('Min Count must be at least 1')).toBeInTheDocument();
    });

    expect(mockRunInstances).not.toHaveBeenCalled();
  });

  test('does not show Min Count error when value is 1', async () => {
    mockRunInstances.mockResolvedValue(successResponse);
    renderPage();
    fillRequiredFields();

    fireEvent.click(getLaunchButton());

    await waitFor(() => {
      expect(mockRunInstances).toHaveBeenCalled();
    });

    expect(screen.queryByText('Min Count must be at least 1')).not.toBeInTheDocument();
  });
});

// ─── Validation: Max Count ────────────────────────────────────────────────────

describe('Form validation — Max Count', () => {
  test('shows error when Max Count is less than Min Count', async () => {
    renderPage();

    const inputs = screen.getAllByRole('spinbutton');
    fireEvent.change(inputs[0], { target: { value: '3' } });
    fireEvent.change(inputs[1], { target: { value: '2' } });

    fireEvent.click(getLaunchButton());

    await waitFor(() => {
      expect(
        screen.getByText('Max Count must be greater than or equal to Min Count')
      ).toBeInTheDocument();
    });

    expect(mockRunInstances).not.toHaveBeenCalled();
  });

  test('does not show Max Count error when Max Count equals Min Count', async () => {
    mockRunInstances.mockResolvedValue(successResponse);
    renderPage();
    fillRequiredFields();

    const inputs = screen.getAllByRole('spinbutton');
    fireEvent.change(inputs[0], { target: { value: '2' } });
    fireEvent.change(inputs[1], { target: { value: '2' } });

    fireEvent.click(getLaunchButton());

    await waitFor(() => {
      expect(mockRunInstances).toHaveBeenCalled();
    });

    expect(
      screen.queryByText('Max Count must be greater than or equal to Min Count')
    ).not.toBeInTheDocument();
  });

  test('does not show Max Count error when Max Count is greater than Min Count', async () => {
    mockRunInstances.mockResolvedValue(successResponse);
    renderPage();
    fillRequiredFields();

    const inputs = screen.getAllByRole('spinbutton');
    fireEvent.change(inputs[0], { target: { value: '1' } });
    fireEvent.change(inputs[1], { target: { value: '5' } });

    fireEvent.click(getLaunchButton());

    await waitFor(() => {
      expect(mockRunInstances).toHaveBeenCalled();
    });

    expect(
      screen.queryByText('Max Count must be greater than or equal to Min Count')
    ).not.toBeInTheDocument();
  });
});

// ─── Successful submission ────────────────────────────────────────────────────

describe('Successful form submission', () => {
  test('calls runInstances with correct required fields', async () => {
    mockRunInstances.mockResolvedValue(successResponse);
    renderPage();
    fillRequiredFields();

    fireEvent.click(getLaunchButton());

    await waitFor(() => {
      expect(mockRunInstances).toHaveBeenCalledWith(
        expect.objectContaining({
          InstanceTypeId: 'm5.large',
          ImageId: 'ami-12345678',
          SubnetId: 'subnet-abc123',
          MinCount: 1,
          MaxCount: 1,
        })
      );
    });
  });

  test('shows Flashbar with created instance IDs on success', async () => {
    mockRunInstances.mockResolvedValue(successResponse);
    renderPage();
    fillRequiredFields();

    fireEvent.click(getLaunchButton());

    await waitFor(() => {
      expect(
        screen.getByText('Instances launched successfully: i-abc123, i-def456')
      ).toBeInTheDocument();
    });
  });

  test('navigates to /compute after success', async () => {
    mockRunInstances.mockResolvedValue(successResponse);
    renderPage();
    fillRequiredFields();

    fireEvent.click(getLaunchButton());

    await waitFor(() => {
      expect(screen.getByText('Instances launched successfully: i-abc123, i-def456')).toBeInTheDocument();
    });

    // Advance the 2-second timer that triggers navigation
    jest.advanceTimersByTime(2000);

    expect(mockNavigate).toHaveBeenCalledWith('/compute');
  });
});

// ─── Error handling ───────────────────────────────────────────────────────────

describe('Error handling', () => {
  test('shows ErrorAlert when API returns error', async () => {
    mockRunInstances.mockRejectedValue(new Error('Internal server error'));
    renderPage();
    fillRequiredFields();

    fireEvent.click(getLaunchButton());

    await waitFor(() => {
      expect(screen.getByText('Internal server error')).toBeInTheDocument();
    });
  });

  test('does not clear form fields when API returns error', async () => {
    mockRunInstances.mockRejectedValue(new Error('API error'));
    renderPage();
    fillRequiredFields();

    fireEvent.click(getLaunchButton());

    await waitFor(() => {
      expect(screen.getByText('API error')).toBeInTheDocument();
    });

    // Form fields should still have their values
    expect(screen.getByPlaceholderText('e.g. m5.large')).toHaveValue('m5.large');
    expect(screen.getByPlaceholderText('e.g. ami-12345678')).toHaveValue('ami-12345678');
    expect(screen.getByPlaceholderText('e.g. subnet-abc123')).toHaveValue('subnet-abc123');
  });

  test('does not navigate when API returns error', async () => {
    mockRunInstances.mockRejectedValue(new Error('API error'));
    renderPage();
    fillRequiredFields();

    fireEvent.click(getLaunchButton());

    await waitFor(() => {
      expect(screen.getByText('API error')).toBeInTheDocument();
    });

    expect(mockNavigate).not.toHaveBeenCalled();
  });

  test('does not show success Flashbar when API returns error', async () => {
    mockRunInstances.mockRejectedValue(new Error('API error'));
    renderPage();
    fillRequiredFields();

    fireEvent.click(getLaunchButton());

    await waitFor(() => {
      expect(screen.getByText('API error')).toBeInTheDocument();
    });

    expect(screen.queryByText(/Instances launched successfully/)).not.toBeInTheDocument();
  });
});

// ─── Cancel button ────────────────────────────────────────────────────────────

describe('Cancel button', () => {
  test('navigates to /compute when Cancel is clicked', () => {
    renderPage();
    fireEvent.click(getCancelButton());
    expect(mockNavigate).toHaveBeenCalledWith('/compute');
  });

  test('does not call runInstances when Cancel is clicked', () => {
    renderPage();
    fireEvent.click(getCancelButton());
    expect(mockRunInstances).not.toHaveBeenCalled();
  });
});
