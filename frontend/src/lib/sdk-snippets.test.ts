import { getSnippets, type SdkLanguage } from './sdk-snippets'

const languages: SdkLanguage[] = ['javascript', 'python', 'go', 'java']

describe('getSnippets', () => {
  const snippets = getSnippets('test-api-key-123', 'my-feature')

  it.each(languages)('returns snippets for %s', (lang) => {
    const s = snippets[lang]
    expect(s).toBeDefined()
    expect(s.install).toBeTruthy()
    expect(s.initialize).toBeTruthy()
    expect(s.evaluate).toBeTruthy()
  })

  it.each(languages)('interpolates API key into %s initialize snippet', (lang) => {
    expect(snippets[lang].initialize).toContain('test-api-key-123')
  })

  it.each(languages)('interpolates flag key into %s evaluate snippet', (lang) => {
    expect(snippets[lang].evaluate).toContain('my-feature')
  })
})
