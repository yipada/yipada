import userEvent from '@testing-library/user-event'
import { render, screen, waitFor, within } from '@/test/test-utils'
import { ProjectWebhookEditorPage } from './ProjectWebhookEditorPage'
import type { Environment, ProjectWebhook } from '@/api/types'

const { toastMock } = vi.hoisted(() => ({
  toastMock: vi.fn(),
}))

vi.mock('@/api/webhooks', () => ({
  abortProjectWebhookSecretRotation: vi.fn(),
  completeProjectWebhookSecretRotation: vi.fn(),
  createProjectWebhook: vi.fn(),
  getProjectWebhookSecret: vi.fn(),
  getProjectWebhook: vi.fn(),
  rotateProjectWebhookSecret: vi.fn(),
  testProjectWebhook: vi.fn(),
  testProjectWebhookDraft: vi.fn(),
  updateProjectWebhook: vi.fn(),
}))

vi.mock('@/hooks/use-toast', () => ({
  useToast: () => ({ toast: toastMock }),
}))

import {
  abortProjectWebhookSecretRotation,
  completeProjectWebhookSecretRotation,
  createProjectWebhook,
  getProjectWebhookSecret,
  getProjectWebhook,
  rotateProjectWebhookSecret,
  testProjectWebhook,
  testProjectWebhookDraft,
  updateProjectWebhook,
} from '@/api/webhooks'

const mockAbortProjectWebhookSecretRotation = vi.mocked(abortProjectWebhookSecretRotation)
const mockCompleteProjectWebhookSecretRotation = vi.mocked(completeProjectWebhookSecretRotation)
const mockCreateProjectWebhook = vi.mocked(createProjectWebhook)
const mockGetProjectWebhookSecret = vi.mocked(getProjectWebhookSecret)
const mockGetProjectWebhook = vi.mocked(getProjectWebhook)
const mockRotateProjectWebhookSecret = vi.mocked(rotateProjectWebhookSecret)
const mockTestProjectWebhook = vi.mocked(testProjectWebhook)
const mockTestProjectWebhookDraft = vi.mocked(testProjectWebhookDraft)
const mockUpdateProjectWebhook = vi.mocked(updateProjectWebhook)

const testEnvironment: Environment = {
  id: 1,
  data: {
    name: 'Development',
    color: '#12b76a',
    sortOrder: 0,
  },
}

const testWebhook: ProjectWebhook = {
  id: 42,
  name: 'Build Notifier',
  url: 'https://example.test/webhook',
  headers: {
    Authorization: 'Bearer token',
  },
  eventTypes: ['flag.created', 'flag.updated'],
  enabled: true,
  disabledBySystem: false,
  timeoutMs: 5000,
  maxAttempts: 8,
}

