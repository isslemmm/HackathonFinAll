import { Type } from '@angular/core';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { routes } from '../app.routes';
import { Assistant } from '../pages/assistant/assistant';
import { Monitor } from '../pages/monitor/monitor';
import { Header } from '../shared/header';
import { authInterceptor } from './auth.interceptor';
import { AuthService } from './auth.service';
import { API_URL } from './config';
import { AdvisorConversationState, AdvisorReport, FinancialEvidence, FinancialStatement, MonitorReport } from './models';
import { completedReportingMonth } from './reporting-period';

const monitorEndpoint = `${API_URL}/api/ai/monitor/analyze`;
const advisorEndpoint = `${API_URL}/api/ai/advisor/ask`;
const may = { start: '2026-05-01', end: '2026-05-31', cadence: 'month' } as const;
const april = { start: '2026-04-01', end: '2026-04-30', cadence: 'month' } as const;

const evidence = (metric: string, value: number, reference_period: FinancialEvidence['reference_period'] = null,
                  unit: FinancialEvidence['unit'] = 'millimes'): FinancialEvidence =>
  ({ evidence_id: metric, metric, period: may, reference_period, value, unit, category: null });

const statement = (kind: FinancialStatement['kind'], text: string): FinancialStatement =>
  ({ kind, text, evidence_refs: [] });

const monitor: MonitorReport = {
  summary: 'Flux net observé en mai.', limitations: ['L’historique est limité.'],
  evidence: [
    evidence('revenue', 91_125), evidence('expenses', 30_050), evidence('net_flow', 61_075),
    evidence('net_flow_change', -12_000, april), evidence('transaction_count', 2, null, 'count'),
  ],
  insights: [{
    insight_id: 'expenses', title: 'Dépenses à examiner', severity: 'ATTENTION', evidence_quality: 'LIMITED',
    diagnosis: 'Les dépenses ont augmenté.', observed_facts: [statement('OBSERVED_FACT', 'Facture enregistrée.')],
    hypotheses: [statement('POSSIBLE_HYPOTHESIS', 'Un achat ponctuel.')],
    missing_information: [], recommended_actions: [statement('RECOMMENDED_ACTION', 'Comparer les factures.')],
    clarifying_question: 'As-tu changé de fournisseur ?', generation_source: 'DETERMINISTIC_FALLBACK',
  }],
};

const reply: AdvisorReport = {
  answer: 'D’après les écritures du mois.', follow_up_question: 'Que veux-tu examiner ?',
  observed_facts: [], user_assumptions: [], simulated_results: [], recommended_actions: [],
  limitations: [], generation_source: 'DETERMINISTIC_FALLBACK', interpretation_status: 'NOT_REQUESTED',
  scenario: null,
};

