import { copyText } from './copy-text'

function setClipboard(clipboard: Partial<Clipboard> | undefined) {
  Object.defineProperty(navigator, 'clipboard', { value: clipboard, configurable: true })
}

/** jsdom has no execCommand. This one fires the copy event like a browser does, and returns what was copied. */
function setExecCommand(works: boolean) {
  const copied: string[] = []
  const execCommand = () => {
    if (!works) return false
    const event = new Event('copy', { bubbles: true, cancelable: true })
    Object.defineProperty(event, 'clipboardData', { value: { setData: (_: string, text: string) => copied.push(text) } })
    document.body.dispatchEvent(event)
    return true
  }
  Object.defineProperty(document, 'execCommand', { value: execCommand, configurable: true })
  return copied
}

describe('copyText', () => {
  afterEach(() => { setClipboard(undefined) })

  it('uses the clipboard API when the browser has it', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined)
    setClipboard({ writeText })
    const copied = setExecCommand(true)

    expect(await copyText('yip_123')).toBe(true)
    expect(writeText).toHaveBeenCalledWith('yip_123')
    expect(copied).toEqual([])
  })

  it('still copies on plain http, where there is no clipboard API', async () => {
    setClipboard(undefined)
    const copied = setExecCommand(true)

    expect(await copyText('yip_123')).toBe(true)
    expect(copied).toEqual(['yip_123'])
    expect(document.body.textContent).toBe('')
  })

  it('still copies when the browser refuses access to the clipboard', async () => {
    setClipboard({ writeText: vi.fn().mockRejectedValue(new Error('NotAllowedError')) })
    const copied = setExecCommand(true)

    expect(await copyText('yip_123')).toBe(true)
    expect(copied).toEqual(['yip_123'])
  })

  it('returns false when nothing was copied', async () => {
    setClipboard(undefined)
    setExecCommand(false)

    expect(await copyText('yip_123')).toBe(false)
    expect(document.body.textContent).toBe('')
  })
})
