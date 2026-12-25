import { test, expect } from '@playwright/test';
import { loginAsAdmin } from '../helpers/auth';
import {
  getAccessToken,
  createOrganization,
  createProject,
  createEnvironment,
  createFlag,
} from '../helpers/api';
import { FlagRulesPage } from '../page-objects/FlagRulesPage';

let token: string;
let orgId: number;
let projectId: number;

test.describe('Flag Rules', () => {
  test.beforeEach(async ({ request }) => {
    token = await getAccessToken(request, 'e2e-admin@test.com', 'admin123');
    orgId = await createOrganization(request, token, 'Rules Test Org');
    projectId = await createProject(
      request,
      token,
      orgId,
      'Rules Test Project',
    );
    await createEnvironment(
      request,
      token,
      orgId,
      projectId,
      'Development',
      '#22c55e',
      0,
    );
  });

  test('add targeting rule and save', async ({ page, request }) => {
    const flagId = await createFlag(
      request,
      token,
      orgId,
      projectId,
      'rule-test',
      'Rule Test',
    );

    await loginAsAdmin(page);
    const rulesPage = new FlagRulesPage(page);
    await rulesPage.goto(orgId, projectId, flagId);

    // Enable the flag
    await rulesPage.enableFlag();

    // Add a targeting rule
    await rulesPage.addRule();
    await rulesPage.expectRuleVisible(0);

    // Fill condition: key = "country", match type defaults to Equals, value = "US"
    await rulesPage.fillCondition(0, 'country', 'US');

    // Select return value "true" for the rule
    await rulesPage.selectReturnValue(0, 'true');

    // Save changes
    await rulesPage.clickSave();

    // Reload and verify rule persists
    await page.reload();
    await rulesPage.backButton.waitFor({ state: 'visible' });
    await rulesPage.expectRuleVisible(0);
    await expect(page.getByPlaceholder('trait key').nth(0)).toHaveValue(
      'country',
    );
    await expect(page.locator('input[placeholder="value"]').nth(0)).toHaveValue(
      'US',
    );
  });

  test('configure percentage rollout and save', async ({ page, request }) => {
    const flagId = await createFlag(
      request,
      token,
      orgId,
      projectId,
      'rollout-test',
      'Rollout Test',
    );

    await loginAsAdmin(page);
    const rulesPage = new FlagRulesPage(page);
    await rulesPage.goto(orgId, projectId, flagId);

    // Enable the flag
    await rulesPage.enableFlag();

    // Click "Rollout 10%" quick template
    await rulesPage.clickRollout10();

    // Save changes
    await rulesPage.clickSave();

    // Reload and verify rollout persists
    await page.reload();
    await rulesPage.backButton.waitFor({ state: 'visible' });
    await rulesPage.expectRolloutVisible();
  });

  test('edit a JSON value without internet access', async ({
    page,
    request,
  }) => {
    const flagId = await createFlag(
      request,
      token,
      orgId,
      projectId,
      'json-test',
      'JSON Test',
      'Object',
    );

    // The editor has to come from the dashboard itself, not from a CDN
    const external: string[] = [];
    await page.route(
      (url) => url.protocol.startsWith('http') && url.hostname !== 'localhost',
      (route) => {
        external.push(route.request().url());
        return route.abort();
      },
    );

    await loginAsAdmin(page);
    const rulesPage = new FlagRulesPage(page);
    await rulesPage.goto(orgId, projectId, flagId);
    await rulesPage.enableFlag();

    const editor = page.locator('.monaco-editor').last();
    await editor.click();
    // The test browser reports Windows on every system, so the editor expects Control
    await page.keyboard.press('Control+A');
    // The editor adds the closing quote and bracket itself
    await page.keyboard.type('{"size');
    await page.keyboard.press('ArrowRight');
    await page.keyboard.type(':42');

    // Leaving the field formats the value, which needs the JSON worker
    await page.getByRole('heading', { name: 'JSON Test' }).click();
    await expect(editor.locator('.view-line')).toHaveCount(3);

    await rulesPage.clickSave();
    await page.reload();
    await expect(page.locator('.monaco-editor').last()).toContainText('42');
    expect(external).toEqual([]);
  });
});
