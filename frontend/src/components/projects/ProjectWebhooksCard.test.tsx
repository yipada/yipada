import userEvent from '@testing-library/user-event'
import { render, screen, waitFor, within } from '@/test/test-utils'
import { ProjectWebhooksCard } from './ProjectWebhooksCard'
import type { Environment, ProjectWebhook } from '@/api/types'

const { toastMock } = vi.hoisted(() => ({
  toastMock: vi.fn(),
}))

vi.mock('@/api/webhooks', () => ({
  listProjectWebhooks: vi.fn(),
  deleteProjectWebhook: vi.fn(),
}))

vi.mock('@/hooks/use-toast', () => ({
  useToast: () => ({ toast: toastMock }),
}))

import {
  deleteProjectWebhook,
  listProjectWebhooks,
} from '@/api/webhooks'

const mockListProjectWebhooks = vi.mocked(listProjectWebhooks)
const mockDeleteProjectWebhook = vi.mocked(deleteProjectWebhook)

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

const disabledWebhook: ProjectWebhook = {
  ...testWebhook,
  id: 43,
  name: 'Audit Stream',
  enabled: false,
  eventTypes: ['flag.deleted'],
}

const autoDisabledWebhook: ProjectWebhook = {
  ...testWebhook,
  id: 44,
  name: 'Deploy Hook',
  enabled: false,
  disabledBySystem: true,
  disabledReason: 'auto_disabled.permanent_client_error.http_401',
  disabledAt: '2026-02-20T08:00:00Z',
  eventTypes: ['flag.updated'],
}

describe('ProjectWebhooksCard', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockListProjectWebhooks.mockResolvedValue([])
    mockDeleteProjectWebhook.mockResolvedValue()
  })

  function renderCard() {
    return render(
      <ProjectWebhooksCard
        orgId={1}
        projectId={2}
        environments={[testEnvironment]}
        canManageWebhooks={true}
      />
    )
  }

  it('renders create and edit navigation links', async () => {
    mockListProjectWebhooks.mockResolvedValue([testWebhook])
    renderCard()

    const createLink = await screen.findByRole('link', { name: /create webhook/i })
    expect(createLink).toHaveAttribute('href', '/orgs/1/projects/2/integrations/webhooks/new')

    await screen.findByText('Build Notifier')
    const editLink = screen.getByRole('link', { name: /edit/i })
    expect(editLink).toHaveAttribute('href', '/orgs/1/projects/2/integrations/webhooks/42/edit')
  })

  it('shows empty state when no webhooks are configured', async () => {
    renderCard()

    expect(await screen.findByText('No webhooks configured')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /create webhook/i })).toBeInTheDocument()
  })

  it('shows event count and status colors', async () => {
    mockListProjectWebhooks.mockResolvedValue([testWebhook, disabledWebhook, autoDisabledWebhook])
    renderCard()

    expect(await screen.findByRole('columnheader', { name: 'Listening to' })).toBeInTheDocument()
    const twoEvents = screen.getByText('2 events')
    const oneEventDeleted = screen.getByText('1 event', { selector: 'span[title="flag.deleted"]' })
    const oneEventUpdated = screen.getByText('1 event', { selector: 'span[title="flag.updated"]' })
    expect(twoEvents).toBeInTheDocument()
    expect(oneEventDeleted).toBeInTheDocument()
    expect(oneEventUpdated).toBeInTheDocument()
    expect(twoEvents).toHaveAttribute('title', 'flag.created\nflag.updated')
    expect(oneEventDeleted).toHaveAttribute('title', 'flag.deleted')

    const enabledBadge = screen.getByText('Enabled')
    const disabledBadge = screen.getByText('Disabled')
    const autoDisabledBadge = screen.getByText('Auto-disabled')

    expect(enabledBadge.className).toContain('bg-success/20')
    expect(disabledBadge.className).toContain('bg-secondary')
    expect(autoDisabledBadge.className).toContain('bg-destructive')
    expect(screen.getByText(/Auto-disabled after repeated permanent HTTP 401 failures\./)).toBeInTheDocument()
  })

  it('deletes a webhook after typed confirmation', async () => {
    const user = userEvent.setup()
    mockListProjectWebhooks.mockResolvedValue([testWebhook])
    renderCard()

    await screen.findByText('Build Notifier')
    await user.click(screen.getByRole('button', { name: 'Delete' }))

    const dialog = screen.getByRole('dialog')
    const confirmInput = within(dialog).getByPlaceholderText('Build Notifier')
    await user.type(confirmInput, 'Build Notifier')
    await user.click(within(dialog).getByRole('button', { name: 'Delete' }))

    await waitFor(() => {
      expect(mockDeleteProjectWebhook).toHaveBeenCalledTimes(1)
    })

    expect(mockDeleteProjectWebhook).toHaveBeenCalledWith(1, 2, 42)
  })
})
