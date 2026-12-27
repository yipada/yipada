import { test, expect } from '@playwright/test';
import {
  getAccessToken,
  createOrganization,
  createInvitation,
} from '../helpers/api';
import { loginAsAdmin } from '../helpers/auth';
import { getAdminGroupId } from '../helpers/db';

test.describe('Invite', () => {
  test('invite team member and accept invitation', async ({
    page,
    request,
  }) => {
    // Seed: create org as admin
    const token = await getAccessToken(
      request,
      'e2e-admin@test.com',
      'admin123',
    );
    const orgId = await createOrganization(request, token, 'Invite Test Org');
    const groupId = getAdminGroupId(orgId);

    // Create invitation via API
    const inviteEmail = 'invited-user@test.com';
    const invitation = await createInvitation(
      request,
      token,
      orgId,
      inviteEmail,
      [groupId],
    );

    // Navigate to the invite acceptance page
    await page.goto(`/invite/${invitation.token}`);

    // The create-account form should be visible with email pre-filled
    await expect(page.locator('#email')).toHaveValue(inviteEmail);

    // Fill the create account form
    await page.locator('#firstName').fill('Invited');
    await page.locator('#lastName').fill('User');
    await page.locator('#password').fill('Test1234');

    // Submit
    await page.getByRole('button', { name: 'Create Account & Join' }).click();

    // Should see the success page with org name
    await expect(
      page.getByText('Welcome to Invite Test Org!'),
    ).toBeVisible();

    // Click Go to Dashboard and verify navigation
    await page.getByRole('button', { name: 'Go to Dashboard' }).click();

    // Should land on an authenticated page (not login)
    await expect(page).not.toHaveURL(/\/login/);
    await expect(page).not.toHaveURL(/\/invite/);
  });

  test('invite via UI shows a link that can be shared by hand', async ({
    page,
    request,
  }) => {
    const token = await getAccessToken(
      request,
      'e2e-admin@test.com',
      'admin123',
    );
    const orgId = await createOrganization(request, token, 'Link Test Org');
    const inviteEmail = 'link-invitee@test.com';

    await loginAsAdmin(page);
    await page.goto(`/orgs/${orgId}/team`);
    await page.getByRole('button', { name: 'Invite Member' }).click();
    await page.locator('#email').fill(inviteEmail);
    await page.getByRole('checkbox', { name: 'Administrators' }).click();
    await page.getByRole('button', { name: /^(Send|Create) Invite$/ }).click();

    const link = page.getByRole('textbox', { name: 'Invitation link' });
    await expect(link).toHaveValue(/\/invite\/.+/);
    const inviteUrl = await link.inputValue();
    await page.getByRole('button', { name: 'Done' }).click();

    // The same link can be found again on the pending invitation
    await page.goto(`/orgs/${orgId}/team?tab=invitations`);
    await page.getByRole('button', { name: 'Show invitation link' }).click();
    await expect(link).toHaveValue(inviteUrl);

    // The invitee can open it
    await page.context().clearCookies();
    await page.goto(new URL(inviteUrl).pathname);
    await expect(page.locator('#email')).toHaveValue(inviteEmail);
  });

  test('a removed member can be invited again and signs in to join', async ({
    page,
    request,
  }) => {
    const token = await getAccessToken(
      request,
      'e2e-admin@test.com',
      'admin123',
    );
    const orgId = await createOrganization(request, token, 'Rejoin Test Org');
    const groupId = getAdminGroupId(orgId);
    const email = 'rejoin-user@test.com';
    const headers = { Authorization: `Bearer ${token}` };

    const first = await createInvitation(request, token, orgId, email, [
      groupId,
    ]);
    const accepted = await request.post(
      `/api/v1/invitations/${first.token}/accept`,
      { data: { firstName: 'Re', lastName: 'Join', password: 'Test1234' } },
    );
    const { userId } = (await accepted.json()) as { userId: number };
    const removed = await request.delete(
      `/api/v1/orgs/${orgId}/members/${userId}`,
      { headers },
    );
    expect(removed.ok()).toBe(true);

    const second = await createInvitation(request, token, orgId, email, [
      groupId,
    ]);

    // The link alone is not enough to join with an existing account
    const withoutSignIn = await request.post(
      `/api/v1/invitations/${second.token}/accept`,
      { data: { firstName: 'Re', lastName: 'Join', password: 'Test1234' } },
    );
    expect(withoutSignIn.status()).toBe(400);

    // The account already exists, so the page opens on the sign-in form
    await page.context().clearCookies();
    await page.goto(`/invite/${second.token}`);
    await expect(page.locator('#signInEmail')).toHaveValue(email);
    await expect(page.getByRole('button', { name: 'Create one' })).toHaveCount(0);
    await page.locator('#signInPassword').fill('Test1234');
    await page.getByRole('button', { name: 'Sign In & Join' }).click();
    await expect(page.getByText('Welcome to Rejoin Test Org!')).toBeVisible();
  });
});
