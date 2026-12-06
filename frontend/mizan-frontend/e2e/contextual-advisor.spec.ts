import { expect, test } from '@playwright/test';
import { randomUUID } from 'node:crypto';
import { mkdir, writeFile } from 'node:fs/promises';
import { resolve } from 'node:path';

const isolatedApi = process.env['MIZAN_ADVISOR_E2E_API'];
const configuredApi = 'http://localhost:8081';

test('contextual Advisor preserves declarations, exact tools and month isolation', async ({ page, request }, testInfo) => {
  test.skip(!isolatedApi, 'Opt-in: start the isolated Advisor backend and real loopback FastAPI first.');
  test.setTimeout(240_000);
  if (isolatedApi !== 'http://127.0.0.1:18081') throw new Error('Use the isolated backend on loopback port 18081.');
  const email = `advisor-${randomUUID()}@mizan.test`;
  const registered = await request.post(`${isolatedApi}/api/auth/register`, { data: {
    fullName: 'Fictional conversational merchant', email, password: 'fixture-advisor-only',
    businessName: 'Fictional Advisor Test', activityType: 'EPICERIE', governorate: 'Tunis', activityStartYear: 2020,
  } });
  expect(registered.status()).toBe(201);
  const identity = await registered.json();
  const headers = { Authorization: `Bearer ${identity.token}` };
  for (const transaction of [
    { type: 'REVENUE', category: 'SALES', amountMillimes: 1_000_000, transactionDate: '2026-11-10' },
    { type: 'EXPENSE', category: 'RENT', amountMillimes: 730_000, transactionDate: '2026-11-11' },
  ]) {
    expect((await request.post(`${isolatedApi}/api/transactions`, { headers, data: transaction })).status()).toBe(201);
  }
  const browserErrors: string[] = [];
  page.on('pageerror', error => browserErrors.push(error.name));
  // Test-only proxy forwards real traffic; it does not synthesize an AI or database response.
  await page.route(`${configuredApi}/api/**`, async route => {
    const response = await route.fetch({ url: isolatedApi + new URL(route.request().url()).pathname, maxRedirects: 0 });
    await route.fulfill({ response });
  });
  await page.goto('/connexion');
  await page.getByLabel('Email', { exact: true }).fill(email);
  await page.getByLabel('Mot de passe', { exact: true }).fill('fixture-advisor-only');
  await page.getByRole('button', { name: 'Se connecter →', exact: true }).click();
  await expect(page).toHaveURL(/\/dashboard$/);
  await page.locator('#main-nav').getByRole('link', { name: 'Assistant', exact: true }).click();
  await page.locator('#reportingMonth').fill('2026-11');
  const replies = [];
  async function send(text: string) {
    await page.getByLabel('Ta question', { exact: true }).fill(text);
    const pending = page.waitForResponse(response => response.url() === `${configuredApi}/api/ai/advisor/ask`
      && response.request().method() === 'POST');
    await page.getByRole('button', { name: 'Envoyer', exact: true }).click();
    const response = await pending;
    expect(response.status()).toBe(200);
    const reply = await response.json();
    expect(reply.answer).not.toContain('dépasse les analyses');
    await expect(page.locator('.advisor').last()).toContainText(reply.answer);
    await expect.poll(() => page.locator('.conversation').evaluate(element => element.scrollHeight - element.scrollTop - element.clientHeight)).toBeLessThanOrEqual(2);
    replies.push(reply);
    return { reply, sent: response.request().postDataJSON() };
  }
  const first = await send('Comment améliorer ma trésorerie ?');
  expect(first.reply.answer).toContain('270 DT');
  expect(first.reply.follow_up_question).toContain('encaissements');
  const flows = await send('je prévois un paiement de 800dt et encaissement de 1000dt');
  expect(flows.sent.history.at(-1).text).toContain(first.reply.follow_up_question);
  expect(flows.sent.conversationState.awaiting).toBe('expected_flows');
  expect(flows.reply.evidence.find(row => row.metric === 'expected_net_movement').value).toBe(200000);
  expect(flows.reply.evidence.find(row => row.metric === 'net_flow').value).toBe(270000);
  const correction = await send('En fait, le paiement sera de 1 200 DT.');
  expect(correction.reply.evidence.find(row => row.metric === 'expected_net_movement').value).toBe(-200000);
  expect(correction.reply.conversation_state.facts.find(row => row.key === 'expected_receipts').value).toBe(1000000);
  const artifacts = resolve(testInfo.outputDir, 'artifacts');
  await mkdir(artifacts, { recursive: true });
  await page.screenshot({ path: resolve(artifacts, 'advisor-correction-desktop.png'), fullPage: true });
  const debt = await send('J’ai un crédit bancaire de 15 000 DT et je rembourse 500 DT par mois.');
  expect(debt.reply.conversation_state.facts.find(row => row.key === 'debt_balance').value).toBe(15000000);
  expect(debt.reply.evidence.find(row => row.metric === 'repayment_above_recorded_flow').value).toBe(230000);
  const noDebt = await send('Non, aucun crédit.');
  expect(noDebt.reply.conversation_state.facts.some(row => row.key === 'monthly_repayment')).toBe(false);
  expect(noDebt.reply.conversation_state.facts.find(row => row.key === 'debt_balance').value).toBe(0);
  await send('Quel est mon solde bancaire actuel ?');
  await expect(page.locator('.advisor').last()).toContainText('pas accès');
  expect(await page.locator('.advisor li').allTextContents()).not.toContain('');
  await page.setViewportSize({ width: 390, height: 844 });
  await expect.poll(() => page.locator('.conversation').evaluate(element => element.scrollHeight - element.scrollTop - element.clientHeight)).toBeLessThanOrEqual(2);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.screenshot({ path: resolve(artifacts, 'advisor-mobile.png'), fullPage: true });
  await page.locator('#reportingMonth').fill('2026-10');
  await expect(page.locator('[role="log"]')).toBeEmpty();
  const october = await send('Tu me conseilles quoi pour mon commerce ?');
  expect(october.sent.history).toEqual([]);
  expect(october.sent.conversationState).toBeUndefined();
  expect(october.reply.conversation_state.facts).toEqual([]);
  expect(october.reply.evidence.find(row => row.metric === 'net_flow').value).toBe(0);
  const ledger = await request.get(`${isolatedApi}/api/transactions`, { headers });
  expect((await ledger.json()).length).toBe(2);
  expect(browserErrors).toEqual([]);
  await writeFile(resolve(artifacts, 'verification.json'), JSON.stringify({
    baselineMonth: '2026-11', recordedNetFlowMillimes: 270000, expectedNetMovementMillimes: 200000,
    correctedNetMovementMillimes: -200000, debtMillimes: 15000000, monthlyInstallmentMillimes: 500000,
    debtClearedByMerchant: true, ledgerRowsAfterChat: 2, monthIsolation: true,
    sources: replies.map(reply => reply.generation_source),
    interpretationStatuses: replies.map(reply => reply.interpretation_status), browserErrors,
  }, null, 2));
});
