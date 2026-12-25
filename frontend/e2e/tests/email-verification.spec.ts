import { test, expect } from '@playwright/test';
import {
  createInvitation,
  createOrganization,
  getAccessToken,
} from '../helpers/api';
import { apiLogin } from '../helpers/auth';
import {
  getAdminGroupId,
  getEmailConfirmationToken,
  unverifyUserEmail,
} from '../helpers/db';

test.describe('Email verification', () => {
  test('user with an unverified address confirms it through the link', async ({
    page,
    request,
  }) => {
    const token = await getAccessToken(
      request,
      'e2e-admin@test.com',
      'admin123',
    );
    const orgId = await createOrganization(request, token, 'Verify Test Org');
    const email = 'confirm-test@test.com';
    const invitation = await createInvitation(request, token, orgId, email, [
      getAdminGroupId(orgId),
    ]);
    await request.post(`/api/v1/invitations/${invitation.token}/accept`, {
      data: { firstName: 'Confirm', lastName: 'Test', password: 'Test1234' },
    });
    unverifyUserEmail(email);

    await apiLogin(page, email, 'Test1234');
    await page.goto('/');
    await expect(page.getByText('Verify your email')).toBeVisible();
    await page
      .getByRole('button', { name: /^(Send|Create) verification/ })
      .click();
    await expect(page.getByRole('alert')).toBeVisible();

    await page.goto(`/confirm-email/${getEmailConfirmationToken(email)}`);
    await expect(page.getByText('Email Confirmed')).toBeVisible();
    await page.goto('/');
    await expect(page).not.toHaveURL(/verify-email/);
  });
});
