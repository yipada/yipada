import { generateColorFromName, getDisplayColor, getInitials, COLOR_PALETTE } from './color-utils'

describe('generateColorFromName', () => {
  it('returns consistent color for the same input', () => {
    const color1 = generateColorFromName('my-project')
    const color2 = generateColorFromName('my-project')
    expect(color1).toBe(color2)
  })

  it('returns different colors for different inputs', () => {
    const color1 = generateColorFromName('project-alpha')
    const color2 = generateColorFromName('project-beta')
    expect(color1).not.toBe(color2)
  })

  it('returns a color from the palette', () => {
    const color = generateColorFromName('some-project')
    expect(COLOR_PALETTE as readonly string[]).toContain(color)
  })

  it('handles empty string', () => {
    const color = generateColorFromName('')
    expect(COLOR_PALETTE as readonly string[]).toContain(color)
  })
})

describe('getDisplayColor', () => {
  it('returns userColor when provided', () => {
    expect(getDisplayColor('my-project', '#ff0000')).toBe('#ff0000')
  })

  it('falls back to generated color when userColor is null', () => {
    const result = getDisplayColor('my-project', null)
    expect(result).toBe(generateColorFromName('my-project'))
  })

  it('falls back to generated color when userColor is undefined', () => {
    const result = getDisplayColor('my-project')
    expect(result).toBe(generateColorFromName('my-project'))
  })
})

describe('getInitials', () => {
  it('returns first 2 chars uppercased for single word', () => {
    expect(getInitials('alpha')).toBe('AL')
  })

  it('returns first char of each word for two words', () => {
    expect(getInitials('My Project')).toBe('MP')
  })

  it('uses first two words for multiple words', () => {
    expect(getInitials('A Big Cool Project')).toBe('AB')
  })

  it('handles leading/trailing whitespace', () => {
    expect(getInitials('  hello world  ')).toBe('HW')
  })
})
