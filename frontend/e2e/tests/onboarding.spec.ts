import { test, expect } from '@playwright/test';
import { OnboardingPage } from '../page-objects/OnboardingPage';
import { loginAsUser } from '../helpers/auth';

test.describe('Onboarding', () => {
  test('complete onboarding flow', async ({ page }) => {
    await loginAsUser(page);
    await page.goto('/');

    // Fresh user with no orgs should land on onboarding
    await page.waitForURL(/\/onboarding/, { timeout: 10000 });

    const onboarding = new OnboardingPage(page);

    // Step 1: Setup — create org + project
    await onboarding.expectStep("Let's get your first feature flag working");
    await onboarding.fillOrgName('E2E Org');
    await onboarding.fillProjectName('E2E Project');
    await onboarding.clickContinue();

    // Step 2: Create flag
    await onboarding.expectStep('Create Your First Flag');
    await onboarding.fillFlagName('E2E Feature');
    // Key auto-generates to "e2e-feature"
    await expect(page.locator('code', { hasText: 'e2e-feature' })).toBeVisible();
    await onboarding.clickContinue();

    // Step 3: Connect SDK
    await onboarding.expectStep('Connect Your SDK');
    await onboarding.selectLanguage('JavaScript');
    await onboarding.clickContinue();

    // Step 4: Success
    await onboarding.expectStep("You're all set!");
    // Verify the created resources are listed
    await expect(page.getByText('E2E Org')).toBeVisible();
    await expect(page.getByText('E2E Project')).toBeVisible();
    await expect(page.getByText('e2e-feature')).toBeVisible();

    await onboarding.clickGoToDashboard();

    // Should be on the project flags page
    await expect(page).toHaveURL(/\/orgs\/\d+\/projects\/\d+\/flags/);
  });
});
