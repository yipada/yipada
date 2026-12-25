import type { ErrorResponse, SessionTokenResponse } from './types';

// VITE_API_URL should be the backend base URL (e.g., https://admin-api.yipada.dev)
// We always append /api/v1 for the API path
const BACKEND_URL = (import.meta.env.VITE_API_URL as string | undefined) ?? '';
const API_BASE = `${BACKEND_URL}/api/v1`;

export class ApiError extends Error {
  status: number;
  statusText: string;
  body: ErrorResponse | null;

  constructor(status: number, statusText: string, body: ErrorResponse | null) {
    super(body?.message ?? statusText);
    this.name = 'ApiError';
    this.status = status;
    this.statusText = statusText;
    this.body = body;
  }
}

// In-memory token storage (more secure than localStorage)
let accessToken: string | null = null;
let tokenExpiry: number | null = null;
let refreshPromise: Promise<boolean> | null = null;

// Buffer time before expiry to trigger refresh (60 seconds)
const REFRESH_BUFFER_MS = 60000;

export function getAccessToken(): string | null {
  return accessToken;
}

export function setAccessToken(token: string, expiresIn: number): void {
  accessToken = token;
  tokenExpiry = Date.now() + expiresIn * 1000;
}

export function clearAccessToken(): void {
  accessToken = null;
  tokenExpiry = null;
}

export function isTokenExpired(): boolean {
  if (!tokenExpiry) return true;
  // Consider expired if less than 30 seconds remaining
  return Date.now() >= tokenExpiry - 30000;
}

export function isTokenNearExpiry(): boolean {
  if (!tokenExpiry) return true;
  // Consider near expiry if less than REFRESH_BUFFER_MS remaining
  return Date.now() >= tokenExpiry - REFRESH_BUFFER_MS;
}

export function hasToken(): boolean {
  return accessToken !== null;
}

export function getTokenExpiry(): number | null {
  return tokenExpiry;
}

/**
 * Try to refresh the access token using the httpOnly refresh cookie.
 * Returns true if successful, false otherwise.
 */
export async function tryRefresh(): Promise<boolean> {
  // If already refreshing, wait for that to complete
  if (refreshPromise) {
    return refreshPromise;
  }

  refreshPromise = (async () => {
    try {
      const result = await attemptRefresh();
      if (result) return true;

      // First attempt failed — another tab may have rotated the cookie.
      // Wait briefly so the browser picks up the new cookie, then retry once.
      await new Promise((r) => setTimeout(r, 1000));
      return await attemptRefresh();
    } catch {
      clearAccessToken();
      return false;
    } finally {
      refreshPromise = null;
    }
  })();

  return refreshPromise;
}

async function attemptRefresh(): Promise<boolean> {
  try {
    const response = await fetch(`${API_BASE}/auth/refresh`, {
      method: 'POST',
      credentials: 'include', // Send refresh cookie
    });

    if (!response.ok) {
      return false;
    }

    const data = (await response.json()) as SessionTokenResponse;
    setAccessToken(data.accessToken, data.expiresIn);
    return true;
  } catch {
    return false;
  }
}

/**
 * Ensure we have a valid token before making a request.
 * If token is expired or near expiry, refresh it first.
 * Returns true if we have a valid token, false otherwise.
 */
async function ensureValidToken(): Promise<boolean> {
  // If no token at all, try to refresh (might have refresh cookie)
  if (!accessToken) {
    return tryRefresh();
  }

  // If token is near expiry, refresh proactively
  if (isTokenNearExpiry()) {
    const refreshed = await tryRefresh();
    if (!refreshed) {
      // Refresh failed, but if the token isn't actually expired yet, proceed
      // anyway — the backend will still accept it. This prevents premature
      // logouts caused by transient refresh failures (network blips, multi-tab
      // cookie rotation races, etc.).
      return !isTokenExpired();
    }
  }

  return true;
}

function getHeaders(includeAuth = true): HeadersInit {
  const headers: HeadersInit = {
    'Content-Type': 'application/json',
  };

  if (includeAuth && accessToken) {
    headers.Authorization = `Bearer ${accessToken}`;
  }

  return headers;
}

