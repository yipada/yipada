import { type Page, type Locator, expect } from '@playwright/test';

export class OnboardingPage {
  readonly page: Page;

  // Welcome step
  readonly getStartedButton: Locator;
  readonly skipButton: Locator;

  // Setup step
  readonly orgNameInput: Locator;
  readonly projectNameInput: Locator;

  // Create flag step
  readonly flagNameInput: Locator;
  readonly flagKeyInput: Locator;
  readonly descriptionInput: Locator;

  // Shared
  readonly continueButton: Locator;

  constructor(page: Page) {
    this.page = page;
    this.getStartedButton = page.getByRole('button', { name: 'Get Started' });
    this.skipButton = page.getByRole('button', {
      name: "Skip, I'll set up manually",
    });
    this.orgNameInput = page.locator('#orgName');
    this.projectNameInput = page.locator('#projectName');
    this.flagNameInput = page.locator('#flagName');
    this.flagKeyInput = page.locator('#flagKey');
    this.descriptionInput = page.locator('#description');
    this.continueButton = page.getByRole('button', { name: 'Continue' });
  }

  async expectStep(heading: string) {
    await expect(this.page.getByText(heading).first()).toBeVisible();
  }

  async clickGetStarted() {
    await this.getStartedButton.click();
  }

  async fillOrgName(name: string) {
    await this.orgNameInput.clear();
    await this.orgNameInput.fill(name);
  }

  async fillProjectName(name: string) {
    await this.projectNameInput.clear();
    await this.projectNameInput.fill(name);
  }

  async fillFlagName(name: string) {
    await this.flagNameInput.clear();
    await this.flagNameInput.fill(name);
  }

  async fillFlagKey(key: string) {
    await this.flagKeyInput.clear();
    await this.flagKeyInput.fill(key);
  }

  async clickContinue() {
    await this.continueButton.click();
  }

  async selectLanguage(lang: string) {
    await this.page.getByRole('tab', { name: lang }).click();
  }

  async clickGoToDashboard() {
    await this.page.getByRole('button', { name: 'Go to Dashboard' }).click();
  }
}
