import userEvent from '@testing-library/user-event'
import { render, screen, waitFor } from '@/test/test-utils'
import { ProjectWebhookCreateDialog } from './ProjectWebhookCreateDialog'
import { WEBHOOK_EVENT_TYPES } from './webhook-event-types'
import type { Environment, ProjectWebhook } from '@/api/types'

const { navigateMock, toastMock } = vi.hoisted(() => ({
  navigateMock: vi.fn(),
  toastMock: vi.fn(),
}))

vi.mock('react-router-dom', async () => {
  const actual = await vi.importActual<typeof import('react-router-dom')>('react-router-dom')
  return {
    ...actual,
    useNavigate: () => navigateMock,
  }
})

vi.mock('@/api/webhooks', () => ({
  createProjectWebhook: vi.fn(),
}))

vi.mock('@/hooks/use-toast', () => ({
  useToast: () => ({ toast: toastMock }),
}))

import { createProjectWebhook } from '@/api/webhooks'

const mockCreateProjectWebhook = vi.mocked(createProjectWebhook)

const testEnvironment: Environment = {
  id: 1,
  data: {
    name: 'Development',
    color: '#12b76a',
    sortOrder: 0,
  },
}

const createdWebhook: ProjectWebhook = {
  id: 42,
  name: 'Build Notifier',
  url: 'https://example.test/webhook',
  headers: {},
  eventTypes: WEBHOOK_EVENT_TYPES.map((eventType) => eventType.value),
  enabled: true,
  disabledBySystem: false,
  timeoutMs: 5000,
}

describe('ProjectWebhookCreateDialog', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockCreateProjectWebhook.mockResolvedValue(createdWebhook)
  })

  it('creates a webhook from the lightweight form and redirects to edit page', async () => {
    const user = userEvent.setup()

    render(
      <ProjectWebhookCreateDialog
        orgId={1}
        projectId={2}
        environments={[testEnvironment]}
        canManageWebhooks={true}
        trigger={<button type="button">Open create webhook</button>}
      />
    )

    await user.click(screen.getByRole('button', { name: 'Open create webhook' }))

    await screen.findByRole('dialog')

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
        eventTypes: WEBHOOK_EVENT_TYPES.map((eventType) => eventType.value),
        timeoutMs: 5000,
        enabled: true,
      })
    )

    expect(navigateMock).toHaveBeenCalledWith('/orgs/1/projects/2/integrations/webhooks/42/edit')
  })

  it('requires at least one event before submitting', async () => {
    const user = userEvent.setup()

    render(
      <ProjectWebhookCreateDialog
        orgId={1}
        projectId={2}
        environments={[testEnvironment]}
        canManageWebhooks={true}
        trigger={<button type="button">Open create webhook</button>}
      />
    )

    await user.click(screen.getByRole('button', { name: 'Open create webhook' }))
    await screen.findByRole('dialog')

    await user.type(screen.getByLabelText('Name'), 'My Webhook')
    await user.type(screen.getByLabelText('Destination URL'), 'https://example.test/new')
    await user.click(screen.getByRole('button', { name: 'Clear all event types' }))
    await user.click(screen.getByRole('button', { name: 'Create webhook' }))

    expect(await screen.findByText('Select at least one event.')).toBeInTheDocument()
    expect(mockCreateProjectWebhook).not.toHaveBeenCalled()
  })
})
