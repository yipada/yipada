import { test, expect } from '@playwright/test';
import {
  createInvitation,
  createOrganization,
  getAccessToken,
} from '../helpers/api';
import { loginAsAdmin } from '../helpers/auth';
import { getAdminGroupId } from '../helpers/db';

test.describe('Password reset', () => {
  test('system admin creates a link that lets a user set a new password', async ({
    page,
    request,
  }) => {
    const token = await getAccessToken(
      request,
      'e2e-admin@test.com',
      'admin123',
    );
    const orgId = await createOrganization(request, token, 'Reset Test Org');
    const email = 'forgetful@test.com';
    const invitation = await createInvitation(request, token, orgId, email, [
      getAdminGroupId(orgId),
    ]);
    await request.post(`/api/v1/invitations/${invitation.token}/accept`, {
      data: { firstName: 'For', lastName: 'Getful', password: 'Test1234' },
    });

    await loginAsAdmin(page);
    await page.goto('/admin/users');
    await page
      .getByRole('button', { name: `Create password reset link for ${email}` })
      .click();
    await page.getByRole('button', { name: 'Create link' }).click();
    const link = page.getByRole('textbox', { name: 'Password reset link' });
    await expect(link).toHaveValue(/\/reset-password\/.+/);
    const resetUrl = await link.inputValue();

    await page.context().clearCookies();
    await page.goto(new URL(resetUrl).pathname);
    await page.locator('input[type=password]').first().fill('NewPass1234');
    await page.locator('input[type=password]').last().fill('NewPass1234');
    await page.locator('button[type=submit]').click();
    await expect(page.getByText(/password (has been )?(updated|reset)/i).first()).toBeVisible();

    await getAccessToken(request, email, 'NewPass1234');
    await expect(getAccessToken(request, email, 'Test1234')).rejects.toThrow();
  });
});
