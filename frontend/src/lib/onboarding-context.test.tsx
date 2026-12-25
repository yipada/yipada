import { renderHook, act } from '@testing-library/react'
import {
  OnboardingProvider,
  useOnboarding,
  dismissOnboarding,
  isOnboardingDismissed,
  clearOnboardingState,
} from './onboarding-context'

function wrapper({ children }: { children: React.ReactNode }) {
  return <OnboardingProvider>{children}</OnboardingProvider>
}

beforeEach(() => {
  localStorage.clear()
})

describe('OnboardingProvider', () => {
  it('starts at setup step', () => {
    const { result } = renderHook(() => useOnboarding(), { wrapper })
    expect(result.current.state.currentStep).toBe('setup')
  })

  it('setStep transitions to specified step', () => {
    const { result } = renderHook(() => useOnboarding(), { wrapper })
    act(() => result.current.setStep('setup'))
    expect(result.current.state.currentStep).toBe('setup')
  })

  it('setOrganization updates state', () => {
    const { result } = renderHook(() => useOnboarding(), { wrapper })
    act(() => result.current.setOrganization(42, 'My Org'))
    expect(result.current.state.organizationId).toBe(42)
    expect(result.current.state.organizationName).toBe('My Org')
  })

  it('setProject updates state', () => {
    const { result } = renderHook(() => useOnboarding(), { wrapper })
    act(() => result.current.setProject(7, 'My Project'))
    expect(result.current.state.projectId).toBe(7)
    expect(result.current.state.projectName).toBe('My Project')
  })

  it('setFlag updates state', () => {
    const { result } = renderHook(() => useOnboarding(), { wrapper })
    act(() => result.current.setFlag(1, 'my-flag'))
    expect(result.current.state.flagId).toBe(1)
    expect(result.current.state.flagKey).toBe('my-flag')
  })

  it('setApiKey updates state', () => {
    const { result } = renderHook(() => useOnboarding(), { wrapper })
    act(() => result.current.setApiKey('sdk-key-123'))
    expect(result.current.state.apiKey).toBe('sdk-key-123')
  })

  describe('canGoBack', () => {
    it('is false on first step', () => {
      const { result } = renderHook(() => useOnboarding(), { wrapper })
      expect(result.current.canGoBack).toBe(false)
    })

    it('is true on subsequent steps', () => {
      const { result } = renderHook(() => useOnboarding(), { wrapper })
      act(() => result.current.setStep('flag'))
      expect(result.current.canGoBack).toBe(true)
    })

    it('is false on success step', () => {
      const { result } = renderHook(() => useOnboarding(), { wrapper })
      act(() => result.current.setStep('success'))
      expect(result.current.canGoBack).toBe(false)
    })
  })

  it('goBack moves to previous step', () => {
    const { result } = renderHook(() => useOnboarding(), { wrapper })
    act(() => result.current.setStep('flag'))
    act(() => result.current.goBack())
    expect(result.current.state.currentStep).toBe('setup')
  })

  it('reset clears state back to initial', () => {
    const { result } = renderHook(() => useOnboarding(), { wrapper })
    act(() => {
      result.current.setOrganization(1, 'Org')
      result.current.setStep('sdk')
    })
    act(() => result.current.reset())
    expect(result.current.state.currentStep).toBe('setup')
    expect(result.current.state.organizationId).toBeUndefined()
  })

  it('persists state via localStorage', () => {
    const { result, unmount } = renderHook(() => useOnboarding(), { wrapper })
    act(() => result.current.setStep('flag'))
    unmount()

    // Re-mount: should load from localStorage
    const { result: result2 } = renderHook(() => useOnboarding(), { wrapper })
    expect(result2.current.state.currentStep).toBe('flag')
  })
})

describe('dismissOnboarding / isOnboardingDismissed', () => {
  it('round-trips dismiss flag', () => {
    expect(isOnboardingDismissed()).toBe(false)
    dismissOnboarding()
    expect(isOnboardingDismissed()).toBe(true)
  })

  it('clearOnboardingState clears dismiss flag', () => {
    dismissOnboarding()
    clearOnboardingState()
    expect(isOnboardingDismissed()).toBe(false)
  })
})