async function handleResponse<T>(response: Response, path: string, retryFn: () => Promise<T>): Promise<T> {
  if (!response.ok) {
    let body: ErrorResponse | null = null;
    try {
      body = (await response.json()) as ErrorResponse;
    } catch {
      // Response might not be JSON
    }

    // On 401, try to refresh and retry the request
    if (response.status === 401 && !path.includes('/auth/refresh')) {
      const refreshed = await tryRefresh();
      if (refreshed) {
        // Retry the original request with new token
        return retryFn();
      }
      // Refresh failed, redirect to login
      clearAccessToken();
      window.location.href = '/login';
      // Return a never-resolving promise to prevent the ApiError from being
      // thrown and briefly flashing an error UI before the redirect completes.
      return new Promise(() => { /* never resolves after redirect */ });
    }

    throw new ApiError(response.status, response.statusText, body);
  }

  // Handle empty response body (e.g., 204 No Content, or 200 with no body for Option[T])
  const contentLength = response.headers.get('content-length');
  if (response.status === 204 || contentLength === '0') {
    return null as T;
  }

  return response.json() as Promise<T>;
}

export async function get<T>(path: string, includeAuth = true): Promise<T> {
  // Proactively refresh token if needed before making request
  if (includeAuth) {
    const hasValidToken = await ensureValidToken();
    if (!hasValidToken) {
      // Session expired, redirect to login
      window.location.href = '/login';
      // Return a never-resolving promise to prevent further execution
      return new Promise(() => { /* never resolves after redirect */ });
    }
  }

  const doRequest = async (): Promise<T> => {
    const response = await fetch(`${API_BASE}${path}`, {
      method: 'GET',
      headers: getHeaders(includeAuth),
      credentials: 'include', // Send cookies
    });
    return handleResponse<T>(response, path, doRequest);
  };
  return doRequest();
}

export async function post<T>(path: string, body?: unknown, includeAuth = true): Promise<T> {
  // Proactively refresh token if needed before making request
  if (includeAuth) {
    const hasValidToken = await ensureValidToken();
    if (!hasValidToken) {
      // Session expired, redirect to login
      window.location.href = '/login';
      return new Promise(() => { /* never resolves after redirect */ });
    }
  }

  const doRequest = async (): Promise<T> => {
    const response = await fetch(`${API_BASE}${path}`, {
      method: 'POST',
      headers: getHeaders(includeAuth),
      credentials: 'include', // Send cookies
      body: body ? JSON.stringify(body) : undefined,
    });
    return handleResponse<T>(response, path, doRequest);
  };
  return doRequest();
}

export async function put<T>(path: string, body?: unknown, includeAuth = true): Promise<T> {
  // Proactively refresh token if needed before making request
  if (includeAuth) {
    const hasValidToken = await ensureValidToken();
    if (!hasValidToken) {
      // Session expired, redirect to login
      window.location.href = '/login';
      return new Promise(() => { /* never resolves after redirect */ });
    }
  }

  const doRequest = async (): Promise<T> => {
    const response = await fetch(`${API_BASE}${path}`, {
      method: 'PUT',
      headers: getHeaders(includeAuth),
      credentials: 'include', // Send cookies
      body: body ? JSON.stringify(body) : undefined,
    });
    return handleResponse<T>(response, path, doRequest);
  };
  return doRequest();
}

export async function del<T = void>(path: string, includeAuth = true, body?: unknown): Promise<T> {
  // Proactively refresh token if needed before making request
  if (includeAuth) {
    const hasValidToken = await ensureValidToken();
    if (!hasValidToken) {
      // Session expired, redirect to login
      window.location.href = '/login';
      return new Promise(() => { /* never resolves after redirect */ });
    }
  }

  const doRequest = async (): Promise<T> => {
    const response = await fetch(`${API_BASE}${path}`, {
      method: 'DELETE',
      headers: getHeaders(includeAuth),
      credentials: 'include', // Send cookies
      body: body ? JSON.stringify(body) : undefined,
    });
    return handleResponse<T>(response, path, doRequest);
  };
  return doRequest();
}
