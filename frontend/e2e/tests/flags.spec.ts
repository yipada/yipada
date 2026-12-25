import { test } from '@playwright/test';
import { ProjectPage } from '../page-objects/ProjectPage';
import { loginAsAdmin } from '../helpers/auth';
import {
  getAccessToken,
  createOrganization,
  createProject,
  createEnvironment,
  createFlag,
  setFlagRules,
} from '../helpers/api';

let token: string;
let orgId: number;
let projectId: number;
let envId: number;

test.describe('Feature Flags', () => {
  test.beforeEach(async ({ request }) => {
    // Seed test data via API
    token = await getAccessToken(request, 'e2e-admin@test.com', 'admin123');
    orgId = await createOrganization(request, token, 'Flags Test Org');
    projectId = await createProject(request, token, orgId, 'Flags Test Project');
    envId = await createEnvironment(
      request,
      token,
      orgId,
      projectId,
      'Development',
      '#22c55e',
      0,
    );
  });

  test('create flag via UI', async ({ page }) => {
    await loginAsAdmin(page);
    const projectPage = new ProjectPage(page);
    await projectPage.goto(orgId, projectId);

    await projectPage.createFlag('UI Created Flag', 'ui-created-flag');
    await projectPage.expectFlagInList('ui-created-flag');
  });

  test('toggle flag on', async ({ page, request }) => {
    // Create a flag via API first
    await createFlag(request, token, orgId, projectId, 'toggle-test', 'Toggle Test');

    await loginAsAdmin(page);
    const projectPage = new ProjectPage(page);
    await projectPage.goto(orgId, projectId);

    // Flag should start disabled
    await projectPage.expectFlagDisabled('Development');

    // Toggle it on
    await projectPage.toggleFlag('Development');

    // Should now be enabled
    await projectPage.expectFlagEnabled('Development');

    // Reload and verify it persisted
    await page.reload();
    await projectPage.expectFlagEnabled('Development');
  });

  test('toggle flag off', async ({ page, request }) => {
    // Create a flag and enable it via API
    const flagId = await createFlag(
      request,
      token,
      orgId,
      projectId,
      'toggle-off-test',
      'Toggle Off Test',
    );
    await setFlagRules(request, token, orgId, projectId, flagId, envId, true);

    await loginAsAdmin(page);
    const projectPage = new ProjectPage(page);
    await projectPage.goto(orgId, projectId);

    // Flag should start enabled
    await projectPage.expectFlagEnabled('Development');

    // Toggle it off
    await projectPage.toggleFlag('Development');

    // Should now be disabled
    await projectPage.expectFlagDisabled('Development');
  });

  test('flag list shows created flags', async ({ page, request }) => {
    // Create two flags via API
    await createFlag(request, token, orgId, projectId, 'flag-one', 'Flag One');
    await createFlag(request, token, orgId, projectId, 'flag-two', 'Flag Two');

    await loginAsAdmin(page);
    const projectPage = new ProjectPage(page);
    await projectPage.goto(orgId, projectId);

    await projectPage.expectFlagInList('flag-one');
    await projectPage.expectFlagInList('flag-two');
  });
});
