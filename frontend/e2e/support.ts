import { expect, type APIRequestContext, type Page } from '@playwright/test';

// Shared by the end-to-end specs: the demo users of the seed, signing in, reading balances.

export const PASSWORD = 'demo-password-only';
export const ALICE = 'alice@bankingsim.demo';
export const BOB = 'bob@bankingsim.demo';
/** The demo user with months of generated history, for the analytics. */
export const GIULIA = 'giulia@bankingsim.demo';

const SHOTS = process.env.BANKINGSIM_E2E_SHOTS;

export async function signIn(page: Page, email: string) {
  await page.goto('/');
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Accedi' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Dashboard' })).toBeVisible();
}

/** A demo user's first account number, read through the API (through the dev proxy, like the browser). */
export async function accountNumberOf(request: APIRequestContext, email: string): Promise<string> {
  const login = await request.post('/api/v1/auth/login', { data: { email, password: PASSWORD } });
  const { accessToken } = (await login.json()) as { accessToken: string };
  const accounts = await request.get('/api/v1/accounts', { headers: { Authorization: `Bearer ${accessToken}` } });
  return ((await accounts.json()) as { items: { accountNumber: string }[] }).items[0]!.accountNumber;
}

/** "1.751,96 €" → 175196: the cents of an amount as the page shows it. */
export function cents(text: string): number {
  return Number(text.replace(/[^\d,]/g, '').replace(',', ''));
}

/** The total balance on the dashboard, in cents. */
export async function totalBalanceCents(page: Page): Promise<number> {
  return cents(await page.getByTestId('total-balance').innerText());
}

/** Goes to a section through the visible navigation: the sidebar on a desktop, the bottom bar on a phone. */
export async function goTo(page: Page, section: string, heading = section) {
  await page.getByRole('navigation', { name: 'Sezioni' }).getByRole('link', { name: section, exact: true }).click();
  await expect(page.getByRole('heading', { level: 1, name: heading })).toBeVisible();
}

export async function shot(page: Page, name: string) {
  if (SHOTS) await page.screenshot({ path: `${SHOTS}/${name}.png`, fullPage: true });
}

/** Collects what must not appear in the console: page errors and logged errors, except failed fetches the scenario expects. */
export function watchConsole(page: Page): string[] {
  const problems: string[] = [];
  page.on('pageerror', (error) => problems.push(`pageerror: ${error.message}`));
  page.on('console', (message) => {
    if (message.type() === 'error' && !message.text().startsWith('Failed to load resource')) {
      problems.push(`console: ${message.text()}`);
    }
  });
  return problems;
}

/**
 * How far the page reaches past the width of the screen. Measured against the viewport the test set,
 * not innerWidth: on a phone (isMobile) Chromium widens the layout viewport to fit content wider than
 * the screen, so innerWidth grows with the page and the difference would stay 0.
 */
export async function horizontalOverflow(page: Page): Promise<number> {
  const width = page.viewportSize()!.width;
  return page.evaluate((width) => Math.max(document.documentElement.scrollWidth, window.innerWidth) - width, width);
}
