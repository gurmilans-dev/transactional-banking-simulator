import { expect, test, type Page } from '@playwright/test';
import { ALICE, BOB, GIULIA, PASSWORD, accountNumberOf, goTo, shot, signIn, totalBalanceCents, watchConsole } from './support';

// The script of the demo (README), in a real browser, against the running stack with the demo seed.

/** Steps 1 and 2 of a transfer to an account number: the data, then the check of the payee. */
async function fillTransfer(page: Page, accountNumber: string, amount: string, description?: string) {
  await goTo(page, 'Bonifici');
  await page.getByLabel('Numero di conto del beneficiario').fill(accountNumber);
  await page.getByLabel('Importo').fill(amount);
  if (description) await page.getByLabel('Causale').fill(description);
  await page.getByRole('button', { name: 'Continua' }).click();
}

/** From the check of the payee to the confirmation screen. */
async function toConfirmation(page: Page) {
  await expect(page.getByRole('heading', { name: 'Verifica i dati' })).toBeVisible();
  await page.getByRole('button', { name: 'Continua' }).click();
  await expect(page.getByRole('heading', { name: 'Conferma il bonifico' })).toBeVisible();
}

test('the demo script works in the browser', async ({ page, request }) => {
  const problems = watchConsole(page);
  const bobNumber = await accountNumberOf(request, BOB);

  // 1. Sign in; 2. the dashboard: balance, accounts, latest movements.
  await signIn(page, ALICE);
  await expect(page.getByText(/^(Buongiorno|Buon pomeriggio|Buonasera|Buonanotte), Alice$/)).toBeVisible();
  const before = await totalBalanceCents(page);
  expect(before).toBeGreaterThan(0);
  await expect(page.getByRole('region', { name: 'Ultimi movimenti' }).getByRole('listitem').first()).toBeVisible();

  // 3. The statement as a ledger: entry numbers and running balance; other customers are masked (DI-33).
  await goTo(page, 'Movimenti');
  const ledger = page.getByRole('table', { name: /Movimenti di/ });
  await expect(ledger.getByRole('columnheader', { name: 'N.' })).toBeVisible();
  await expect(ledger.getByRole('columnheader', { name: 'Saldo' })).toBeVisible();
  await expect(ledger.getByRole('row').nth(1)).toBeVisible();
  await expect(page.getByText('Bob Bianchi')).toHaveCount(0);
  await shot(page, 'flow-01-estratto');

  // Filters are real: asking for money out, every line shown is a debit; for money in, every line a
  // credit; then cleared. Both directions, so the check does not depend on what the latest page holds.
  const amounts = () => ledger.locator('tbody tr td:nth-child(5)').allInnerTexts();
  await page.getByText('Uscite', { exact: true }).click();
  await expect(page).toHaveURL(/direzione=DEBIT/);
  await expect.poll(async () => (await amounts()).length > 0 && (await amounts()).every((text) => text.startsWith('−'))).toBe(true);
  await page.getByText('Entrate', { exact: true }).click();
  await expect(page).toHaveURL(/direzione=CREDIT/);
  await expect.poll(async () => (await amounts()).length > 0 && (await amounts()).every((text) => text.startsWith('+'))).toBe(true);
  await page.getByRole('button', { name: 'Azzera filtri' }).first().click();
  await expect(page).not.toHaveURL(/direzione/);

  // 4. Transfer, step 1: validation in the browser first.
  await fillTransfer(page, 'FB97 0000 0000 0002', '10,005');
  await expect(page.getByText('Numero di conto non valido: controlla le cifre.')).toBeVisible();
  await expect(page.getByText('Al massimo 2 decimali.')).toBeVisible();

  // The check of the payee refuses WORLD.
  await page.getByLabel('Numero di conto del beneficiario').fill('FB97 0000 0000 0001');
  await page.getByLabel('Importo').fill('1,00');
  await page.getByRole('button', { name: 'Continua' }).click();
  await expect(page.getByText('Questo conto non può ricevere bonifici.')).toBeVisible();

  // Step 2: the payee by the masked name of its holder, never the account's name nor the full name.
  await page.getByLabel('Numero di conto del beneficiario').fill(bobNumber);
  await page.getByLabel('Importo').fill('1,50');
  await page.getByLabel('Causale').fill('Caffè (Playwright)');
  await page.getByRole('button', { name: 'Continua' }).click();
  await expect(page.getByRole('heading', { name: 'Verifica i dati' })).toBeVisible();
  await expect(page.getByTestId('payee-name')).toHaveText('Bob B.');
  await expect(page.getByText('Bob Bianchi')).toHaveCount(0);
  await expect(page.getByText('Saldo dopo il bonifico')).toBeVisible();
  await shot(page, 'flow-02-verifica');

  // Step 3: confirmation; step 4: the receipt.
  await page.getByRole('button', { name: 'Continua' }).click();
  await expect(page.getByRole('heading', { name: 'Conferma il bonifico' })).toBeVisible();
  await shot(page, 'flow-03-conferma');
  await page.getByRole('button', { name: 'Conferma e invia' }).click();
  await expect(page.getByRole('heading', { name: 'Bonifico eseguito' })).toBeVisible();
  await expect(page.getByTestId('receipt-amount')).toHaveText('1,50 €');
  await expect(page.getByText('Identificativo operazione')).toBeVisible();
  await shot(page, 'flow-04-esito');

  // 5. Balances updated.
  await page.getByRole('link', { name: 'Torna ai conti' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Conti' })).toBeVisible();
  await goTo(page, 'Dashboard');
  await expect.poll(() => totalBalanceCents(page)).toBe(before - 150);

  // 6. Insufficient funds: warned at the check, refused by the bank, shown as an error; nothing moves.
  await fillTransfer(page, bobNumber, '999999,00');
  await expect(page.getByText('L’importo supera il saldo disponibile')).toBeVisible();
  await toConfirmation(page);
  await page.getByRole('button', { name: 'Conferma e invia' }).click();
  await expect(page.getByText('Saldo insufficiente.')).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Dati del bonifico' })).toBeVisible();
  await goTo(page, 'Dashboard');
  expect(await totalBalanceCents(page)).toBe(before - 150);

  // 7. Reload on an inner page: the session comes back from the HttpOnly cookie, on the same page.
  await goTo(page, 'Conti');
  await page.reload();
  await expect(page.getByRole('heading', { level: 1, name: 'Conti' })).toBeVisible();

  // 8. An expired access token: the next request gets a 401, the client renews once and retries.
  let forced401 = false;
  await page.route('**/api/v1/accounts', async (route) => {
    if (!forced401) {
      forced401 = true;
      await route.fulfill({ status: 401, contentType: 'application/problem+json', body: '{"code":"UNAUTHENTICATED"}' });
    } else {
      await route.continue();
    }
  });
  const renewal = page.waitForRequest('**/api/v1/auth/refresh');
  await page.reload();
  await renewal;
  await expect(page.getByRole('link', { name: 'Movimenti' }).last()).toBeVisible();
  await page.unroute('**/api/v1/accounts');

  // 9. Sign out from the account menu: back to the login page, and a reload does not bring the session back.
  await page.getByRole('button', { name: /Menu account/ }).click();
  await page.getByRole('button', { name: 'Esci' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Accedi' })).toBeVisible();
  await page.reload();
  await expect(page.getByRole('heading', { level: 1, name: 'Accedi' })).toBeVisible();

  expect(problems).toEqual([]);
});

test('a lost response is checked, never repeated as a second transfer', async ({ page, request }) => {
  // API §8.4: the transfer is executed but the browser gets a network error. The client retries with
  // the same key, the server replays the saved response, and the money moves once.
  const problems = watchConsole(page);
  const bobNumber = await accountNumberOf(request, BOB);
  await signIn(page, ALICE);
  const before = await totalBalanceCents(page);

  const keys: string[] = [];
  let lost = false;
  await page.route('**/api/v1/transfers', async (route) => {
    keys.push(route.request().headers()['idempotency-key'] ?? '');
    if (!lost) {
      lost = true;
      await route.fetch(); // the server executes the transfer...
      await route.abort('failed'); // ...and the browser never sees the answer
    } else {
      await route.continue();
    }
  });

  await fillTransfer(page, bobNumber, '2,00');
  await toConfirmation(page);
  await page.getByRole('button', { name: 'Conferma e invia' }).click();
  await expect(page.getByRole('heading', { name: 'Bonifico eseguito' })).toBeVisible({ timeout: 15_000 });

  expect(keys).toHaveLength(2);
  expect(keys[0]).toBe(keys[1]);
  await goTo(page, 'Dashboard');
  await expect.poll(() => totalBalanceCents(page)).toBe(before - 200);
  expect(await page.evaluate(() => Object.keys(localStorage).filter((k) => k.startsWith('bankingsim.pending')).map((k) => localStorage.getItem(k)))).toEqual(['[]']);
  expect(problems).toEqual([]);
});

test('with no answer at all the outcome is verified with the bank, and the transfer is not sent again', async ({ page, request }) => {
  // The transfer is executed, then the network goes away for every attempt. The page must not say
  // "failed" and must not offer to repeat: it asks the bank what happened to that key, and shows it.
  const problems = watchConsole(page);
  const bobNumber = await accountNumberOf(request, BOB);
  await signIn(page, ALICE);
  const before = await totalBalanceCents(page);

  const keys: string[] = [];
  await page.route('**/api/v1/transfers', async (route) => {
    keys.push(route.request().headers()['idempotency-key'] ?? '');
    if (keys.length === 1) await route.fetch(); // executed once by the server
    await route.abort('failed'); // no attempt ever gets an answer
  });

  await fillTransfer(page, bobNumber, '3,00', 'Esito incerto (Playwright)');
  await toConfirmation(page);
  await page.getByRole('button', { name: 'Conferma e invia' }).click();

  // Three attempts with the same key, then the check: executed, with the details saved by the bank.
  await expect(page.getByRole('heading', { name: 'Bonifico eseguito' })).toBeVisible({ timeout: 20_000 });
  await expect(page.getByText('Esito verificato con la banca: eseguito una sola volta.')).toBeVisible();
  await expect(page.getByTestId('receipt-amount')).toHaveText('3,00 €');
  expect(new Set(keys).size).toBe(1);
  expect(keys).toHaveLength(3);
  await shot(page, 'flow-05-esito-verificato');

  await page.unroute('**/api/v1/transfers');
  await goTo(page, 'Dashboard');
  await expect.poll(() => totalBalanceCents(page)).toBe(before - 300);
  expect(problems).toEqual([]);
});

test('two clicks on the confirmation send one transfer', async ({ page, request }) => {
  const bobNumber = await accountNumberOf(request, BOB);
  await signIn(page, ALICE);
  const before = await totalBalanceCents(page);

  let posts = 0;
  await page.route('**/api/v1/transfers', async (route) => {
    posts++;
    await new Promise((resolve) => setTimeout(resolve, 400)); // keeps the first request in flight
    await route.continue();
  });

  await fillTransfer(page, bobNumber, '0,50');
  await toConfirmation(page);
  await page.getByRole('button', { name: 'Conferma e invia' }).dblclick();
  await expect(page.getByRole('heading', { name: 'Bonifico eseguito' })).toBeVisible();

  expect(posts).toBe(1);
  await goTo(page, 'Dashboard');
  await expect.poll(() => totalBalanceCents(page)).toBe(before - 50);
});

test('a session the server no longer accepts ends on the login page, with the reason', async ({ page }) => {
  await signIn(page, ALICE);

  // The session is revoked behind the application's back (as a sign-out in another tab would do),
  // then the access token expires: the next request gets a 401 and the renewal is refused.
  const revoked = await page.evaluate(async () => (await fetch('/api/v1/auth/logout', { method: 'POST' })).status);
  expect(revoked).toBe(204);
  await page.route('**/api/v1/accounts', (route) =>
    route.fulfill({ status: 401, contentType: 'application/problem+json', body: '{"code":"UNAUTHENTICATED"}' }),
  );

  await page.getByRole('navigation', { name: 'Sezioni' }).getByRole('link', { name: 'Conti', exact: true }).click();

  await expect(page.getByRole('heading', { level: 1, name: 'Accedi' })).toBeVisible();
  await expect(page.getByText('Sessione scaduta')).toBeVisible();
});

test('the application can be used from the keyboard', async ({ page }) => {
  await page.goto('/');
  await page.getByLabel('Email').fill(ALICE);
  await page.getByLabel('Email').press('Tab');
  await page.keyboard.type('demo-password-only');
  await page.keyboard.press('Enter');
  await expect(page.getByRole('heading', { level: 1, name: 'Dashboard' })).toBeVisible();

  // The first Tab stop is the link that skips the navigation; it moves the focus into the content.
  await page.reload();
  await expect(page.getByRole('heading', { level: 1, name: 'Dashboard' })).toBeVisible();
  await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: 'Vai al contenuto' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.locator('main#contenuto')).toBeFocused();

  // A section is opened with Enter, and its heading takes the focus.
  await page.getByRole('navigation', { name: 'Sezioni' }).getByRole('link', { name: 'Bonifici', exact: true }).focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('heading', { level: 1, name: 'Bonifici' })).toBeFocused();

  // The account menu opens with Enter and closes with Escape, giving the focus back to its button.
  const menu = page.getByRole('button', { name: /Menu account/ });
  await menu.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('link', { name: 'Profilo' }).last()).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(menu).toBeFocused();
  await expect(menu).toHaveAttribute('aria-expanded', 'false');
});

/** Each tab reloads; the session comes back through a renewal of the shared HttpOnly cookie. */
async function reloadTogether(tabs: Page[]) {
  await Promise.all(tabs.map((tab) => tab.reload()));
  for (const tab of tabs) {
    await expect(tab.getByRole('heading', { level: 1, name: 'Dashboard' })).toBeVisible({ timeout: 15_000 });
  }
}

test('two tabs renew one at a time through Web Locks', async ({ browser }) => {
  // DI-18: each renewal is held 1.5 s by the test. Two tabs reloading together would overlap; with
  // the shared lock the second tab sends its renewal only after the first one has finished.
  const context = await browser.newContext();
  const tabs = [await context.newPage(), await context.newPage()];
  const problems = tabs.flatMap((tab) => watchConsole(tab));
  await signIn(tabs[0]!, ALICE);
  await tabs[1]!.goto('/');
  await expect(tabs[1]!.getByRole('heading', { level: 1, name: 'Dashboard' })).toBeVisible();

  const renewals: { sent: number; finished?: number; status?: number }[] = [];
  context.on('request', (request) => {
    if (request.url().endsWith('/api/v1/auth/refresh')) renewals.push({ sent: Date.now() });
  });
  context.on('requestfinished', async (request) => {
    if (!request.url().endsWith('/api/v1/auth/refresh')) return;
    const renewal = renewals.find((r) => r.finished === undefined)!;
    renewal.finished = Date.now();
    renewal.status = (await request.response())?.status();
  });
  await context.route('**/api/v1/auth/refresh', async (route) => {
    await new Promise((resolve) => setTimeout(resolve, 1_500));
    await route.continue();
  });

  await reloadTogether(tabs);

  expect(renewals.map((r) => r.status)).toEqual([200, 200]);
  expect(renewals[1]!.sent).toBeGreaterThanOrEqual(renewals[0]!.finished!);
  expect(problems).toEqual([]);
  await context.close();
});

test('without Web Locks, the tab that loses the race retries and stays signed in', async ({ browser }) => {
  // DI-18 fallback: both renewals carry the same cookie. The server rotates it once and answers the
  // other 401 REFRESH_TOKEN_ROTATED without Set-Cookie; that tab waits and retries with the new cookie.
  const context = await browser.newContext();
  await context.addInitScript(() => {
    Object.defineProperty(Navigator.prototype, 'locks', { get: () => undefined, configurable: true });
  });
  const tabs = [await context.newPage(), await context.newPage()];
  const problems = tabs.flatMap((tab) => watchConsole(tab));
  await signIn(tabs[0]!, ALICE);
  await tabs[1]!.goto('/');
  await expect(tabs[1]!.getByRole('heading', { level: 1, name: 'Dashboard' })).toBeVisible();

  // Hold the first two renewals until both have been sent, so both leave with the same cookie.
  const held: (() => void)[] = [];
  const bothSent = new Promise<void>((resolve) => held.push(resolve));
  let renewalsSeen = 0;
  await context.route('**/api/v1/auth/refresh', async (route) => {
    renewalsSeen++;
    if (renewalsSeen <= 2) {
      if (renewalsSeen === 2) held[0]!();
      await bothSent;
    }
    await route.continue();
  });
  const answers: Promise<string>[] = [];
  context.on('response', (response) => {
    if (response.url().endsWith('/api/v1/auth/refresh')) {
      answers.push(response.text().then((body) => `${response.status()} ${response.ok() ? '' : (JSON.parse(body) as { code: string }).code}`.trim()));
    }
  });

  await reloadTogether(tabs);

  expect((await Promise.all(answers)).sort()).toEqual(['200', '200', '401 REFRESH_TOKEN_ROTATED']);
  expect(problems).toEqual([]);
  await context.close();
});

test('a person changes their name, then their password, and signs in again with the new one', async ({ page }) => {
  // On a user of its own: the demo users keep their password.
  const email = `e2e-profile-${Date.now()}@example.com`;
  const oldPassword = 'una-frase-lunga-di-prova';
  const newPassword = 'un’altra-frase-ancora-piu-lunga';
  await page.goto('/');
  await page.getByRole('button', { name: 'Registrati' }).click();
  await page.getByLabel('Nome e cognome').fill('Elena Prova');
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(oldPassword);
  await page.getByRole('button', { name: 'Crea l’account' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Dashboard' })).toBeVisible();

  // The name: edited in place, shown at once in the header and in the greeting.
  await page.getByRole('button', { name: /Menu account/ }).click();
  await page.getByRole('link', { name: 'Profilo' }).last().click();
  await page.getByRole('button', { name: 'Modifica' }).click();
  await page.getByLabel('Nome e cognome').fill('Elena Maria Prova');
  await page.getByRole('button', { name: 'Salva il nome' }).click();
  await expect(page.getByText('Nome aggiornato.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Menu account di Elena Maria Prova' })).toBeVisible();

  // The password: mistakes are caught next to their field, the wrong current one is refused by the bank.
  await page.getByLabel('Password attuale').fill('non-la-password-giusta');
  await page.getByLabel('Nuova password', { exact: true }).fill('corta');
  await page.getByLabel('Ripeti la nuova password').fill('diversa');
  await page.getByRole('button', { name: 'Cambia la password' }).click();
  await expect(page.getByText(/Almeno 12 caratteri: una frase/)).toBeVisible();
  await expect(page.getByText('Le due password non coincidono.')).toBeVisible();
  await page.getByLabel('Nuova password', { exact: true }).fill(newPassword);
  await page.getByLabel('Ripeti la nuova password').fill(newPassword);
  await page.getByRole('button', { name: 'Cambia la password' }).click();
  await expect(page.getByText('La password attuale non è corretta.')).toBeVisible();

  // With the right one: every session is over, this one too, and the login page says why.
  await page.getByLabel('Password attuale').fill(oldPassword);
  await page.getByRole('button', { name: 'Cambia la password' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Accedi' })).toBeVisible();
  await expect(page.getByText('Password cambiata')).toBeVisible();
  await page.reload();
  await expect(page.getByRole('heading', { level: 1, name: 'Accedi' })).toBeVisible();

  // The old password is refused, the new one works.
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(oldPassword);
  await page.getByRole('button', { name: 'Accedi' }).click();
  await expect(page.getByText('Email o password non corrette.')).toBeVisible();
  await page.getByLabel('Password', { exact: true }).fill(newPassword);
  await page.getByRole('button', { name: 'Accedi' }).click();
  // Signed in again, on the page the person was on, with the name changed before.
  await expect(page.getByRole('heading', { level: 1, name: 'Profilo' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Menu account di Elena Maria Prova' })).toBeVisible();
});

test('the analytics of the demo user with history show real spending by category and month', async ({ page, request }) => {
  // Giulia has months of generated history (the demo seed). The figures on the page must be the ones
  // the API computes from her movements: read both, compare.
  const problems = watchConsole(page);
  const login = await request.post('/api/v1/auth/login', { data: { email: GIULIA, password: PASSWORD } });
  const { accessToken } = (await login.json()) as { accessToken: string };
  const headers = { Authorization: `Bearer ${accessToken}` };
  const cashflow = (await (await request.get('/api/v1/analytics/cashflow?months=6', { headers })).json()) as {
    months: { month: string; outflow: { amount: string } }[];
  };
  const withSpending = cashflow.months.filter((month) => Number(month.outflow.amount) > 0);
  expect(withSpending.length, 'several months of spending').toBeGreaterThanOrEqual(5);
  const previous = cashflow.months.at(-2)!.month;
  const spending = (await (await request.get(`/api/v1/analytics/spending?month=${previous}`, { headers })).json()) as {
    total: { amount: string };
    categories: { category: string }[];
  };
  expect(spending.categories.map((category) => category.category)).toEqual(expect.arrayContaining(['HOUSING', 'GROCERIES']));

  await signIn(page, GIULIA);
  await goTo(page, 'Analisi delle spese');
  await page.getByRole('button', { name: 'Mese precedente' }).click();
  await expect(page).toHaveURL(new RegExp(`mese=${previous}`));
  const expectedTotal = Number(spending.total.amount).toLocaleString('it-IT', { minimumFractionDigits: 2, useGrouping: 'always' });
  await expect(page.getByTestId('month-spending')).toHaveText(`${expectedTotal} €`);
  await expect(page.getByRole('list', { name: /Spese per categoria/ }).getByText('Casa e affitto')).toBeVisible();
  await expect(page.getByRole('list', { name: /Spese per categoria/ }).getByText('Spesa alimentare')).toBeVisible();

  // The chart has one column per month, each reachable from the keyboard with its values.
  const columns = page.getByRole('button', { name: /: entrate .* euro, uscite .* euro/ });
  await expect(columns).toHaveCount(6);
  await columns.nth(4).focus();
  await expect(page.getByRole('status').filter({ hasText: 'Netto' })).toBeVisible();
  await page.getByText('Vedi i dati in tabella').click();
  await expect(page.getByRole('table', { name: /Entrate, uscite e netto per mese/ }).getByRole('row')).toHaveCount(7);
  await shot(page, 'flow-06-analisi');
  expect(problems).toEqual([]);
});

test('a new account is opened once and appears with its number', async ({ page }) => {
  // On a user of its own, so the demo users keep one account each and stay under the limit of five.
  const email = `e2e-${Date.now()}@example.com`;
  await page.goto('/');
  await page.getByRole('button', { name: 'Registrati' }).click();
  await page.getByLabel('Nome e cognome').fill('Elena Prova');
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password', { exact: true }).fill('una-frase-lunga-di-prova');
  await page.getByRole('button', { name: 'Crea l’account' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Dashboard' })).toBeVisible();
  await expect(page.getByText('Non hai ancora un conto aperto.')).toBeVisible();

  await goTo(page, 'Conti');
  await expect(page.getByRole('heading', { name: 'Non hai ancora un conto' })).toBeVisible();
  // One way to open an account, also when there is none: the button at the top of the page.
  await expect(page.getByRole('main').getByRole('button', { name: /Apri/ })).toHaveCount(1);
  await page.getByRole('button', { name: 'Apri un conto' }).click();
  await page.getByText('Conto deposito', { exact: true }).click();
  await page.getByLabel('Nome del conto').fill('Vacanze');
  await page.getByRole('button', { name: 'Apri il conto' }).click();

  await expect(page.getByText('Vacanze aperto.')).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Vacanze' })).toBeVisible();
  await expect(page.getByText('1 conto')).toBeVisible();
  await expect(page.getByText(/^FB\d{2}( \d{4}){3}$/)).toBeVisible();
  // With an account, still a single invitation to open another: no second card that does the same.
  await expect(page.getByRole('main').getByRole('button', { name: /Apri/ })).toHaveCount(1);
});

test('the dashboard and the analysis read the same figures, and they match the API', async ({ page, request }) => {
  // The regression of 17 November: the spending widget and the analysis page showed "Risorsa non
  // trovata" because the server had no analytics routes. Here both pages must show the API's numbers.
  const problems = watchConsole(page);
  const login = await request.post('/api/v1/auth/login', { data: { email: GIULIA, password: PASSWORD } });
  const { accessToken } = (await login.json()) as { accessToken: string };
  const headers = { Authorization: `Bearer ${accessToken}` };
  const cashflowResponse = await request.get('/api/v1/analytics/cashflow?months=6', { headers });
  expect(cashflowResponse.status(), 'the server exposes the analytics').toBe(200);
  const cashflow = (await cashflowResponse.json()) as { months: { month: string; inflow: { amount: string }; outflow: { amount: string } }[] };
  const current = cashflow.months.at(-1)!;
  const euro = (amount: string) => `${Number(amount).toLocaleString('it-IT', { minimumFractionDigits: 2, useGrouping: 'always' })} €`;

  await signIn(page, GIULIA);
  await expect(page.getByRole('heading', { name: 'Spese del mese per categoria' })).toBeVisible();
  await expect(page.getByRole('alert')).toHaveCount(0);
  await expect(page.getByTestId('month-inflow')).toContainText(euro(current.inflow.amount));
  await expect(page.getByTestId('month-outflow')).toContainText(euro(current.outflow.amount));

  await goTo(page, 'Analisi delle spese');
  await expect(page.getByTestId('month-spending')).toHaveText(euro(current.outflow.amount));
  await expect(page.getByRole('alert')).toHaveCount(0);
  expect(problems).toEqual([]);
});
