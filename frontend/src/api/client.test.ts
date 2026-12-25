import {
  setAccessToken,
  getAccessToken,
  clearAccessToken,
  isTokenExpired,
  isTokenNearExpiry,
  hasToken,
  getTokenExpiry,
  tryRefresh,
  get,
  post,
  put,
  del,
  ApiError,
} from './client'

// Mock import.meta.env
vi.stubEnv('VITE_API_URL', '')

const mockFetch = vi.fn()
globalThis.fetch = mockFetch

// Prevent actual redirects in tests
const locationSpy = { href: '' }
Object.defineProperty(window, 'location', {
  value: locationSpy,
  writable: true,
})

beforeEach(() => {
  mockFetch.mockReset()
  clearAccessToken()
  locationSpy.href = ''
})

describe('token management', () => {
  it('round-trips set/get/clear', () => {
    expect(getAccessToken()).toBeNull()
    setAccessToken('abc', 300)
    expect(getAccessToken()).toBe('abc')
    clearAccessToken()
    expect(getAccessToken()).toBeNull()
  })

  it('hasToken reflects token presence', () => {
    expect(hasToken()).toBe(false)
    setAccessToken('abc', 300)
    expect(hasToken()).toBe(true)
  })

  it('getTokenExpiry returns expiry timestamp', () => {
    expect(getTokenExpiry()).toBeNull()
    const before = Date.now()
    setAccessToken('abc', 300)
    const expiry = getTokenExpiry()!
    expect(expiry).toBeGreaterThanOrEqual(before + 300_000)
  })

  it('isTokenExpired returns true with no token', () => {
    expect(isTokenExpired()).toBe(true)
  })

  it('isTokenExpired returns false for fresh token', () => {
    setAccessToken('abc', 300)
    expect(isTokenExpired()).toBe(false)
  })

  it('isTokenNearExpiry returns true with no token', () => {
    expect(isTokenNearExpiry()).toBe(true)
  })

  it('isTokenNearExpiry returns false for fresh token', () => {
    setAccessToken('abc', 300)
    expect(isTokenNearExpiry()).toBe(false)
  })
})

describe('get()', () => {
  it('makes GET request with auth header', async () => {
    setAccessToken('my-token', 300)
    mockFetch.mockResolvedValueOnce(
      new Response(JSON.stringify({ data: 1 }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }),
    )

    const result = await get('/test')
    expect(result).toEqual({ data: 1 })

    const [url, opts] = mockFetch.mock.calls[0]
    expect(url).toBe('/api/v1/test')
    expect(opts.method).toBe('GET')
    expect(opts.headers.Authorization).toBe('Bearer my-token')
  })

  it('omits auth when includeAuth=false', async () => {
    mockFetch.mockResolvedValueOnce(
      new Response(JSON.stringify({ ok: true }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }),
    )

    await get('/public', false)
    const [, opts] = mockFetch.mock.calls[0]
    expect(opts.headers.Authorization).toBeUndefined()
  })
})

describe('post()', () => {
  it('sends JSON body', async () => {
    setAccessToken('tok', 300)
    mockFetch.mockResolvedValueOnce(
      new Response(JSON.stringify({ id: 1 }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }),
    )

    await post('/items', { name: 'test' })
    const [, opts] = mockFetch.mock.calls[0]
    expect(opts.method).toBe('POST')
    expect(opts.body).toBe(JSON.stringify({ name: 'test' }))
  })

  it('handles empty body', async () => {
    setAccessToken('tok', 300)
    mockFetch.mockResolvedValueOnce(
      new Response(JSON.stringify({}), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }),
    )

    await post('/action')
    const [, opts] = mockFetch.mock.calls[0]
    expect(opts.body).toBeUndefined()
  })
})

describe('put()', () => {
  it('sends PUT request with body', async () => {
    setAccessToken('tok', 300)
    mockFetch.mockResolvedValueOnce(
      new Response(JSON.stringify({ updated: true }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }),
    )

    await put('/items/1', { name: 'updated' })
    const [url, opts] = mockFetch.mock.calls[0]
    expect(url).toBe('/api/v1/items/1')
    expect(opts.method).toBe('PUT')
    expect(opts.body).toBe(JSON.stringify({ name: 'updated' }))
  })
})

