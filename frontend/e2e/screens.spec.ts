import { expect, test } from '@playwright/test';
import { ALICE, GIULIA, goTo, horizontalOverflow, shot, signIn, watchConsole } from './support';

// Every screen at the three widths of the brief: it renders, nothing overflows sideways, and the
// console stays clean. With BANKINGSIM_E2E_SHOTS set, each screen is saved as an image to look at.

const VIEWPORTS = [
  { name: 'desktop', width: 1440, height: 900, mobile: false },
  { name: 'tablet', width: 768, height: 1024, mobile: false },
  { name: 'mobile', width: 390, height: 844, mobile: true },
];

// Section name in the navigation, and its h1.
const SECTIONS = [
  { link: 'Conti', heading: 'Conti', short: 'Conti' },
  { link: 'Movimenti', heading: 'Movimenti', short: 'Movimenti' },
  { link: 'Bonifici', heading: 'Bonifici', short: 'Bonifico' },
  { link: 'Analisi delle spese', heading: 'Analisi delle spese', short: 'Analisi' },
];

for (const viewport of VIEWPORTS) {
  test(`every screen renders without overflow at ${viewport.width} px`, async ({ browser }) => {
    const context = await browser.newContext({
      viewport: { width: viewport.width, height: viewport.height },
      isMobile: viewport.mobile,
      hasTouch: viewport.mobile,
    });
    const page = await context.newPage();
    const problems = watchConsole(page);

    await page.goto('/');
    await expect(page.getByRole('heading', { level: 1, name: 'Accedi' })).toBeVisible();
    await shot(page, `${viewport.name}-01-accesso`);
    expect(await horizontalOverflow(page)).toBeLessThanOrEqual(0);

    await signIn(page, ALICE);
    await expect(page.getByTestId('total-balance')).toBeVisible();
    await expect(page.getByRole('region', { name: 'Ultimi movimenti' }).getByRole('listitem').first()).toBeVisible();
    await shot(page, `${viewport.name}-02-dashboard`);
    expect(await horizontalOverflow(page)).toBeLessThanOrEqual(0);

    let index = 3;
    for (const section of SECTIONS) {
      await goTo(page, viewport.mobile ? section.short : section.link, section.heading);
      if (section.heading === 'Movimenti') {
        await expect(page.getByTestId('account-balance')).toBeVisible();
        await expect(page.getByText('Carica altri movimenti').or(page.getByText('Hai visto tutti i movimenti'))).toBeVisible();
      }
      if (section.heading === 'Conti') {
        await expect(page.getByRole('link', { name: 'Movimenti' }).last()).toBeVisible();
      }
      await shot(page, `${viewport.name}-0${index++}-${section.short.toLowerCase()}`);
      expect(await horizontalOverflow(page), `${section.heading} at ${viewport.width}`).toBeLessThanOrEqual(0);
    }

    // The profile is reached from the account menu at every width.
    await page.getByRole('button', { name: /Menu account/ }).click();
    await page.getByRole('link', { name: 'Profilo' }).last().click();
    await expect(page.getByRole('heading', { level: 1, name: 'Profilo' })).toBeVisible();
    await shot(page, `${viewport.name}-07-profilo`);
    expect(await horizontalOverflow(page)).toBeLessThanOrEqual(0);

    await page.goto('/pagina-che-non-esiste');
    await expect(page.getByRole('heading', { name: 'Questa pagina non esiste' })).toBeVisible();

    expect(problems).toEqual([]);
    await context.close();
  });
}

test('the desktop sidebar can be reduced to its icons, and stays so after a reload', async ({ browser }) => {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  const page = await context.newPage();
  const problems = watchConsole(page);
  await signIn(page, ALICE);

  const sidebar = page.locator('#menu-laterale');
  const width = async () => (await sidebar.boundingBox())?.width;
  // The page makes room for the sidebar: its padding follows the width.
  const room = () => page.evaluate(() => getComputedStyle(document.getElementById('menu-laterale')!.parentElement!).paddingLeft);
  await expect.poll(width).toBe(256);
  expect(await room()).toBe('256px');

  await page.getByRole('button', { name: 'Riduci il menu' }).click();
  await expect.poll(width).toBe(76);
  await expect.poll(room).toBe('76px');
  await expect(sidebar.getByText('Banking Simulator', { exact: true })).toBeHidden();
  await shot(page, 'desktop-08-menu-ridotto');
  expect(await horizontalOverflow(page)).toBeLessThanOrEqual(0);

  // The rail keeps every section, by name for a screen reader and by tooltip for the mouse.
  const conti = page.getByRole('navigation', { name: 'Sezioni' }).getByRole('link', { name: 'Conti', exact: true });
  await expect(conti).toHaveAttribute('title', 'Conti');
  await conti.click();
  await expect(page.getByRole('heading', { level: 1, name: 'Conti' })).toBeVisible();

  await page.reload();
  await expect(page.getByRole('heading', { level: 1, name: 'Conti' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Espandi il menu' })).toBeVisible();
  expect(await width()).toBe(76);

  await page.getByRole('button', { name: 'Espandi il menu' }).click();
  await expect.poll(width).toBe(256);
  await expect(sidebar.getByText('Banking Simulator', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Riduci il menu' })).toBeFocused();

  expect(problems).toEqual([]);
  await context.close();
});

test('a tablet has the rail only, with nothing to toggle', async ({ browser }) => {
  const context = await browser.newContext({ viewport: { width: 768, height: 1024 } });
  const page = await context.newPage();
  await signIn(page, ALICE);
  await expect.poll(async () => (await page.locator('#menu-laterale').boundingBox())?.width).toBe(76);
  await expect(page.getByRole('button', { name: /il menu$/ })).toBeHidden();
  await context.close();
});

test('the chart of the analysis follows the window when it gets narrower', async ({ browser }) => {
  // The window narrows (a tablet turned, DevTools docked beside the page): the chart must shrink with
  // it. Before the fix it kept its first width and the page overflowed by 208 px at 768.
  const context = await browser.newContext({ viewport: { width: 1000, height: 900 } });
  const page = await context.newPage();
  await signIn(page, GIULIA);
  await goTo(page, 'Analisi delle spese');
  const chart = page.getByRole('img', { name: /Entrate e uscite degli ultimi/ });
  await expect(chart).toBeVisible();

  await page.setViewportSize({ width: 768, height: 1024 });
  await expect.poll(() => horizontalOverflow(page)).toBeLessThanOrEqual(0);
  expect((await chart.boundingBox())!.width).toBeLessThan(768);
  await context.close();
});
