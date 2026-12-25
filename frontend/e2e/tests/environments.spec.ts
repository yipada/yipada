import { test, expect } from '@playwright/test';
import { loginAsAdmin } from '../helpers/auth';
import {
  getAccessToken,
  createOrganization,
  createProject,
} from '../helpers/api';

test.describe('Environments', () => {
  test('create environment via UI', async ({ page, request }) => {
    // Seed: create org + project via API
    const token = await getAccessToken(
      request,
      'e2e-admin@test.com',
      'admin123',
    );
    const orgId = await createOrganization(request, token, 'Env Test Org');
    const projectId = await createProject(
      request,
      token,
      orgId,
      'Env Test Project',
    );

    // Login and navigate to environments tab
    await loginAsAdmin(page);
    await page.goto(
      `/orgs/${orgId}/projects/${projectId}/environments`,
    );

    // Click "New Environment" button in the header
    await page
      .getByRole('button', { name: 'New Environment' })
      .click();

    // Fill environment name
    await page.locator('#envName').fill('Staging');

    // Pick a color — open the color select and choose Steel
    const colorSelect = page
      .getByRole('dialog')
      .locator('button[role="combobox"]');
    await colorSelect.click();
    await page.getByRole('option', { name: 'Steel' }).click();

    // Click Create and wait for dialog to close
    await page
      .getByRole('dialog')
      .getByRole('button', { name: 'Create', exact: true })
      .click();
    await page.getByRole('dialog').waitFor({ state: 'hidden' });

    // Verify environment appears as a tab button
    await expect(
      page.getByRole('button', { name: 'Staging' }),
    ).toBeVisible();
  });
});