describe('ProjectWebhookEditorPage', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockAbortProjectWebhookSecretRotation.mockResolvedValue({ success: true })
    mockCompleteProjectWebhookSecretRotation.mockResolvedValue({ success: true })
    mockCreateProjectWebhook.mockResolvedValue(testWebhook)
    mockGetProjectWebhookSecret.mockResolvedValue({ signingSecret: 'secret-value', rotation: undefined })
    mockGetProjectWebhook.mockResolvedValue(testWebhook)
    mockRotateProjectWebhookSecret.mockResolvedValue({
      signingSecret: 'whsec_rotated',
      rotation: { oldSecretValidUntil: '2099-01-01T00:00:00Z' },
    })
    mockTestProjectWebhook.mockResolvedValue({
      success: true,
      result: 'success',
      message: 'Delivery succeeded',
      statusCode: 200,
    })
    mockTestProjectWebhookDraft.mockResolvedValue({
      success: true,
      result: 'success',
      message: 'Delivery succeeded',
      statusCode: 200,
    })
    mockUpdateProjectWebhook.mockResolvedValue()
  })

  it('creates a webhook without client-provided signing secret', async () => {
    const user = userEvent.setup()

    render(
      <ProjectWebhookEditorPage
        orgId={1}
        projectId={2}
        environments={[testEnvironment]}
        canManageWebhooks={true}
        mode="create"
      />
    )

    await user.type(screen.getByLabelText('Name'), 'My Webhook')
    await user.type(screen.getByLabelText('Destination URL'), 'https://example.test/new')
    await user.click(screen.getByRole('button', { name: 'Create webhook' }))

    await waitFor(() => {
      expect(mockCreateProjectWebhook).toHaveBeenCalledTimes(1)
    })

    expect(mockCreateProjectWebhook).toHaveBeenCalledWith(
      1,
      2,
      expect.objectContaining({
        name: 'My Webhook',
        url: 'https://example.test/new',
      })
    )
  })

  it('rotates secret for an existing webhook', async () => {
    const user = userEvent.setup()

    render(
      <ProjectWebhookEditorPage
        orgId={1}
        projectId={2}
        webhookId={42}
        environments={[testEnvironment]}
        canManageWebhooks={true}
        mode="edit"
      />
    )

    await screen.findByLabelText('Name')
    await user.click(screen.getByRole('button', { name: 'Rotate Secret' }))

    // Confirm rotation in the dialog
    const dialog = await screen.findByRole('dialog')
    await user.click(within(dialog).getByRole('button', { name: 'Rotate' }))

    await waitFor(() => {
      expect(mockRotateProjectWebhookSecret).toHaveBeenCalledTimes(1)
    })

    expect(mockRotateProjectWebhookSecret).toHaveBeenCalledWith(1, 2, 42, { leewayHours: 24 })
    expect(await screen.findByRole('button', { name: 'Revoke Immediately' })).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Show secret' }))
    expect(screen.getByText('whsec_rotated')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Abort Rotation' })).toBeInTheDocument()
  })

  it('reveals existing secret for an existing webhook before rotation', async () => {
    const user = userEvent.setup()

    render(
      <ProjectWebhookEditorPage
        orgId={1}
        projectId={2}
        webhookId={42}
        environments={[testEnvironment]}
        canManageWebhooks={true}
        mode="edit"
      />
    )

    await screen.findByLabelText('Name')
    await waitFor(() => {
      expect(mockGetProjectWebhookSecret).toHaveBeenCalledWith(1, 2, 42)
    })

    await user.click(screen.getByRole('button', { name: 'Show secret' }))
    expect(screen.getByText('secret-value')).toBeInTheDocument()
  })

  it('shows auto-disable reason when webhook is system disabled', async () => {
    mockGetProjectWebhook.mockResolvedValue({
      ...testWebhook,
      enabled: false,
      disabledBySystem: true,
      disabledReason: 'auto_disabled.permanent_client_error.http_401',
      disabledAt: '2026-02-20T08:00:00Z',
    })

    render(
      <ProjectWebhookEditorPage
        orgId={1}
        projectId={2}
        webhookId={42}
        environments={[testEnvironment]}
        canManageWebhooks={true}
        mode="edit"
      />
    )

    expect(await screen.findByText(/Auto-disabled after repeated permanent HTTP 401 failures\./)).toBeInTheDocument()
  })

  it('completes and aborts rotation when rotation is in progress', async () => {
    const user = userEvent.setup()
    mockGetProjectWebhookSecret.mockResolvedValue({
      signingSecret: 'secret-value',
      rotation: { oldSecretValidUntil: '2099-01-01T00:00:00Z' },
    })

    render(
      <ProjectWebhookEditorPage
        orgId={1}
        projectId={2}
        webhookId={42}
        environments={[testEnvironment]}
        canManageWebhooks={true}
        mode="edit"
      />
    )

    await screen.findByLabelText('Name')
    await screen.findByRole('button', { name: 'Revoke Immediately' })
    await user.click(screen.getByRole('button', { name: 'Revoke Immediately' }))

    // Confirm revocation in dialog
    const revokeDialog = await screen.findByRole('dialog')
    await user.click(within(revokeDialog).getByRole('button', { name: 'Revoke' }))

    await waitFor(() => {
      expect(mockCompleteProjectWebhookSecretRotation).toHaveBeenCalledWith(1, 2, 42)
    })

    await user.click(screen.getByRole('button', { name: 'Abort Rotation' }))

    // Confirm abort in dialog
    const abortDialog = await screen.findByRole('dialog')
    await user.click(within(abortDialog).getByRole('button', { name: 'Abort rotation' }))

    await waitFor(() => {
      expect(mockAbortProjectWebhookSecretRotation).toHaveBeenCalledWith(1, 2, 42)
    })
  })

  it('sends test event for an existing webhook', async () => {
    const user = userEvent.setup()

    render(
      <ProjectWebhookEditorPage
        orgId={1}
        projectId={2}
        webhookId={42}
        environments={[testEnvironment]}
        canManageWebhooks={true}
        mode="edit"
      />
    )

    await screen.findByLabelText('Name')
    await user.click(screen.getByRole('button', { name: 'Send Ping' }))

    await waitFor(() => {
      expect(mockTestProjectWebhook).toHaveBeenCalledTimes(1)
    })

    expect(mockTestProjectWebhook).toHaveBeenCalledWith(1, 2, 42)
    const testConsole = screen.getByRole('status')
    await waitFor(() => {
      expect(testConsole).toHaveTextContent(/OK \(status=200, latency=\d+ms\)/i)
    })
  })

  it('shows save-and-send dialog and allows cancel for dirty existing webhook', async () => {
    const user = userEvent.setup()

    render(
      <ProjectWebhookEditorPage
        orgId={1}
        projectId={2}
        webhookId={42}
        environments={[testEnvironment]}
        canManageWebhooks={true}
        mode="edit"
      />
    )

    const nameInput = await screen.findByLabelText('Name')
    await user.type(nameInput, ' updated')
    await user.click(screen.getByRole('button', { name: 'Send Ping' }))

    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByText('Unsaved changes')).toBeInTheDocument()
    expect(within(dialog).getByText('Save your changes before sending a test event?')).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }))

    expect(mockTestProjectWebhook).not.toHaveBeenCalled()
    expect(mockUpdateProjectWebhook).not.toHaveBeenCalled()
  })

  it('saves and sends test event for dirty existing webhook when confirmed', async () => {
    const user = userEvent.setup()

    render(
      <ProjectWebhookEditorPage
        orgId={1}
        projectId={2}
        webhookId={42}
        environments={[testEnvironment]}
        canManageWebhooks={true}
        mode="edit"
      />
    )

    const nameInput = await screen.findByLabelText('Name')
    await user.type(nameInput, ' updated')
    await user.click(screen.getByRole('button', { name: 'Send Ping' }))
    const dialog = await screen.findByRole('dialog')
    await user.click(within(dialog).getByRole('button', { name: 'Save and send' }))

    await waitFor(() => {
      expect(mockUpdateProjectWebhook).toHaveBeenCalledTimes(1)
    })

    await waitFor(() => {
      expect(mockTestProjectWebhook).toHaveBeenCalledTimes(1)
    })
  })

  it('sends test event from create form using unsaved url', async () => {
    const user = userEvent.setup()

    render(
      <ProjectWebhookEditorPage
        orgId={1}
        projectId={2}
        environments={[testEnvironment]}
        canManageWebhooks={true}
        mode="create"
      />
    )

    await user.type(screen.getByLabelText('Destination URL'), 'https://example.test/draft-test')
    await user.click(screen.getByRole('button', { name: 'Send Ping' }))

    await waitFor(() => {
      expect(mockTestProjectWebhookDraft).toHaveBeenCalledTimes(1)
    })

    expect(mockTestProjectWebhookDraft).toHaveBeenCalledWith(
      1,
      2,
      expect.objectContaining({
        url: 'https://example.test/draft-test',
        timeoutMs: 5000,
      })
    )
  })

  it('updates an existing webhook', async () => {
    const user = userEvent.setup()

    render(
      <ProjectWebhookEditorPage
        orgId={1}
        projectId={2}
        webhookId={42}
        environments={[testEnvironment]}
        canManageWebhooks={true}
        mode="edit"
      />
    )

    const nameInput = await screen.findByLabelText('Name')
    await user.clear(nameInput)
    await user.type(nameInput, 'Build Notifier Updated')
    await user.click(screen.getByRole('button', { name: 'Save changes' }))

    await waitFor(() => {
      expect(mockUpdateProjectWebhook).toHaveBeenCalledTimes(1)
    })

    expect(mockUpdateProjectWebhook).toHaveBeenCalledWith(
      1,
      2,
      42,
      expect.objectContaining({
        name: 'Build Notifier Updated',
      })
    )
  })
})
