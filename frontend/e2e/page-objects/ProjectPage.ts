import { type Page, type Locator, expect } from '@playwright/test';

export class ProjectPage {
  readonly page: Page;

  // Create flag dialog
  readonly newFlagButton: Locator;
  readonly flagNameInput: Locator;
  readonly flagKeyInput: Locator;
  readonly flagDescInput: Locator;
  readonly createButton: Locator;

  constructor(page: Page) {
    this.page = page;
    this.newFlagButton = page.getByRole('button', {
      name: 'New Feature Flag',
    });
    this.flagNameInput = page.locator('#flagName');
    this.flagKeyInput = page.locator('#flagKey');
    this.flagDescInput = page.locator('#flagDesc');
    this.createButton = page.getByRole('button', { name: 'Create', exact: true });
  }

  async goto(orgId: number, projectId: number) {
    await this.page.goto(`/orgs/${orgId}/projects/${projectId}/flags`);
    // Wait for the flags page content to be ready
    await this.page.getByRole('heading', { name: 'Feature Flags', exact: true }).waitFor({ state: 'visible' });
  }

  async clickNewFlag() {
    await this.newFlagButton.click();
  }

  async createFlag(name: string, key: string) {
    await this.clickNewFlag();
    await this.flagNameInput.waitFor({ state: 'visible' });
    await this.flagNameInput.clear();
    await this.flagNameInput.fill(name);
    // Key auto-generates from name, but clear and set explicitly
    await this.flagKeyInput.clear();
    await this.flagKeyInput.fill(key);
    await this.createButton.click();
    // Wait for dialog to close
    await this.flagNameInput.waitFor({ state: 'hidden' });
    // App navigates to the flag detail page after creation — go back to the list
    await this.page.getByRole('button', { name: 'Back to Feature Flags' }).click();
    await this.page.getByRole('heading', { name: 'Feature Flags', exact: true }).waitFor({ state: 'visible' });
  }

  async expectFlagInList(key: string) {
    // Scope to the desktop table to avoid matching the hidden mobile card view
    await expect(this.page.locator('table code', { hasText: key })).toBeVisible();
  }

  async clickFlag(key: string) {
    // Click on the flag row — the flag name is in the table, clicking the row navigates
    const flagRow = this.page.locator('code', { hasText: key }).first();
    await flagRow.click();
  }

  /**
   * Toggle a flag for a given environment from the flags list table.
   * The desktop table has environment columns with Switch components.
   * This clicks the switch, then confirms in the dialog.
   */
  async toggleFlag(envName: string) {
    // Find the environment column header, then click the switch in that column
    const table = this.page.locator('table');
    const headers = table.locator('th');
    const headerCount = await headers.count();

    let envColIndex = -1;
    for (let i = 0; i < headerCount; i++) {
      const text = await headers.nth(i).textContent();
      if (text?.includes(envName)) {
        envColIndex = i;
        break;
      }
    }

    if (envColIndex === -1) {
      throw new Error(`Environment column "${envName}" not found in table`);
    }

    // Click the switch in the first data row at that column index
    const firstRow = table.locator('tbody tr').first();
    const cell = firstRow.locator('td').nth(envColIndex);
    await cell.locator('button[role="switch"]').click();

    // Confirm the toggle in the dialog
    const dialog = this.page.getByRole('dialog');
    await dialog.waitFor({ state: 'visible' });
    // The confirm button says "Enable" or "Disable"
    const confirmButton = dialog.getByRole('button', { name: /^Enable$|^Disable$/ });
    await confirmButton.click();
    await dialog.waitFor({ state: 'hidden' });
  }

  async expectFlagEnabled(envName: string) {
    const switchEl = await this.getEnvSwitch(envName);
    await expect(switchEl).toHaveAttribute('data-state', 'checked');
  }

  async expectFlagDisabled(envName: string) {
    const switchEl = await this.getEnvSwitch(envName);
    await expect(switchEl).toHaveAttribute('data-state', 'unchecked');
  }

  private async getEnvSwitch(envName: string): Promise<Locator> {
    const table = this.page.locator('table');
    await table.waitFor({ state: 'visible' });
    const headers = table.locator('th');
    const headerCount = await headers.count();

    let envColIndex = -1;
    for (let i = 0; i < headerCount; i++) {
      const text = await headers.nth(i).textContent();
      if (text?.includes(envName)) {
        envColIndex = i;
        break;
      }
    }

    if (envColIndex === -1) {
      throw new Error(`Environment column "${envName}" not found in table`);
    }

    const firstRow = table.locator('tbody tr').first();
    const cell = firstRow.locator('td').nth(envColIndex);
    return cell.locator('button[role="switch"]');
  }
}