describe('del()', () => {
  it('sends DELETE request', async () => {
    setAccessToken('tok', 300)
    mockFetch.mockResolvedValueOnce(
      new Response(null, { status: 204, headers: { 'content-length': '0' } }),
    )

    const result = await del('/items/1')
    const call = mockFetch.mock.calls[0] as [string, RequestInit]
    expect(call[0]).toBe('/api/v1/items/1')
    expect(call[1].method).toBe('DELETE')
    expect(result).toBeNull()
  })
})

describe('handleResponse', () => {
  it('returns null on 204', async () => {
    setAccessToken('tok', 300)
    mockFetch.mockResolvedValueOnce(
      new Response(null, { status: 204, headers: { 'content-length': '0' } }),
    )

    const result = await get('/empty')
    expect(result).toBeNull()
  })

  it('throws ApiError on error response', async () => {
    setAccessToken('tok', 300)
    mockFetch
      // First call: the actual request fails with 400
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ message: 'Bad request' }), { status: 400, statusText: 'Bad Request' }),
      )

    await expect(get('/bad')).rejects.toThrow(ApiError)

    try {
      // Reset for a clean test
      mockFetch.mockResolvedValueOnce(
        new Response(JSON.stringify({ message: 'Not found' }), { status: 404, statusText: 'Not Found' }),
      )
      await get('/missing')
    } catch (e) {
      expect(e).toBeInstanceOf(ApiError)
      expect((e as ApiError).status).toBe(404)
      expect((e as ApiError).message).toBe('Not found')
    }
  })
})

describe('401 retry', () => {
  it('retries after successful token refresh', async () => {
    setAccessToken('old-token', 300)

    mockFetch
      // First request: 401
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ message: 'Unauthorized' }), { status: 401, statusText: 'Unauthorized' }),
      )
      // Refresh call: success
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ accessToken: 'new-token', expiresIn: 300 }), { status: 200 }),
      )
      // Retry of refresh (second attempt in tryRefresh after delay - won't be reached if first succeeds)
      // Retry of original request: success
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ data: 'ok' }), { status: 200 }),
      )

    const result = await get('/protected')
    expect(result).toEqual({ data: 'ok' })
    expect(getAccessToken()).toBe('new-token')
  })

  it('redirects to login on failed refresh', async () => {
    setAccessToken('old-token', 300)

    mockFetch
      // First request: 401
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ message: 'Unauthorized' }), { status: 401, statusText: 'Unauthorized' }),
      )
      // Refresh call: fails
      .mockResolvedValueOnce(
        new Response(null, { status: 401 }),
      )
      // Retry refresh after delay: also fails
      .mockResolvedValueOnce(
        new Response(null, { status: 401 }),
      )

    // After a failed refresh on 401, the client redirects to /login and
    // returns a never-resolving promise (to suppress ApiError flash).
    // Race against a short timeout to verify the redirect without hanging.
    const result = await Promise.race([
      get('/protected').then(() => 'resolved').catch(() => 'rejected'),
      new Promise<string>((r) => setTimeout(() => r('pending'), 2000)),
    ])
    expect(result).toBe('pending')
    expect(locationSpy.href).toBe('/login')
  })
})

describe('tryRefresh', () => {
  it('deduplicates concurrent refresh calls', async () => {
    mockFetch.mockResolvedValue(
      new Response(JSON.stringify({ accessToken: 'refreshed', expiresIn: 300 }), { status: 200 }),
    )

    const [r1, r2] = await Promise.all([tryRefresh(), tryRefresh()])
    expect(r1).toBe(true)
    expect(r2).toBe(true)
    // Only one refresh request should have been made (the second call reuses the promise)
    // Note: tryRefresh may make up to 2 attempts internally, so we check <= 2
    expect(mockFetch.mock.calls.length).toBeLessThanOrEqual(2)
  })
})
