import { type Page } from '@playwright/test';

const API_BASE = 'http://localhost:5173/api/v1';

/**
 * Log in via the API and establish a browser session cookie.
 * The POST /auth/login sets an httpOnly refresh_token cookie.
 * Does NOT navigate — the caller is responsible for navigating to the
 * desired page. The first navigation will trigger the auth context's
 * tryRefresh() which picks up the cookie and restores the session.
 */
export async function apiLogin(
  page: Page,
  email: string,
  password: string,
): Promise<void> {
  // Call login API — this sets the refresh cookie on the browser context
  await page.request.post(`${API_BASE}/auth/login`, {
    data: { email, password },
  });
}

export async function loginAsAdmin(page: Page): Promise<void> {
  await apiLogin(page, 'e2e-admin@test.com', 'admin123');
}

export async function loginAsUser(page: Page): Promise<void> {
  await apiLogin(page, 'e2e-user@test.com', 'user123');
}
