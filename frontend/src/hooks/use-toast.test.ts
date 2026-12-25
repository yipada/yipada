import { reducer } from './use-toast'

type ToasterToast = { id: string; open?: boolean; title?: string }
type State = { toasts: ToasterToast[] }

const makeToast = (id: string, extra: Partial<ToasterToast> = {}): ToasterToast => ({
  id,
  open: true,
  ...extra,
})

describe('use-toast reducer', () => {
  describe('ADD_TOAST', () => {
    it('adds toast to front of list', () => {
      const state: State = { toasts: [makeToast('1')] }
      const result = reducer(state, { type: 'ADD_TOAST', toast: makeToast('2') })
      expect(result.toasts[0].id).toBe('2')
    })

    it('respects TOAST_LIMIT of 1', () => {
      const state: State = { toasts: [] }
      const s1 = reducer(state, { type: 'ADD_TOAST', toast: makeToast('1') })
      const s2 = reducer(s1, { type: 'ADD_TOAST', toast: makeToast('2') })
      expect(s2.toasts).toHaveLength(1)
      expect(s2.toasts[0].id).toBe('2')
    })
  })

  describe('UPDATE_TOAST', () => {
    it('merges props by id', () => {
      const state: State = { toasts: [makeToast('1', { title: 'old' })] }
      const result = reducer(state, {
        type: 'UPDATE_TOAST',
        toast: { id: '1', title: 'new' },
      })
      expect(result.toasts[0].title).toBe('new')
    })

    it('is a no-op for unknown id', () => {
      const state: State = { toasts: [makeToast('1', { title: 'old' })] }
      const result = reducer(state, {
        type: 'UPDATE_TOAST',
        toast: { id: 'unknown', title: 'new' },
      })
      expect(result.toasts[0].title).toBe('old')
    })
  })

  describe('DISMISS_TOAST', () => {
    it('sets open=false for specific toast', () => {
      const state: State = { toasts: [makeToast('1')] }
      const result = reducer(state, { type: 'DISMISS_TOAST', toastId: '1' })
      expect(result.toasts[0].open).toBe(false)
    })

    it('sets all open=false when no id', () => {
      const state: State = { toasts: [makeToast('1')] }
      const result = reducer(state, { type: 'DISMISS_TOAST' })
      expect(result.toasts.every((t) => t.open === false)).toBe(true)
    })
  })

  describe('REMOVE_TOAST', () => {
    it('removes specific toast', () => {
      const state: State = { toasts: [makeToast('1'), makeToast('2')] }
      const result = reducer(state, { type: 'REMOVE_TOAST', toastId: '1' })
      expect(result.toasts).toHaveLength(1)
      expect(result.toasts[0].id).toBe('2')
    })

    it('removes all toasts when no id', () => {
      const state: State = { toasts: [makeToast('1'), makeToast('2')] }
      const result = reducer(state, { type: 'REMOVE_TOAST' })
      expect(result.toasts).toHaveLength(0)
    })
  })
})
