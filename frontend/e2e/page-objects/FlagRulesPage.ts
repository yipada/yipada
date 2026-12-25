import { type Page, type Locator, expect } from '@playwright/test';

export class FlagRulesPage {
  readonly page: Page;

  // Header
  readonly backButton: Locator;

  // Enable/disable
  readonly enableSwitch: Locator;

  // Actions
  readonly saveButton: Locator;
  readonly addRuleButton: Locator;
  readonly rollout10Button: Locator;

  constructor(page: Page) {
    this.page = page;
    this.backButton = page.getByRole('button', {
      name: 'Back to Feature Flags',
    });
    this.enableSwitch = page.locator('button[role="switch"]');
    this.saveButton = page.getByRole('button', { name: 'Save Changes' });
    this.addRuleButton = page.getByRole('button', { name: 'Add Rule' });
    this.rollout10Button = page.getByRole('button', { name: 'Rollout 10%' });
  }

  async goto(orgId: number, projectId: number, flagId: number) {
    await this.page.goto(
      `/orgs/${orgId}/projects/${projectId}/flags/${flagId}`,
    );
    await this.backButton.waitFor({ state: 'visible' });
  }

  async enableFlag() {
    await this.enableSwitch.click();
  }

  async addRule() {
    await this.addRuleButton.click();
  }

  async fillCondition(ruleIndex: number, key: string, value: string) {
    // Each rule card is rendered in order. Find the rule's condition inputs.
    // The trait key uses a combobox input with placeholder "trait key"
    const keyInputs = this.page.getByPlaceholder('trait key');
    await keyInputs.nth(ruleIndex).fill(key);
    // Close the suggestions dropdown by pressing Escape
    await this.page.keyboard.press('Escape');

    // The value input has placeholder "value"
    const valueInputs = this.page
      .locator('input[placeholder="value"]')
      .nth(ruleIndex);
    await valueInputs.fill(value);
  }

  async selectReturnValue(ruleIndex: number, value: string) {
    // Find the "THEN return" label and the adjacent combobox trigger
    const thenReturnSections = this.page.getByText('THEN return');
    const section = thenReturnSections.nth(ruleIndex).locator('..');
    const combobox = section.locator('button[role="combobox"]');
    await combobox.click();

    // Select the value from the dropdown
    await this.page.getByRole('option', { name: value, exact: true }).click();
  }

  async clickSave() {
    await this.saveButton.click();
    // Wait for save to complete — button becomes disabled during save
    await this.saveButton.waitFor({ state: 'visible' });
  }

  async clickRollout10() {
    await this.rollout10Button.click();
  }

  async expectRuleVisible(ruleIndex: number) {
    // Rule cards show "Rule N" labels
    const ruleLabel = this.page.getByText(`Rule ${ruleIndex + 1}`, {
      exact: false,
    });
    await expect(ruleLabel).toBeVisible();
  }

  async expectRolloutVisible() {
    // The rollout section header shows a "10% active" badge
    await expect(this.page.getByText('10% active')).toBeVisible();
  }
}
