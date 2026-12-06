import { Type } from '@angular/core';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { routes } from '../app.routes';
import { DashboardPage } from '../pages/dashboard/dashboard';
import { FinancialPassportPage, validPassportDate } from '../pages/financial-passport/financial-passport';
import { authInterceptor } from './auth.interceptor';
import { AuthService } from './auth.service';
import { API_URL } from './config';
import { FinancialPassport } from './financial-passport.models';
import { passportFilename } from './financial-passport.service';

const endpoint = `${API_URL}/api/financial-passports`;
const passport: FinancialPassport = {
  id: 44, periodStart: '2026-05-01', periodEnd: '2026-05-31', generatedAt: '2026-06-01T10:15:00',
  engineVersion: '1.0.0', pdfSha256: '0'.repeat(64), downloadUrl: '/api/financial-passports/44/pdf',
  metrics: { totalRevenueMillimes: 12345, totalExpenseMillimes: 2345, netFlowMillimes: 10000, transactionCount: 2 },
};

describe('Financial Passport merchant experience', () => {
  let requests: HttpTestingController;
  let auth: AuthService;
  let jwt: string;

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({ providers: [
      provideRouter(routes), provideHttpClient(withInterceptors([authInterceptor])), provideHttpClientTesting(),
    ] });
    requests = TestBed.inject(HttpTestingController);
    auth = TestBed.inject(AuthService);
    jwt = `stub.${btoa(JSON.stringify({ exp: Math.floor(Date.now() / 1000) + 600 }))}.stub`;
  });

  afterEach(() => {
    requests.verify();
    auth.logout();
    vi.restoreAllMocks();
  });

  function signIn(userId = 21) {
    auth.login('fixture@example.test', 'fixture-only').subscribe();
    requests.expectOne(`${API_URL}/api/auth/login`).flush({
      userId, businessId: 31, fullName: 'Merchant', businessName: 'Shop', email: 'fixture@example.test', token: jwt,
    });
  }

  async function stabilize<T>(fixture: ComponentFixture<T>) {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function show<T>(component: Type<T>) {
    const fixture = TestBed.createComponent(component);
    await stabilize(fixture);
    return fixture;
  }

  function element<T extends HTMLElement>(fixture: ComponentFixture<unknown>, selector: string): T {
    return (fixture.nativeElement as HTMLElement).querySelector<T>(selector)!;
  }

  async function enter(fixture: ComponentFixture<unknown>, start = '2026-05-01', end = '2026-05-31') {
    for (const [selector, value] of [['#passportStart', start], ['#passportEnd', end]]) {
      const input = element<HTMLInputElement>(fixture, selector);
      input.value = value;
      input.dispatchEvent(new Event('input', { bubbles: true }));
    }
    await stabilize(fixture);
  }

  async function submit(fixture: ComponentFixture<unknown>) {
    element<HTMLFormElement>(fixture, 'form').dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
    await stabilize(fixture);
  }

  async function page(history: FinancialPassport[] = []) {
    signIn();
    const fixture = await show(FinancialPassportPage);
    requests.expectOne(endpoint).flush(history);
    await stabilize(fixture);
    return fixture;
  }

  it('guards the passport route before making a financial request', async () => {
    const harness = await RouterTestingHarness.create('/financial-passport');
    expect(harness.routeNativeElement?.textContent).toContain('Bon retour');
    requests.expectNone(endpoint);
  });

  it('activates the exact dashboard entry and navigates to the guarded page', async () => {
    signIn();
    const harness = await RouterTestingHarness.create('/dashboard');
    requests.expectOne(`${API_URL}/api/dashboard`).flush({ totalRevenusMillimes: 0, totalDepensesMillimes: 0, fluxNetMillimes: 0 });
    requests.expectOne(`${API_URL}/api/transactions`).flush([]);
    harness.detectChanges();
    const view = harness.routeNativeElement!;
    const link = view.querySelector<HTMLAnchorElement>('.passport a')!;
    expect(link.textContent).toContain('Générer mon passeport');
    expect(link.getAttribute('href')).toBe('/financial-passport');
    expect(link.hasAttribute('disabled')).toBe(false);
    expect(view.textContent).toContain('Pas encore de données');
    expect(view.querySelector('a[href="/saisie"]')).not.toBeNull();
    link.click();
    await harness.fixture.whenStable();
    harness.detectChanges();
    expect(TestBed.inject(Router).url).toBe('/financial-passport');
    expect(harness.routeNativeElement?.textContent).toContain('Choisir une période');
    requests.expectOne(endpoint).flush([]);
    await harness.navigateByUrl('/dashboard', DashboardPage);
    requests.expectOne(`${API_URL}/api/dashboard`).flush({ totalRevenusMillimes: 1000, totalDepensesMillimes: 500, fluxNetMillimes: 500 });
    requests.expectOne(`${API_URL}/api/transactions`).flush([]);
    harness.detectChanges();
    expect(harness.routeNativeElement?.textContent).toContain('0,5 TND');
  });

  it('loads JWT-scoped history, shows initial loading and provides a first-period action', async () => {
    signIn();
    const fixture = await show(FinancialPassportPage);
    expect(fixture.nativeElement.textContent).toContain('Chargement de l’historique');
    expect(fixture.nativeElement.textContent).not.toContain('Vous n’avez pas encore');
    const history = requests.expectOne(endpoint);
    expect(history.request.method).toBe('GET');
    expect(history.request.headers.get('Authorization')).toBe(`Bearer ${jwt}`);
    expect(history.request.headers.has('X-Merchant-Id')).toBe(false);
    history.flush([]);
    await stabilize(fixture);
    expect(fixture.nativeElement.textContent).toContain('Vous n’avez pas encore généré de passeport financier.');
    element<HTMLButtonElement>(fixture, '.empty button').click();
    expect(document.activeElement).toBe(element(fixture, '#passportStart'));
    expect(element(fixture, '[aria-current="page"]').textContent).toContain('Passeport financier');
  });

  it('requires both dates, rejects reversed periods and does not invent date limits', async () => {
    const fixture = await page();
    await submit(fixture);
    expect(fixture.nativeElement.textContent).toContain('Choisis une date de début valide');
    expect(fixture.nativeElement.textContent).toContain('Choisis une date de fin valide');
    requests.expectNone(request => request.method === 'POST' && request.url === endpoint);
    await enter(fixture, '2026-06-01', '2026-05-01');
    await submit(fixture);
    expect(fixture.nativeElement.textContent).toContain('égale ou postérieure');
    requests.expectNone(request => request.method === 'POST' && request.url === endpoint);
    for (const selector of ['#passportStart', '#passportEnd']) {
      expect(element(fixture, selector).hasAttribute('max')).toBe(false);
      expect(element(fixture, selector).hasAttribute('min')).toBe(false);
    }
  });

  it('accepts a single inclusive day and sends only the actual request fields', async () => {
    const fixture = await page();
    await enter(fixture, '2024-02-29', '2024-02-29');
    await submit(fixture);
    const call = requests.expectOne(endpoint);
    expect(call.request.method).toBe('POST');
    expect(call.request.body).toEqual({ periodStart: '2024-02-29', periodEnd: '2024-02-29' });
    expect(call.request.headers.get('Authorization')).toBe(`Bearer ${jwt}`);
    call.flush({}, { status: 400, statusText: 'Bad Request' });
  });

  it('blocks duplicate generation, displays returned totals once and refreshes immutable history', async () => {
    const old = { ...passport, id: 40, generatedAt: '2026-05-01T10:15:00', metrics: { netFlowMillimes: 1000 } };
    const fixture = await page([old]);
    await enter(fixture);
    await submit(fixture);
    await submit(fixture);
    const only = requests.expectOne(endpoint);
    expect(element<HTMLButtonElement>(fixture, 'button[type="submit"]').disabled).toBe(true);
    expect(fixture.nativeElement.textContent).toContain('Génération en cours');
    expect(fixture.nativeElement.textContent).not.toContain('Ton passeport a été généré');
    only.flush(passport);
    const refresh = requests.expectOne(endpoint);
    expect(refresh.request.method).toBe('GET');
    refresh.flush([old, passport]);
    await stabilize(fixture);
    const summary = element(fixture, '.generated-passport').textContent;
    for (const text of ['Ton passeport a été généré', '12,345 TND', '2,345 TND', '10 TND', '1.0.0', '10:15']) expect(summary).toContain(text);
    expect(element<HTMLButtonElement>(fixture, 'button[type="submit"]').disabled).toBe(false);
    expect([...fixture.nativeElement.querySelectorAll('[data-passport-id]')].map((row: HTMLElement) => row.dataset['passportId']))
      .toEqual(['44', '40']);
    expect(element(fixture, '.history-item[data-passport-id="40"]').textContent).toContain('1 TND');
  });

  it('retains the confirmed snapshot if the subsequent history refresh fails', async () => {
    const fixture = await page([ { ...passport, id: 40 } ]);
    await enter(fixture);
    await submit(fixture);
    requests.expectOne(endpoint).flush(passport);
    requests.expectOne(endpoint).error(new ProgressEvent('network'));
    await stabilize(fixture);
    expect(fixture.nativeElement.textContent).toContain('Ton passeport a été généré');
    expect(fixture.nativeElement.querySelectorAll('.history-item')).toHaveLength(2);
    expect(fixture.nativeElement.textContent).toContain('Impossible de joindre MIZAN');
  });

  it('keeps earlier passports when another generation succeeds and sorts tied times by ID', async () => {
    const fixture = await page([passport]);
    await enter(fixture);
    await submit(fixture);
    const second = { ...passport, id: 45, downloadUrl: '/api/financial-passports/45/pdf' };
    requests.expectOne(endpoint).flush(second);
    requests.expectOne(endpoint).flush([passport, second]);
    await stabilize(fixture);
    expect([...fixture.nativeElement.querySelectorAll('.history-item')].map((row: HTMLElement) => row.dataset['passportId']))
      .toEqual(['45', '44']);
  });

  it.each([
    [400, 'Vérifie les dates'], [403, 'Tu n’as pas accès'],
    [404, 'Le service de passeports financiers est indisponible pour le moment.'],
    [503, 'Le service de génération PDF est temporairement indisponible.'],
    [500, 'Impossible de générer le passeport'], [502, 'Le service est temporairement indisponible'],
  ])('handles generation HTTP %s without exposing internals or keeping the form disabled', async (status, message) => {
    const fixture = await page();
    await enter(fixture);
    await submit(fixture);
    requests.expectOne(endpoint).flush({ message: 'java.lang.Exception C:\\private\\chromium.exe install chromium' }, { status, statusText: 'Failure' });
    await stabilize(fixture);
    expect(fixture.nativeElement.textContent).toContain(message);
    expect(fixture.nativeElement.textContent).not.toMatch(/java\.lang|private|chromium\.exe|install chromium/);
    expect(fixture.nativeElement.textContent).not.toContain('Ton passeport a été généré');
    expect(element<HTMLButtonElement>(fixture, 'button[type="submit"]').disabled).toBe(false);
    await submit(fixture);
    requests.expectOne(endpoint).flush({}, { status: 400, statusText: 'Bad Request' });
  });

  it.each([
    [500, 'Impossible de charger l’historique'],
    [404, 'Le service de passeports financiers est indisponible pour le moment.'],
  ])('shows history HTTP %s separately from an empty history and supports retry', async (status, message) => {
    signIn();
    const fixture = await show(FinancialPassportPage);
    requests.expectOne(endpoint).flush({}, { status, statusText: 'Failure' });
    await stabilize(fixture);
    expect(fixture.nativeElement.textContent).toContain(message);
    expect(fixture.nativeElement.textContent).not.toContain('Ce passeport n’est pas disponible.');
    expect(fixture.nativeElement.textContent).not.toContain('Vous n’avez pas encore');
    element<HTMLButtonElement>(fixture, '.history-heading button').click();
    requests.expectOne(endpoint).flush([passport]);
    await stabilize(fixture);
    expect(fixture.nativeElement.querySelectorAll('.history-item')).toHaveLength(1);
  });

  it('does not present missing or unsafe historical monetary values as zero', async () => {
    const fixture = await page([{ ...passport, metrics: { totalRevenueMillimes: Number.MAX_SAFE_INTEGER + 1 } }]);
    const history = element(fixture, '.history-metrics').textContent;
    expect(history).toContain('—');
    expect(history).not.toContain('0 TND');
    expect(history).not.toContain('NaN');
  });

  it('clears passport data and cancels in-flight work when the merchant changes', async () => {
    const fixture = await page([passport]);
    await enter(fixture);
    await submit(fixture);
    const pending = requests.expectOne(endpoint);
    signIn(22);
    await stabilize(fixture);
    expect(pending.cancelled).toBe(true);
    expect(fixture.nativeElement.querySelectorAll('.history-item')).toHaveLength(0);
    requests.expectOne(endpoint).flush([]);
    await stabilize(fixture);
    expect(element<HTMLInputElement>(fixture, '#passportStart').value).toBe('');
    expect(element<HTMLButtonElement>(fixture, 'button[type="submit"]').disabled).toBe(false);
  });

  it('downloads the matching ID as an authenticated Blob and uses a temporary object URL', async () => {
    const fixture = await page([{ ...passport, downloadUrl: 'https://untrusted.test/elsewhere' }]);
    const create = vi.fn(() => 'blob:passport-test');
    const revoke = vi.fn();
    const OriginalURL = URL;
    vi.stubGlobal('URL', class extends OriginalURL { static override createObjectURL = create; static override revokeObjectURL = revoke; });
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined);
    element<HTMLButtonElement>(fixture, '.history-item button').click();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Téléchargement…');
    const pdf = requests.expectOne(`${endpoint}/44/pdf`);
    expect(pdf.request.responseType).toBe('blob');
    expect(pdf.request.headers.get('Authorization')).toBe(`Bearer ${jwt}`);
    expect(pdf.request.urlWithParams).not.toContain(jwt);
    const blob = new Blob(['%PDF-1.7 fictional unit test'], { type: 'application/pdf' });
    pdf.flush(blob, { headers: { 'Content-Type': 'application/pdf', 'Content-Disposition': 'attachment; filename="server-passport.pdf"' } });
    await stabilize(fixture);
    expect(create).toHaveBeenCalledWith(blob);
    const anchor = click.mock.instances[0] as HTMLAnchorElement;
    expect(anchor.download).toBe('server-passport.pdf');
    expect(anchor.href).toBe('blob:passport-test');
    expect(document.body.contains(anchor)).toBe(false);
    expect(fixture.nativeElement.textContent).toContain('Le téléchargement du passeport n° 44 a démarré');
    await new Promise(resolve => setTimeout(resolve, 1100));
    expect(revoke).toHaveBeenCalledWith('blob:passport-test');
    vi.unstubAllGlobals();
  });

  it.each([403, 404, 503, 500])('handles PDF HTTP %s and permits another download', async status => {
    const fixture = await page([passport]);
    element<HTMLButtonElement>(fixture, '.history-item button').click();
    requests.expectOne(`${endpoint}/44/pdf`).flush(new Blob(['private path']), { status, statusText: 'Failure' });
    await stabilize(fixture);
    expect(element(fixture, '[role="alert"]').textContent).not.toContain('private path');
    if (status === 404) expect(fixture.nativeElement.textContent).toContain('Ce passeport n’est pas disponible.');
    expect(element<HTMLButtonElement>(fixture, '.history-item button').disabled).toBe(false);
  });

  it('rejects a non-PDF success response rather than saving an HTML error page', async () => {
    const fixture = await page([passport]);
    element<HTMLButtonElement>(fixture, '.history-item button').click();
    requests.expectOne(`${endpoint}/44/pdf`).flush(new Blob(['<html>private error</html>']), { headers: { 'Content-Type': 'text/html' } });
    await stabilize(fixture);
    expect(fixture.nativeElement.textContent).toContain('Impossible de télécharger le PDF');
    expect(fixture.nativeElement.textContent).not.toContain('private error');
  });

  it.each(['generation', 'download'])('uses existing session rejection on %s HTTP 401', async action => {
    const fixture = await page([passport]);
    const router = TestBed.inject(Router);
    const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
    if (action === 'generation') {
      await enter(fixture);
      await submit(fixture);
      requests.expectOne(endpoint).flush({}, { status: 401, statusText: 'Unauthorized' });
    } else {
      element<HTMLButtonElement>(fixture, '.history-item button').click();
      requests.expectOne(`${endpoint}/44/pdf`).flush(new Blob(), { status: 401, statusText: 'Unauthorized' });
    }
    expect(auth.isLoggedIn()).toBe(false);
    expect(localStorage.getItem('mizan.merchant')).toBeNull();
    expect(navigate).toHaveBeenCalledWith(['/connexion'], { queryParams: { session: 'expired' } });
    await stabilize(fixture);
    expect(fixture.nativeElement.querySelectorAll('.history-item')).toHaveLength(0);
  });
});

describe('Passport contract utilities', () => {
  it.each([
    [null, 'MIZAN-Financial-Passport-44.pdf'],
    ['attachment; filename="passport.pdf"', 'passport.pdf'],
    ["attachment; filename*=UTF-8''passeport-%C3%A9t%C3%A9.pdf", 'passeport-été.pdf'],
    ['attachment; filename="../../unsafe.pdf"', 'unsafe.pdf'],
    ['attachment; filename="script.html"', 'MIZAN-Financial-Passport-44.pdf'],
    ["attachment; filename*=UTF-8''%broken; filename=plain.pdf", 'plain.pdf'],
  ])('uses safe PDF names for %s', (header, expected) => {
    expect(passportFilename(header, 44)).toBe(expected);
  });

  it('checks calendar validity without a reporting-year or future-period restriction', () => {
    expect(validPassportDate('2024-02-29')).toBe(true);
    expect(validPassportDate('2026-02-29')).toBe(false);
    expect(validPassportDate('2026-04-31')).toBe(false);
    expect(validPassportDate('2035-01-01')).toBe(true);
    expect(validPassportDate('1890-01-01')).toBe(true);
  });
});
