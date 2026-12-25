import { test, expect } from '@playwright/test';
import { LoginPage } from '../page-objects/LoginPage';
import { loginAsAdmin } from '../helpers/auth';
import { getAccessToken, createOrganization } from '../helpers/api';

test.describe('Authentication', () => {
  test('login with valid credentials', async ({ page }) => {
    const loginPage = new LoginPage(page);
    await loginPage.goto();
    await loginPage.login('e2e-admin@test.com', 'admin123');
    await loginPage.expectLoggedIn();
  });

  test('logout returns to login page', async ({ page, request }) => {
    // Create an org so the admin lands on the dashboard (with header),
    // not the onboarding page (which has no user menu)
    const token = await getAccessToken(request, 'e2e-admin@test.com', 'admin123');
    await createOrganization(request, token, 'Auth Test Org');

    await loginAsAdmin(page);
    await page.goto('/');

    // Wait for the header to be visible on the dashboard
    await page.locator('header').waitFor({ state: 'visible' });

    // Open user dropdown menu and click Log out
    const userMenuButton = page
      .locator('header')
      .getByRole('button')
      .filter({ has: page.locator('svg') })
      .last();
    await userMenuButton.click();

    await page.getByRole('menuitem', { name: 'Log out' }).click();

    await expect(page).toHaveURL(/\/login/);
  });

  test('session persists on page refresh', async ({ page, request }) => {
    // Ensure admin has an org so they land on dashboard, not onboarding
    const token = await getAccessToken(request, 'e2e-admin@test.com', 'admin123');
    await createOrganization(request, token, 'Session Test Org').catch(() => {
      // Org may already exist from previous test
    });

    await loginAsAdmin(page);
    await page.goto('/');

    // Wait for auth refresh to complete and dashboard to load —
    // the header only appears on authenticated pages, not on /login
    await page.locator('header').waitFor({ state: 'visible' });
    await expect(page).not.toHaveURL(/\/login/);
    await expect(page).not.toHaveURL(/\/onboarding/);

    // Reload the page
    await page.reload();

    // Wait for the header to confirm we're still on an authenticated page
    await page.locator('header').waitFor({ state: 'visible' });

    // Should still be authenticated (not redirected to login)
    await expect(page).not.toHaveURL(/\/login/);
  });

  test('there is no open sign-up', async ({ page, request }) => {
    const response = await request.post('/api/v1/auth/signup', {
      data: {
        email: 'stranger@test.com',
        password: 'Test1234',
        firstName: 'A',
        lastName: 'Stranger',
      },
    });
    expect(response.status()).toBe(404);

    await page.goto('/login');
    await expect(page.getByText('Ask an administrator')).toBeVisible();
    await expect(page.getByRole('link', { name: /sign up/i })).toHaveCount(0);
  });
});
