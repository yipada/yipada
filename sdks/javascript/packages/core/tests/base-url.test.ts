import { describe, it, expect } from 'vitest';
import { normalizeBaseUrl } from '../src/base-url';

describe('normalizeBaseUrl', () => {
  it.each([undefined, '', '   '])('rejects a missing URL (%j)', (url) => {
    expect(() => normalizeBaseUrl(url)).toThrow('baseUrl is required');
  });

  it.each(['yipada.example.com', 'ftp://yipada.example.com', 'https://'])('rejects %s', (url) => {
    expect(() => normalizeBaseUrl(url)).toThrow('must start with http:// or https://');
  });

  it('removes trailing slashes and keeps a path', () => {
    expect(normalizeBaseUrl('http://localhost:3000')).toBe('http://localhost:3000');
    expect(normalizeBaseUrl('https://example.com/yipada//')).toBe('https://example.com/yipada');
  });
});
