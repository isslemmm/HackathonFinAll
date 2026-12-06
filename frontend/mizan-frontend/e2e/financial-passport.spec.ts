import { expect, Page, test } from '@playwright/test';
import { createHash, randomUUID } from 'node:crypto';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { resolve } from 'node:path';

const isolatedApi = process.env['MIZAN_PASSPORT_E2E_API'];
const configuredApi = 'http://localhost:8081';
const period = { periodStart: '2025-09-01', periodEnd: '2026-04-30' };

test('merchant generates, retains and downloads real MariaDB passports', async ({ page, browser, request }, testInfo) => {
  test.skip(!isolatedApi, 'Explicitly start a backend against the isolated M4 demo schema, then set MIZAN_PASSPORT_E2E_API.');
  if (isolatedApi !== 'http://127.0.0.1:18081') throw new Error('Use the dedicated loopback test backend on port 18081.');
  const paths: string[] = [];
  const browserErrors: string[] = [];
  page.on('pageerror', error => browserErrors.push(error.name));

  async function useRealIsolatedBackend(target: Page) {
    // Test-only transport proxy, not a fixture response: every request executes real Spring/MariaDB.
    // This leaves the user's running backend on 8081 and production API_URL untouched.
    await target.route(`${configuredApi}/api/**`, async route => {
      const path = new URL(route.request().url()).pathname;
      paths.push(path);
      const response = await route.fetch({ url: `${isolatedApi}${path}`, maxRedirects: 0 });
      await route.fulfill({ response });
    });
  }

  async function login(target: Page, email: string, password: string) {
    await target.goto('/connexion');
    await target.getByLabel('Email', { exact: true }).fill(email);
    await target.getByLabel('Mot de passe', { exact: true }).fill(password);
    await target.getByRole('button', { name: 'Se connecter →', exact: true }).click();
    await expect(target).toHaveURL(/\/dashboard$/);
    await expect(target.locator('.passport')).toBeVisible();
  }

  await useRealIsolatedBackend(page);
  await page.goto('/financial-passport');
  await expect(page).toHaveURL(/\/connexion$/);
  await login(page, 'm4-demo@mizan.test', 'MizanM4Demo!2026');
  await page.locator('.passport').getByRole('link', { name: 'Générer mon passeport' }).click();
  await expect(page).toHaveURL(/\/financial-passport$/);
  await expect(page.getByRole('heading', { name: 'Passeport financier', exact: true })).toBeVisible();
  await expect(page.getByText('Chargement de l’historique…')).toHaveCount(0);
  const beforeIds = await page.locator('.history-item').evaluateAll(items => items.map(item => item.getAttribute('data-passport-id')));
  await page.getByLabel('Date de début', { exact: true }).fill(period.periodStart);
  await page.getByLabel('Date de fin', { exact: true }).fill(period.periodEnd);

  async function generate() {
    const responsePromise = page.waitForResponse(response => response.url() === `${configuredApi}/api/financial-passports`
      && response.request().method() === 'POST');
    await page.getByRole('button', { name: 'Générer mon passeport', exact: true }).click();
    const response = await responsePromise;
    expect(response.status()).toBe(201);
    expect(response.request().postDataJSON()).toEqual(period);
    expect(response.request().headers()['authorization']?.startsWith('Bearer ')).toBe(true);
    const result = await response.json();
    expect(Number.isInteger(result.id)).toBe(true);
    expect(result.downloadUrl).toBe(`/api/financial-passports/${result.id}/pdf`);
    expect(result.metrics.totalRevenueMillimes).toBe(5_210_000);
    expect(result.metrics.totalExpenseMillimes).toBe(3_390_000);
    expect(result.metrics.netFlowMillimes).toBe(1_820_000);
    expect(result.metrics.transactionCount).toBe(45);
    await expect(page.locator('.generated-passport')).toContainText('Ton passeport a été généré.');
    await expect(page.locator('.generated-passport .stats')).toContainText(/5[\s\u202f\u00a0]210 TND/);
    await expect(page.getByText('Chargement de l’historique…')).toHaveCount(0);
    return result;
  }

  const first = await generate();
  await expect(page.locator('.history-item')).toHaveCount(beforeIds.length + 1);
  const downloadPromise = page.waitForEvent('download');
  await page.getByTestId('download-generated').click();
  const download = await downloadPromise;
  expect(download.suggestedFilename()).toBe(`MIZAN-Financial-Passport-${first.id}.pdf`);
  const artifacts = resolve(testInfo.outputDir, 'artifacts');
  await mkdir(artifacts, { recursive: true });
  const pdfPath = resolve(artifacts, 'financial-passport.pdf');
  await download.saveAs(pdfPath);
  const bytes = await readFile(pdfPath);
  expect(bytes.subarray(0, 5).toString()).toBe('%PDF-');
  expect(bytes.length).toBeGreaterThan(10_000);
  expect(createHash('sha256').update(bytes).digest('hex')).toBe(first.pdfSha256);
  await page.reload();
  await expect(page.locator(`.history-item[data-passport-id="${first.id}"]`)).toBeVisible();
  await expect(page.locator('.history-item')).toHaveCount(beforeIds.length + 1);
  await page.getByLabel('Date de début', { exact: true }).fill(period.periodStart);
  await page.getByLabel('Date de fin', { exact: true }).fill(period.periodEnd);
  const second = await generate();
  expect(second.id).not.toBe(first.id);
  await expect(page.locator('.history-item')).toHaveCount(beforeIds.length + 2);
  for (const id of [...beforeIds, String(first.id), String(second.id)]) {
    await expect(page.locator(`.history-item[data-passport-id="${id}"]`)).toHaveCount(1);
  }
  await page.screenshot({ path: resolve(artifacts, 'passport-desktop.png'), fullPage: true });
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.screenshot({ path: resolve(artifacts, 'passport-mobile.png'), fullPage: true });

  const email = `passport-control-${randomUUID()}@mizan.test`;
  const control = await request.post(`${isolatedApi}/api/auth/register`, { data: {
    fullName: 'Fictional passport isolation control', email, password: 'fixture-passport-only',
    businessName: 'Fictional isolated control', activityType: 'EPICERIE', governorate: 'Tunis', activityStartYear: 2020,
  } });
  expect(control.status()).toBe(201);
  const controlAuth = await control.json();
  const foreign = await request.get(`${isolatedApi}${first.downloadUrl}`, {
    headers: { Authorization: `Bearer ${controlAuth.token}` },
  });
  expect(foreign.status()).toBe(404);
  expect((await request.get(`${isolatedApi}${first.downloadUrl}`)).status()).toBe(401);
  const controlContext = await browser.newContext({ baseURL: 'http://localhost:4200' });
  try {
    const controlPage = await controlContext.newPage();
    await useRealIsolatedBackend(controlPage);
    await login(controlPage, email, 'fixture-passport-only');
    await controlPage.locator('.passport a').click();
    await expect(controlPage.getByText('Vous n’avez pas encore généré de passeport financier.')).toBeVisible();
    await expect(controlPage.locator('.history-item')).toHaveCount(0);
    await controlPage.screenshot({ path: resolve(artifacts, 'passport-empty.png'), fullPage: true });
  } finally {
    await controlContext.close();
  }
  expect(paths.some(path => path.startsWith('/api/ai/'))).toBe(false);
  expect(browserErrors).toEqual([]);
  await writeFile(resolve(artifacts, 'verification.json'), JSON.stringify({
    period, initialHistoryCount: beforeIds.length, firstId: first.id, secondId: second.id,
    pdfSha256: first.pdfSha256, metrics: first.metrics, pdfBytes: bytes.length,
    persistedAfterRefresh: true, retainedPriorPassports: true, controlDownloadStatus: foreign.status(),
    anonymousDownloadStatus: 401, horizontalOverflowOnMobile: false, browserErrors,
  }, null, 2));
});