describe('Financial Monitor and Assistant', () => {
  let requests: HttpTestingController;
  let auth: AuthService;
  let jwt: string;

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({ providers: [
      provideRouter(routes), provideHttpClient(withInterceptors([authInterceptor])),
      provideHttpClientTesting(),
    ] });
    requests = TestBed.inject(HttpTestingController);
    auth = TestBed.inject(AuthService);
    jwt = `stub.${btoa(JSON.stringify({ exp: Math.floor(Date.now() / 1000) + 600 }))}.stub`;
  });

  afterEach(() => {
    auth.logout();
    requests.verify();
  });

  function signIn(userId = 21) {
    auth.login('fixture@example.test', 'fixture-only').subscribe();
    requests.expectOne(`${API_URL}/api/auth/login`).flush({
      userId, businessId: 44, fullName: 'Merchant', businessName: 'Shop', email: 'fixture@example.test', token: jwt,
    });
  }

  async function show<T>(component: Type<T>): Promise<ComponentFixture<T>> {
    const fixture = TestBed.createComponent(component);
    await stabilize(fixture);
    return fixture;
  }

  async function stabilize<T>(fixture: ComponentFixture<T>) {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function enter<T>(fixture: ComponentFixture<T>, selector: string, value: string) {
    const field = element<HTMLInputElement>(fixture, selector);
    field.value = value;
    field.dispatchEvent(new Event('input', { bubbles: true }));
    fixture.detectChanges();
  }

  function element<T extends HTMLElement>(fixture: ComponentFixture<unknown>, selector: string): T {
    return (fixture.nativeElement as HTMLElement).querySelector<T>(selector)!;
  }

  function click(fixture: ComponentFixture<unknown>, selector: string) {
    element<HTMLButtonElement>(fixture, selector).click();
    fixture.detectChanges();
  }

  function submit(fixture: ComponentFixture<unknown>) {
    element<HTMLFormElement>(fixture, 'form').dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
    fixture.detectChanges();
  }

  it.each(['/monitor', '/assistant'])('redirects an unauthenticated visitor away from %s', async path => {
    const harness = await RouterTestingHarness.create(path);
    expect(harness.routeNativeElement?.textContent).toContain('Bon retour');
    requests.expectNone(monitorEndpoint);
    requests.expectNone(advisorEndpoint);
  });

  it('preserves the existing nav and marks the active addition', async () => {
    signIn();
    const harness = await RouterTestingHarness.create('/monitor');
    const header = await show(Header);
    const links = () => [...(header.nativeElement as HTMLElement).querySelectorAll<HTMLAnchorElement>('nav a')];
    expect(links().map(link => link.textContent?.trim())).toEqual([
      'Saisie', 'Tableau de bord', 'Monitor', 'Assistant', 'Transactions',
    ]);
    expect(element(header, 'a[aria-current="page"]').textContent).toContain('Monitor');
    await harness.navigateByUrl('/assistant', Assistant);
    await stabilize(header);
    expect(element(header, 'a[aria-current="page"]').textContent).toContain('Assistant');
    expect(header.nativeElement.textContent).toContain('Se déconnecter');
  });

  it('uses the completed month by default and renders selected-month evidence and insights', async () => {
    signIn();
    const fixture = await show(Monitor);
    expect(element<HTMLInputElement>(fixture, '#reportingMonth').value).toBe(completedReportingMonth());
    expect(completedReportingMonth('2026-01-05')).toBe('2025-12');
    enter(fixture, '#reportingMonth', '2026-05');
    click(fixture, 'button[type=submit]');
    const call = requests.expectOne(monitorEndpoint);
    expect(call.request.body).toEqual({ month: '2026-05' });
    expect(call.request.headers.get('Authorization')).toBe(`Bearer ${jwt}`);
    call.flush(monitor);
    await stabilize(fixture);
    const view = fixture.nativeElement.textContent as string;
    for (const text of ['61,075 TND', 'avril 2026', 'À surveiller', 'Données limitées',
      'Facture enregistrée', 'Un achat ponctuel', 'Comparer les factures', 'As-tu changé de fournisseur',
      'Analyse déterministe', 'L’historique est limité']) {
      expect(view).toContain(text);
    }
    expect(view).not.toContain('Interprétation Groq');
  });

  it('shows a legitimate empty ledger distinctly from an upstream error', async () => {
    signIn();
    const fixture = await show(Monitor);
    enter(fixture, '#reportingMonth', '2026-05');
    click(fixture, 'button[type=submit]');
    requests.expectOne(monitorEndpoint).flush({
      ...monitor, insights: [], evidence: [evidence('transaction_count', 0, null, 'count')],
    });
    await stabilize(fixture);
    expect(fixture.nativeElement.textContent).toContain('Aucune transaction enregistrée ce mois-ci');
    click(fixture, 'button[type=submit]');
    requests.expectOne(monitorEndpoint).flush({}, { status: 502, statusText: 'Bad Gateway' });
    await stabilize(fixture);
    expect(element(fixture, '[role=alert]').textContent).toContain('temporairement indisponible');
    expect(fixture.nativeElement.textContent).not.toContain('Aucune transaction enregistrée ce mois-ci');
  });

  it('submits suggestions, retains only six prior turns on the wire and resets with the month', async () => {
    signIn();
    const fixture = await show(Assistant);
    enter(fixture, '#reportingMonth', '2026-05');
    click(fixture, '.suggestions button');
    const first = requests.expectOne(advisorEndpoint);
    expect(first.request.body).toEqual({ month: '2026-05', question: 'Comment se porte mon commerce ?', history: [] });
    expect(first.request.headers.get('Authorization')).toBe(`Bearer ${jwt}`);
    first.flush(reply);
    await stabilize(fixture);
    for (const question of ['Et mes charges ?', 'Pourquoi ?', 'Et les recettes ?']) {
      enter(fixture, '#assistantQuestion', question);
      submit(fixture);
      const call = requests.expectOne(advisorEndpoint);
      expect(call.request.body.history[1]).toEqual({ role: 'advisor', text: reply.answer + '\n' + reply.follow_up_question });
      call.flush(reply);
      await stabilize(fixture);
    }
    enter(fixture, '#assistantQuestion', 'Et en pourcentage ?');
    submit(fixture);
    const recent = requests.expectOne(advisorEndpoint);
    expect(recent.request.body.history).toHaveLength(6);
    expect(recent.request.body.history[0]).toEqual({ role: 'merchant', text: 'Et mes charges ?' });
    recent.flush(reply);
    await stabilize(fixture);
    enter(fixture, '#reportingMonth', '2026-04');
    await stabilize(fixture);
    expect(element(fixture, '[role=log]').textContent?.trim()).toBe('');
    click(fixture, '.suggestions button');
    const reset = requests.expectOne(advisorEndpoint);
    expect(reset.request.body.month).toBe('2026-04');
    expect(reset.request.body.history).toEqual([]);
    reset.flush(reply);
  });

  it('distinguishes scenario statements and avoids provider attribution for deterministic results', async () => {
    signIn();
    const fixture = await show(Assistant);
    enter(fixture, '#assistantQuestion', 'Et si mes ventes baissaient ?');
    submit(fixture);
    requests.expectOne(advisorEndpoint).flush({
      ...reply,
      scenario: { kind: 'SCENARIO', calculation_source: 'DETERMINISTIC' },
      observed_facts: [statement('OBSERVED_FACT', 'Recettes enregistrées — 200 DT.')],
      user_assumptions: [statement('USER_ASSUMPTION', 'Baisse de 15 %.')],
      simulated_results: [statement('SIMULATED_RESULT', 'Flux net simulé — 145 DT.')],
    });
    await stabilize(fixture);
    const answer = element(fixture, '.advisor').textContent;
    for (const text of ['Données enregistrées', '200 DT', 'Hypothèse du commerçant', '15 %', 'Résultat simulé', '145 DT']) {
      expect(answer).toContain(text);
    }
    expect(answer).not.toContain('Interprétation Groq');
  });

  it('sends on Enter, leaves Shift+Enter alone, blocks double submission and restores rejected drafts', async () => {
    signIn();
    const fixture = await show(Assistant);
    const text = 'Explique le flux net.';
    enter(fixture, '#assistantQuestion', text);
    const field = element<HTMLTextAreaElement>(fixture, '#assistantQuestion');
    const shift = new KeyboardEvent('keydown', { key: 'Enter', shiftKey: true, bubbles: true, cancelable: true });
    field.dispatchEvent(shift);
    expect(shift.defaultPrevented).toBe(false);
    requests.expectNone(advisorEndpoint);
    field.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
    submit(fixture);
    const only = requests.expectOne(advisorEndpoint);
    only.flush({}, { status: 403, statusText: 'Forbidden' });
    await stabilize(fixture);
    expect(field.value).toBe(text);
    expect(element(fixture, '[role=alert]').textContent).toContain('Tu n’as pas accès');
    expect(element(fixture, '[role=log]').textContent?.trim()).toBe('');

    submit(fixture);
    requests.expectOne(advisorEndpoint).flush({}, { status: 422, statusText: 'Unprocessable Content' });
    await stabilize(fixture);
    expect(field.value).toBe(text);
    expect(element(fixture, '[role=alert]').textContent).toContain('Vérifie le mois');
  });

  it('clears an open conversation when the merchant changes', async () => {
    signIn();
    const fixture = await show(Assistant);
    click(fixture, '.suggestions button');
    requests.expectOne(advisorEndpoint).flush({ ...reply, answer: 'Information du premier commerce.' });
    await stabilize(fixture);
    expect(element(fixture, '[role=log]').textContent).toContain('premier commerce');
    signIn(22);
    await stabilize(fixture);
    expect(element(fixture, '[role=log]').textContent?.trim()).toBe('');
    click(fixture, '.suggestions button');
    const next = requests.expectOne(advisorEndpoint);
    expect(next.request.body.history).toEqual([]);
    next.flush(reply);
  });

  it('preserves the preceding follow-up after a long answer and carries bounded assumption state', async () => {
    signIn();
    const fixture = await show(Assistant);
    const state: AdvisorConversationState = {
      baseline_start: '2026-05-01', baseline_end: '2026-05-31', topic: 'cashflow',
      focus: null, awaiting: 'expected_flows', notes: [], facts: [], forecast_horizon: 'this_week',
    };
    enter(fixture, '#assistantQuestion', 'Comment améliorer ma trésorerie ?');
    submit(fixture);
    requests.expectOne(advisorEndpoint).flush({ ...reply, answer: 'Un constat financier. '.repeat(50),
      follow_up_question: 'Quels paiements et encaissements attendez-vous cette semaine ?', conversation_state: state });
    await stabilize(fixture);
    enter(fixture, '#assistantQuestion', 'Je prévois un paiement de 800 DT et un encaissement de 1 000 DT.');
    submit(fixture);
    const next = requests.expectOne(advisorEndpoint);
    expect(next.request.body.history[1].text).toHaveLength(500);
    expect(next.request.body.history[1].text).toContain('Quels paiements et encaissements attendez-vous cette semaine ?');
    expect(next.request.body.conversationState).toEqual(state);
    next.flush(reply);
    await stabilize(fixture);
    enter(fixture, '#reportingMonth', '2026-04');
    await stabilize(fixture);
    enter(fixture, '#assistantQuestion', 'Et maintenant ?');
    submit(fixture);
    const switched = requests.expectOne(advisorEndpoint);
    expect(switched.request.body.conversationState).toBeUndefined();
    expect(switched.request.body.history).toEqual([]);
    switched.flush(reply);
  });

  it('hides blank limitations and duplicate actions, and shows conversational projections', async () => {
    signIn();
    const fixture = await show(Assistant);
    enter(fixture, '#assistantQuestion', 'Paiement 800 DT et encaissement 1 000 DT cette semaine.');
    submit(fixture);
    requests.expectOne(advisorEndpoint).flush({ ...reply,
      answer: 'Vérifiez le calendrier des échéances.', follow_up_question: ' ', limitations: ['', ' ', null],
      recommended_actions: [statement('RECOMMENDED_ACTION', ' '), statement('RECOMMENDED_ACTION', 'Vérifiez le calendrier des échéances.')],
      simulated_results: [statement('SIMULATED_RESULT', 'Mouvement net prévisionnel : 200 DT.'), statement('SIMULATED_RESULT', '')],
      user_assumptions: [statement('USER_ASSUMPTION', 'Paiements prévus : 800 DT.')],
    });
    await stabilize(fixture);
    const bubble = element(fixture, '.advisor');
    expect(bubble.textContent).toContain('Projection sous hypothèses');
    expect(bubble.textContent).toContain('200 DT');
    expect(bubble.textContent).not.toContain('Actions recommandées');
    expect(bubble.textContent).not.toContain('Limites de la réponse');
    expect(bubble.textContent).not.toContain('Pour aller plus loin');
    expect([...bubble.querySelectorAll('li')].every(item => !!item.textContent?.trim())).toBe(true);
  });

  it('restores a typed draft when the Advisor returns a malformed response', async () => {
    signIn();
    const fixture = await show(Assistant);
    const text = 'Je rembourse 500 DT par mois.';
    enter(fixture, '#assistantQuestion', text);
    submit(fixture);
    requests.expectOne(advisorEndpoint).flush({ answer: null });
    await stabilize(fixture);
    expect(element<HTMLTextAreaElement>(fixture, '#assistantQuestion').value).toBe(text);
    expect(element(fixture, '[role=alert]').textContent).toContain('Impossible de terminer');
    expect(element(fixture, '[role=log]').textContent?.trim()).toBe('');
  });
});
